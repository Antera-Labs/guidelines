-- =====================================================================
--  Reversión de 2026-12-29_validaciones_datos_y_cobranza.sql. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SIT_NO_NEGATIVO';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_situacion_financiera DROP CONSTRAINT ck_sit_no_negativo'; END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_condicion_credito DROP COLUMN version'; END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'ATENDIDA_POR';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera DROP COLUMN atendida_por'; END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'FECHA_ATENCION';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera DROP COLUMN fecha_atencion'; END IF;
END;
/
PROMPT Reversión 2026-12-29 aplicada.
