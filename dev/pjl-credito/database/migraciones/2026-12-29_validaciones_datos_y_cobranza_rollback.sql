-- =====================================================================
--  Reversión de 2026-12-29_validaciones_datos_y_cobranza.sql. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
BEGIN
  FOR r IN (
    SELECT 'ALTER TABLE tb_situacion_financiera DROP CONSTRAINT ck_sit_no_negativo' AS ddl
      FROM user_constraints WHERE constraint_name = 'CK_SIT_NO_NEGATIVO'
    UNION ALL
    SELECT 'ALTER TABLE tb_condicion_credito DROP COLUMN version'
      FROM user_tab_columns WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION'
    UNION ALL
    SELECT 'ALTER TABLE tb_alerta_cartera DROP COLUMN atendida_por'
      FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'ATENDIDA_POR'
    UNION ALL
    SELECT 'ALTER TABLE tb_alerta_cartera DROP COLUMN fecha_atencion'
      FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'FECHA_ATENCION'
  ) LOOP
    EXECUTE IMMEDIATE r.ddl;
  END LOOP;
END;
/
PROMPT Reversión 2026-12-29 aplicada.
