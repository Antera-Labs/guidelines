#!/usr/bin/env bash
# Oracle desechable: prueba funcional de los SQL originales + perfilado real.
set -euo pipefail
cd "$(dirname "$0")/../.."
salida=${1:?falta la ruta del reporte Sonar}
export MSYS_NO_PATHCONV=1
nombre="pjl-plsql-cov-$(openssl rand -hex 6)"
export ORACLE_PASSWORD="Sys9$(openssl rand -hex 18)"
export APP_USER=SCORE_PJL
export APP_USER_PASSWORD="App9$(openssl rand -hex 18)"
export NLS_LANG=AMERICAN_AMERICA.AL32UTF8
if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
  echo "::add-mask::$ORACLE_PASSWORD"
  echo "::add-mask::$APP_USER_PASSWORD"
fi
creado=0
limpia() {
  if [[ "$creado" == 1 ]]; then docker stop "$nombre" >/dev/null || true; fi
}
trap limpia EXIT
docker run -d --rm --name "$nombre" --label antera.dba.test=AL-69-COBERTURA \
  --health-cmd healthcheck.sh --health-interval 10s --health-timeout 5s --health-retries 60 \
  --health-start-period 30s \
  -e ORACLE_PASSWORD -e APP_USER -e APP_USER_PASSWORD -e NLS_LANG -e PJL_DATOS_PRUEBA=si \
  --mount "type=bind,source=$(pwd)/database,target=/opt/pjl/sql,readonly" \
  --mount "type=bind,source=$(pwd)/database/init,target=/container-entrypoint-initdb.d,readonly" \
  gvenzl/oracle-free:23-slim-faststart >/dev/null
creado=1
listo=0
for _ in $(seq 1 60); do
  salud=$(docker inspect --format '{{.State.Health.Status}}' "$nombre")
  if [[ "$salud" == healthy ]] && docker logs "$nombre" 2>&1 | grep -F '[PJL] listo' >/dev/null; then
    listo=1
    break
  fi
  sleep 10
done
if [[ "$listo" != 1 ]]; then
  echo 'Oracle no terminó la inicialización de pruebas'; exit 1
fi
export PJL_DB_DESECHABLE=SI
export PJL_E2E_ORACLE_CONEXION="SCORE_PJL/$APP_USER_PASSWORD@//localhost:1521/FREEPDB1"
bash tests/database/biometria_migracion_test.sh "$nombre"
node tests/database/cobertura_plsql.mjs "$nombre" "$salida"
