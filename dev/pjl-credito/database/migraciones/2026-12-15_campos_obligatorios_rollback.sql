-- =====================================================================
--  Reversión de 2026-12-15_campos_obligatorios.sql: las columnas vuelven a admitir nulos. No borra datos.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
BEGIN
  FOR c IN (SELECT table_name, column_name FROM user_tab_columns
             WHERE nullable = 'N' AND (table_name, column_name) IN (('TB_SOCIO','ACTIVIDAD_ECONOMICA'), ('TB_EVALUACION','PD_INTERNA'), ('TB_EVALUACION','PD_BURO'), ('TB_EVALUACION','TASA_RAROC'), ('TB_EVALUACION','FACTORES_JSON'))) LOOP
    EXECUTE IMMEDIATE 'ALTER TABLE ' || c.table_name || ' MODIFY (' || c.column_name || ' NULL)';
  END LOOP;
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);   -- el DDL invalida las vistas y el paquete que dependen
END;
/
PROMPT Reversión 2026-12-15 aplicada: campos obligatorios del SAD §10.
