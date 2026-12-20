-- =====================================================================
--  2026-12-19 · Bloqueo del ingreso tras 3 intentos fallidos (OWASP A07, SEPS 2026-0157 Art. 8 num. 8)
--  Agrega tb_usuario.intentos_fallidos y tb_usuario.bloqueado_hasta. No borra datos. Idempotente.
--  Aplíquela antes de desplegar el core-api que las usa.
--  Después: 2026-12-19_bloqueo_acceso_validacion.sql · Reversión: 2026-12-19_bloqueo_acceso_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  PROCEDURE agregar(p_columna VARCHAR2, p_definicion VARCHAR2) IS
    n NUMBER;
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_USUARIO' AND column_name = p_columna;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_usuario ADD (' || p_columna || ' ' || p_definicion || ')'; END IF;
  END;
BEGIN
  agregar('INTENTOS_FALLIDOS', 'NUMBER(3) DEFAULT 0 NOT NULL');
  agregar('BLOQUEADO_HASTA', 'TIMESTAMP');
END;
/
EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, compile_all => FALSE)
PROMPT Migración 2026-12-19 aplicada: bloqueo del ingreso. Ejecute la validación.
