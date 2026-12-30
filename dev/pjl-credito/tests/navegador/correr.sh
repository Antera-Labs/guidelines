#!/usr/bin/env bash
# Pruebas en navegador del crédito completo: levanta la pila desechable, prueba y la elimina, aunque algo falle.
#   ./tests/navegador/correr.sh                       los 15 flujos
#   ./tests/navegador/correr.sh --flujo felices       solo A y B (o ids: --flujo 3,11)
#   ./tests/navegador/correr.sh --flujo B --visual    con ventanas visibles
#   ./tests/navegador/correr.sh --conservar …         deja la pila levantada para investigar
#   ./tests/navegador/correr.sh --eliminar            solo elimina la pila
# Las demás opciones pasan a credito_completo.py. Solo toca el proyecto de Compose pjl-navegador.
set -euo pipefail
cd "$(dirname "$0")/../.."

pila() { docker compose -p pjl-navegador -f docker-compose.yml -f tests/navegador/compose.navegador.yml "$@"; }
eliminar() { pila down -v --rmi local --remove-orphans >/dev/null 2>&1 || echo "No se pudo eliminar la pila pjl-navegador: revisa Docker." >&2; }

conservar=no
opciones=()
for o in "$@"; do
  case "$o" in
    --conservar) conservar=si ;;
    --eliminar) eliminar; exit 0 ;;
    --listar) opciones+=("$o"); conservar=listar ;;
    *) opciones+=("$o") ;;
  esac
done

# Playwright vive en un entorno propio, fuera de Git; se instala una vez
entorno=tests/navegador/.venv
if [ ! -d "$entorno" ]; then
  "$(command -v python3 >/dev/null 2>&1 && python3 -c '' 2>/dev/null && echo python3 || echo python)" -m venv "$entorno"
fi
py="$entorno/bin/python"
[ -x "$py" ] || py="$entorno/Scripts/python.exe"
if ! "$py" -c 'import importlib.metadata as m, sys; sys.exit(m.version("playwright") != "1.66.0")' 2>/dev/null; then
  "$py" -m pip install -q --disable-pip-version-check playwright==1.66.0
  "$py" -m playwright install chromium
fi

if [ "$conservar" = listar ]; then exec "$py" -I tests/navegador/credito_completo.py "${opciones[@]}"; fi
if [ "$conservar" = no ]; then trap eliminar EXIT; fi

echo "Levantando la pila pjl-navegador con una base nueva…"
pila down -v --remove-orphans >/dev/null 2>&1 || true
registro=$(mktemp)
if ! pila up -d --build --wait --wait-timeout 600 >"$registro" 2>&1; then
  tail -40 "$registro" >&2
  rm -f "$registro"
  exit 1
fi
rm -f "$registro"
limite=$((SECONDS + 180))
until curl -fsS -o /dev/null http://127.0.0.1:18080/api/v1/auth/demo 2>/dev/null; do
  if [ $SECONDS -ge $limite ]; then echo "core-api no respondió en 3 minutos." >&2; pila logs --tail 40 core-api >&2; exit 1; fi
  sleep 1
done

"$py" -I tests/navegador/credito_completo.py ${opciones[@]+"${opciones[@]}"}
