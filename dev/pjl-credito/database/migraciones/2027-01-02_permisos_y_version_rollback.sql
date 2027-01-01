-- =====================================================================
--  Reversión de 2027-01-02_permisos_y_version.sql. Retira el disparador de la fecha y los permisos de PJL_APP sobre este
--  esquema. No borra datos: VER_ESQUEMA se conserva. Antes, core-api debe volver a conectarse como el dueño. Idempotente.
--  Úsela con: @migraciones/revertir.sql 2027-01-02_permisos_y_version
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_triggers WHERE trigger_name = 'TRG_AUDITORIA_FECHA';
  IF n = 1 THEN EXECUTE IMMEDIATE 'DROP TRIGGER trg_auditoria_fecha'; END IF;
  FOR p IN (SELECT table_name, privilege FROM user_tab_privs_made WHERE grantee = 'PJL_APP') LOOP
    EXECUTE IMMEDIATE 'REVOKE ' || p.privilege || ' ON ' || p.table_name || ' FROM pjl_app';
  END LOOP;
END;
/
PROMPT Reversión 2027-01-02 aplicada.
