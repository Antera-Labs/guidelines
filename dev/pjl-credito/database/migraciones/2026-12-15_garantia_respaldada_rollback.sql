-- =====================================================================
--  Reversión de 2026-12-15_garantia_respaldada.sql. Respalda antes de quitar: BK_DOC_GARANTIA.
--  Antes: despliegue la versión anterior de core-api (la actual lee estas columnas).
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'BK_DOC_GARANTIA';
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20901, 'Ya existe BK_DOC_GARANTIA de una reversión anterior: revíselo y renómbrelo.'); END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_DOCUMENTO' AND column_name = 'GARANTIA';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'CREATE TABLE bk_doc_garantia AS SELECT id_documento, garantia, valor_garantia FROM tb_documento WHERE garantia IS NOT NULL';
    EXECUTE IMMEDIATE 'ALTER TABLE tb_documento DROP CONSTRAINT ck_doc_garantia_par';
    EXECUTE IMMEDIATE 'ALTER TABLE tb_documento DROP (garantia, valor_garantia)';
  END IF;
END;
/
PROMPT Reversión 2026-12-15 aplicada: columnas de garantía retiradas (respaldo en BK_DOC_GARANTIA).
