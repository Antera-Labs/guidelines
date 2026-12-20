-- =====================================================================
--  Validación de 2026-12-19_bloqueo_acceso.sql. Falla (ORA-20906) si falta una columna o el valor inicial. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_USUARIO'
     AND ((column_name = 'INTENTOS_FALLIDOS' AND data_type = 'NUMBER' AND nullable = 'N')
       OR (column_name = 'BLOQUEADO_HASTA' AND data_type LIKE 'TIMESTAMP%' AND nullable = 'Y'));
  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20906, 'tb_usuario no tiene las columnas del bloqueo del ingreso.'); END IF;
END;
/
PROMPT Validación bloqueo del ingreso: OK
