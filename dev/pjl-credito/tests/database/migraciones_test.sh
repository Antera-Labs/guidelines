#!/usr/bin/env bash
# Ida, vuelta y repetición de las migraciones «garantía respaldada», «campos obligatorios» (2026-12-15) y «PD no determinada» (2026-12-16).
# Solo contra una base DESECHABLE con datos sintéticos: cambia el esquema y vacía datos a propósito.
# Uso: PJL_E2E_ORACLE_CONEXION=usuario/clave@//host:1521/servicio bash tests/database/migraciones_test.sh <contenedor-oracle>
set -uo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor de Oracle}; : "${PJL_E2E_ORACLE_CONEXION:?falta la conexión}"
sql() { docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog; }
paso() { echo; echo "== $1"; printf 'CONNECT %s\n%s\nEXIT\n' "$PJL_E2E_ORACLE_CONEXION" "$2" | sql; r=$?; echo "-- código $r (esperado $3)"; [ "$r" = "$3" ] || FALLAS=$((FALLAS+1)); }
FALLAS=0
echo "# Migraciones 2026-12-15 y 2026-12-16 (garantía respaldada, campos obligatorios y PD no determinada) · $(date -u +%FT%TZ) · Oracle Free 23 desechable"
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
# «PD no determinada» (2026-12-16): la versión anterior de las vistas es la vigente sin el CASE que oculta el relleno
docker exec "$C" sh -c "sed -E \"s/CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN (ev\.[a-z_]+) END/\\1/\" /opt/pjl/sql/04_vistas.sql > /tmp/04_anterior.sql && ! grep -q 'CASE WHEN ev.modelo' /tmp/04_anterior.sql" || FALLAS=$((FALLAS+1))
paso "11. PD no determinada: con las vistas anteriores la validación falla" "@/tmp/04_anterior.sql
@migraciones/2026-12-16_pd_no_determinada_validacion.sql" $((20905 % 256))
paso "12. PD no determinada: migración, repetición y validación" "@migraciones/2026-12-16_pd_no_determinada.sql
@migraciones/2026-12-16_pd_no_determinada.sql
@migraciones/2026-12-16_pd_no_determinada_validacion.sql" 0
paso "13. PD no determinada: la reversión se permite sin evaluaciones sin PD" "UPDATE tb_evaluacion SET modelo='prueba' WHERE modelo='nano-digital-v2-sin-pd';
COMMIT;
@migraciones/2026-12-16_pd_no_determinada_rollback.sql
@/tmp/04_anterior.sql" 0
paso "14. PD no determinada: con una evaluación sin PD, migra, valida y la reversión se detiene" "@migraciones/2026-12-16_pd_no_determinada.sql
UPDATE tb_evaluacion SET modelo='nano-digital-v2-sin-pd', pd_interna=1, pd_buro=1, pd_maestra=1, score_num=0, categoria='E', punto_corte=0 WHERE id_evaluacion=(SELECT MAX(id_evaluacion) FROM tb_evaluacion);
COMMIT;
@migraciones/2026-12-16_pd_no_determinada_validacion.sql
$CONTEO
@migraciones/2026-12-16_pd_no_determinada_rollback.sql" $((20904 % 256))
paso "15. Bloqueo del ingreso: reversión y la validación falla" "@migraciones/2026-12-19_bloqueo_acceso_rollback.sql
@migraciones/2026-12-19_bloqueo_acceso_validacion.sql" $((20906 % 256))
paso "16. Bloqueo del ingreso: migración, repetición y validación" "@migraciones/2026-12-19_bloqueo_acceso.sql
@migraciones/2026-12-19_bloqueo_acceso.sql
@migraciones/2026-12-19_bloqueo_acceso_validacion.sql" 0
paso "17. Comportamiento no informado: reversión y la validación falla" "@migraciones/2026-12-28_comportamiento_no_informado_rollback.sql
@migraciones/2026-12-28_comportamiento_no_informado_validacion.sql" $((20907 % 256))
paso "18. Comportamiento no informado: migración, repetición y validación" "@migraciones/2026-12-28_comportamiento_no_informado.sql
@migraciones/2026-12-28_comportamiento_no_informado.sql
@migraciones/2026-12-28_comportamiento_no_informado_validacion.sql" 0
paso "19. Comportamiento no informado: con una fila guardada la reversión se detiene" "UPDATE tb_datos_internos SET comportamiento='NO_INFORMADO' WHERE id_solicitud=(SELECT MAX(id_solicitud) FROM tb_datos_internos);
COMMIT;
@migraciones/2026-12-28_comportamiento_no_informado_rollback.sql" $((20908 % 256))
paso "20. Sin hash dactilar: reversión y la validación falla" "@migraciones/2026-12-28_sin_hash_dactilar_rollback.sql
@migraciones/2026-12-28_sin_hash_dactilar_validacion.sql" $((20910 % 256))
paso "21. Sin hash dactilar: con un valor guardado la migración se detiene" "UPDATE tb_validacion_kyc SET codigo_dactilar_hash='prueba' WHERE id_kyc=(SELECT MIN(id_kyc) FROM tb_validacion_kyc);
COMMIT;
@migraciones/2026-12-28_sin_hash_dactilar.sql" $((20909 % 256))
paso "22. Sin hash dactilar: vacía la columna, migra, repite y valida" "UPDATE tb_validacion_kyc SET codigo_dactilar_hash=NULL;
COMMIT;
@migraciones/2026-12-28_sin_hash_dactilar.sql
@migraciones/2026-12-28_sin_hash_dactilar.sql
@migraciones/2026-12-28_sin_hash_dactilar_validacion.sql
$CONTEO" 0
paso "23. Validaciones 2026-12-29: reversión y la validación falla" "@migraciones/2026-12-29_validaciones_datos_y_cobranza_rollback.sql
@migraciones/2026-12-29_validaciones_datos_y_cobranza_validacion.sql" $((20911 % 256))
paso "24. Validaciones 2026-12-29: respalda negativo, normaliza, repite sin cambios y valida" "UPDATE tb_situacion_financiera SET otros_pasivos = -0.01 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;
@migraciones/2026-12-29_validaciones_datos_y_cobranza.sql
@migraciones/2026-12-29_validaciones_datos_y_cobranza.sql
@migraciones/2026-12-29_validaciones_datos_y_cobranza_validacion.sql
SELECT COUNT(*) respaldo FROM bk_sit_negativos;
SELECT COUNT(*) negativos FROM tb_situacion_financiera WHERE otros_pasivos < 0;" 0
paso "25. Validaciones 2026-12-29: reversión restaura solo columnas negativas, preserva ediciones posteriores y limpia respaldo" "UPDATE tb_situacion_financiera SET bancos = bancos + 100 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;
@migraciones/2026-12-29_validaciones_datos_y_cobranza_rollback.sql
DECLARE
  v_pasivos NUMBER;
  v_bancos  NUMBER;
  v_bk      NUMBER;
BEGIN
  SELECT sf.otros_pasivos, sf.bancos, b.bancos INTO v_pasivos, v_bancos, v_bk
    FROM tb_situacion_financiera sf
    JOIN bk_sit_negativos b ON b.id_solicitud = sf.id_solicitud
   WHERE sf.id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
  IF v_pasivos <> -0.01 THEN RAISE_APPLICATION_ERROR(-20915, 'No restauró otros_pasivos negativo'); END IF;
  IF v_bancos <> v_bk + 100 THEN RAISE_APPLICATION_ERROR(-20916, 'La reversión sobrescribió bancos modificado'); END IF;
END;
/
UPDATE tb_situacion_financiera SET bancos = bancos - 100 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;
@migraciones/2026-12-29_validaciones_datos_y_cobranza.sql
@migraciones/2026-12-29_validaciones_datos_y_cobranza_validacion.sql
DROP TABLE bk_sit_negativos PURGE;" 0
paso "26. Operaciones con el core y sesión: reversión y la validación falla" "@migraciones/2026-12-30_operaciones_core_y_sesion_rollback.sql
@migraciones/2026-12-30_operaciones_core_y_sesion_validacion.sql" $((20917 % 256))
paso "27. Operaciones con el core y sesión: migración, repetición y validación" "@migraciones/2026-12-30_operaciones_core_y_sesion.sql
@migraciones/2026-12-30_operaciones_core_y_sesion.sql
@migraciones/2026-12-30_operaciones_core_y_sesion_validacion.sql" 0
paso "28. Operaciones con el core y sesión: con un documento revisado la reversión se detiene" "UPDATE tb_documento SET revisado_por = 'revisor.prueba', fecha_revision = LOCALTIMESTAMP WHERE id_documento = (SELECT MIN(id_documento) FROM tb_documento);
COMMIT;
@migraciones/2026-12-30_operaciones_core_y_sesion_rollback.sql" $((20918 % 256))
paso "29. Operaciones con el core y sesión: con una solicitud en ACREDITANDO la reversión se detiene" "UPDATE tb_documento SET revisado_por = NULL, fecha_revision = NULL WHERE revisado_por = 'revisor.prueba';
CREATE TABLE tmp_sol AS SELECT id_solicitud, estado FROM tb_solicitud_credito WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_solicitud_credito);
UPDATE tb_solicitud_credito SET estado = 'ACREDITANDO' WHERE id_solicitud = (SELECT id_solicitud FROM tmp_sol);
COMMIT;
@migraciones/2026-12-30_operaciones_core_y_sesion_rollback.sql" $((20918 % 256))
paso "30. Operaciones con el core y sesión: con una operación registrada la reversión se detiene" "UPDATE tb_solicitud_credito s SET estado = (SELECT estado FROM tmp_sol) WHERE id_solicitud = (SELECT id_solicitud FROM tmp_sol);
INSERT INTO int_operacion_core (clave_idempotencia, tipo, id_solicitud, cuenta, monto, actor) SELECT 'ACR-SOL-PRUEBA', 'ACREDITACION', id_solicitud, '1', 1, 'prueba' FROM tmp_sol;
COMMIT;
@migraciones/2026-12-30_operaciones_core_y_sesion_rollback.sql" $((20918 % 256))
paso "31. Operaciones con el core y sesión: la referencia depende del tipo y los intentos no son negativos" "DECLARE
  PROCEDURE rechaza (p_sql VARCHAR2) IS
  BEGIN
    EXECUTE IMMEDIATE p_sql;
    RAISE_APPLICATION_ERROR(-20919, 'Se aceptó: ' || p_sql);
  EXCEPTION WHEN OTHERS THEN IF SQLCODE <> -2290 THEN RAISE; END IF;
  END;
BEGIN
  rechaza(q'[UPDATE int_operacion_core SET tipo = 'DEBITO']');
  rechaza('UPDATE int_operacion_core SET id_solicitud = NULL, id_credito = (SELECT MIN(id_credito) FROM tb_credito)');
  rechaza('UPDATE int_operacion_core SET intentos = -1');
END;
/
DELETE FROM int_operacion_core;
COMMIT;
DROP TABLE tmp_sol PURGE;" 0
paso "32. Operaciones con el core y sesión: completa una tabla creada con las reglas anteriores" "ALTER TABLE int_operacion_core DROP CONSTRAINT ck_int_operacion_ref;
ALTER TABLE int_operacion_core ADD CONSTRAINT ck_int_operacion_ref CHECK (id_solicitud IS NOT NULL OR id_credito IS NOT NULL);
ALTER TABLE int_operacion_core DROP CONSTRAINT ck_int_operacion_intentos;
ALTER TABLE int_operacion_core DROP COLUMN tasa_desgravamen;
@migraciones/2026-12-30_operaciones_core_y_sesion.sql
@migraciones/2026-12-30_operaciones_core_y_sesion_validacion.sql" 0
paso "33. Operaciones con el core y sesión: reanuda una migración cortada" "DROP TABLE int_operacion_core PURGE;
ALTER TABLE tb_usuario DROP COLUMN version_sesion;
@migraciones/2026-12-30_operaciones_core_y_sesion.sql
@migraciones/2026-12-30_operaciones_core_y_sesion_validacion.sql
$CONTEO" 0
paso "34. Cartera y avisos: reversión y la validación falla" "-- Los pagos atrasados de los datos de prueba dejan mora por tramos, que la reversión no descarta por sí sola
UPDATE tb_cuota SET mora_generada = 0, mora_hasta = NULL;
COMMIT;
@migraciones/2026-12-31_cartera_avisos_y_decision_rollback.sql
@migraciones/2026-12-31_cartera_avisos_y_decision_rollback.sql
@migraciones/2026-12-31_cartera_avisos_y_decision_validacion.sql" $((20921 % 256))
paso "35. Cartera y avisos: con un origen repetido la migración se detiene sin cambiar nada" "CREATE TABLE tmp_origen AS SELECT id_credito FROM tb_credito WHERE id_credito_origen IS NULL AND id_credito > (SELECT MIN(id_credito) FROM tb_credito) AND ROWNUM <= 2;
UPDATE tb_credito SET id_credito_origen = (SELECT MIN(id_credito) FROM tb_credito) WHERE id_credito IN (SELECT id_credito FROM tmp_origen);
COMMIT;
@migraciones/2026-12-31_cartera_avisos_y_decision.sql" $((20923 % 256))
paso "36. Cartera y avisos: migración, repetición y validación" "UPDATE tb_credito SET id_credito_origen = NULL WHERE id_credito IN (SELECT id_credito FROM tmp_origen);
COMMIT;
DROP TABLE tmp_origen PURGE;
@migraciones/2026-12-31_cartera_avisos_y_decision.sql
@migraciones/2026-12-31_cartera_avisos_y_decision.sql
@migraciones/2026-12-31_cartera_avisos_y_decision_validacion.sql" 0
paso "37. Cartera y avisos: con un aviso registrado la reversión se detiene" "INSERT INTO int_aviso (id_socio, tipo, resultado, referencia) SELECT MIN(id_socio), 'INGRESO', 'REALIZADO', 'PRUEBA' FROM tb_socio;
COMMIT;
@migraciones/2026-12-31_cartera_avisos_y_decision_rollback.sql" $((20922 % 256))
paso "38. Cartera y avisos: reanuda una migración cortada" "DROP TABLE int_aviso PURGE;
ALTER TABLE tb_cuota DROP COLUMN mora_hasta;
@migraciones/2026-12-31_cartera_avisos_y_decision.sql
@migraciones/2026-12-31_cartera_avisos_y_decision_validacion.sql
$CONTEO" 0
paso "39. Accesos y datos personales: reversión repetida y la validación falla" "@migraciones/2027-01-01_accesos_y_datos_personales_rollback.sql
@migraciones/2027-01-01_accesos_y_datos_personales_rollback.sql
@migraciones/2027-01-01_accesos_y_datos_personales_validacion.sql" $((20931 % 256))
paso "40. Accesos y datos personales: migración, repetición y validación; queda una autorización vigente por socio" "@migraciones/2027-01-01_accesos_y_datos_personales.sql
@migraciones/2027-01-01_accesos_y_datos_personales.sql
@03_pkg_credito.sql
@04_vistas.sql
@migraciones/2027-01-01_accesos_y_datos_personales_validacion.sql
DECLARE n NUMBER; m NUMBER; BEGIN
  SELECT COUNT(*), COUNT(DISTINCT id_socio) INTO n, m FROM tb_consentimiento_lopdp WHERE revocado = 'N' AND reemplazado = 'N';
  IF n = 0 OR n <> m THEN RAISE_APPLICATION_ERROR(-20914, 'Autorizaciones vigentes repetidas'); END IF;
END;
/" 0
paso "41. Accesos y datos personales: con un pedido del titular la reversión se detiene" "INSERT INTO lop_pedido (id_socio, tipo, fecha_limite, registrado_por) SELECT MIN(id_socio), 'ACCESO', TRUNC(SYSDATE) + 15, 'prueba' FROM tb_socio;
COMMIT;
@migraciones/2027-01-01_accesos_y_datos_personales_rollback.sql" $((20932 % 256))
paso "42. Accesos y datos personales: un pedido registrado no se borra ni cambia" "WHENEVER SQLERROR EXIT SQL.SQLCODE
DELETE FROM lop_pedido;" $((20720 % 256))
paso "43. Accesos y datos personales: un texto publicado no cambia" "WHENEVER SQLERROR EXIT SQL.SQLCODE
UPDATE lop_texto SET contenido = 'otro';" $((20724 % 256))
paso "44. Accesos y datos personales: reanuda una migración cortada" "DROP TABLE lop_supresion PURGE;
DROP TABLE lop_pedido PURGE;
ALTER TABLE tb_pago DROP COLUMN comprobante;
@migraciones/2027-01-01_accesos_y_datos_personales.sql
@migraciones/2027-01-01_accesos_y_datos_personales_validacion.sql
$CONTEO" 0
paso "45. Permisos y versión: reversión y la validación falla" "@migraciones/revertir.sql 2027-01-02_permisos_y_version
@migraciones/2027-01-02_permisos_y_version_validacion.sql" $((20941 % 256))
paso "46. Permisos y versión: migración repetida, validación y registro de la versión" "@migraciones/2027-01-02_permisos_y_version.sql
@migraciones/2027-01-02_permisos_y_version.sql
@migraciones/2027-01-02_permisos_y_version_validacion.sql
@migraciones/_anotar.sql 2027-01-02_permisos_y_version" 0
paso "46a. Endurecimiento: reversión repetida; conserva la bitácora y la validación falla" "@migraciones/revertir.sql 2027-01-03_endurecimiento
@migraciones/2027-01-03_endurecimiento_rollback.sql
@migraciones/2027-01-03_endurecimiento_validacion.sql" $((20962 % 256))
paso "46b. Endurecimiento: con una referencia de pago repetida la migración se detiene sin cambiar nada" "CREATE TABLE tmp_pago AS SELECT MAX(id_pago) AS id_pago FROM tb_pago;
INSERT INTO tb_pago (id_credito, monto, canal, referencia, registrado_por)
  SELECT id_credito, monto, canal, NVL(referencia, 'REPETIDA'), 'prueba' FROM tb_pago WHERE id_pago = (SELECT id_pago FROM tmp_pago);
UPDATE tb_pago SET referencia = NVL(referencia, 'REPETIDA') WHERE id_pago = (SELECT id_pago FROM tmp_pago);
COMMIT;
@migraciones/2027-01-03_endurecimiento.sql" $((20960 % 256))
paso "46c. Endurecimiento: corregida la referencia, migra, repite, valida y registra la versión" "WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'PAR_VALOR' AND column_name LIKE '%RETIRO%';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20919, 'la migración detenida cambió el esquema'); END IF;
END;
/
DELETE FROM tb_pago WHERE registrado_por = 'prueba';
DROP TABLE tmp_pago PURGE;
@migraciones/2027-01-03_endurecimiento.sql
@migraciones/2027-01-03_endurecimiento.sql
@migraciones/2027-01-03_endurecimiento_validacion.sql
@migraciones/_anotar.sql 2027-01-03_endurecimiento" 0
paso "46d. Endurecimiento: la base no admite dos pagos del crédito con la misma referencia" "WHENEVER SQLERROR EXIT 7
INSERT INTO tb_pago (id_credito, monto, canal, referencia, registrado_por)
  SELECT id_credito, monto, canal, referencia, 'prueba' FROM tb_pago WHERE referencia IS NOT NULL FETCH FIRST 1 ROWS ONLY;" 7
paso "46e. Endurecimiento: el retiro de un parámetro lo resuelve otra persona y queda auditado" "WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  v NUMBER; n NUMBER;
BEGIN
  INSERT INTO par_valor (codigo, version, valor, origen, vigente_desde, propuesto_por)
    SELECT codigo, 900, minimo, 'SINTETICO_UAT', DATE '2020-01-01', 'retiro.uno' FROM par_definicion WHERE codigo = 'VIGENCIA_CONSULTAS_DIAS' ;
  SELECT id_valor INTO v FROM par_valor WHERE propuesto_por = 'retiro.uno';
  UPDATE par_valor SET estado = 'VIGENTE', aprobado_por = 'retiro.dos' WHERE id_valor = v;
  UPDATE par_valor SET retiro_propuesto_por = 'retiro.uno' WHERE id_valor = v;
  BEGIN
    UPDATE par_valor SET retiro_resuelto_por = 'retiro.uno', estado = 'RETIRADO' WHERE id_valor = v;
    RAISE_APPLICATION_ERROR(-20919, 'la misma persona propuso y resolvió');
  EXCEPTION WHEN OTHERS THEN IF SQLCODE <> -2290 THEN RAISE; END IF;
  END;
  UPDATE par_valor SET retiro_resuelto_por = 'retiro.dos', estado = 'RETIRADO' WHERE id_valor = v;
  SELECT COUNT(DISTINCT accion) INTO n FROM tb_auditoria WHERE entidad = 'PAR_VALOR' AND id_entidad = TO_CHAR(v)
     AND accion || usuario IN ('PARAMETRO_RETIRO_PROPUESTOretiro.uno', 'PARAMETRO_RETIRADOretiro.dos');
  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20919, 'auditoría del retiro: ' || n); END IF;
  ROLLBACK;
END;
/" 0
paso "46f. Endurecimiento: con una constancia de aviso la reversión se detiene" "UPDATE tb_solicitud_credito SET aviso_terceros = LOCALTIMESTAMP WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_solicitud_credito);
COMMIT;
@migraciones/2027-01-03_endurecimiento_rollback.sql" $((20961 % 256))
paso "46g. Endurecimiento: reanuda una migración cortada" "UPDATE tb_solicitud_credito SET aviso_terceros = NULL;
COMMIT;
DROP INDEX uk_pago_referencia;
ALTER TABLE par_valor DROP CONSTRAINT ck_par_valor_retiro_estado;
@migraciones/2027-01-03_endurecimiento.sql
@migraciones/2027-01-03_endurecimiento_validacion.sql" 0
paso "47. Toda migración está en migrar.sql y en 02_catalogos.sql" "SELECT COUNT(*) registradas FROM ver_esquema;" 0
for f in database/migraciones/20*.sql; do
  m=$(basename "$f" .sql); case "$m" in *_rollback|*_validacion|*_inspeccion) continue ;; esac
  grep -qF "VALUES ('$m');" database/02_catalogos.sql || { echo "Falta $m en 02_catalogos.sql"; FALLAS=$((FALLAS+1)); }
  grep -qE "^@@(_paso\.sql |_anotar\.sql )?$m(\.sql)?$" database/migraciones/migrar.sql || { echo "Falta $m en migrar.sql"; FALLAS=$((FALLAS+1)); }
done
paso "48. No quedan objetos inválidos" "WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20919, n || ' objetos inválidos'); END IF;
END;
/" 0
echo; echo "Pasos fuera de lo esperado: $FALLAS"; [ $FALLAS = 0 ]
