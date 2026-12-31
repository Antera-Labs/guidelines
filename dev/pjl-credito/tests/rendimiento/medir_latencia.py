"""Medición experimental y reproducible de latencia, rendimiento y errores (SAD ASR; directiva §10).

NO mide los ASR institucionales (99,9 % de disponibilidad, −40 % de tiempo de colocación, 80 % de dictamen
automático): esos exigen producción y datos reales durante un período (ver docs/compliance/07-informe-pruebas.md).
Mide, en un entorno de prueba y con datos sintéticos:
  · latencia p50/p95/p99 y tasa de error de endpoints de core-api con N peticiones y C clientes concurrentes;
  · tiempo de inferencia de scoring-ml (campo inferenciaMs de /v1/pd, ASR < 300 ms) cuando se da --ml;
  · tiempo de dictamen extremo a extremo (consolidación SD-02 → evaluación SD-03) por solicitud;
  · proporción de solicitudes viables con dictamen automático (APROBADO/RECHAZADO sin comité) en la muestra.
Uso:
  python3 -I tests/rendimiento/medir_latencia.py --api http://localhost:8080 [--ml http://localhost:8000]
      [--peticiones 300] [--concurrencia 16] [--solicitudes 10] [--json salida.json]
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import itertools
import json
import statistics
import sys
import time
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "e2e"))
from flujo_sad import RAIZ, Api, codigo_dactilar, evaluar, formulario, revisar_documentos, subir_documentos  # noqa: E402

sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def percentil(valores: list[float], p: float) -> float:
    if not valores:
        return float("nan")
    v = sorted(valores)
    k = max(0, min(len(v) - 1, round(p / 100 * (len(v) - 1))))
    return v[k]


def medir(nombre: str, llamada, peticiones: int, concurrencia: int) -> dict:
    tiempos, errores = [], 0

    def una(_):
        t0 = time.perf_counter()
        st = llamada()
        return (time.perf_counter() - t0) * 1000, st

    t_ini = time.perf_counter()
    with cf.ThreadPoolExecutor(concurrencia) as ex:
        for ms, st in ex.map(una, range(peticiones)):
            tiempos.append(ms)
            errores += 0 if 200 <= st < 300 else 1
    total = time.perf_counter() - t_ini
    r = {"endpoint": nombre, "peticiones": peticiones, "concurrencia": concurrencia,
         "p50_ms": round(percentil(tiempos, 50), 1), "p95_ms": round(percentil(tiempos, 95), 1),
         "p99_ms": round(percentil(tiempos, 99), 1), "max_ms": round(max(tiempos), 1),
         "errores": errores, "tasa_error": round(errores / peticiones, 4), "rps": round(peticiones / total, 1)}
    print(f"{nombre:<44} p50 {r['p50_ms']:>7.1f} ms · p95 {r['p95_ms']:>7.1f} ms · p99 {r['p99_ms']:>7.1f} ms · "
          f"errores {errores}/{peticiones} · {r['rps']} req/s", flush=True)
    return r


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--api", default="http://localhost:8080")
    ap.add_argument("--ml")
    ap.add_argument("--peticiones", type=int, default=300)
    ap.add_argument("--concurrencia", type=int, default=16)
    ap.add_argument("--solicitudes", type=int, default=10)
    ap.add_argument("--json")
    a = ap.parse_args()
    api = Api(a.api)
    st, demo = api.llamar("GET", "/auth/demo")
    if st != 200:
        print(f"core-api no responde en {a.api}: {st}")
        return 2
    clave = demo["clave"]
    usuarios = {}
    for p in demo["personal"]:
        usuarios.setdefault(p["rol"], p["usuario"])
    t = {rol: api.login(u, clave) for rol, u in usuarios.items()}
    resultado = {"entorno": a.api, "fecha": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "mediciones": []}

    print(f"Medición experimental contra {a.api} ({a.peticiones} peticiones, {a.concurrencia} concurrentes)\n")
    m = resultado["mediciones"]
    m.append(medir("GET /api/v1/solicitudes (bandeja)", lambda: api.llamar("GET", "/solicitudes?limite=50", t["ANALISTA"])[0],
                   a.peticiones, a.concurrencia))
    m.append(medir("GET /api/v1/cartera", lambda: api.llamar("GET", "/cartera", t["CARTERA"])[0], a.peticiones, a.concurrencia))
    bandeja = api.llamar("GET", "/solicitudes?limite=1", t["ANALISTA"])[1] or [{}]
    id_exp = bandeja[0].get("idSolicitud", 1)
    m.append(medir("GET /api/v1/solicitudes/{id} (expediente)", lambda: api.llamar("GET", f"/solicitudes/{id_exp}", t["ANALISTA"])[0],
                   a.peticiones, a.concurrencia))
    # Cuentas distintas, como en la realidad
    cuentas = itertools.cycle([p["usuario"] for p in demo["personal"]])
    m.append(medir("POST /api/v1/auth/login (BCrypt)", lambda: api.llamar("POST", "/auth/login", cuerpo={
        "usuario": next(cuentas), "clave": clave, "app": "web"})[0], max(50, a.peticiones // 3), a.concurrencia))

    if a.ml:
        cuerpo = json.dumps({"edad": 40, "monto": 5000, "plazoMeses": 24, "cuota": 255.0, "segmento": "MICROCREDITO",
                             "estadoCivil": "CASADO", "garantia": "A11", "dependencia": "INDEPENDIENTE", "provincia": "LOJA"}).encode()
        inferencias = []

        def pd():
            req = urllib.request.Request(f"{a.ml}/v1/pd", data=cuerpo, headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=10) as r:
                inferencias.append(float(json.load(r)["inferenciaMs"]))
                return r.status

        m.append(medir("POST scoring-ml /v1/pd (red + modelo)", pd, a.peticiones, a.concurrencia))
        resultado["inferencia_ml"] = {"p50_ms": round(percentil(inferencias, 50), 2), "p95_ms": round(percentil(inferencias, 95), 2),
                                      "p99_ms": round(percentil(inferencias, 99), 2), "muestras": len(inferencias),
                                      "asr_300ms": percentil(inferencias, 95) < 300}
        print(f"\nInferencia scoring-ml (solo modelo, inferenciaMs): p50 {resultado['inferencia_ml']['p50_ms']} ms · "
              f"p95 {resultado['inferencia_ml']['p95_ms']} ms · p99 {resultado['inferencia_ml']['p99_ms']} ms (ASR < 300 ms)")

    # Dictamen extremo a extremo en solicitudes viables (consumo, socios sin mora): SD-02 → SD-03
    # Socios del simulador del core (como flujo_sad.py); los que ya tienen una solicitud activa responden 409 y se saltan
    socios = list(json.loads((RAIZ / "core-api/src/main/resources/simulador/core-bancario.json").read_text(encoding="utf-8")))
    productos = api.llamar("GET", "/catalogos/productos", t["ASESOR"])[1] or []
    consumo = next((p["idProducto"] for p in productos if p.get("segmento") == "CONSUMO" and float(p["montoMaximo"]) >= 25000), 1)
    tiempos, dictamenes = [], []
    for cedula in socios:
        if len(tiempos) >= a.solicitudes:
            break
        st, s = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula, consumo, 2500, 18, firma=True))
        if st != 201:
            continue
        sid = s["idSolicitud"]
        api.llamar("POST", f"/solicitudes/{sid}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula)})
        subir_documentos(api, t["ASESOR"], sid)
        revisar_documentos(api, t["ANALISTA"], sid)
        api.llamar("POST", f"/solicitudes/{sid}/datos-internos", t["ANALISTA"])
        t0 = time.perf_counter()
        st, r = evaluar(api, t["ANALISTA"], sid, paso=0.05)
        if st == 200 and r:
            tiempos.append((time.perf_counter() - t0) * 1000)
            dictamenes.append(r.get("dictamen"))
    if tiempos:
        auto = sum(1 for d in dictamenes if d in ("APROBADO", "RECHAZADO"))
        resultado["dictamen_extremo_a_extremo"] = {
            "solicitudes": len(tiempos), "p50_ms": round(percentil(tiempos, 50), 1), "p95_ms": round(percentil(tiempos, 95), 1),
            "media_ms": round(statistics.mean(tiempos), 1), "dictamenes": {d: dictamenes.count(d) for d in set(dictamenes)},
            "proporcion_automatica_muestra": round(auto / len(tiempos), 3)}
        d = resultado["dictamen_extremo_a_extremo"]
        print(f"\nDictamen SD-02 → SD-03 en {d['solicitudes']} solicitudes: p50 {d['p50_ms']} ms · p95 {d['p95_ms']} ms · "
              f"dictámenes {d['dictamenes']} · automático en la muestra {d['proporcion_automatica_muestra']:.0%} "
              "(muestra sintética: no es el ASR del 80 %)")
    if a.json:
        Path(a.json).write_text(json.dumps(resultado, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
