-- =====================================================================
--  Inicialización para el contenedor gvenzl/oracle-free (desarrollo y UAT).
--  El usuario SCORE_PJL lo crea la imagen con APP_USER / APP_USER_PASSWORD.
--  Los scripts de database se montan en /opt/pjl/sql.
--  05_datos_prueba.sql (personas ficticias y cuentas de demostración) solo se carga si el contenedor
--  tiene PJL_DATOS_PRUEBA=si. Sin la variable, la base queda con esquema y catálogos, y sin cuentas.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF
SET FEEDBACK OFF
ALTER SESSION SET CONTAINER = FREEPDB1;
ALTER SESSION SET CURRENT_SCHEMA = SCORE_PJL;
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD';
PROMPT [PJL] 01 esquema
@/opt/pjl/sql/01_esquema.sql
PROMPT [PJL] 02 catalogos
@/opt/pjl/sql/02_catalogos.sql
PROMPT [PJL] 03 pkg_credito
@/opt/pjl/sql/03_pkg_credito.sql
PROMPT [PJL] 04 vistas
@/opt/pjl/sql/04_vistas.sql
-- SQL*Plus no lee variables de entorno: el shell escribe qué ejecutar. Si no pudiera, no se carga nada.
HOST if [ "$PJL_DATOS_PRUEBA" = "si" ]; then printf 'PROMPT [PJL] 05 datos de prueba\n@/opt/pjl/sql/05_datos_prueba.sql\n'; else printf 'PROMPT [PJL] 05 omitido: sin PJL_DATOS_PRUEBA=si no se cargan datos de prueba\n'; fi > /tmp/pjl_datos_prueba.sql
@/tmp/pjl_datos_prueba.sql
-- Con PJL_APP_PASSWORD se crea además el usuario de aplicación; la clave pasa por un archivo temporal que se borra
-- antes de usarla. Con comillas, & o saltos de línea no se carga: se saldrían del texto de la sentencia.
HOST umask 077; if [ -n "$PJL_APP_PASSWORD" ]; then case "$PJL_APP_PASSWORD" in *[\'\"\&[:cntrl:]]*) printf "PROMPT [PJL] PJL_APP_PASSWORD no admite comillas, & ni saltos de linea\nEXIT FAILURE\n" ;; *) printf "PROMPT [PJL] usuario de aplicacion\nDEFINE pjl_clave = '%s'\nHOST rm -f /tmp/pjl_app.sql\n@/opt/pjl/sql/07_usuario_aplicacion_base.sql\n" "$PJL_APP_PASSWORD" ;; esac; else printf 'PROMPT [PJL] sin PJL_APP_PASSWORD no se crea PJL_APP\n'; fi > /tmp/pjl_app.sql
@/tmp/pjl_app.sql
HOST rm -f /tmp/pjl_app.sql
EXEC DBMS_UTILITY.compile_schema('SCORE_PJL', FALSE);
SELECT 'INVALIDOS=' || COUNT(*) FROM all_objects WHERE owner = 'SCORE_PJL' AND status <> 'VALID';
PROMPT [PJL] listo
