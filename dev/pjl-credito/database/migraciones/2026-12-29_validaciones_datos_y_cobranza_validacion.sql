-- =====================================================================
--  Validación de 2026-12-29_validaciones_datos_y_cobranza.sql. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name = 'CK_SIT_NO_NEGATIVO' AND table_name = 'TB_SITUACION_FINANCIERA'
     AND status = 'ENABLED' AND validated = 'VALIDATED';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20911, 'ck_sit_no_negativo no está activa y validada.'); END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20912, 'Falta tb_condicion_credito.version.'); END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name IN ('ATENDIDA_POR', 'FECHA_ATENCION');
  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20913, 'Faltan columnas de atención en tb_alerta_cartera.'); END IF;
END;
/
PROMPT Validación 2026-12-29 validaciones de datos y cobranza: OK
