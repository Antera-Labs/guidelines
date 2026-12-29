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
# El perfilador genera copias temporales de estos mismos bloques en Oracle
# desechable. Sin la variable se ejecutan los scripts versionados originales.
M=${PJL_BIOMETRIA_SCRIPT_PREFIX:-migraciones/2026-12-26_biometria_webauthn_dactilar}
if [[ -n "${PJL_BIOMETRIA_SCRIPT_PREFIX:-}" ]]; then
  etiqueta=$(docker inspect -f '{{index .Config.Labels "antera.dba.test"}}' "$C")
  if [[ ! "$M" =~ ^/tmp/pjl-al69-cov-[a-f0-9]{12}/biometria$ ]] ||
     [[ "$etiqueta" != AL-68-AL-69 && "$etiqueta" != AL-69-COBERTURA ]]; then
    echo 'Prefijo de perfilado o contenedor de pruebas no autorizado'; exit 2
  fi
fi
run_sql() {
  printf 'WHENEVER OSERROR EXIT FAILURE\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nCONNECT %s\n%s\nEXIT\n' "$PJL_E2E_ORACLE_CONEXION" "$1" |
    docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog
}
conteos() {
  run_sql "SET HEADING OFF FEEDBACK OFF PAGESIZE 0
SELECT (SELECT COUNT(*) FROM tb_socio) || '|' || (SELECT COUNT(*) FROM tb_consentimiento_lopdp) || '|' || (SELECT COUNT(*) FROM tb_validacion_kyc) FROM dual;" | tr -d '\r' | grep -E '^[[:space:]]*[0-9]+\|[0-9]+\|[0-9]+[[:space:]]*$' | tr -d '[:space:]'
}
antes=$(conteos)
echo '== Base anterior a US-02: con la columna del hash vacía también valida'
run_sql "@migraciones/2026-12-28_sin_hash_dactilar_rollback.sql
@${M}_validacion.sql
@migraciones/2026-12-14_sad_v2_1_0_validacion.sql"
echo '== Instalación vigente: validación, repetición y conservación de filas'
run_sql "@${M}.sql
@${M}_validacion.sql
@${M}.sql
@${M}_validacion.sql"
test "$antes" = "$(conteos)"

echo '== Reversión protegida: verificar las siete barreras de preservación de datos'
prueba_proteccion() {
  local objeto=$1 prepara=$2 limpia=$3 resultado
  run_sql "$prepara
COMMIT;"
  if resultado=$(run_sql "@${M}_rollback.sql" 2>&1); then
    echo "FALLA: se permitió revertir con datos en $objeto"; exit 1
  fi
  if ! grep -q 'ORA-20910' <<< "$resultado" || ! grep -q "datos en $objeto" <<< "$resultado"; then
    echo "FALLA: el rechazo de reversión no fue el previsto para $objeto"; exit 1
  fi
  run_sql "$limpia
COMMIT;
@${M}_validacion.sql"
  test "$antes" = "$(conteos)"
  echo "Protección $objeto: OK"
}

# La carga sintética recién creada no tiene credenciales, retos ni verificaciones
# del delta. Cada caso agrega un solo valor de prueba y lo limpia antes del siguiente.
run_sql "DECLARE n NUMBER; BEGIN
  SELECT (SELECT COUNT(*) FROM tb_credencial_webauthn)
       + (SELECT COUNT(*) FROM int_reto_webauthn)
       + (SELECT COUNT(*) FROM tb_consentimiento_lopdp WHERE verificado_biometria <> 'N' OR metodo_verificacion IS NOT NULL)
       + (SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_validado <> 'N' OR codigo_dactilar_hash IS NOT NULL OR metodo_biometrico_dispositivo IS NOT NULL)
    INTO n FROM dual;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20912, 'Se requiere una carga sintética sin datos del delta'); END IF;
  SELECT COUNT(*) INTO n FROM tb_socio;
  IF n = 0 THEN RAISE_APPLICATION_ERROR(-20912, 'Faltan socios sintéticos'); END IF;
  SELECT COUNT(*) INTO n FROM tb_consentimiento_lopdp;
  IF n = 0 THEN RAISE_APPLICATION_ERROR(-20912, 'Faltan consentimientos sintéticos'); END IF;
  SELECT COUNT(*) INTO n FROM tb_validacion_kyc;
  IF n = 0 THEN RAISE_APPLICATION_ERROR(-20912, 'Faltan validaciones KYC sintéticas'); END IF;
END;
/"
prueba_proteccion TB_CREDENCIAL_WEBAUTHN \
  "INSERT INTO tb_credencial_webauthn (id_socio,credential_id,clave_publica_cose)
SELECT MIN(id_socio), 'AL69_PRUEBA_CREDENCIAL', 'SOLO_PRUEBA' FROM tb_socio;" \
  "DELETE FROM tb_credencial_webauthn WHERE credential_id = 'AL69_PRUEBA_CREDENCIAL';"
prueba_proteccion INT_RETO_WEBAUTHN \
  "INSERT INTO int_reto_webauthn (challenge,id_socio,proposito,expira)
SELECT 'AL69_PRUEBA_REVERSION', MIN(id_socio), 'PRUEBA', LOCALTIMESTAMP + INTERVAL '1' MINUTE FROM tb_socio;" \
  "DELETE FROM int_reto_webauthn WHERE challenge = 'AL69_PRUEBA_REVERSION';"
prueba_proteccion VERIFICADO_BIOMETRIA \
  "UPDATE tb_consentimiento_lopdp SET verificado_biometria = 'S' WHERE id_consentimiento = (SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp) AND verificado_biometria = 'N';" \
  "UPDATE tb_consentimiento_lopdp SET verificado_biometria = 'N' WHERE id_consentimiento = (SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp);"
prueba_proteccion METODO_VERIFICACION \
  "UPDATE tb_consentimiento_lopdp SET metodo_verificacion = 'AL69_PRUEBA' WHERE id_consentimiento = (SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp) AND metodo_verificacion IS NULL;" \
  "UPDATE tb_consentimiento_lopdp SET metodo_verificacion = NULL WHERE metodo_verificacion = 'AL69_PRUEBA';"
prueba_proteccion CODIGO_DACTILAR_VALIDADO \
  "UPDATE tb_validacion_kyc SET codigo_dactilar_validado = 'S' WHERE id_kyc = (SELECT MIN(id_kyc) FROM tb_validacion_kyc) AND codigo_dactilar_validado = 'N';" \
  "UPDATE tb_validacion_kyc SET codigo_dactilar_validado = 'N' WHERE id_kyc = (SELECT MIN(id_kyc) FROM tb_validacion_kyc);"
prueba_proteccion CODIGO_DACTILAR_HASH \
  "UPDATE tb_validacion_kyc SET codigo_dactilar_hash = 'AL69_MARCADOR_SINTETICO' WHERE id_kyc = (SELECT MIN(id_kyc) FROM tb_validacion_kyc) AND codigo_dactilar_hash IS NULL;" \
  "UPDATE tb_validacion_kyc SET codigo_dactilar_hash = NULL WHERE codigo_dactilar_hash = 'AL69_MARCADOR_SINTETICO';"
prueba_proteccion METODO_BIOMETRICO_DISPOSITIVO \
  "UPDATE tb_validacion_kyc SET metodo_biometrico_dispositivo = 'AL69_PRUEBA' WHERE id_kyc = (SELECT MIN(id_kyc) FROM tb_validacion_kyc) AND metodo_biometrico_dispositivo IS NULL;" \
  "UPDATE tb_validacion_kyc SET metodo_biometrico_dispositivo = NULL WHERE metodo_biometrico_dispositivo = 'AL69_PRUEBA';"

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
@${M}_validacion.sql
ALTER VIEW v_expediente_solicitud COMPILE;
@migraciones/2026-12-14_sad_v2_1_0_validacion.sql
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM user_objects
    WHERE object_name = 'V_EXPEDIENTE_SOLICITUD' AND object_type = 'VIEW' AND status = 'VALID';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20915, 'V_EXPEDIENTE_SOLICITUD no se restauró correctamente'); END IF;
  SELECT COUNT(*) INTO n FROM v_expediente_solicitud;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20916, 'La migración volvió a crear codigo_dactilar_hash (US-02)'); END IF;
END;
/"
test "$antes" = "$(conteos)"
echo 'AL-69 biometría: OK (conteos iguales)'
