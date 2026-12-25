-- =====================================================================
--  2026-12-15 · Campos obligatorios del SAD §10 (columna «Nulo = No» del diccionario de datos)
--  TB_SOCIO.ACTIVIDAD_ECONOMICA; TB_EVALUACION.PD_INTERNA, PD_BURO, TASA_RAROC y FACTORES_JSON pasan a NOT NULL.
--  La actividad vacía se completa con la que el socio declaró en su última solicitud. Nada se inventa: si queda algún nulo,
--  la migración se detiene con el conteo antes de cambiar el esquema. Idempotente.
--  Después: 2026-12-15_campos_obligatorios_validacion.sql · Reversión: 2026-12-15_campos_obligatorios_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
DECLARE
  n NUMBER;
BEGIN
  UPDATE tb_socio s SET s.actividad_economica = (
      SELECT SUBSTR(MAX(NVL(TRIM(a.actividad_empresa), INITCAP(REPLACE(a.condicion, '_', ' ')))) KEEP (DENSE_RANK LAST ORDER BY c.id_solicitud), 1, 100)
        FROM tb_solicitud_credito c JOIN tb_actividad_economica a ON a.id_solicitud = c.id_solicitud AND a.orden = 1
       WHERE c.id_socio = s.id_socio)
   WHERE s.actividad_economica IS NULL;
  SELECT COUNT(*) INTO n FROM tb_socio WHERE actividad_economica IS NULL;
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20902, n || ' socios sin actividad económica declarada: complétela antes de migrar.'); END IF;
  SELECT COUNT(*) INTO n FROM tb_evaluacion WHERE pd_interna IS NULL OR pd_buro IS NULL OR tasa_raroc IS NULL OR factores_json IS NULL;
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20903, n || ' evaluaciones sin PD interna, PD de buró, tasa o factores: revíselas antes de migrar.'); END IF;
  COMMIT;
  FOR c IN (SELECT table_name, column_name FROM user_tab_columns
             WHERE nullable = 'Y' AND (table_name, column_name) IN (('TB_SOCIO','ACTIVIDAD_ECONOMICA'), ('TB_EVALUACION','PD_INTERNA'), ('TB_EVALUACION','PD_BURO'), ('TB_EVALUACION','TASA_RAROC'), ('TB_EVALUACION','FACTORES_JSON'))) LOOP
    EXECUTE IMMEDIATE 'ALTER TABLE ' || c.table_name || ' MODIFY (' || c.column_name || ' NOT NULL)';
  END LOOP;
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);   -- el DDL invalida las vistas y el paquete que dependen
END;
/
PROMPT Migración 2026-12-15 aplicada: campos obligatorios del SAD §10. Ejecute la validación.
