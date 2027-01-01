#!/usr/bin/env bash
# Guion maestro de migraciones: lleva una base anterior a la primera migración hasta la versión vigente, cortándola después
# de cada sentencia DDL nueva y reanudándola, y comprueba datos, registro y validaciones. Luego repite sobre una base
# vigente sin VER_ESQUEMA. Solo en un Oracle DESECHABLE. La base antigua sale del historial de Git.
# Uso: PJL_DB_DESECHABLE=SI PJL_E2E_ORACLE_CONEXION=usuario/clave@//host:1521/servicio bash tests/database/migrar_base_antigua_test.sh <contenedor>
set -euo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor de Oracle}; : "${PJL_E2E_ORACLE_CONEXION:?falta la conexión}"
[[ "${PJL_DB_DESECHABLE:-}" == SI ]] || { echo 'Requiere PJL_DB_DESECHABLE=SI'; exit 2; }
BASE=d1298d2   # primera versión del esquema en el repositorio
clave="Ant9$(openssl rand -hex 12)"
servicio=${PJL_E2E_ORACLE_CONEXION#*@}
antigua="PJL_ANTIGUA/$clave@$servicio"
sql() { docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog; }
como() { local quien=$1; { printf 'WHENEVER OSERROR EXIT FAILURE\nCONNECT %s\n' "$quien"; cat; printf '\nEXIT\n'; } | sql; }
sistema() { { printf 'CONNECT / AS SYSDBA\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nALTER SESSION SET CONTAINER = FREEPDB1;\n'; cat; printf '\nEXIT\n'; } | sql; }
valor() { printf 'SET HEADING OFF FEEDBACK OFF PAGESIZE 0\n%s\n' "$2" | como "$1" | tr -d '[:space:]'; }
falla() { echo "FALLO: $1"; exit 1; }
CONTEO="SELECT (SELECT COUNT(*) FROM tb_socio)||'/'||(SELECT COUNT(*) FROM tb_solicitud_credito)||'/'||(SELECT COUNT(*) FROM tb_credito)||'/'||(SELECT COUNT(*) FROM tb_cuota)||'/'||(SELECT COUNT(*) FROM tb_evaluacion) FROM dual;"

echo "== Carga la base antigua ($BASE) en PJL_ANTIGUA"
sistema <<SQL
BEGIN FOR u IN (SELECT 1 FROM all_users WHERE username = 'PJL_ANTIGUA') LOOP EXECUTE IMMEDIATE 'DROP USER pjl_antigua CASCADE'; END LOOP; END;
/
CREATE USER pjl_antigua IDENTIFIED BY "$clave" QUOTA UNLIMITED ON users DEFAULT TABLESPACE users;
GRANT CREATE SESSION, CREATE TABLE, CREATE VIEW, CREATE PROCEDURE, CREATE TRIGGER, CREATE SEQUENCE, CREATE TYPE TO pjl_antigua;
SQL
for n in 01_esquema 02_catalogos 03_pkg_credito 04_vistas 05_datos_prueba; do
  git show "$BASE:dev/pjl-credito/database/oracle/$n.sql" | docker exec -i "$C" sh -c "cat > /tmp/antigua_$n.sql"
done
como "$antigua" <<'SQL' > /tmp/pjl_antigua_carga.log
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF FEEDBACK OFF
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD';
@/tmp/antigua_01_esquema.sql
@/tmp/antigua_02_catalogos.sql
@/tmp/antigua_03_pkg_credito.sql
@/tmp/antigua_04_vistas.sql
@/tmp/antigua_05_datos_prueba.sql
-- Anterior a la recuperación de clave (2026-11-15)
DROP TABLE tb_recuperacion_clave PURGE;
ALTER TABLE tb_usuario DROP COLUMN correo;
COMMIT;
SQL
antes=$(valor "$antigua" "$CONTEO"); echo "Conteos antes (socios/solicitudes/créditos/cuotas/evaluaciones): $antes"

echo "== Corta después de cada DDL nuevo y reanuda"
como "$antigua" <<'SQL'
WHENEVER SQLERROR EXIT SQL.SQLCODE
CREATE TABLE pjl_corte (huella VARCHAR2(64) PRIMARY KEY, vuelta NUMBER NOT NULL);
CREATE TABLE pjl_vuelta (n NUMBER NOT NULL);
INSERT INTO pjl_vuelta VALUES (0);
COMMIT;
CREATE OR REPLACE TRIGGER trg_pjl_corte BEFORE DDL ON SCHEMA
DECLARE
  PRAGMA AUTONOMOUS_TRANSACTION;
  partes  ora_name_list_t;
  texto   VARCHAR2(32767);
  v_huella VARCHAR2(64);
  v_vuelta NUMBER;
  n       NUMBER;
BEGIN
  FOR i IN 1 .. NVL(ora_sql_txt(partes), 0) LOOP
    texto := SUBSTR(texto || partes(i), 1, 4000);
  END LOOP;
  -- No se cortan los permisos (se repiten en cada ejecución) ni los TRUNCATE que las validaciones intentan a propósito
  IF texto IS NULL OR REGEXP_LIKE(texto, 'pjl_corte|pjl_vuelta|[[:space:]]compile|^[[:space:]]*(truncate|grant|revoke)', 'i') THEN RETURN; END IF;
  SELECT RAWTOHEX(STANDARD_HASH(texto, 'SHA256')) INTO v_huella FROM dual;
  SELECT COUNT(*) INTO n FROM pjl_corte WHERE huella = v_huella;
  IF n > 0 THEN RETURN; END IF;
  SELECT pjl_vuelta.n INTO v_vuelta FROM pjl_vuelta;
  SELECT COUNT(*) INTO n FROM pjl_corte WHERE vuelta = v_vuelta;
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20999, 'corte de prueba'); END IF;
  INSERT INTO pjl_corte VALUES (v_huella, v_vuelta);
  COMMIT;
END;
/
SQL
cortes=0; detenciones=0
for vuelta in $(seq 1 600); do
  printf 'UPDATE pjl_vuelta SET n = %s;\nCOMMIT;\n' "$vuelta" | como "$antigua" > /dev/null
  set +e; salida=$(echo '@migraciones/migrar.sql' | como "$antigua" 2>&1); codigo=$?; set -e
  [[ $codigo == 0 ]] && break
  if grep -q 'ORA-20999' <<<"$salida"; then cortes=$((cortes+1))
  elif grep -qE 'ORA-2090[23]' <<<"$salida"; then
    detenciones=$((detenciones+1)); echo "Detención prevista por datos obligatorios; se completan y se reanuda"
    como "$antigua" <<'SQL' > /dev/null
UPDATE tb_socio SET actividad_economica = 'Dato de prueba' WHERE actividad_economica IS NULL;
UPDATE tb_evaluacion SET pd_interna = NVL(pd_interna, pd_maestra), pd_buro = NVL(pd_buro, pd_maestra), tasa_raroc = NVL(tasa_raroc, 0),
       factores_json = NVL(factores_json, '[]');
COMMIT;
SQL
  else echo "$salida" | tail -30; falla "la vuelta $vuelta se detuvo por otra causa (código $codigo)"; fi
done
[[ $codigo == 0 ]] || falla 'no terminó'
echo "Terminó en la vuelta $vuelta: $cortes cortes y $detenciones detenciones por datos"
grep -E 'Validación .*OK|Esquema en la versión' <<<"$salida" | tail -20

echo "== Datos, registro y objetos"
despues=$(valor "$antigua" "$CONTEO"); [[ "$antes" == "$despues" ]] || falla "cambiaron los conteos: $antes → $despues"
esperadas=$(grep -c '^INSERT INTO ver_esquema' database/02_catalogos.sql)
[[ $(valor "$antigua" 'SELECT COUNT(*) FROM ver_esquema;') == "$esperadas" ]] || falla 'VER_ESQUEMA incompleta'
[[ $(valor "$antigua" "SELECT COUNT(*) FROM user_objects WHERE status <> 'VALID';") == 0 ]] || falla 'objetos inválidos'
echo 'DROP TRIGGER trg_pjl_corte;
DROP TABLE pjl_corte PURGE;
DROP TABLE pjl_vuelta PURGE;' | como "$antigua" > /dev/null
repetida=$(echo '@migraciones/migrar.sql' | como "$antigua") || falla 'la repetición falló'
[[ $(grep -c '== Aplicando' <<<"$repetida") == 0 ]] || falla 'la repetición volvió a aplicar migraciones'
sistema <<<'DROP USER pjl_antigua CASCADE;' > /dev/null

echo "== Base vigente sin VER_ESQUEMA (anterior a la tabla)"
antes=$(valor "$PJL_E2E_ORACLE_CONEXION" "$CONTEO")
echo 'DROP TABLE ver_esquema PURGE;' | como "$PJL_E2E_ORACLE_CONEXION" > /dev/null
set +e; salida=$(echo '@migraciones/migrar.sql' | como "$PJL_E2E_ORACLE_CONEXION" 2>&1); codigo=$?; set -e
[[ $codigo == 0 ]] || { echo "$salida" | tail -30; falla "migrar.sql sobre la base vigente (código $codigo)"; }
[[ $(valor "$PJL_E2E_ORACLE_CONEXION" "$CONTEO") == "$antes" ]] || falla 'cambiaron los conteos de la base vigente'
[[ $(valor "$PJL_E2E_ORACLE_CONEXION" 'SELECT COUNT(*) FROM ver_esquema;') == "$esperadas" ]] || falla 'VER_ESQUEMA incompleta'
echo 'Guion maestro: OK'
