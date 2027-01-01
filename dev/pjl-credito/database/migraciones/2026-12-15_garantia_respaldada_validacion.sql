-- =====================================================================
--  Validación de la garantía respaldada (CU-1.3) y del paquete. Falla (ORA-20900) si algo no cumple. Las pruebas de
--  restricciones se hacen dentro de un SAVEPOINT y se revierten: no deja datos.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n     NUMBER;
  v_sol NUMBER;
  PROCEDURE exige (ok BOOLEAN, que VARCHAR2) IS
  BEGIN
    IF ok IS NULL OR NOT ok THEN RAISE_APPLICATION_ERROR(-20900, 'Validación garantía respaldada: ' || que); END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || que);
  END;
  FUNCTION rechaza (p_tipo VARCHAR2, p_gar VARCHAR2, p_valor NUMBER) RETURN BOOLEAN IS
  BEGIN
    INSERT INTO tb_documento (id_solicitud, tipo, nombre_archivo, tipo_mime, tamano_bytes, uri_expediente, hash_sha256, cargado_por, garantia, valor_garantia)
    VALUES (v_sol, p_tipo, 'validacion.pdf', 'application/pdf', 1, 'validacion', 'validacion', 'validacion', p_gar, p_valor);
    RETURN FALSE;
  EXCEPTION WHEN OTHERS THEN RETURN SQLCODE = -2290;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name LIKE 'TB\_%' ESCAPE '\' AND table_name <> 'TB_CREDENCIAL_WEBAUTHN';
  exige(n >= 29, 'están las 29 tablas tb_* anteriores a WebAuthn (hay ' || n || ')');
  SELECT COUNT(*) INTO n FROM user_objects WHERE object_name = 'PKG_CREDITO' AND status = 'VALID';
  exige(n = 2, 'PKG_CREDITO válido');
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID' AND object_name NOT LIKE 'BK\_%' ESCAPE '\';
  exige(n = 0, 'sin objetos inválidos (hay ' || n || ')');
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_DOCUMENTO' AND column_name IN ('GARANTIA', 'VALOR_GARANTIA') AND nullable = 'Y';
  exige(n = 2, 'tb_documento.garantia y valor_garantia existen y admiten NULL');
  SELECT COUNT(*) INTO n FROM user_source WHERE name = 'PKG_CREDITO' AND type = 'PACKAGE BODY' AND text LIKE '%monto_esperado > %neto%';
  exige(n = 1, 'PKG_CREDITO controla que el Monto Esperado no supere el neto');
  SELECT MIN(id_solicitud) INTO v_sol FROM tb_solicitud_credito;
  IF v_sol IS NOT NULL THEN
    SAVEPOINT prueba_garantia;
    exige(rechaza('CEDULA', 'A11', 1000), 'una garantía sin documento RESPALDO_GARANTIA se rechaza');
    exige(rechaza('RESPALDO_GARANTIA', 'A11', NULL), 'una garantía sin valor se rechaza');
    exige(rechaza('RESPALDO_GARANTIA', 'A99', 1000), 'un código fuera del módulo v15 se rechaza');
    exige(NOT rechaza('RESPALDO_GARANTIA', 'A13', 1000), 'una garantía respaldada con valor se acepta');
    ROLLBACK TO prueba_garantia;
  END IF;
  DBMS_OUTPUT.PUT_LINE('Validación garantía respaldada: OK');
END;
/
