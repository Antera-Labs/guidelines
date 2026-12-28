-- =====================================================================
--  Validación de 2026-12-28_comportamiento_no_informado.sql. Falla (ORA-20907) si la restricción no admite NO_INFORMADO o no
--  está activa. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name = 'CK_DINT_COMP' AND table_name = 'TB_DATOS_INTERNOS' AND status = 'ENABLED' AND validated = 'VALIDATED'
     AND search_condition_vc LIKE '%SIN_HISTORIAL%' AND search_condition_vc LIKE '%NO_INFORMADO%';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20907, 'tb_datos_internos.comportamiento no admite NO_INFORMADO.'); END IF;
END;
/
PROMPT Validación comportamiento no informado: OK
