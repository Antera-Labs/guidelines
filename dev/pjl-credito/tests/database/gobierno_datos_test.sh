#!/usr/bin/env bash
# AL-30/31/70: correr exclusivamente con contenedor desechable sin core-api activo.
# Ejecutar desde dev/pjl-credito. Se repone la protección de auditoría si falla una reversión.
set -euo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor Oracle}
: "${PJL_E2E_ORACLE_CONEXION:?falta conexión de prueba}"
if [[ "${PJL_DB_DESECHABLE:-}" != SI ]]; then
  echo 'Requiere PJL_DB_DESECHABLE=SI'; exit 2
fi
etiqueta=$(docker inspect -f '{{index .Config.Labels "antera.dba.test"}}' "$C")
case "$etiqueta" in
  AL-68-AL-69|AL-30-AL-31-AL-70) ;;
  *) echo 'Contenedor sin etiqueta DBA de pruebas autorizada'; exit 2 ;;
esac
run_sql() {
  printf 'WHENEVER OSERROR EXIT FAILURE\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nCONNECT %s\n%s\nEXIT\n' "$PJL_E2E_ORACLE_CONEXION" "$1" |
    docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog
}
audit_mig=database/migraciones/2026-12-15_auditoria_solo_insercion
reponer=0
restaurar() {
  if [[ "$reponer" == 1 ]]; then
    echo 'Restauración de emergencia de disparadores de auditoría'
    run_sql "$(cat "${audit_mig}.sql")" || true
  fi
}
trap restaurar EXIT
cuenta_audit() {
  run_sql 'SET HEADING OFF FEEDBACK OFF PAGESIZE 0
SELECT COUNT(*) FROM tb_auditoria;' | tr -d '\r' | grep -E '^[[:space:]]*[0-9]+[[:space:]]*$' | tr -d '[:space:]'
}
echo '== AL-30: integridad de persistencia del consentimiento =='
run_sql "$(cat tests/database/consentimiento_integridad.sql)"
echo '== Dinero pedido al core: neto acreditado y pagos reservados =='
run_sql "$(cat tests/database/operaciones_core.sql)"
echo '== Mora, novación y monitoreo simultáneo con un pago =='
run_sql "$(cat tests/database/mora_y_novacion.sql)"
bash tests/database/monitoreo_concurrente_test.sh "$C"
echo '== AL-31: validación y ciclo de migración de auditoría =='
# Fila sintética persistente, sin datos personales (sólo en esta base desechable).
run_sql "INSERT INTO tb_auditoria (usuario,accion,entidad,detalle) VALUES ('prueba_dba','AL31_PRUEBA','TB_AUDITORIA','sintético');
COMMIT;"
antes=$(cuenta_audit)
run_sql "$(cat "${audit_mig}_validacion.sql")"
reponer=1
run_sql "$(cat "${audit_mig}_rollback.sql")
DECLARE n NUMBER; BEGIN
 SELECT COUNT(*) INTO n FROM user_triggers WHERE trigger_name IN ('TRG_AUDITORIA_SOLO_INSERCION','TRG_AUDITORIA_SIN_TRUNCATE');
 IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20913, 'Los disparadores no se retiraron'); END IF;
END;
/"
test "$antes" = "$(cuenta_audit)"
run_sql "$(cat "${audit_mig}.sql")
$(cat "${audit_mig}.sql")
$(cat "${audit_mig}_validacion.sql")"
reponer=0
test "$antes" = "$(cuenta_audit)"
echo 'AL-31 migración, reversión y repetición: OK (conteos iguales)'
echo '== AL-70: controles de parámetros y aislamiento de UAT =='
run_sql "$(cat database/migraciones/2026-12-14_parametros_y_bandeja_validacion.sql)"
test "$antes" = "$(cuenta_audit)"
echo 'AL-30/AL-31/AL-70 validación DBA: OK'
