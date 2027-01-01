-- =====================================================================
--  Bloquea el dueño del esquema fuera de las migraciones. Con el DBA, cuando core-api ya usa PJL_APP:
--    sqlplus system@//host:1521/servicio @08_bloquear_dueno.sql SCORE_PJL
--  Antes de migrar: @08_desbloquear_dueno.sql SCORE_PJL; al terminar, bloquear otra vez.
--  El paquete, las vistas y los permisos siguen funcionando con la cuenta bloqueada.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE ON
SET VERIFY OFF
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM all_users WHERE username = 'PJL_APP';
  IF n = 0 THEN RAISE_APPLICATION_ERROR(-20943, 'PJL_APP no existe: cree primero el usuario de la aplicación.'); END IF;
  SELECT COUNT(*) INTO n FROM v$session WHERE username = UPPER('&1');
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20944, n || ' sesiones abiertas como el dueño: ¿core-api aún lo usa?'); END IF;
  EXECUTE IMMEDIATE 'ALTER USER &1 ACCOUNT LOCK';
END;
/
PROMPT Dueño del esquema bloqueado.
