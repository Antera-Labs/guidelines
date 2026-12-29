-- =====================================================================
--  Reversión de 2026-12-28_sin_hash_dactilar.sql: repone la columna vacía, como estaba. Aplíquela antes de volver al core-api
--  anterior, que la incluye en el INSERT. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH';
  IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc ADD (codigo_dactilar_hash VARCHAR2(128))'; END IF;
  -- El DDL deja inválida V_EXPEDIENTE_SOLICITUD, que lee la tabla
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);
END;
/
PROMPT Reversión 2026-12-28 aplicada.
