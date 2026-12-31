#!/usr/bin/env bash
# DAST con OWASP ZAP sobre el contrato OpenAPI de core-api (análisis activo, solo contra una pila DESECHABLE: escribe datos).
#   bash tests/dast/ejecutar_zap.sh <red-docker> <url-interna> <url-externa> <informe.json>
#   p. ej.: bash tests/dast/ejecutar_zap.sh pjl-credito_default http://core-api:8080 http://localhost:8080 /tmp/zap.json
# Se autentica como ADMIN de demostración (perfil simulador) para alcanzar todos los endpoints. Falla si hay alertas de
# riesgo alto o medio; las de riesgo bajo e informativas se listan.
set -euo pipefail
RED="$1" INTERNA="$2" EXTERNA="$3" SALIDA="$4"
IMAGEN="${ZAP_IMAGEN:-ghcr.io/zaproxy/zaproxy:2.16.1}"
RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
export MSYS_NO_PATHCONV=1
TRABAJO="$(mktemp -d)"
trap 'rm -rf "$TRABAJO"' EXIT
TOKEN="$(python3 -I - "$EXTERNA" <<'PY'
import json, sys, urllib.request
base = sys.argv[1] + "/api/v1"
demo = json.load(urllib.request.urlopen(base + "/auth/demo"))
admin = next(p["usuario"] for p in demo["personal"] if p["rol"] == "ADMIN")
req = urllib.request.Request(base + "/auth/login", json.dumps({"usuario": admin, "clave": demo["clave"], "app": "web"}).encode(), {"Content-Type": "application/json"})
print(json.load(urllib.request.urlopen(req))["token"], end="")
PY
)"
command -v cygpath >/dev/null && MONTAJE="$(cygpath -m "$TRABAJO")" || MONTAJE="$TRABAJO"
# ZAP no resuelve servidores relativos: se fija la URL interna en una copia del contrato
python3 -I - "$RAIZ/docs/openapi-v1.yaml" "$MONTAJE/openapi.yaml" "$INTERNA" <<'PY'
import re, sys
texto, n = re.subn(r'(?m)^(servers:\s*\n\s*- *\{? *url: *)["\']?/api/v1["\']?', lambda m: m[1] + sys.argv[3] + "/api/v1", open(sys.argv[1], encoding="utf-8").read())
if n != 1:
    sys.exit("No se encontró «servers: - url: /api/v1» en el contrato")
# Sin salir ni cambiar la clave: cerrarían o bloquearían la cuenta con la que ZAP analiza el resto
for ruta in ("/auth/salir", "/auth/clave"):
    texto, n = re.subn(r'(?m)^  "%s":\n(?:    .*\n)+' % ruta, "", texto)
    if n != 1:
        sys.exit("No se encontró %s en el contrato" % ruta)
open(sys.argv[2], "w", encoding="utf-8", newline="\n").write(texto)
PY
# El token dura menos que el análisis: ZAP vuelve a ingresar cada 5 minutos y cambia la cabecera que añade
cat > "$TRABAJO/sesion.py" <<'PY'
import json, threading, time, urllib.request

BASE = "@INTERNA@/api/v1"


def ingresar():
    demo = json.load(urllib.request.urlopen(BASE + "/auth/demo", timeout=30))
    admin = next(p["usuario"] for p in demo["personal"] if p["rol"] == "ADMIN")
    cuerpo = json.dumps({"usuario": admin, "clave": demo["clave"], "app": "web"}).encode()
    pedido = urllib.request.Request(BASE + "/auth/login", cuerpo, {"Content-Type": "application/json"})
    return json.load(urllib.request.urlopen(pedido, timeout=30))["token"]


def mantener(zap, cada=300):
    regla, n = "jwt", 0
    while True:
        time.sleep(cada)
        try:
            token, n = ingresar(), n + 1
            nueva = "jwt%d" % n
            zap.replacer.add_rule(nueva, "true", "REQ_HEADER", "false", "Authorization", "Bearer " + token)
            zap.replacer.remove_rule(regla)
            regla = nueva
        except Exception as e:
            print("No se pudo renovar la sesión de ZAP:", type(e).__name__, flush=True)


def zap_started(zap, target):
    threading.Thread(target=mantener, args=(zap,), daemon=True).start()
PY
sed -i "s|@INTERNA@|$INTERNA|" "$TRABAJO/sesion.py"
chmod -R a+rwX "$TRABAJO"
# Sin __pycache__: lo crearía el usuario del contenedor y el directorio temporal no se podría borrar
docker run --rm --network "$RED" -m 1500m -e PYTHONDONTWRITEBYTECODE=1 -v "$MONTAJE:/zap/wrk:rw" "$IMAGEN" zap-api-scan.py -t /zap/wrk/openapi.yaml -f openapi --hook=/zap/wrk/sesion.py \
  -J zap.json -I -T 20 -z "-config replacer.full_list(0).description=jwt -config replacer.full_list(0).enabled=true -config replacer.full_list(0).matchtype=REQ_HEADER -config replacer.full_list(0).matchstr=Authorization -config replacer.full_list(0).regex=false -config 'replacer.full_list(0).replacement=Bearer ${TOKEN}'" \
  > "$TRABAJO/zap.log" 2>&1 || true
[ -s "$TRABAJO/zap.json" ] || { tail -20 "$TRABAJO/zap.log"; echo "ZAP no produjo el informe"; exit 2; }
command grep -E "Number of Imported URLs|^(PASS|FAIL|WARN)-NEW: [0-9]|^Total of" "$TRABAJO/zap.log" || true
cp "$TRABAJO/zap.json" "$SALIDA"
python3 -I - "$SALIDA" <<'PY'
import json, sys
sys.stdout.reconfigure(encoding="utf-8")
riesgo = {"3": "ALTO", "2": "MEDIO", "1": "BAJO", "0": "INFO"}
alertas = [a for s in json.load(open(sys.argv[1], encoding="utf-8"))["site"] for a in s.get("alerts", [])]
for a in sorted(alertas, key=lambda a: -int(a["riskcode"])):
    print(f"[{riesgo[a['riskcode']]}] {a['name']} (regla {a['pluginid']}): {a['count']} caso(s)")
graves = [a for a in alertas if int(a["riskcode"]) >= 2]
print(f"DAST: {len(alertas)} tipo(s) de alerta; altas o medias: {len(graves)}")
sys.exit(1 if graves else 0)
PY
