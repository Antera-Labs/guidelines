-- =====================================================================
--  Validación de 2026-12-29_validaciones_datos_y_cobranza.sql. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT (SELECT COUNT(*) FROM user_constraints
           WHERE constraint_name = 'CK_SIT_NO_NEGATIVO' AND table_name = 'TB_SITUACION_FINANCIERA'
             AND status = 'ENABLED' AND validated = 'VALIDATED')
       + (SELECT COUNT(*) FROM user_tab_columns
           WHERE (table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION')
              OR (table_name = 'TB_ALERTA_CARTERA' AND column_name IN ('ATENDIDA_POR', 'FECHA_ATENCION')))
    INTO n FROM dual;
  IF n <> 4 THEN RAISE_APPLICATION_ERROR(-20911, 'Faltan restricciones o columnas de la migración 2026-12-29.'); END IF;
END;
/
PROMPT Validación 2026-12-29 validaciones de datos y cobranza: OK
