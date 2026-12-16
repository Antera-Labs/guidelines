#!/usr/bin/env bash
# Pruebas de Python (scoring-ml y los generadores) con su cobertura en formato Cobertura XML para SonarQube.
# Uso: bash scripts/cobertura_python.sh <informe.xml>
# Requiere en el entorno: scoring-ml/requirements-dev.txt y tests/scripts/requirements.txt.
set -euo pipefail
PRODUCTO="$(cd "$(dirname "$0")/.." && pwd)"
INFORME="$(realpath -m "${1:?Falta la ruta del informe XML}")"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cd "$PRODUCTO"
export COVERAGE_FILE="$TMP/datos" PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PRODUCTO/scoring-ml"
python3 -m coverage run --source=scoring-ml,scripts,docs/compliance -m pytest tests/scripts tests/scoring-ml -q -p no:cacheprovider
python3 -m coverage report
python3 -m coverage xml -o "$INFORME"
