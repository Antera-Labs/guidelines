-- =====================================================================
--  Inspección y conciliación de tb_dictamen_scoring (SAD v1) · solo lectura
--  Ejecutar como SCORE_PJL antes y después de 2026-12-14_sad_v2_1_0.sql:
--    sqlplus SCORE_PJL@//host:1521/FREEPDB1 @2026-12-14_dictamen_scoring_inspeccion.sql
--
--  Estructura histórica recuperada del diccionario del SAD v1 (docs/V1, §10 «Tabla: tb_dictamen_scoring»):
--    id_dictamen     UUID           PK   identificador del dictamen
--    id_solicitud    UUID           FK   referencia a la solicitud de crédito
--    score_num       INTEGER             puntaje 0–1000
--    veredicto       VARCHAR(30)         Aprobado, Rechazado o Sujeto a Verificación
--    monto_sugerido  DECIMAL(10,2)       límite sugerido
--  El SAD v2.1.0 (§10.2) la sustituye por tb_evaluacion + tb_decision. tb_evaluacion exige columnas que el
--  dictamen v1 nunca tuvo (filtros, ingresos, cuota, PD interna/buró/maestra, categoría, punto de corte, modelo):
--  cargarlas inventaría datos, así que la migración NO transforma filas; conserva la tabla como
--  BK_V210_DICTAMEN_SCORING y este script informa:
--    1. dónde está (original, respaldo o ninguna) y si su estructura coincide con la del SAD v1;
--    2. filas, claves duplicadas y nulos en columnas obligatorias;
--    3. si id_solicitud es compatible con tb_solicitud_credito (NUMBER) y cuántas filas quedan huérfanas;
--    4. conciliación con tb_evaluacion / tb_decision (MATRIZ_AUTOMATICA): coincidencias y diferencias de
--       score y veredicto, y dictámenes sin evaluación equivalente (requieren decisión de la cooperativa).
--  No escribe ni borra nada. Idempotente.
-- =====================================================================
SET SERVEROUTPUT ON SIZE UNLIMITED
SET DEFINE OFF
SET FEEDBACK OFF

DECLARE
  v_tabla   VARCHAR2(30);
  n         NUMBER;
  v_tipo_id VARCHAR2(30);
  TYPE t_cols IS TABLE OF VARCHAR2(30);
  esperadas t_cols := t_cols('ID_DICTAMEN', 'ID_SOLICITUD', 'SCORE_NUM', 'VEREDICTO', 'MONTO_SUGERIDO');
  i         PLS_INTEGER;
  faltan    VARCHAR2(400);
  sobran    VARCHAR2(4000);

  PROCEDURE linea (p VARCHAR2) IS BEGIN DBMS_OUTPUT.PUT_LINE(p); END;
  FUNCTION cuenta (p_sql VARCHAR2) RETURN NUMBER IS r NUMBER; BEGIN EXECUTE IMMEDIATE p_sql INTO r; RETURN r; END;
BEGIN
  SELECT MAX(table_name) INTO v_tabla FROM user_tables WHERE table_name IN ('TB_DICTAMEN_SCORING', 'BK_V210_DICTAMEN_SCORING');
  IF v_tabla IS NULL THEN
    linea('INSPECCION_DICTAMEN|ESTADO|AUSENTE|El esquema no tiene tb_dictamen_scoring ni su respaldo: nada que conciliar.');
    RETURN;
  END IF;
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name IN ('TB_DICTAMEN_SCORING', 'BK_V210_DICTAMEN_SCORING');
  linea('INSPECCION_DICTAMEN|ESTADO|' || CASE WHEN v_tabla = 'TB_DICTAMEN_SCORING' THEN 'ORIGINAL' ELSE 'RESPALDO' END || '|' || v_tabla
        || CASE WHEN n > 1 THEN ' (existen ambas: revisar antes de migrar)' END);

  -- 1. Estructura frente al SAD v1
  i := esperadas.FIRST;
  WHILE i IS NOT NULL LOOP
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = v_tabla AND column_name = esperadas(i);
    IF n = 0 THEN faltan := faltan || esperadas(i) || ' '; END IF;
    i := esperadas.NEXT(i);
  END LOOP;
  FOR c IN (SELECT column_name FROM user_tab_columns WHERE table_name = v_tabla
             AND column_name NOT IN ('ID_DICTAMEN','ID_SOLICITUD','SCORE_NUM','VEREDICTO','MONTO_SUGERIDO') ORDER BY column_id) LOOP
    sobran := sobran || c.column_name || ' ';
  END LOOP;
  linea('INSPECCION_DICTAMEN|ESTRUCTURA|' || CASE WHEN faltan IS NULL THEN 'COINCIDE_SAD_V1' ELSE 'DIFIERE' END
        || '|faltan=' || NVL(TRIM(faltan), '-') || ' adicionales=' || NVL(TRIM(sobran), '-'));
  IF faltan IS NOT NULL THEN
    linea('INSPECCION_DICTAMEN|ACCION|REVISION_MANUAL|La estructura real no es la del SAD v1: no se concilia automáticamente.');
    RETURN;
  END IF;

  -- 2. Calidad de los datos
  linea('INSPECCION_DICTAMEN|FILAS|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla));
  linea('INSPECCION_DICTAMEN|ID_DICTAMEN_DUPLICADOS|' ||
        cuenta('SELECT COUNT(*) FROM (SELECT id_dictamen FROM ' || v_tabla || ' GROUP BY id_dictamen HAVING COUNT(*) > 1)'));
  linea('INSPECCION_DICTAMEN|NULOS_OBLIGATORIOS|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla ||
        ' WHERE id_dictamen IS NULL OR id_solicitud IS NULL OR score_num IS NULL OR veredicto IS NULL OR monto_sugerido IS NULL'));
  linea('INSPECCION_DICTAMEN|SCORE_FUERA_DE_RANGO|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla || ' WHERE score_num NOT BETWEEN 0 AND 1000'));

  -- 3. Compatibilidad de la clave con tb_solicitud_credito (NUMBER en v2.1.0; UUID en el SAD v1)
  SELECT data_type INTO v_tipo_id FROM user_tab_columns WHERE table_name = v_tabla AND column_name = 'ID_SOLICITUD';
  IF v_tipo_id <> 'NUMBER' THEN
    linea('INSPECCION_DICTAMEN|CLAVE|INCOMPATIBLE|id_solicitud es ' || v_tipo_id
          || ': hace falta la tabla de equivalencias UUID → id_solicitud del sistema de origen (no se infiere).');
    RETURN;
  END IF;
  linea('INSPECCION_DICTAMEN|HUERFANAS|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla || ' d WHERE NOT EXISTS '
        || '(SELECT 1 FROM tb_solicitud_credito s WHERE s.id_solicitud = d.id_solicitud)'));

  -- 4. Conciliación con el modelo v2.1.0 (veredicto v1 normalizado: «Sujeto a Verificación» → SUJETO_VERIFICACION)
  EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM ' || v_tabla || ' d JOIN tb_evaluacion e ON e.id_solicitud = d.id_solicitud' INTO n;
  linea('INSPECCION_DICTAMEN|CON_EVALUACION|' || n);
  linea('INSPECCION_DICTAMEN|SCORE_DIFERENTE|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla
        || ' d JOIN tb_evaluacion e ON e.id_solicitud = d.id_solicitud WHERE e.score_num <> d.score_num'));
  linea('INSPECCION_DICTAMEN|VEREDICTO_DIFERENTE|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla
        || q'[ d JOIN tb_decision x ON x.id_solicitud = d.id_solicitud AND x.instancia = 'MATRIZ_AUTOMATICA'
             WHERE x.veredicto_maestro <> TRANSLATE(UPPER(REPLACE(TRIM(d.veredicto), ' A ', '_')), 'ÁÉÍÓÚ ', 'AEIOU_')]'));
  linea('INSPECCION_DICTAMEN|SIN_EVALUACION_EQUIVALENTE|' || cuenta('SELECT COUNT(*) FROM ' || v_tabla || ' d WHERE EXISTS '
        || '(SELECT 1 FROM tb_solicitud_credito s WHERE s.id_solicitud = d.id_solicitud) AND NOT EXISTS '
        || '(SELECT 1 FROM tb_evaluacion e WHERE e.id_solicitud = d.id_solicitud)'));
  linea('INSPECCION_DICTAMEN|ACCION|CONSERVAR_RESPALDO|Las diferencias y los dictámenes sin evaluación los decide la cooperativa;'
        || ' no se borran ni se completan con valores supuestos.');
END;
/
SET FEEDBACK ON
