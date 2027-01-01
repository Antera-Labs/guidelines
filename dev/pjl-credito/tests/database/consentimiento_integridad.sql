-- AL-30: validación de persistencia. Sólo Oracle con datos sintéticos desechables.
-- No prueba autenticación o vigencia de autorización en API. No imprime identificaciones.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  socio_prueba NUMBER;
  firma_prueba NUMBER;
  PROCEDURE exige(ok BOOLEAN, mensaje VARCHAR2) IS
  BEGIN
    IF NOT ok THEN RAISE_APPLICATION_ERROR(-20912, 'AL-30: ' || mensaje); END IF;
    DBMS_OUTPUT.PUT_LINE('OK ' || mensaje);
  END;
  FUNCTION falla(sql_txt VARCHAR2, codigo NUMBER) RETURN BOOLEAN IS
  BEGIN
    EXECUTE IMMEDIATE sql_txt;
    RETURN FALSE;
  EXCEPTION WHEN OTHERS THEN RETURN SQLCODE = codigo;
  END;
  PROCEDURE verifica_vista(esperado CHAR, caso VARCHAR2) IS
    actual lst_socios.consentimiento_vigente%TYPE;
  BEGIN
    SELECT consentimiento_vigente INTO actual FROM lst_socios WHERE id_socio = socio_prueba;
    exige(actual = esperado, 'LST_SOCIOS: ' || caso || ' -> ' || esperado);
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_CONSENTIMIENTO_LOPDP' AND nullable = 'N'
     AND column_name IN ('TIPO','VERSION_TEXTO','VIGENTE_HASTA','FIRMA_HASH','REVOCADO');
  exige(n = 5, 'tipo, versión, vigencia, huella y revocación obligatorios');
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_CONSENTIMIENTO_LOPDP' AND column_name = 'FIRMA_HASH'
     AND data_type = 'VARCHAR2' AND char_length = 64;
  exige(n = 1, 'capacidad de huella hexadecimal SHA-256 (64 caracteres)');

  SELECT COUNT(*) INTO n FROM user_constraints r JOIN user_constraints p
    ON p.constraint_name = r.r_constraint_name
   WHERE r.constraint_name IN ('FK_SOLICITUD_CONSENT','FK_CEXT_CONSENT')
     AND r.constraint_type = 'R' AND r.status = 'ENABLED' AND r.validated = 'VALIDATED'
     AND p.table_name = 'TB_CONSENTIMIENTO_LOPDP';
  exige(n = 2, 'FK de solicitud y consulta externa habilitadas y validadas');
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_CONSULTA_EXTERNA' AND column_name = 'ID_CONSENTIMIENTO' AND nullable = 'N';
  exige(n = 1, 'consulta externa exige id_consentimiento');

  SELECT COUNT(*) INTO n FROM tb_consulta_externa;
  exige(n > 0, 'fixture de consulta externa disponible');
  SELECT COUNT(*) INTO n FROM tb_consentimiento_lopdp WHERE id_consentimiento = -1;
  exige(n = 0, 'identificador sintético negativo no existe');
  SAVEPOINT prueba_consentimiento;
  exige(falla(q'[UPDATE tb_consulta_externa SET id_consentimiento = -1
                 WHERE id_consulta = (SELECT MIN(id_consulta) FROM tb_consulta_externa)]', -2291),
        'FK rechaza una autorización inexistente');
  exige(falla(q'[UPDATE tb_consulta_externa SET id_consentimiento = NULL
                 WHERE id_consulta = (SELECT MIN(id_consulta) FROM tb_consulta_externa)]', -1407),
        'NOT NULL rechaza una consulta sin autorización');
  ROLLBACK TO prueba_consentimiento;

  -- Aislar a un socio sintético en esta transacción. La API usa la fecha de Oracle sin hora.
  SELECT MIN(id_socio) INTO socio_prueba FROM tb_socio;
  UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
   WHERE id_socio = socio_prueba AND revocado = 'N';
  verifica_vista('N', 'sin autorización activa');
  INSERT INTO tb_consentimiento_lopdp
    (id_socio, nombres, cedula, canal, version_texto, firma_hash, vigente_hasta, metodo_verificacion)
    SELECT id_socio, 'Prueba AL-30', identificacion, 'MOVIL', '2025.1', RPAD('A', 64, 'A'),
           TRUNC(SYSDATE) + 1, 'CREDENCIALES' FROM tb_socio WHERE id_socio = socio_prueba;
  SELECT id_consentimiento INTO firma_prueba FROM tb_consentimiento_lopdp
   WHERE id_socio = socio_prueba AND revocado = 'N' AND reemplazado = 'N';
  verifica_vista('N', 'versión anterior sin vencer');
  UPDATE tb_consentimiento_lopdp SET version_texto = '2026.2', vigente_hasta = TRUNC(SYSDATE) - 1
   WHERE id_consentimiento = firma_prueba;
  verifica_vista('N', 'versión actual vencida');
  UPDATE tb_consentimiento_lopdp SET vigente_hasta = TRUNC(SYSDATE) WHERE id_consentimiento = firma_prueba;
  verifica_vista('S', 'versión actual en su último día');
  UPDATE tb_consentimiento_lopdp SET reemplazado = 'S' WHERE id_consentimiento = firma_prueba;
  verifica_vista('N', 'versión actual reemplazada por otra');
  UPDATE tb_consentimiento_lopdp SET reemplazado = 'N' WHERE id_consentimiento = firma_prueba;
  UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
   WHERE id_consentimiento = firma_prueba;
  verifica_vista('N', 'versión actual revocada');
  ROLLBACK TO prueba_consentimiento;

  -- El reporte siguiente no redefine reglas de renovación ni altera consentimientos históricos.
  SELECT COUNT(*) INTO n FROM (
    SELECT id_socio, version_texto FROM tb_consentimiento_lopdp
     WHERE revocado = 'N' AND reemplazado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)
     GROUP BY id_socio, version_texto HAVING COUNT(*) > 1);
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO duplicados vigentes por socio/versión: ' || n);
  SELECT COUNT(*) INTO n FROM tb_consulta_externa x JOIN tb_solicitud_credito s ON s.id_solicitud = x.id_solicitud
    JOIN tb_consentimiento_lopdp c ON c.id_consentimiento = x.id_consentimiento
   WHERE c.id_socio <> s.id_socio;
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO consultas con autorización de otro socio: ' || n);
  SELECT COUNT(*) INTO n FROM tb_consentimiento_lopdp
   WHERE revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE) AND metodo_verificacion IS NULL;
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO consentimientos vigentes sin método registrado (incluye legado): ' || n);
  DBMS_OUTPUT.PUT_LINE('AL-30 integridad de persistencia: OK; diagnósticos requieren interpretación de negocio');
END;
/
