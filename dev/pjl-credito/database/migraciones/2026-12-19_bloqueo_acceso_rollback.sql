-- =====================================================================
--  Reversión de 2026-12-19_bloqueo_acceso.sql. Quita las dos columnas: los bloqueos en curso se pierden (duran minutos).
--  Antes despliegue el core-api anterior: el nuevo no permite ingresar sin ellas. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_USUARIO' AND column_name = 'INTENTOS_FALLIDOS';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_usuario DROP (intentos_fallidos, bloqueado_hasta)';
  END IF;
END;
/
EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, compile_all => FALSE)
PROMPT Reversión 2026-12-19 aplicada.
