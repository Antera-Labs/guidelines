#!/usr/bin/env bash
# =====================================================================
#  PJL Crédito · pruebas y verificación de compilación del monorepo
#    api    → pruebas unitarias de core-api (tests/core-api)
#    web    → pruebas y compilación de producción de la Web Trx (web-trx)
#    movil  → pruebas, tsc y vite build de la App del socio (app-socio)
#    ml     → pruebas del Motor ML Scoring & RAG (tests/scoring-ml)
#    todo   → las cuatro (por defecto)
#    contrato → solo verifica el contrato de herramientas (lo usa el CI)
#  Contrato de herramientas, como en el monorepo de referencia:
#    mise.toml                 [tools] → versión mayor de JDK y Node aceptada
#    .config/herramientas.json → imágenes Docker de respaldo, cachés y
#                                versiones de Gradle/npm
#  Antes de probar verifica que el manifiesto coincide con donde cada
#  versión está fijada (Dockerfile, wrapper de Gradle, package.json).
#  Usa JDK / Node locales solo si su versión mayor coincide (y Node alcanza la
#  mínima que piden las dependencias de las apps); si no, Docker.
#  Uso: ./scripts/run-tests.sh [api|web|movil|ml|todo|contrato]
# =====================================================================
set -euo pipefail

RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Git Bash (Windows): Docker necesita rutas C:/… y no debe reescribir las rutas del contenedor (/repo…).
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) RAIZ="$(cd "$RAIZ" && pwd -W)"; export MSYS_NO_PATHCONV=1 ;;
esac
QUE="${1:-todo}"

titulo() { printf '\n==> %s\n' "$1"; }

# ---- contrato de herramientas (mise.toml + .config/herramientas.json) -----
# Lee los dos archivos, verifica que el manifiesto coincide con los archivos
# donde cada versión está fijada y exporta las variables que usa este script.
# Se asigna antes del eval: con eval "$(python3 …)" un fallo de Python se pierde
# y el script seguiría hasta el OK sin haber verificado nada.
contrato="$(python3 -I - "$RAIZ" <<'PY'
import json, re, shlex, sys, tomllib
from pathlib import Path
raiz = Path(sys.argv[1])
rt = tomllib.load(open(raiz / "mise.toml", "rb"))["tools"]
man = json.loads((raiz / ".config/herramientas.json").read_text(encoding="utf-8"))["tools"]
mayor = lambda s: re.search(r"(\d+)", s).group(1)
lee = lambda p: (raiz / p).read_text(encoding="utf-8")
errores = []
def exige(cond, msg):
    if not cond: errores.append(msg)
g, n, npm = man["gradle"], man["node"], man["npm"]
exige(f"gradle-{g['version']}-bin.zip" in lee("core-api/gradle/wrapper/gradle-wrapper.properties"),
      f"el wrapper de Gradle no es {g['version']}")
exige(re.search(rf"^FROM {re.escape(g['image'])}(@sha256:[0-9a-f]{{64}})?( |$)", lee("core-api/Dockerfile"), re.M),
      f"core-api/Dockerfile no compila con {g['image']}")
exige(g["image"].endswith(f"jdk{mayor(rt['java'])}"), f"{g['image']} no es el JDK {mayor(rt['java'])} de mise.toml")
for app in ("web-trx", "app-socio"):
    exige(re.search(rf"^FROM {re.escape(n['image'])}(@sha256:[0-9a-f]{{64}})?( |$)", lee(f"{app}/Dockerfile"), re.M),
          f"{app}/Dockerfile no compila con {n['image']}")
exige(n["version"] == mayor(rt["node"]) and n["image"].startswith(f"node:{n['version']}"),
      f"Node {n['version']} / {n['image']} no coincide con node = {rt['node']} de mise.toml")
exige(json.loads(lee("web-trx/package.json")).get("packageManager") == f"npm@{npm['version']}",
      f"packageManager de web-trx/package.json no es npm@{npm['version']}")
# Locks de Python: la imagen y el CI instalan solo desde el .lock; si un .txt cambia sin regenerarlo, nadie más lo nota.
def fijados(ruta):
    return {re.sub(r"[-_.]+", "-", p).lower(): v for p, v in re.findall(r"^([\w.-]+)==([^\s;\\]+)", lee(ruta), re.M)}
def exige_lock(lock, *entradas):
    fijo = fijados(lock)
    for entrada in entradas:
        for paquete, version in fijados(entrada).items():
            exige(fijo.get(paquete) == version,
                  f"{lock} trae {paquete} {fijo.get(paquete)} y {entrada} pide {version}: regenera el lock")
ML, DEV, GEN = "scoring-ml/requirements.txt", "scoring-ml/requirements-dev.txt", "tests/scripts/requirements.txt"
exige_lock("scoring-ml/requirements.lock", ML)
exige_lock("scoring-ml/requirements-dev.lock", ML, DEV, "scoring-ml/requirements.lock")  # se prueba lo que se despliega
exige_lock("tests/scripts/requirements.lock", GEN)
exige_lock("iac/ansible/requirements.lock", "iac/ansible/requirements.txt")
exige_lock("tests/cobertura-python.lock", ML, DEV, GEN)
# Versión mínima de Node que piden las dependencias de las apps (engines de package-lock.json).
minimos = [(int(n["version"]), 0, 0)]
for app in ("web-trx", "app-socio"):
    for paquete in json.loads(lee(f"{app}/package-lock.json"))["packages"].values():
        motores = paquete.get("engines")
        rango = motores.get("node", "") if isinstance(motores, dict) else ""
        minimos += [(int(n["version"]), int(b), int(c or 0))
                    for b, c in re.findall(rf"(?:\^|>=)\s*{n['version']}\.(\d+)(?:\.(\d+))?", rango)]
if errores:
    print("echo 'Desfase en el contrato de herramientas:' >&2")
    for e in errores: print(f"echo {shlex.quote('  - ' + e)} >&2")
    print("exit 1")
else:
    for k, val in {"JAVA_MAYOR": mayor(rt["java"]), "NODE_MAYOR": mayor(rt["node"]),
                   "NODE_MINIMO": ".".join(map(str, max(minimos))),
                   "GRADLE_IMAGE": g["image"], "NODE_IMAGE": n["image"],
                   "GRADLE_CACHE": g["cache"], "NPM_CACHE": n["cache"],
                   "PYTHON_IMAGE": re.search(r"^FROM (\S+)", lee("scoring-ml/Dockerfile"), re.M).group(1),
                   "PIP_CACHE": "pjl-pip-cache"}.items():
        print(f"{k}={shlex.quote(val)}")
PY
)"
eval "$contrato"

java_local_ok() {
  command -v java >/dev/null 2>&1 || return 1
  [[ "$(java -version 2>&1 | sed -nE '1s/.*version "([0-9]+).*/\1/p')" = "$JAVA_MAYOR" ]]
}
node_local_ok() {
  command -v npm >/dev/null 2>&1 && command -v node >/dev/null 2>&1 || return 1
  local v; v="$(node -v)"; v="${v#v}"
  [[ "${v%%.*}" = "$NODE_MAYOR" && "$(printf '%s\n' "$NODE_MINIMO" "$v" | sort -V | head -n 1)" = "$NODE_MINIMO" ]]
}

pruebas_api() {
  titulo "core-api · pruebas unitarias (tests/core-api)"
  # Contratos compartidos (shared/contracts): el YAML y los tipos deben estar al día.
  python3 -I "$RAIZ/scripts/generar_contratos.py" --verificar
  local api="$RAIZ/core-api"
  if java_local_ok; then
    echo "    JDK $JAVA_MAYOR local"
    (cd "$api" && ./gradlew test --no-daemon --console=plain)
  else
    echo "    Sin JDK $JAVA_MAYOR local: Docker $GRADLE_IMAGE"
    # El producto completo se monta para que Gradle alcance ../tests.
    # Al terminar se devuelve la propiedad de build/ y .gradle/ al usuario.
    docker run --rm \
      -v "$GRADLE_CACHE":/home/gradle/.gradle \
      -v "$RAIZ":/repo:z -w /repo/core-api \
      "$GRADLE_IMAGE" \
      sh -c "./gradlew test --no-daemon --console=plain; rc=\$?; chown -R $(id -u):$(id -g) build .gradle 2>/dev/null; exit \$rc"
  fi
  local xml="$api/build/test-results/test"
  if compgen -G "$xml/*.xml" >/dev/null; then
    python3 -I - "$xml" <<'PY'
import sys, pathlib, xml.etree.ElementTree as ET
t = f = e = s = 0
for p in pathlib.Path(sys.argv[1]).glob("*.xml"):
    r = ET.parse(p).getroot()
    t += int(r.get("tests")); f += int(r.get("failures")); e += int(r.get("errors")); s += int(r.get("skipped"))
print(f"    {t} pruebas · {f} fallos · {e} errores · {s} omitidas")
sys.exit(1 if (f or e or t == 0) else 0)
PY
  else
    echo "    No se generaron resultados de pruebas." >&2
    return 1
  fi
}

pruebas_ml() {
  titulo "scoring-ml · pruebas (tests/scoring-ml)"
  local ml="$RAIZ/scoring-ml"
  if python3 -c 'import xgboost, sklearn, fastapi, pytest, httpx' >/dev/null 2>&1; then
    echo "    Python local"
    (cd "$ml" && PYTHONPATH="$ml" PYTHONDONTWRITEBYTECODE=1 python3 -m pytest "$RAIZ/tests/scoring-ml" -q -p no:cacheprovider)
  else
    echo "    Sin las librerías en Python local: Docker $PYTHON_IMAGE"
    docker run --rm \
      -v "$PIP_CACHE":/root/.cache/pip \
      -v "$ml":/app:ro,z -v "$RAIZ/tests":/pruebas:ro,z \
      -e PYTHONPATH=/app -e PYTHONDONTWRITEBYTECODE=1 -w /app "$PYTHON_IMAGE" \
      sh -c "pip install -q --disable-pip-version-check --root-user-action=ignore -r requirements-dev.txt && python -m pytest /pruebas/scoring-ml -q -p no:cacheprovider"
  fi
}

# $1 = carpeta de la app (web-trx | app-socio), $2 = comando de compilación
compilar_ui() {
  local app="$1" cmd="$2"
  titulo "$app · pruebas y compilación"
  if node_local_ok; then
    echo "    Node $NODE_MAYOR local"
    (cd "$RAIZ/$app" && npm ci --ignore-scripts --no-audit --no-fund && sh -c "$cmd")
  else
    echo "    Sin Node $NODE_MAYOR local (mínimo $NODE_MINIMO): Docker $NODE_IMAGE"
    # Se compila una copia dentro del contenedor: no deja node_modules ni dist en el repo.
    docker run --rm \
      -v "$NPM_CACHE":/root/.npm \
      -v "$RAIZ/$app":/src:ro,z \
      "$NODE_IMAGE" \
      sh -c "mkdir /work && cd /src && tar -cf - --exclude=./node_modules --exclude=./dist --exclude=./.angular . | tar -xf - -C /work \
             && cd /work && npm ci --ignore-scripts --no-audit --no-fund --loglevel=error && $cmd"
  fi
}

case "$QUE" in
  # Solo el contrato de herramientas (ya verificado arriba): lo usa el CI cuando
  # cambia una app o un Dockerfile sin tocar core-api.
  contrato) ;;
  api)   pruebas_api ;;
  web)   compilar_ui web-trx "npx ng test --no-watch && npx ng build --configuration production" ;;
  movil) compilar_ui app-socio "npm test && npm run build" ;;
  ml)    pruebas_ml ;;
  todo)
    pruebas_api
    pruebas_ml
    compilar_ui web-trx "npx ng test --no-watch && npx ng build --configuration production"
    compilar_ui app-socio "npm test && npm run build"
    ;;
  *) echo "Uso: $0 [api|web|movil|ml|todo|contrato]" >&2; exit 2 ;;
esac

titulo "OK ($QUE)"
