-- =====================================================================
--  Validación de la parametrización versionada y de la bandeja de salida. Falla (ORA-20900) si algo no cumple.
--  Ejecuta pruebas de los controles dentro de un SAVEPOINT y las revierte: no deja datos.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  v NUMBER;
  v_antes NUMBER;
  tablas_esperadas NUMBER;
  PROCEDURE exige (ok BOOLEAN, que VARCHAR2) IS
  BEGIN
    IF NOT ok THEN RAISE_APPLICATION_ERROR(-20900, 'Validación PAR_*/INT_*: ' || que); END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || que);
  END;
  FUNCTION falla (sql_txt VARCHAR2, codigo NUMBER) RETURN BOOLEAN IS
  BEGIN
    EXECUTE IMMEDIATE sql_txt;
    RETURN FALSE;
  EXCEPTION WHEN OTHERS THEN RETURN SQLCODE = codigo;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name LIKE 'TB\_%' ESCAPE '\';
  -- Conserva compatibilidad con instalaciones pre-ADR 0009 y con el esquema SAD v12.
  SELECT 29 + COUNT(*) INTO tablas_esperadas FROM user_tables WHERE table_name = 'TB_CREDENCIAL_WEBAUTHN';
  exige(n = tablas_esperadas, 'tablas tb_* esperadas: ' || tablas_esperadas || ' (hay ' || n || ')');
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name IN ('PAR_DEFINICION','PAR_VALOR','INT_MENSAJE_SALIDA');
  exige(n = 3, 'PAR_DEFINICION, PAR_VALOR e INT_MENSAJE_SALIDA existen');
  SELECT COUNT(*) INTO n FROM user_triggers WHERE trigger_name = 'TRG_PAR_VALOR' AND status = 'ENABLED';
  exige(n = 1, 'disparador TRG_PAR_VALOR habilitado');
  SELECT COUNT(*) INTO n FROM par_definicion
   WHERE codigo IN ('ANTIGUEDAD_MINIMA_MESES','TASA_DESGRAVAMEN','RAROC_CAPITAL_ECONOMICO','RAROC_COSTO_CAPITAL');
  exige(n = 4, 'las 4 definiciones de parámetros pendientes (10 §A)');
  SELECT COUNT(*) INTO n FROM user_objects WHERE object_name = 'PKG_CREDITO' AND status = 'VALID';
  exige(n = 2, 'PKG_CREDITO válido');

  SAVEPOINT prueba_parametros;
  exige(falla(q'[INSERT INTO par_valor (codigo, id_producto, version, valor, origen, vigente_desde, propuesto_por)
                 VALUES ('TASA_DESGRAVAMEN', 25, 9001, 7, 'SINTETICO_UAT', TRUNC(SYSDATE), 'validacion')]', -20710),
        'rechaza un valor fuera del rango técnico');
  exige(falla(q'[INSERT INTO par_valor (codigo, version, valor, origen, vigente_desde, propuesto_por)
                 VALUES ('TASA_DESGRAVAMEN', 9002, 0.01, 'SINTETICO_UAT', TRUNC(SYSDATE), 'validacion')]', -20711),
        'exige producto en un parámetro por producto');
  exige(falla(q'[INSERT INTO par_valor (codigo, id_producto, version, valor, origen, vigente_desde, propuesto_por)
                 VALUES ('TASA_DESGRAVAMEN', 25, 9003, 0.01, 'OFICIAL', TRUNC(SYSDATE), 'validacion')]', -2290),
        'un valor OFICIAL exige documento de respaldo');
  v_antes := pkg_credito.parametro('TASA_DESGRAVAMEN', 25, SYSDATE, 'S');
  INSERT INTO par_valor (codigo, id_producto, version, valor, origen, vigente_desde, propuesto_por, motivo)
  VALUES ('TASA_DESGRAVAMEN', 25, 9004, 0.0123, 'SINTETICO_UAT', TRUNC(SYSDATE), 'validacion', 'prueba de validación');
  v := pkg_credito.parametro('TASA_DESGRAVAMEN', 25, SYSDATE, 'S');
  exige((v IS NULL AND v_antes IS NULL) OR (v IS NOT NULL AND v_antes IS NOT NULL AND v = v_antes),
        'una versión propuesta no cambia el valor efectivo');
  exige(falla(q'[UPDATE par_valor SET estado = 'VIGENTE', aprobado_por = 'validacion' WHERE version = 9004 AND codigo = 'TASA_DESGRAVAMEN']', -2290),
        'doble control: quien propone no aprueba');
  UPDATE par_valor SET estado = 'VIGENTE', aprobado_por = 'validacion-2', fecha_aprobacion = LOCALTIMESTAMP
   WHERE version = 9004 AND codigo = 'TASA_DESGRAVAMEN';
  exige(falla(q'[UPDATE par_valor SET valor = 0.02 WHERE version = 9004 AND codigo = 'TASA_DESGRAVAMEN']', -20712),
        'un valor registrado no se reescribe (se versiona)');
  v := pkg_credito.parametro('TASA_DESGRAVAMEN', 25, SYSDATE, 'N');
  exige(v IS NULL, 'sin admitir sintéticos (producción) el valor SINTETICO_UAT no se usa');
  v := pkg_credito.parametro('TASA_DESGRAVAMEN', 25, SYSDATE, 'S');
  exige(v = 0.0123, 'en UAT se usa el valor SINTETICO_UAT vigente');
  exige(pkg_credito.parametro_origen('TASA_DESGRAVAMEN', 25, SYSDATE, 'S') = 'SINTETICO_UAT v9004', 'el origen del valor queda identificado');
  SELECT COUNT(*) INTO n FROM tb_auditoria WHERE entidad = 'PAR_VALOR' AND detalle LIKE 'TASA_DESGRAVAMEN v9004%';
  exige(n = 2, 'la propuesta y la aprobación quedan auditadas');
  ROLLBACK TO prueba_parametros;

  exige(falla(q'[INSERT INTO int_mensaje_salida (id_evento, tipo, version_contrato, id_correlacion, clave_agregado, carga)
                 VALUES ('x', 't', '1', 'c', '1', 'no es json')]', -2290), 'la carga de un evento debe ser JSON');
  DBMS_OUTPUT.PUT_LINE('Validación PAR_*/INT_*: OK');
END;
/
