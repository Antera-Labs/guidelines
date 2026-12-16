-- =====================================================================
--  2026-12-15 · Garantía respaldada (CU-1.3 «extend» Registro de respaldos y garantías)
--  TB_DOCUMENTO.GARANTIA y VALOR_GARANTIA: opcionales; las filas previas quedan en NULL (sin valor registrado).
--  Solo añade columnas: no cambia ni borra datos. Idempotente.
--  Después: 03_pkg_credito.sql (control del Monto Esperado) y 2026-12-15_garantia_respaldada_validacion.sql
--  Reversión: 2026-12-15_garantia_respaldada_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_DOCUMENTO' AND column_name IN ('GARANTIA', 'VALOR_GARANTIA');
  IF n = 0 THEN
    EXECUTE IMMEDIATE q'[ALTER TABLE tb_documento ADD (
      garantia        VARCHAR2(3)  CONSTRAINT ck_doc_garantia CHECK (garantia IN ('A11','A12','A13')),
      valor_garantia  NUMBER(12,2) CONSTRAINT ck_doc_valor_gar CHECK (valor_garantia > 0),
      CONSTRAINT ck_doc_garantia_par CHECK ((garantia IS NULL AND valor_garantia IS NULL)
        OR (garantia IS NOT NULL AND valor_garantia IS NOT NULL AND tipo = 'RESPALDO_GARANTIA')))]';
  END IF;
END;
/
PROMPT Migración 2026-12-15 aplicada: garantía respaldada en TB_DOCUMENTO. Ejecute 03_pkg_credito.sql y la validación.
