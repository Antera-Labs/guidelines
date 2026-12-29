#!/usr/bin/env bash
# AL-69: prueba SOLO para Oracle desechable con datos sintéticos y sin core-api activo.
# Destruye y reconstruye las estructuras del delta (nunca ejecutar en una base compartida).
# Uso: PJL_DB_DESECHABLE=SI PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<clave>@//localhost:1521/FREEPDB1' bash tests/database/biometria_migracion_test.sh <contenedor>
set -euo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor Oracle}
if [[ "${PJL_DB_DESECHABLE:-}" != SI ]]; then
  echo "Confirme PJL_DB_DESECHABLE=SI solo para un Oracle desechable"; exit 2
fi
: "${PJL_E2E_ORACLE_CONEXION:?falta la conexión de pruebas}"
M=migraciones/2026-12-26_biometria_webauthn_dactilar
run_sql() {
  printf 'WHENEVER OSERROR EXIT FAILURE\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nCONNECT %s\n%s\nEXIT\n' "$PJL_E2E_ORACLE_CONEXION" "$1" |
    docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog
}
conteos() {
  run_sql "SET HEADING OFF FEEDBACK OFF PAGESIZE 0
SELECT (SELECT COUNT(*) FROM tb_socio) || '|' || (SELECT COUNT(*) FROM tb_consentimiento_lopdp) || '|' || (SELECT COUNT(*) FROM tb_validacion_kyc) FROM dual;" | tr -d '\r' | grep -E '^[[:space:]]*[0-9]+\|[0-9]+\|[0-9]+[[:space:]]*$' | tr -d '[:space:]'
}
echo '== Instalación vigente: validación, repetición y conservación de filas'
antes=$(conteos)
run_sql "@${M}.sql
@${M}_validacion.sql
@${M}.sql
@${M}_validacion.sql"
test "$antes" = "$(conteos)"

echo '== Reversión protegida: existe un reto sintético'
run_sql "INSERT INTO int_reto_webauthn (challenge,id_socio,proposito,expira)
SELECT 'AL69_PRUEBA_REVERSION', MIN(id_socio), 'PRUEBA', LOCALTIMESTAMP + INTERVAL '1' MINUTE FROM tb_socio;
COMMIT;"
if resultado=$(run_sql "@${M}_rollback.sql" 2>&1); then
  echo 'FALLA: se permitió revertir con un reto existente'; exit 1
fi
if ! grep -q 'ORA-20910' <<< "$resultado"; then
  echo 'FALLA: el rechazo de reversión no fue el previsto'; exit 1
fi
run_sql "@${M}_validacion.sql
DELETE FROM int_reto_webauthn WHERE challenge = 'AL69_PRUEBA_REVERSION';
COMMIT;"

echo '== Reversión sin datos, repetición y comprobación de estructura anterior'
run_sql "@${M}_rollback.sql
@${M}_rollback.sql
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name IN ('TB_CREDENCIAL_WEBAUTHN','INT_RETO_WEBAUTHN');
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20911, 'Quedan tablas del delta'); END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE (table_name,column_name) IN (
  ('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA'),('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION'),
  ('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO'),('TB_VALIDACION_KYC','CODIGO_DACTILAR_HASH'),
  ('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO'));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20911, 'Quedan columnas del delta'); END IF;
END;
/"
test "$antes" = "$(conteos)"

echo '== Migración desde esquema anterior, validación y segunda ejecución'
run_sql "@${M}.sql
@${M}_validacion.sql
@${M}.sql
@${M}_validacion.sql"
test "$antes" = "$(conteos)"
echo 'AL-69 biometría: OK (conteos iguales)'
