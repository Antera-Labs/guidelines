#!/usr/bin/env bash
# Datos de prueba solo a pedido: una Oracle nueva carga database/05_datos_prueba.sql únicamente con PJL_DATOS_PRUEBA=si.
# Crea sus propios contenedores (sin publicar puertos) y los elimina al terminar; no toca ninguna otra base.
#   bash tests/database/datos_prueba_test.sh [sin] [con] [otro]     (sin argumentos: los tres casos)
set -euo pipefail
cd "$(dirname "$0")/../.."
export MSYS_NO_PATHCONV=1
RUTA="$(pwd -W 2>/dev/null || pwd)"
N="${PJL_PRUEBA_NOMBRE:-pjl-datos-prueba-$$}" FALLAS=0
APP_USER_PASSWORD="App9$(openssl rand -hex 18)"
ORACLE_PASSWORD="Sys9$(openssl rand -hex 18)"
export APP_USER_PASSWORD ORACLE_PASSWORD
limpiar() { docker rm -f -v "$N" >/dev/null 2>&1 || true; }
trap limpiar EXIT
ok() { if [[ "$2" == "$3" ]]; then echo "[OK] $1"; else echo "[FALLA] $1 (esperado «$2», obtenido «$3»)"; FALLAS=$((FALLAS + 1)); fi; }

# caso <nombre> <cuentas esperadas> [opciones de docker run]
caso() {
  local nombre=$1 esperadas=$2 salida
  shift 2
  limpiar
  docker run -d --name "$N" -e ORACLE_PASSWORD -e APP_USER=SCORE_PJL -e APP_USER_PASSWORD "$@" \
    --mount "type=bind,source=$RUTA/database,target=/opt/pjl/sql,readonly" \
    --mount "type=bind,source=$RUTA/database/init,target=/container-entrypoint-initdb.d,readonly" \
    gvenzl/oracle-free:23-slim-faststart >/dev/null
  for _ in $(seq 1 120); do
    grep -q 'DATABASE IS READY TO USE' <<<"$(docker logs "$N" 2>&1)" && break
    [[ "$(docker inspect -f '{{.State.Running}}' "$N")" == true ]] || break
    sleep 5
  done
  ok "$nombre: el esquema termina de cargar sin errores" "1 0" \
    "$(docker logs "$N" 2>&1 | grep -c '\[PJL\] listo' || true) $(docker logs "$N" 2>&1 | grep -cE 'ORA-|SP2-' || true)"
  ok "$nombre: sin objetos inválidos" 1 "$(docker logs "$N" 2>&1 | grep -c '^INVALIDOS=0' || true)"
  salida="$(docker exec -i "$N" bash -c 'sqlplus -S "SCORE_PJL/$APP_USER_PASSWORD@//localhost/FREEPDB1"' <<'SQL' | tr -d '\r' | grep -v '^$'
SET HEADING OFF FEEDBACK OFF PAGESIZE 0
SELECT (SELECT COUNT(*) FROM tb_usuario) || ' ' || (SELECT COUNT(*) FROM tb_socio) || ' '
       || (SELECT SIGN(COUNT(*)) FROM tb_producto_credito) FROM dual;
SQL
  )"
  ok "$nombre: cuentas, socios y catálogos" "$esperadas" "$salida"
}

for c in "${@:-sin con otro}"; do
  for x in $c; do
    case "$x" in
      sin) caso "Sin la variable" "0 0 1" ;;
      otro) caso "Con un valor distinto de «si»" "0 0 1" -e PJL_DATOS_PRUEBA=no ;;
      con) caso "Con PJL_DATOS_PRUEBA=si" "71 60 1" -e PJL_DATOS_PRUEBA=si ;;
      *) echo "Caso desconocido: $x" >&2; exit 2 ;;
    esac
  done
done
echo
if [[ "$FALLAS" -ne 0 ]]; then echo "$FALLAS comprobaciones fallidas"; exit 1; fi
echo Correcto
