-- =====================================================================
--  2026-12-19 · Bloqueo del ingreso tras 3 intentos fallidos (OWASP A07, SEPS 2026-0157 Art. 8 num. 8)
--  Agrega tb_usuario.intentos_fallidos y tb_usuario.bloqueado_hasta. No borra datos. Idempotente.
--  Aplíquela antes de desplegar el core-api que las usa.
--  Después: 2026-12-19_bloqueo_acceso_validacion.sql · Reversión: 2026-12-19_bloqueo_acceso_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_USUARIO' AND column_name = 'INTENTOS_FALLIDOS';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_usuario ADD (intentos_fallidos NUMBER(3) DEFAULT 0 NOT NULL, bloqueado_hasta TIMESTAMP)';
  END IF;
END;
/
EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, compile_all => FALSE)
PROMPT Migración 2026-12-19 aplicada: bloqueo del ingreso. Ejecute la validación.
