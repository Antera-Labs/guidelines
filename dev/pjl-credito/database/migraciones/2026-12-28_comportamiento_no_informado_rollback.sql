-- =====================================================================
--  Reversión de 2026-12-28_comportamiento_no_informado.sql. No borra datos: con filas NO_INFORMADO se detiene (ORA-20908),
--  porque la versión anterior las mostraría como socios sin historial. Antes despliegue el core-api anterior. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM tb_datos_internos WHERE comportamiento = 'NO_INFORMADO';
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20908, n || ' perfiles con comportamiento no informado: la versión anterior no los admite.'); END IF;
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_DINT_COMP' AND search_condition_vc LIKE '%NO_INFORMADO%';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_datos_internos DROP CONSTRAINT ck_dint_comp';
    EXECUTE IMMEDIATE 'ALTER TABLE tb_datos_internos ADD CONSTRAINT ck_dint_comp CHECK (comportamiento IN (''EXCELENTE'',''BUENO'',''REGULAR'',''DEFICIENTE'',''SIN_HISTORIAL''))';
  END IF;
END;
/
PROMPT Reversión 2026-12-28 aplicada.
