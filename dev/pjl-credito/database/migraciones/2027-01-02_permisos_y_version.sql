-- =====================================================================
--  2027-01-02 · Permisos de la aplicación y versión del esquema
--  1) VER_ESQUEMA: migraciones aplicadas; 2) la fecha de tb_auditoria la fija la base para quien no es el dueño;
--  3) permisos mínimos de PJL_APP, si ya existe (07_usuario_aplicacion.sql lo crea; lo ejecuta el DBA). No toca datos.
--  Idempotente. Después: 2027-01-02_permisos_y_version_validacion.sql · Reversión: …_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'VER_ESQUEMA';
  IF n = 0 THEN
    EXECUTE IMMEDIATE q'[CREATE TABLE ver_esquema (
  migracion     VARCHAR2(80)  CONSTRAINT pk_ver_esquema PRIMARY KEY,
  aplicada      TIMESTAMP     DEFAULT LOCALTIMESTAMP NOT NULL,
  aplicada_por  VARCHAR2(128) DEFAULT USER NOT NULL
)]';
  END IF;
  -- El dueño (cargas y migraciones) conserva la fecha que escribe; la aplicación no puede elegirla
  EXECUTE IMMEDIATE q'[CREATE OR REPLACE TRIGGER trg_auditoria_fecha
BEFORE INSERT ON tb_auditoria FOR EACH ROW
BEGIN
  IF USER <> $$PLSQL_UNIT_OWNER THEN
    :NEW.fecha := CAST(SYSTIMESTAMP AT TIME ZONE 'America/Guayaquil' AS TIMESTAMP);
  END IF;
END;]';
END;
/
-- Desde database/, como indica migraciones/README.md
@07_permisos_aplicacion.sql
PROMPT Migración 2027-01-02 aplicada: permisos y versión. Ejecute la validación.
