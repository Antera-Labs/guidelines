-- =====================================================================
--  Validación del reporte diario (CU-6.3). Falla (ORA-20900) si algo no cumple. Genera el reporte de un día futuro
--  dentro de un SAVEPOINT y lo revierte: no deja datos.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n      NUMBER;
  v      NUMBER;
  v_dia  DATE := DATE '2099-01-31';
  v_per  CHAR(7);
  PROCEDURE exige (ok BOOLEAN, que VARCHAR2) IS
  BEGIN
    IF ok IS NULL OR NOT ok THEN RAISE_APPLICATION_ERROR(-20900, 'Validación REP_DIARIO: ' || que); END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || que);
  END;
BEGIN
  -- La migración de biometría del 26/12 añade TB_CREDENCIAL_WEBAUTHN.
  -- Este validador histórico debe funcionar antes y después de esa migración.
  SELECT COUNT(*) INTO n FROM user_tables
   WHERE table_name LIKE 'TB\_%' ESCAPE '\' AND table_name <> 'TB_CREDENCIAL_WEBAUTHN';
  exige(n >= 29, 'están las 29 tablas tb_* anteriores a WebAuthn (hay ' || n || ')');
  SELECT COUNT(*) INTO n FROM user_objects WHERE object_name = 'PKG_CREDITO' AND status = 'VALID';
  exige(n = 2, 'PKG_CREDITO válido');
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID' AND object_name NOT LIKE 'BK\_%' ESCAPE '\';
  exige(n = 0, 'sin objetos inválidos (hay ' || n || ')');
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONSULTA_EXTERNA' AND column_name = 'CONSULTAS_30D' AND nullable = 'Y';
  exige(n = 1, 'tb_consulta_externa.consultas_30d existe y admite NULL (dato no informado)');

  SAVEPOINT prueba_reporte;
  SELECT NVL(MAX(periodo), '2099-01') INTO v_per FROM tb_provision;
  pkg_credito.generar_reporte_diario(v_dia, v_per);
  pkg_credito.generar_reporte_diario(v_dia, v_per);
  SELECT COUNT(*) INTO n FROM rep_diario WHERE fecha = v_dia;
  exige(n = 1, 'una sola fila por día aunque se repita el cálculo');
  SELECT JSON_VALUE(contenido, '$.perdidaEsperada.total' RETURNING NUMBER) INTO v FROM rep_diario WHERE fecha = v_dia;
  SELECT NVL(SUM(perdida_esperada), 0) INTO n FROM tb_provision WHERE periodo = v_per;
  exige(v = n, 'pérdida esperada del reporte = Σ PD × LGD × EAD del período (' || v || ')');
  SELECT JSON_VALUE(contenido, '$.cartera.creditos' RETURNING NUMBER) INTO v FROM rep_diario WHERE fecha = v_dia;
  SELECT COUNT(*) INTO n FROM tb_credito WHERE estado <> 'CANCELADO';
  exige(v = n, 'créditos del reporte = cartera no cancelada (' || v || ')');
  SELECT NVL(SUM(j.pe), 0) INTO v FROM rep_diario r,
         JSON_TABLE(r.contenido, '$.categorias[*]' COLUMNS (pe NUMBER PATH '$.perdidaEsperada')) j WHERE r.fecha = v_dia;
  SELECT NVL(SUM(perdida_esperada), 0) INTO n FROM tb_provision WHERE periodo = v_per;
  exige(v = n, 'las categorías suman el total');
  ROLLBACK TO prueba_reporte;
  DBMS_OUTPUT.PUT_LINE('Validación REP_DIARIO: OK');
END;
/
