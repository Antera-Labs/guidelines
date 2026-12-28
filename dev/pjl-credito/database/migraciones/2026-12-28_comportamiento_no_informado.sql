-- =====================================================================
--  2026-12-28 · Comportamiento de pago que el core no informa (AL-39, CU-2.1)
--  Agrega NO_INFORMADO a los valores de tb_datos_internos.comportamiento. No cambia filas. Idempotente.
--  Aplíquela antes de desplegar el core-api que escribe ese valor.
--  Después: 2026-12-28_comportamiento_no_informado_validacion.sql · Reversión: 2026-12-28_comportamiento_no_informado_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_DINT_COMP' AND search_condition_vc LIKE '%NO_INFORMADO%';
  IF n = 0 THEN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_DINT_COMP';
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_datos_internos DROP CONSTRAINT ck_dint_comp'; END IF;
    EXECUTE IMMEDIATE 'ALTER TABLE tb_datos_internos ADD CONSTRAINT ck_dint_comp CHECK (comportamiento IN (''EXCELENTE'',''BUENO'',''REGULAR'',''DEFICIENTE'',''SIN_HISTORIAL'',''NO_INFORMADO''))';
  END IF;
END;
/
PROMPT Migración 2026-12-28 aplicada: comportamiento no informado. Ejecute la validación.
