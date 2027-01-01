"""[Objetivo] Verificación local de la observabilidad (APM) del prototipo: genera telemetría y comprueba que llega.

Sin sistema levantado (solo Docker): promtool check config / check rules / test rules (8 casos sintéticos).
Con --prometheus/--grafana/--api (perfil «observabilidad» de docker-compose, tras correr tests/e2e):
  · Prometheus raspa core-api y el colector OTLP (targets up) y cargó las reglas de los ASR;
  · core-api exporta métricas HTTP y las de los ASR (dictámenes, inferencia, colocación, integraciones);
  · las reglas de registro producen la disponibilidad (ASR-02) y la proporción automática (ASR-04);
  · el colector OpenTelemetry recibió spans de core-api (otelcol_receiver_accepted_spans);
  · X-Correlation-Id: core-api devuelve el recibido y genera uno si falta; un valor malicioso se reemplaza;
  · Grafana tiene el tablero «PJL Crédito · ASR y operación» provisionado con sus 10 paneles;
  · el almacén de logs (Loki, consultado por Grafana) tiene los de core-api, se buscan por correlación y no contienen
    cédulas completas, tokens ni claves.
Los valores son de UAT local: no acreditan ningún ASR (07-informe-pruebas).
Uso: python3 -I tests/observabilidad/verificar_observabilidad.py [--prometheus URL --grafana URL --api URL]
"""
import argparse
import json
import re
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")
RAIZ = Path(__file__).resolve().parents[2]
OBS = RAIZ / "iac" / "observabilidad"
fallas: list[str] = []


def ok(cond, que, detalle=""):
    print(("[OK ] " if cond else "[FALLA] ") + que + (f" — {detalle}" if detalle else ""), flush=True)
    if not cond:
        fallas.append(que)


def get(url, cabeceras=None):
    req = urllib.request.Request(url, headers=cabeceras or {})
    with urllib.request.urlopen(req, timeout=15) as r:
        return r.status, dict(r.headers), r.read()


def consulta(prom, expr):
    _, _, b = get(f"{prom}/api/v1/query?" + urllib.parse.urlencode({"query": expr}))
    return json.loads(b)["data"]["result"]


ap = argparse.ArgumentParser()
ap.add_argument("--prometheus")
ap.add_argument("--grafana")
ap.add_argument("--api")
a = ap.parse_args()

montaje = f"{OBS.joinpath('prometheus').as_posix()}:/p"
for args, que in [(["check", "config", "--syntax-only", "prometheus.yml"], "promtool check config"),
                  (["check", "rules", "reglas-asr.yml"], "promtool check rules"),
                  (["check", "rules", "reglas-seguridad.yml"], "promtool check rules (seguridad)"),
                  (["test", "rules", "reglas-asr.test.yml", "reglas-seguridad.test.yml"], "promtool test rules")]:
    r = subprocess.run(["docker", "run", "--rm", "--entrypoint", "promtool", "-v", montaje, "-w", "/p", "prom/prometheus:v3.7.3", *args],
                       capture_output=True, text=True)
    ok(r.returncode == 0 and "SUCCESS" in r.stdout + r.stderr, que, (r.stdout + r.stderr).strip().splitlines()[-1][:120])


def alertmanager(entorno: dict) -> subprocess.CompletedProcess:
    """Genera y valida la configuración de Alertmanager con esas variables, sin arrancarlo."""
    variables = [x for k, v in {**entorno, "PJL_ALERTAS_SOLO_VALIDAR": "si"}.items() for x in ("-e", f"{k}={v}")]
    guion = OBS / "alertmanager" / "arrancar.sh"
    return subprocess.run(["docker", "run", "--rm", "--memory", "128m", *variables, "-v", f"{guion.as_posix()}:/arrancar.sh:ro",
                           "--entrypoint", "/bin/sh", "prom/alertmanager:v0.28.1", "/arrancar.sh"], capture_output=True, text=True)


CORREO = {"PJL_ALERTAS_CORREO": "guardia@ejemplo.invalid", "PJL_ALERTAS_REMITENTE": "alertas@ejemplo.invalid",
          "PJL_ALERTAS_SMTP": "smtp.ejemplo.invalid:587"}
for entorno, correcto, que in [
        ({"PJL_ENTORNO": "produccion"}, False, "Alertmanager no arranca en producción sin destinatario"),
        ({}, False, "sin PJL_ENTORNO se exige destinatario"),
        ({"PJL_ENTORNO": "desarrollo"}, True, "en desarrollo puede faltar el destinatario"),
        ({"PJL_ENTORNO": "produccion", **CORREO}, True, "con destinatario por correo, amtool acepta la configuración"),
        ({"PJL_ENTORNO": "produccion", **CORREO, "PJL_ALERTAS_CORREO": "x@y.invalid'\nreceivers: []"}, False,
         "un destinatario con caracteres ajenos se rechaza"),
        ({"PJL_ENTORNO": "produccion", **CORREO, "PJL_ALERTAS_SMTP_TLS": "false"}, False, "el correo sin TLS se rechaza en producción"),
        ({"PJL_ENTORNO": "produccion", "PJL_ALERTAS_WEBHOOK_ARCHIVO": "/no/existe"}, False, "un secreto ilegible se rechaza")]:
    r = alertmanager(entorno)
    ok((r.returncode == 0) == correcto, que, (r.stdout + r.stderr).strip().splitlines()[-1][:120])

tablero = json.loads((OBS / "grafana" / "dashboards" / "pjl-asr.json").read_text(encoding="utf-8"))
ok(len(tablero["panels"]) == 10 and all(p["targets"] for p in tablero["panels"]), "tablero JSON válido con 10 paneles con consulta")

if a.prometheus:
    p = a.prometheus.rstrip("/")
    _, _, b = get(f"{p}/api/v1/targets")
    salud = {t["labels"]["job"]: t["health"] for t in json.loads(b)["data"]["activeTargets"]}
    ok(salud.get("core-api") == "up" and salud.get("otel-collector") == "up", "Prometheus raspa core-api y el colector OTLP", str(salud))
    _, _, b = get(f"{p}/api/v1/rules")
    reglas = [r["name"] for g in json.loads(b)["data"]["groups"] for r in g["rules"]]
    definidas = [n for f in ("reglas-asr.yml", "reglas-seguridad.yml")
                 for n in re.findall(r"^\s+- (?:alert|record): (\S+)", (OBS / "prometheus" / f).read_text(encoding="utf-8"), re.M)]
    ok(bool(definidas) and sorted(reglas) == sorted(definidas), "reglas de los ASR y de seguridad cargadas", f"{len(reglas)} de {len(definidas)} reglas")
    for expr, que in [('sum(http_server_requests_seconds_count{application="core-api"})', "métricas HTTP de core-api"),
                      ("sum(pjl_dictamenes_total)", "pjl_dictamenes_total (ASR-04)"),
                      ('sum(pjl_inferencia_seconds_count{ruta="/v1/pd"})', "pjl_inferencia_seconds (ASR-01)"),
                      ("sum(pjl_colocacion_horas_count)", "pjl_colocacion_horas (ASR-03)"),
                      ("sum(pjl_integracion_seconds_count)", "pjl_integracion_seconds por sistema y resultado"),
                      ("count(pjl_integracion_interruptor_abierto)", "estado de los interruptores por sistema"),
                      ('sum({__name__=~"otelcol_receiver_accepted_spans.*"})', "spans recibidos por el colector OTLP")]:
        res = consulta(p, expr)
        valor = float(res[0]["value"][1]) if res else 0
        ok(valor > 0, que, f"{valor:g}")
    disp = consulta(p, "pjl:asr02:disponibilidad_5m")
    ok(bool(disp) and 0 <= float(disp[0]["value"][1]) <= 1, "regla ASR-02 evaluada", disp[0]["value"][1] if disp else "sin datos")
    auto = consulta(p, "pjl:asr04:dictamen_automatico_viables_7d")
    ok(bool(auto), "regla ASR-04 evaluada", auto[0]["value"][1] if auto else "sin datos")
    p95 = consulta(p, "pjl:asr01:inferencia_p95_5m")
    print(f"      p95 de inferencia en los últimos 5 min (UAT local): {p95[0]['value'][1] if p95 else 'sin tráfico reciente'} s")

if a.api:
    base = a.api.rstrip("/")
    propio = "e2e-" + uuid.uuid4().hex[:12]
    _, h, _ = get(f"{base}/api/v1/info/agencias", {"X-Correlation-Id": propio})
    ok(h.get("X-Correlation-Id") == propio, "core-api devuelve el X-Correlation-Id recibido", h.get("X-Correlation-Id", ""))
    _, h, _ = get(f"{base}/api/v1/info/agencias")
    ok(len(h.get("X-Correlation-Id", "")) >= 16, "sin cabecera, core-api genera la correlación (traza W3C)", h.get("X-Correlation-Id", ""))
    _, h, _ = get(f"{base}/api/v1/info/agencias", {"X-Correlation-Id": "x\"; DROP TABLE--"})
    ok("DROP" not in h.get("X-Correlation-Id", ""), "un X-Correlation-Id malicioso se reemplaza (sin inyección en logs)")

if a.grafana:
    g = a.grafana.rstrip("/")
    _, _, b = get(f"{g}/api/search?query=PJL")
    hallados = {d["uid"]: d["title"] for d in json.loads(b)}
    ok("pjl-asr" in hallados, "Grafana: tablero provisionado", str(hallados))
    _, _, b = get(f"{g}/api/dashboards/uid/pjl-asr")
    ok(len(json.loads(b)["dashboard"]["panels"]) == 10, "Grafana: 10 paneles del tablero de los ASR")

    def logs(expr, limite=1000):
        q = urllib.parse.urlencode({"query": expr, "limit": limite, "start": str(int(time.time() - 6 * 3600) * 10**9)})
        _, _, cuerpo = get(f"{g}/api/datasources/proxy/uid/pjl-loki/loki/api/v1/query_range?{q}")
        return [linea for s in json.loads(cuerpo)["data"]["result"] for _, linea in s["values"]]

    lineas = logs('{service_name="core-api"}', 5000)
    ok(len(lineas) > 0, "Loki: logs de core-api centralizados", f"{len(lineas)} líneas en 6 h")
    ok(bool(lineas) and all("@timestamp" in x for x in lineas), "Loki: cada línea es un evento JSON ECS")
    correlacion = next((m.group(1) for x in lineas if (m := re.search(r'"correlacion":"([^"]+)"', x))), None)
    ok(bool(correlacion) and len(logs('{service_name="core-api"} |= "' + (correlacion or "-") + '"')) > 0,
       "Loki: una operación se localiza por su X-Correlation-Id", correlacion or "sin correlación en los logs")
    # Los identificadores de traza (32 y 16 hexadecimales) pueden contener diez dígitos seguidos que parecen una cédula.
    def sensible(linea):
        limpia = re.sub(r'(?<![0-9a-zA-Z])(?=[0-9a-f]*[a-f])(?:[0-9a-f]{32}|[0-9a-f]{16})(?![0-9a-zA-Z])', '', linea)
        return re.search(r'eyJ[A-Za-z0-9_-]{20,}\.|BEGIN [A-Z ]*PRIVATE KEY|"?(?:password|clave)"?\s*[:=]\s*"?[^\s",{]{6,}'
                         r'|(?<![\d.-])(?:0[1-9]|1\d|2[0-4])\d{8}(?![\d.-])', limpia)

    controles = ['{"message":"socio 1100000007"}', 'cedula1100000007x', 'Bearer eyJ' + 'a' * 24 + '.x', 'clave=Abcdef12', '-----BEGIN PRIVATE KEY']
    ok(all(map(sensible, controles)) and not sensible('{"traceId":"05c4e1ed1234567890b1a2c3d4e5f6cf"}'),
       "el detector reconoce cédulas, tokens y claves, y descarta identificadores de traza")
    sensibles = [x for x in lineas if sensible(x)]
    ok(bool(lineas) and not sensibles, "Loki: sin cédulas completas, tokens ni claves en los logs", f"{len(sensibles)} líneas con datos sensibles")

print(f"\nObservabilidad: {'OK' if not fallas else f'{len(fallas)} falla(s)'}")
sys.exit(1 if fallas else 0)
