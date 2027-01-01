"""Medición automatizada y reproducible de ASR-02, ASR-03 y ASR-04 en un entorno local con datos sintéticos (doc 25).

La inferencia (ASR-01) la mide medir_latencia.py. Nada de esto acredita el ASR institucional: hace falta operación real.

  --disponibilidad MIN   sondea la API cada 250 ms y calcula disponibilidad, tiempo caído, incidentes y MTTR. Con
                         --incidente "<comando>" provoca una caída a un tercio de la ventana (p. ej. docker restart …).
  --colocacion N         recorre N créditos desde la solicitud hasta el desembolso y mide el tiempo del sistema. La meta
                         del 40 % exige la línea base del proceso anterior (--linea-base-horas H --linea-base-fuente «…»);
                         sin ella el resultado es «sin línea base» y no se calcula ninguna reducción.
  --dictamenes N         evalúa N solicitudes con montos, plazos e ingresos de una rejilla fija (sin ajustar umbrales) y
                         clasifica: evaluadas, viables, automáticas, al comité, rechazadas y con error.

Uso: python3 -I tests/rendimiento/medir_asr.py --api URL [--disponibilidad 10 --incidente "docker restart C"]
       [--colocacion 5] [--dictamenes 60] [--json salida.json]
"""
from __future__ import annotations

import argparse
import itertools
import json
import re
import shlex
import ssl
import statistics
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "e2e"))
from flujo_sad import RAIZ, Api, codigo_dactilar, evaluar, formulario, revisar_documentos, subir_documentos  # noqa: E402

sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def disponibilidad(url: str, minutos: float, incidente: str | None, host: str | None = None) -> dict:
    """Petición de negocio (no la sonda de vida): falla = error de red, 5xx o más de 2 s."""
    peticion = urllib.request.Request(url, headers={"Host": host} if host else {})
    contexto = ssl._create_unverified_context() if host else None   # --host: Ingress de prueba con certificado autofirmado
    muestras, fin = [], time.time() + minutos * 60
    if incidente:
        threading.Timer(minutos * 20, lambda: subprocess.run(shlex.split(incidente), capture_output=True, timeout=180)).start()
    while time.time() < fin:
        t0 = time.time()
        try:
            with urllib.request.urlopen(peticion, timeout=2, context=contexto) as r:
                bien = r.status < 500
        except urllib.error.HTTPError as e:
            bien = e.code < 500
        except OSError:
            bien = False
        muestras.append((t0, bien))
        time.sleep(max(0.0, 0.25 - (time.time() - t0)))
    cierre = time.time()
    caidas, inicio = [], None
    for t, bien in muestras:
        if not bien and inicio is None:
            inicio = t
        elif bien and inicio is not None:
            caidas.append(t - inicio)
            inicio = None
    if inicio is not None:
        caidas.append(cierre - inicio)
    total = cierre - muestras[0][0]
    r = {"url": url, "observado_s": round(total, 1), "muestras": len(muestras), "fallidas": sum(not b for _, b in muestras),
         "caido_s": round(sum(caidas), 1), "incidentes": len(caidas), "incidente_provocado": incidente,
         "mttr_s": round(statistics.mean(caidas), 1) if caidas else None, "disponibilidad": round(1 - sum(caidas) / total, 6)}
    # Lo que este MTTR permitiría en un mes con la meta del 99,9 % (43,2 min)
    r["incidentes_mes_para_99_9"] = int(30 * 86400 * 0.001 // r["mttr_s"]) if caidas else None
    return r


class Flujo:
    def __init__(self, base: str):
        self.api = Api(base)
        _, demo = self.api.llamar("GET", "/auth/demo")
        usuarios: dict[str, str] = {}
        for p in demo["personal"]:
            usuarios.setdefault(p["rol"], p["usuario"])
        self.t = {rol: self.api.login(u, demo["clave"]) for rol, u in usuarios.items()}
        self.productos = self.api.llamar("GET", "/catalogos/productos", self.t["ASESOR"])[1]
        core = json.loads((RAIZ / "core-api/src/main/resources/simulador/core-bancario.json").read_text(encoding="utf-8"))
        propios = [c for c, s in core.items() if s.get("agencia") == "Loja Centro"]   # los que alcanza el asesor de las pruebas
        self.socios = itertools.cycle(propios)
        self.total_socios = len(propios)

    def consolidar(self, cedula: str, producto: int, monto: float, plazo: int, sueldo: float):
        st, s = self.api.llamar("POST", "/solicitudes", self.t["ASESOR"], formulario(cedula, producto, monto, plazo, True, sueldo))
        if st != 201:
            return None, st, None
        sid = s["idSolicitud"]
        self.api.llamar("POST", f"/solicitudes/{sid}/kyc", self.t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula)})
        subir_documentos(self.api, self.t["ASESOR"], sid)
        revisar_documentos(self.api, self.t["ANALISTA"], sid)
        self.api.llamar("POST", f"/solicitudes/{sid}/datos-internos", self.t["ANALISTA"])
        st, r = evaluar(self.api, self.t["ANALISTA"], sid)
        return sid, st, r or None

    def liberar(self, sid: int) -> None:
        self.api.llamar("PATCH", f"/solicitudes/{sid}", self.t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin de la medición."})


def dictamenes(f: Flujo, n: int) -> dict:
    """Rejilla fija por producto (monto × sueldo × plazo), un tercio de cada uno. Viable = supera los filtros de política."""
    consumo = next(p for p in f.productos if p["segmento"] == "CONSUMO" and float(p["montoMaximo"]) >= 25000)
    micro = next(p for p in f.productos if p["segmento"] == "MICROCREDITO" and float(p["montoMaximo"]) >= 10000)
    nano = next(p for p in f.productos if p["subsegmento"] == "Nanocrédito digital")
    grande = list(itertools.product((1500, 4000, 9000, 22000), (800, 1400, 2600), (12, 36)))
    chico = list(itertools.product((100, 150, 300, 500), (800, 1400, 2600), (3, 6)))
    rejilla = itertools.cycle([(m, pr["idProducto"], su, pl, pr["segmento"] if pr is not nano else "NANOCREDITO")
                               for g, n_ in zip(grande, chico) for pr, (m, su, pl) in ((consumo, g), (micro, g), (nano, n_))])
    por_producto: dict[str, dict[str, int]] = {}
    causas: dict[str, int] = {}
    c: dict = {"evaluadas": 0, "viables": 0, "automaticas": 0, "al_comite": 0, "rechazadas_por_politica": 0, "aprobadas": 0,
         "viables_rechazadas": 0, "errores": 0, "no_registradas": 0, "solicitudes": []}
    intentos = 0
    while c["evaluadas"] + c["errores"] < n and intentos < n * 6:
        intentos += 1
        monto, producto, sueldo, plazo, nombre = next(rejilla)
        sid, st, r = f.consolidar(next(f.socios), producto, monto, plazo, sueldo)
        if sid is None:
            c["no_registradas"] += 1          # 409 / 422: el socio ya tiene una solicitud activa o no es elegible
            continue
        if st == 422:
            c["no_registradas"] += 1          # bloqueada por PLA/FT o identidad: no llega al motor
            continue
        if st != 200 or not r:
            c["errores"] += 1
            continue
        c["evaluadas"] += 1
        c["solicitudes"].append(sid)           # las relee sensibilidad_dictamen.py
        pp = por_producto.setdefault(nombre, {"evaluadas": 0, "viables": 0, "automaticas": 0})
        pp["evaluadas"] += 1
        if all(r["filtros"].values()):
            c["viables"] += 1
            pp["viables"] += 1
            if r["dictamen"] == "SUJETO_VERIFICACION":
                c["al_comite"] += 1
                causa = f"{nombre} · {re.sub(r'[$]?[0-9][0-9.,]*', '#', str(r.get('motivo') or 'sin motivo'))}"
                causas[causa] = causas.get(causa, 0) + 1
            else:
                c["automaticas"] += 1
                pp["automaticas"] += 1
                c["aprobadas" if r["dictamen"] == "APROBADO" else "viables_rechazadas"] += 1
        else:
            c["rechazadas_por_politica"] += 1
        f.liberar(sid)
    c["proporcion_automatica_viables"] = round(c["automaticas"] / c["viables"], 4) if c["viables"] else None
    c["meta"] = 0.80
    c["por_producto"] = por_producto
    c["causas_comite"] = dict(sorted(causas.items(), key=lambda x: -x[1]))
    return c


def colocacion(f: Flujo, n: int, base_horas: float | None, fuente: str | None) -> dict:
    consumo = next(p["idProducto"] for p in f.productos if p["segmento"] == "CONSUMO" and float(p["montoMaximo"]) >= 25000)
    tiempos = []
    for _ in range(f.total_socios * 2):
        if len(tiempos) >= n:
            break
        t0 = time.perf_counter()
        sid, st, r = f.consolidar(next(f.socios), consumo, 1500, 18, 2600.0)
        if sid is None or st != 200:
            continue
        if not r or r["dictamen"] != "APROBADO":
            f.liberar(sid)
            continue
        pasos = [f.api.llamar("PUT", f"/decisiones/{sid}/condiciones", f.t["ANALISTA"], {"justificacion": "Medición"})[0],
                 f.api.llamar("POST", "/formalizaciones/validar", f.t["OPERACIONES"], {"idSolicitud": sid})[0],
                 f.api.llamar("POST", "/formalizaciones", f.t["OPERACIONES"], {"idSolicitud": sid, "contratoFirmado": True, "pagareFirmado": True, "firmasValidadas": True,
                                                                              "garantiasConstituidas": True, "tipoOperacion": "NUEVA"})[0],
                 f.api.llamar("POST", "/desembolsos", f.t["OPERACIONES"], {"idSolicitud": sid})[0]]
        if pasos[-1] == 201:
            tiempos.append(time.perf_counter() - t0)
    r = {"creditos": len(tiempos), "sistema_p50_s": round(statistics.median(tiempos), 2) if tiempos else None,
         "sistema_max_s": round(max(tiempos), 2) if tiempos else None, "linea_base_horas": base_horas, "linea_base_fuente": fuente,
         "alcance": "tiempo de cómputo del sistema, sin la espera de las personas (documentos, firma, comité)"}
    if base_horas and fuente and tiempos:
        r["reduccion"] = round(1 - statistics.median(tiempos) / 3600 / base_horas, 4)
        r["conclusion"] = "experimental: compara solo el tiempo del sistema con la línea base indicada"
    else:
        r["reduccion"] = None
        r["conclusion"] = "sin línea base documentada: la reducción del 40 % no se puede calcular"
    return r


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--api", required=True)
    ap.add_argument("--disponibilidad", type=float, default=0, metavar="MIN")
    ap.add_argument("--incidente")
    ap.add_argument("--host", help="cabecera Host para un Ingress de prueba (acepta su certificado autofirmado)")
    ap.add_argument("--colocacion", type=int, default=0)
    ap.add_argument("--linea-base-horas", type=float)
    ap.add_argument("--linea-base-fuente")
    ap.add_argument("--dictamenes", type=int, default=0)
    ap.add_argument("--json")
    a = ap.parse_args()
    base = a.api.rstrip("/")
    r: dict = {"entorno": base, "fecha": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "datos": "sintéticos (UAT local): no acredita el ASR"}
    if a.dictamenes or a.colocacion:
        f = Flujo(base)
        if a.colocacion:
            r["asr03_colocacion"] = colocacion(f, a.colocacion, a.linea_base_horas, a.linea_base_fuente)
        if a.dictamenes:
            r["asr04_dictamen_automatico"] = dictamenes(f, a.dictamenes)
    if a.disponibilidad:
        r["asr02_disponibilidad"] = disponibilidad(f"{base}/api/v1/info/agencias", a.disponibilidad, a.incidente, a.host)
    texto = json.dumps(r, ensure_ascii=False, indent=2)
    print(texto)
    if a.json:
        Path(a.json).write_text(texto + "\n", encoding="utf-8", newline="\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
