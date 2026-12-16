-- =====================================================================
--  Reversión de 2026-12-15_reporte_diario.sql. Respalda antes de quitar: BK_REP_DIARIO y BK_CEXT_CONSULTAS_30D.
--  Antes: restaure 03_pkg_credito.sql de la versión anterior (el paquete actual usa REP_DIARIO).
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name IN ('BK_REP_DIARIO', 'BK_CEXT_CONSULTAS_30D');
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20901, 'Ya existe un respaldo BK_* de una reversión anterior: revíselo y renómbrelo.'); END IF;
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'REP_DIARIO';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'CREATE TABLE bk_rep_diario AS SELECT * FROM rep_diario';
    EXECUTE IMMEDIATE 'DROP TABLE rep_diario';
  END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONSULTA_EXTERNA' AND column_name = 'CONSULTAS_30D';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'CREATE TABLE bk_cext_consultas_30d AS SELECT id_consulta, consultas_30d FROM tb_consulta_externa WHERE consultas_30d IS NOT NULL';
    EXECUTE IMMEDIATE 'ALTER TABLE tb_consulta_externa DROP COLUMN consultas_30d';
  END IF;
END;
/
PROMPT Reversión 2026-12-15 aplicada: REP_DIARIO y CONSULTAS_30D retirados (respaldo en BK_REP_DIARIO y BK_CEXT_CONSULTAS_30D).
