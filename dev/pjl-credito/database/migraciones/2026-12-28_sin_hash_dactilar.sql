-- =====================================================================
--  2026-12-28 · El KYC solo guarda S/N del código dactilar (US-02, CU-1.2, ADR 0009)
--  Elimina tb_validacion_kyc.codigo_dactilar_hash, que core-api siempre dejó en NULL. No borra datos: si alguna fila tiene
--  valor se detiene (ORA-20909) sin tocar el esquema. Idempotente.
--  Aplíquela después de desplegar el core-api que ya no escribe la columna: el anterior la incluye en el INSERT.
--  Después: 2026-12-28_sin_hash_dactilar_validacion.sql · Reversión: 2026-12-28_sin_hash_dactilar_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_hash IS NOT NULL' INTO n;
    IF n > 0 THEN RAISE_APPLICATION_ERROR(-20909, n || ' validaciones con hash del código dactilar: revíselas con Seguridad antes de eliminar la columna.'); END IF;
    EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc DROP COLUMN codigo_dactilar_hash';
  END IF;
  -- El DDL deja inválida V_EXPEDIENTE_SOLICITUD, que lee la tabla
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);
END;
/
PROMPT Migración 2026-12-28 aplicada: sin hash del código dactilar. Ejecute la validación.
