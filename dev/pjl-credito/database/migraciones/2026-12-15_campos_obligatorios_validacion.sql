-- =====================================================================
--  Validación del diccionario de datos del SAD §10 (Tablas 10.1 a 10.3): nombre, tipo, longitud y obligatoriedad.
--  Falla (ORA-20900) con la primera diferencia. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  PROCEDURE exige (t VARCHAR2, c VARCHAR2, tipo VARCHAR2, nulo VARCHAR2) IS
    v VARCHAR2(60);
    x VARCHAR2(1);
  BEGIN
    SELECT data_type || CASE WHEN data_type = 'VARCHAR2' THEN '(' || char_length || ')'
                             WHEN data_type = 'NUMBER' AND data_precision IS NOT NULL
                             THEN '(' || data_precision || CASE WHEN data_scale > 0 THEN ',' || data_scale END || ')' END, nullable
      INTO v, x FROM user_tab_columns WHERE table_name = t AND column_name = c;
    IF v <> tipo OR x <> nulo THEN
      RAISE_APPLICATION_ERROR(-20900, t || '.' || c || ' es ' || v || ' nulo=' || x || '; el SAD pide ' || tipo || ' nulo=' || nulo);
    END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || t || '.' || c || ' ' || v || CASE x WHEN 'N' THEN ' obligatorio' END);
  EXCEPTION WHEN NO_DATA_FOUND THEN RAISE_APPLICATION_ERROR(-20900, 'Falta ' || t || '.' || c);
  END;
BEGIN
  exige('TB_SOCIO', 'ID_SOCIO', 'NUMBER', 'N');
  exige('TB_SOCIO', 'IDENTIFICACION', 'VARCHAR2(13)', 'N');
  exige('TB_SOCIO', 'ACTIVIDAD_ECONOMICA', 'VARCHAR2(100)', 'N');
  exige('TB_EVALUACION', 'ID_EVALUACION', 'NUMBER', 'N');
  exige('TB_EVALUACION', 'ID_SOLICITUD', 'NUMBER', 'N');
  exige('TB_EVALUACION', 'PD_INTERNA', 'NUMBER(6,5)', 'N');
  exige('TB_EVALUACION', 'PD_BURO', 'NUMBER(6,5)', 'N');
  exige('TB_EVALUACION', 'PD_MAESTRA', 'NUMBER(6,5)', 'N');
  exige('TB_EVALUACION', 'SCORE_NUM', 'NUMBER(4)', 'N');
  exige('TB_EVALUACION', 'CATEGORIA', 'VARCHAR2(2)', 'N');
  exige('TB_EVALUACION', 'TASA_RAROC', 'NUMBER(5,2)', 'N');
  exige('TB_EVALUACION', 'FACTORES_JSON', 'CLOB', 'N');
  exige('TB_DECISION', 'ID_DECISION', 'NUMBER', 'N');
  exige('TB_DECISION', 'ID_EVALUACION', 'NUMBER', 'N');
  exige('TB_DECISION', 'VEREDICTO_MAESTRO', 'VARCHAR2(30)', 'N');
  exige('TB_DECISION', 'MONTO_APROBADO', 'NUMBER(12,2)', 'Y');
  exige('TB_DECISION', 'PLAZO', 'NUMBER(3)', 'Y');
  exige('TB_DECISION', 'ACTA_COMITE', 'VARCHAR2(120)', 'Y');
  exige('TB_DECISION', 'USUARIO_DEC', 'VARCHAR2(120)', 'Y');
  -- nombres_completos es una columna virtual (nombres y apellidos son NOT NULL): nunca queda vacía
  exige('TB_SOCIO', 'NOMBRES_COMPLETOS', 'VARCHAR2(150)', 'Y');
  DBMS_OUTPUT.PUT_LINE('Validación diccionario SAD §10: OK');
END;
/
