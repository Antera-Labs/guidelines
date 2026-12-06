-- =====================================================================
--  Inicialización para el contenedor gvenzl/oracle-free (solo desarrollo).
--  El usuario CREDITO_APP lo crea la imagen con APP_USER / APP_USER_PASSWORD.
--  Los scripts de src/Database/oracle se montan en /opt/credito/sql.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF
SET FEEDBACK OFF
ALTER SESSION SET CONTAINER = FREEPDB1;
ALTER SESSION SET CURRENT_SCHEMA = CREDITO_APP;
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD';
PROMPT [CREDITO] 01 esquema
@/opt/credito/sql/01_esquema.sql
PROMPT [CREDITO] 02 catalogos
@/opt/credito/sql/02_catalogos.sql
PROMPT [CREDITO] 03 pkg_credito
@/opt/credito/sql/03_pkg_credito.sql
PROMPT [CREDITO] 04 vistas
@/opt/credito/sql/04_vistas.sql
PROMPT [CREDITO] 05 datos de prueba
@/opt/credito/sql/05_datos_prueba.sql
EXEC DBMS_UTILITY.compile_schema('CREDITO_APP', FALSE);
SELECT 'INVALIDOS=' || COUNT(*) FROM all_objects WHERE owner = 'CREDITO_APP' AND status <> 'VALID';
PROMPT [CREDITO] listo
