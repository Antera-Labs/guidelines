#!/usr/bin/env bash
# Ida, vuelta y repetición de las migraciones «garantía respaldada» y «campos obligatorios» (2026-12-15).
# Solo contra una base DESECHABLE con datos sintéticos: cambia el esquema y vacía datos a propósito.
# Uso: PJL_E2E_ORACLE_CONEXION=usuario/clave@//host:1521/servicio bash tests/database/migraciones_test.sh <contenedor-oracle>
set -uo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor de Oracle}; : "${PJL_E2E_ORACLE_CONEXION:?falta la conexión}"
sql() { docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog; }
paso() { echo; echo "== $1"; printf 'CONNECT %s\n%s\nEXIT\n' "$PJL_E2E_ORACLE_CONEXION" "$2" | sql; r=$?; echo "-- código $r (esperado $3)"; [ "$r" = "$3" ] || FALLAS=$((FALLAS+1)); }
FALLAS=0
echo "# Migraciones 2026-12-15 (garantía respaldada y campos obligatorios) · $(date -u +%FT%TZ) · Oracle Free 23 desechable"
CONTEO="SELECT (SELECT COUNT(*) FROM tb_documento) docs, (SELECT COUNT(*) FROM tb_documento WHERE garantia IS NOT NULL) con_garantia, (SELECT COUNT(*) FROM tb_socio) socios, (SELECT COUNT(*) FROM tb_evaluacion) evaluaciones, (SELECT COUNT(*) FROM user_objects WHERE status <> 'VALID') invalidos FROM dual;"
paso "0. Punto de partida: esquema anterior a «campos obligatorios»" "@migraciones/2026-12-15_campos_obligatorios_rollback.sql
$CONTEO" 0
paso "1. Garantía: reversión al esquema anterior (respalda en BK_DOC_GARANTIA)" "@migraciones/2026-12-15_garantia_respaldada_rollback.sql
SELECT COUNT(*) respaldo FROM bk_doc_garantia;
SELECT COUNT(*) columnas FROM user_tab_columns WHERE table_name='TB_DOCUMENTO' AND column_name IN ('GARANTIA','VALOR_GARANTIA');" 0
paso "2. Garantía: migración y paquete" "@migraciones/2026-12-15_garantia_respaldada.sql
@03_pkg_credito.sql" 0
paso "3. Garantía: validación" "@migraciones/2026-12-15_garantia_respaldada_validacion.sql" 0
paso "4. Garantía: repetición sin cambios" "@migraciones/2026-12-15_garantia_respaldada.sql
@migraciones/2026-12-15_garantia_respaldada_validacion.sql" 0
paso "5. Campos: la validación falla con el esquema anterior" "@migraciones/2026-12-15_campos_obligatorios_validacion.sql" 164
paso "6. Campos: se vacía la actividad de los socios con solicitud más antiguos (simula datos antiguos)" "UPDATE tb_socio SET actividad_economica=NULL WHERE id_socio IN (SELECT id_socio FROM tb_solicitud_credito c JOIN tb_actividad_economica a ON a.id_solicitud=c.id_solicitud AND a.orden=1 ORDER BY id_socio FETCH FIRST 5 ROWS ONLY);
COMMIT;
SELECT COUNT(*) vacias FROM tb_socio WHERE actividad_economica IS NULL;" 0
paso "7. Campos: una evaluación sin PD de buró detiene la migración sin tocar el esquema" "CREATE TABLE tmp_pd AS SELECT id_evaluacion, pd_buro FROM tb_evaluacion WHERE id_evaluacion=(SELECT MIN(id_evaluacion) FROM tb_evaluacion);
UPDATE tb_evaluacion SET pd_buro=NULL WHERE id_evaluacion=(SELECT id_evaluacion FROM tmp_pd);
COMMIT;
@migraciones/2026-12-15_campos_obligatorios.sql" 167
paso "8. Campos: se repone el dato, se migra y se valida" "UPDATE tb_evaluacion e SET pd_buro=(SELECT pd_buro FROM tmp_pd) WHERE id_evaluacion=(SELECT id_evaluacion FROM tmp_pd);
COMMIT;
DROP TABLE tmp_pd PURGE;
@migraciones/2026-12-15_campos_obligatorios.sql
@migraciones/2026-12-15_campos_obligatorios_validacion.sql
SELECT COUNT(*) vacias FROM tb_socio WHERE actividad_economica IS NULL;" 0
paso "9. Campos: reversión, nueva migración y repetición" "@migraciones/2026-12-15_campos_obligatorios_rollback.sql
@migraciones/2026-12-15_campos_obligatorios.sql
@migraciones/2026-12-15_campos_obligatorios.sql
@migraciones/2026-12-15_campos_obligatorios_validacion.sql" 0
paso "10. Conteos finales y objetos inválidos" "$CONTEO
DROP TABLE bk_doc_garantia PURGE;" 0
echo; echo "Pasos fuera de lo esperado: $FALLAS"; [ $FALLAS = 0 ]
