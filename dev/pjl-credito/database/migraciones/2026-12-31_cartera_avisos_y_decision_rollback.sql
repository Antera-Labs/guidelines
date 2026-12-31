-- =====================================================================
--  Reversión de 2026-12-31_cartera_avisos_y_decision.sql. No borra datos: se detiene (ORA-20922) si hay avisos, mora por tramos,
--  revisiones de Cumplimiento, consultas sin datos o valores de los parámetros nuevos. Orden: 1) core-api
--  anterior, 2) 03_pkg_credito.sql y 04_vistas.sql de la versión anterior, 3) este archivo. Así ningún objeto queda inválido
--  mientras se atienden peticiones. Idempotente.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE quitar (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna || ' CASCADE CONSTRAINTS'; END IF;
  END;
  PROCEDURE quitar_indice (p_nombre VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = p_nombre;
    IF n = 1 THEN EXECUTE IMMEDIATE 'DROP INDEX ' || p_nombre; END IF;
  END;
  -- Solo cuenta si la columna existe: la reversión se puede repetir
  PROCEDURE vacio (p_objeto VARCHAR2, p_tabla VARCHAR2, p_columna VARCHAR2, p_filtro VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN
      EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM ' || p_tabla || ' WHERE ' || p_filtro INTO n;
      IF n > 0 THEN RAISE_APPLICATION_ERROR(-20922, n || ' ' || p_objeto || ': la versión anterior no los admite.'); END IF;
    END IF;
  END;
BEGIN
  vacio('avisos', 'INT_AVISO', 'ID_AVISO', '1 = 1');
  vacio('cuotas con mora por tramos', 'TB_CUOTA', 'MORA_HASTA', 'mora_hasta IS NOT NULL');
  vacio('revisiones de Cumplimiento', 'TB_VALIDACION_KYC', 'REVISION_LISTAS', 'revision_listas IS NOT NULL');
  vacio('consultas sin datos', 'TB_CONSULTA_EXTERNA', 'INFORMADO', q'[informado = 'N']');
  vacio('valores de los parámetros nuevos', 'PAR_VALOR', 'CODIGO', q'[codigo IN ('VIGENCIA_CONSULTAS_DIAS','INGRESO_MAXIMO_MENSUAL')]');
  DELETE FROM par_definicion WHERE codigo IN ('VIGENCIA_CONSULTAS_DIAS','INGRESO_MAXIMO_MENSUAL');
  COMMIT;
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'INT_AVISO';
  IF n = 1 THEN EXECUTE IMMEDIATE 'DROP TABLE int_aviso PURGE'; END IF;
  quitar_indice('UK_CREDITO_ORIGEN');
  quitar_indice('UK_SOL_ORIGEN_EN_CURSO');
  quitar('TB_CUOTA', 'MORA_HASTA');
  quitar('TB_CUOTA', 'MORA_GENERADA');
  quitar('TB_CONSULTA_EXTERNA', 'INFORMADO');
  quitar('TB_VALIDACION_KYC', 'FECHA_REVISION');
  quitar('TB_VALIDACION_KYC', 'MOTIVO_REVISION');
  quitar('TB_VALIDACION_KYC', 'REVISADO_POR');
  quitar('TB_VALIDACION_KYC', 'REVISION_LISTAS');
  quitar('TB_USUARIO', 'INGRESO_ANTERIOR');
  quitar('TB_USUARIO', 'CLAVE_CAMBIADA');
END;
/
PROMPT Reversión 2026-12-31 aplicada.
