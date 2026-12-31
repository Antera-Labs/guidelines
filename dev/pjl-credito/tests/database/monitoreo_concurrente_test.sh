#!/usr/bin/env bash
# Un pago en curso durante el monitoreo diario: ambos terminan, sin interbloqueo (CU-6.1).
# Cambia datos: solo contra un Oracle desechable con los datos de prueba.
#   PJL_E2E_ORACLE_CONEXION='SCORE_PJL/…@//localhost:1521/FREEPDB1' bash tests/database/monitoreo_concurrente_test.sh <contenedor>
set -euo pipefail
export MSYS_NO_PATHCONV=1
contenedor=${1:?falta el contenedor de Oracle desechable}
conexion=${PJL_E2E_ORACLE_CONEXION:?falta PJL_E2E_ORACLE_CONEXION}

sql() {
  printf 'WHENEVER SQLERROR EXIT FAILURE\nSET HEADING OFF FEEDBACK OFF PAGESIZE 0 SERVEROUTPUT ON\n%s\nEXIT\n' "$1" |
    docker exec -i "$contenedor" sqlplus -s -L "$conexion"
}

# Crédito vigente con una cuota vencida que el monitoreo todavía no ha marcado
credito=$(sql "SELECT MIN(c.id_credito) FROM tb_credito c WHERE c.estado = 'VIGENTE'
   AND EXISTS (SELECT 1 FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado = 'PENDIENTE');" | tr -d '[:space:]')
[[ "$credito" =~ ^[0-9]+$ ]] || { echo 'Sin un crédito para la prueba'; exit 1; }
sql "UPDATE tb_cuota SET fecha_vencimiento = TRUNC(SYSDATE) - 3, estado = 'PENDIENTE'
      WHERE id_cuota = (SELECT MIN(id_cuota) FROM tb_cuota WHERE id_credito = $credito AND estado = 'PENDIENTE');
COMMIT;"

# El pago bloquea el crédito, tarda, y después toca sus cuotas; el monitoreo arranca en medio
sql "DECLARE
  v_pago NUMBER; v_id NUMBER;
BEGIN
  SELECT id_credito INTO v_id FROM tb_credito WHERE id_credito = $credito FOR UPDATE;
  DBMS_SESSION.SLEEP(12);
  pkg_credito.registrar_pago(v_id, 1, 'VENTANILLA', 'CONC-' || TO_CHAR(SYSTIMESTAMP, 'HH24MISSFF3'), 'prueba', v_pago);
  COMMIT;
END;
/" &
pago=$!
sleep 4
monitoreo=0
sql "BEGIN pkg_credito.actualizar_cartera; COMMIT; END;
/" || monitoreo=$?
wait "$pago" || { echo 'FALLA: el pago simultáneo no terminó'; exit 1; }
[[ "$monitoreo" == 0 ]] || { echo 'FALLA: el monitoreo no terminó'; exit 1; }
dias=$(sql "SELECT dias_mora FROM tb_credito WHERE id_credito = $credito;" | tr -d '[:space:]')
[[ "$dias" -ge 3 ]] || { echo "FALLA: el monitoreo no dejó la mora del crédito (dias_mora=$dias)"; exit 1; }
echo 'Monitoreo simultáneo con un pago: OK'
