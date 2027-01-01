#!/usr/bin/env bash
# PJL_APP (usuario de core-api): no puede cambiar ni borrar la auditoría ni el esquema, tiene lo que piden las sentencias de
# core-api y la fecha de la auditoría la fija la base. Comprueba también 06_primer_admin.sql y el bloqueo del dueño.
# Solo en un Oracle DESECHABLE: crea PJL_APP y lo deja creado.
# Uso: PJL_DB_DESECHABLE=SI PJL_E2E_ORACLE_CONEXION=SCORE_PJL/clave@//host:1521/servicio bash tests/database/usuario_aplicacion_test.sh <contenedor>
set -uo pipefail
export MSYS_NO_PATHCONV=1
C=${1:?falta el contenedor de Oracle}; : "${PJL_E2E_ORACLE_CONEXION:?falta la conexión}"
[[ "${PJL_DB_DESECHABLE:-}" == SI ]] || { echo 'Requiere PJL_DB_DESECHABLE=SI'; exit 2; }
clave="${PJL_APP_CLAVE_PRUEBA:-App9$(openssl rand -hex 12)}"
servicio=${PJL_E2E_ORACLE_CONEXION#*@}
dueno=${PJL_E2E_ORACLE_CONEXION%%/*}
app="PJL_APP/$clave@$servicio"
FALLAS=0
sql() { docker exec -i -w /opt/pjl/sql "$C" sqlplus -S /nolog; }
como() { local quien=$1; { printf 'WHENEVER OSERROR EXIT FAILURE\nCONNECT %s\n' "$quien"; cat; printf '\nEXIT\n'; } | sql 2>&1; }
sistema() { { printf 'CONNECT / AS SYSDBA\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nALTER SESSION SET CONTAINER = FREEPDB1;\n'; cat; printf '\nEXIT\n'; } | sql 2>&1; }
ok() { echo "  ok  $1"; }
mal() { echo "  FALLO  $1"; [[ -n "${2:-}" ]] && echo "$2" | tail -8; FALLAS=$((FALLAS+1)); }
# permitido <descripción> <conexión> <sql>: termina sin error. denegado <descripción> <código ORA> <conexión> <sql>
permitido() { local s; s=$(como "$2" <<<"WHENEVER SQLERROR EXIT FAILURE
$3"); [[ $? == 0 ]] && ok "$1" || mal "$1" "$s"; }
denegado() { local s; s=$(como "$3" <<<"$4"); grep -qE "ORA-0*($2)" <<<"$s" && ok "$1" || mal "$1 (se esperaba ORA-$2)" "$s"; }

echo '== Creación de PJL_APP por el DBA'
sistema <<SQL > /dev/null || mal 'no se pudo crear PJL_APP'
ALTER SESSION SET CURRENT_SCHEMA = $dueno;
BEGIN FOR u IN (SELECT 1 FROM all_users WHERE username = 'PJL_APP') LOOP EXECUTE IMMEDIATE 'DROP USER pjl_app CASCADE'; END LOOP; END;
/
DEFINE pjl_clave = '$clave'
@07_usuario_aplicacion_base.sql
DEFINE pjl_clave = ''
@07_usuario_aplicacion_base.sql
SQL

echo '== Lo que PJL_APP no puede'
# 1031 y 41900: falta de privilegios; 942 y 4080: el objeto ni siquiera le es visible
denegado 'desactivar el disparador de la auditoría' '1031|4080' "$app" "ALTER TRIGGER $dueno.trg_auditoria_solo_insercion DISABLE;"
denegado 'borrar la tabla de auditoría' '1031' "$app" "DROP TABLE $dueno.tb_auditoria;"
denegado 'vaciar la auditoría' '1031' "$app" "TRUNCATE TABLE $dueno.tb_auditoria;"
denegado 'modificar la auditoría' '1031|41900' "$app" "UPDATE tb_auditoria SET detalle = 'x';"
denegado 'borrar de la auditoría' '1031|41900' "$app" 'DELETE FROM tb_auditoria;'
denegado 'alterar una tabla' '1031' "$app" "ALTER TABLE $dueno.tb_socio ADD (x NUMBER);"
denegado 'crear objetos' '1031' "$app" 'CREATE TABLE x (a NUMBER);'
denegado 'borrar socios' '1031|41900' "$app" 'DELETE FROM tb_socio;'
denegado 'escribir cuotas sin PKG_CREDITO' '1031|41900' "$app" 'UPDATE tb_cuota SET mora_generada = 0;'

echo '== Lo que PJL_APP sí puede, sin nombrar el esquema'
permitido 'inserta en la auditoría y la fecha la fija la base' "$app" "INSERT INTO tb_auditoria (usuario, accion, entidad, fecha) VALUES ('prueba_app', 'PRUEBA_APP', 'USUARIO', TIMESTAMP '2000-01-01 00:00:00');
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM tb_auditoria WHERE accion = 'PRUEBA_APP' AND fecha > CAST(SYSTIMESTAMP AT TIME ZONE 'America/Guayaquil' AS TIMESTAMP) - INTERVAL '5' MINUTE;
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20999, 'fecha elegida por la aplicación'); END IF;
END;
/
ROLLBACK;"
permitido 'la fecha no depende de la zona de su sesión' "$app" "ALTER SESSION SET TIME_ZONE = '+14:00';
INSERT INTO tb_auditoria (usuario, accion, entidad) VALUES ('prueba_app', 'PRUEBA_ZONA', 'USUARIO');
DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM tb_auditoria WHERE accion = 'PRUEBA_ZONA' AND fecha < CAST(SYSTIMESTAMP AT TIME ZONE 'America/Guayaquil' AS TIMESTAMP) + INTERVAL '5' MINUTE;
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20999, 'fecha según la sesión'); END IF;
END;
/
ROLLBACK;"
permitido 'lee la versión del esquema' "$app" "DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM ver_esquema WHERE migracion = '2027-01-02_permisos_y_version';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20999, 'versión no registrada'); END IF;
END;
/"
permitido 'ejecuta PKG_CREDITO (con derechos del dueño) y bloquea filas' "$app" "SELECT pkg_credito.total_adeudado(MIN(id_credito)) FROM tb_credito;
EXEC pkg_credito.actualizar_cartera
EXEC pkg_credito.generar_reporte_diario(TRUNC(SYSDATE) - 1)
SELECT id_usuario FROM tb_usuario WHERE ROWNUM = 1 FOR UPDATE;
SELECT id_subetapa FROM tb_subetapa WHERE ROWNUM = 1 FOR UPDATE SKIP LOCKED;
ROLLBACK;"

echo '== Cada sentencia de core-api tiene su privilegio'
concedidos=$(como "$app" <<'SQL'
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200
SELECT table_name || ':' || privilege FROM all_tab_privs WHERE grantee = 'PJL_APP';
SQL
)
concedidos=$(tr -d ' \r' <<<"$concedidos")
faltan=0; total=0
for p in $(python -I tests/database/permisos_sentencias.py 2>/dev/null || python3 -I tests/database/permisos_sentencias.py); do
  p=${p%$'\r'}; total=$((total+1))
  case "$p" in
    *:LECTURA) grep -qxE "${p%:*}:(READ|SELECT)" <<<"$concedidos" || { echo "    falta $p"; faltan=$((faltan+1)); } ;;
    *) grep -qxF "$p" <<<"$concedidos" || { echo "    falta $p"; faltan=$((faltan+1)); } ;;
  esac
done
[[ $faltan == 0 && $total -gt 50 ]] && ok "$total privilegios pedidos, todos concedidos" || mal "faltan $faltan de $total privilegios"

echo '== Primer administrador'
permitido 'preparación: sin administradores activos' "$PJL_E2E_ORACLE_CONEXION" "DELETE FROM tb_recuperacion_clave WHERE id_usuario IN (SELECT id_usuario FROM tb_usuario WHERE usuario = 'primera.admin');
DELETE FROM tb_usuario WHERE usuario = 'primera.admin';
UPDATE tb_usuario SET activo = 'N' WHERE rol = 'ADMIN';
COMMIT;"
s=$(como "$PJL_E2E_ORACLE_CONEXION" <<<'@06_primer_admin.sql Primera.Admin "María O'\''Brien" admin.inicial@cooperativa.example'); r=$?
[[ $r == 0 ]] && ok 'crea la cuenta' || mal 'crea la cuenta' "$s"
permitido 'queda un único ADMIN activo, sin clave utilizable' "$PJL_E2E_ORACLE_CONEXION" "DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM tb_usuario WHERE rol = 'ADMIN' AND activo = 'S' AND usuario = 'primera.admin' AND clave_hash = '{bcrypt}!sin-clave' AND correo IS NOT NULL;
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20999, 'cuenta'); END IF;
END;
/"
s=$(como "$PJL_E2E_ORACLE_CONEXION" <<<'@06_primer_admin.sql otra "Otra Persona" otra@cooperativa.example')
grep -q 'ORA-20950' <<<"$s" && ok 'no crea una segunda cuenta' || mal 'no crea una segunda cuenta' "$s"
permitido 'preparación: se repone el estado' "$PJL_E2E_ORACLE_CONEXION" "UPDATE tb_usuario SET activo = 'N' WHERE usuario = 'primera.admin';
UPDATE tb_usuario SET activo = 'S' WHERE rol = 'ADMIN' AND usuario <> 'primera.admin';
COMMIT;"

echo '== Dueño bloqueado fuera de las migraciones'
s=$(sistema <<<"@08_bloquear_dueno.sql $dueno") && ok 'se bloquea' || mal 'se bloquea' "$s"
denegado 'el dueño ya no entra' '28000' "$PJL_E2E_ORACLE_CONEXION" 'SELECT 1 FROM dual;'
permitido 'PJL_APP y PKG_CREDITO siguen funcionando' "$app" 'SELECT pkg_credito.total_adeudado(MIN(id_credito)) FROM tb_credito;'
s=$(sistema <<<"@08_desbloquear_dueno.sql $dueno") && ok 'se desbloquea' || mal 'se desbloquea' "$s"

echo; echo "Comprobaciones fallidas: $FALLAS"; [[ $FALLAS == 0 ]]
