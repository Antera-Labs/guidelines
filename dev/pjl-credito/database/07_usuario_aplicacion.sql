-- =====================================================================
--  Usuario de aplicación PJL_APP, con permisos mínimos. Lo ejecuta una vez el DBA, después de cargar el esquema:
--    sqlplus system@//host:1521/servicio @07_usuario_aplicacion.sql SCORE_PJL      (desde database/)
--  Pide la clave sin mostrarla; no se guarda en ningún archivo. Repetible (con el usuario creado, deje la clave vacía).
--  Luego core-api usa PJL_DB_USER=PJL_APP y su clave, y el dueño se bloquea con 08_bloquear_dueno.sql.
-- =====================================================================
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE ON
SET VERIFY OFF
ALTER SESSION SET CURRENT_SCHEMA = &1;
ACCEPT pjl_clave CHAR PROMPT 'Clave de PJL_APP: ' HIDE
@@07_usuario_aplicacion_base.sql
PROMPT PJL_APP listo.
