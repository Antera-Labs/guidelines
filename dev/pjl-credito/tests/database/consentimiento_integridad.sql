-- AL-30: validación de persistencia. Sólo Oracle con datos sintéticos desechables.
-- No prueba autenticación o vigencia de autorización en API. No imprime identificaciones.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  ambiguos NUMBER;
  socio_prueba NUMBER;
  firma_prueba NUMBER;
  firma_nueva NUMBER;
  firma_duplicada NUMBER;
  cedula_prueba tb_socio.identificacion%TYPE;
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
  PROCEDURE verifica_vista(esperado CHAR, caso VARCHAR2, firma_esperada NUMBER DEFAULT NULL) IS
    actual lst_socios.consentimiento_vigente%TYPE;
    elegida NUMBER;
    cantidad NUMBER;
  BEGIN
    SELECT consentimiento_vigente INTO actual FROM lst_socios WHERE id_socio = socio_prueba;
    SELECT COUNT(*), MIN(id_consentimiento) INTO cantidad, elegida
      FROM lopdp_consentimiento_vigente WHERE id_socio = socio_prueba;
    exige(actual = esperado AND ((esperado = 'N' AND cantidad = 0)
          OR (esperado = 'S' AND cantidad = 1 AND elegida = firma_esperada)),
          'LST_SOCIOS y firma aplicable: ' || caso || ' -> ' || esperado);
  END;
  PROCEDURE insertar_firma(version_firma VARCHAR2, metodo VARCHAR2, id_firma OUT NUMBER) IS
  BEGIN
    INSERT INTO tb_consentimiento_lopdp
      (id_socio, nombres, cedula, canal, version_texto, firma_hash, vigente_hasta, metodo_verificacion)
    VALUES (socio_prueba, 'Prueba AL-30', cedula_prueba, 'MOVIL', version_firma,
            RPAD('A', 64, 'A'), TRUNC(SYSDATE) + 1, metodo)
    RETURNING id_consentimiento INTO id_firma;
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

  -- Usar un socio sintético libre. Solo se modifican las filas creadas en esta prueba.
  SELECT MIN(s.id_socio) INTO socio_prueba FROM tb_socio s
   WHERE NOT EXISTS (SELECT 1 FROM tb_consentimiento_lopdp c
                      WHERE c.id_socio = s.id_socio AND c.revocado = 'N'
                        AND c.vigente_hasta >= TRUNC(SYSDATE));
  exige(socio_prueba IS NOT NULL, 'socio sintético sin firmas activas disponible');
  verifica_vista('N', 'sin autorización activa');
  SELECT identificacion INTO cedula_prueba FROM tb_socio WHERE id_socio = socio_prueba;
  insertar_firma('2025.1', 'CREDENCIALES', firma_prueba);
  verifica_vista('N', 'versión anterior sin vencer');
  UPDATE tb_consentimiento_lopdp SET version_texto = '2026.1', vigente_hasta = TRUNC(SYSDATE) - 1
   WHERE id_consentimiento = firma_prueba;
  verifica_vista('N', 'versión actual vencida');
  UPDATE tb_consentimiento_lopdp SET vigente_hasta = TRUNC(SYSDATE) WHERE id_consentimiento = firma_prueba;
  verifica_vista('S', 'versión actual en su último día', firma_prueba);
  UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
   WHERE id_consentimiento = firma_prueba;
  verifica_vista('N', 'versión actual revocada');

  insertar_firma('2026.1', NULL, firma_prueba);
  verifica_vista('N', 'método ausente');
  insertar_firma('2026.1', ' ' || CHR(9), firma_duplicada);
  verifica_vista('N', 'duplicados históricos sin método o con espacios');
  insertar_firma('2026.1', 'CREDENCIALES', firma_nueva);
  verifica_vista('S', 'nueva firma identificable sobre historial sin método', firma_nueva);
  SELECT COUNT(*) INTO n FROM tb_consentimiento_lopdp
   WHERE revocado = 'N' AND fecha_revocacion IS NULL AND
       ((id_consentimiento = firma_prueba AND metodo_verificacion IS NULL) OR
        (id_consentimiento = firma_duplicada AND metodo_verificacion = ' ' || CHR(9)));
  exige(n = 2, 'se conservan las dos firmas históricas sin atribuir método ni revocación');
  SAVEPOINT antes_de_ambiguedad;
  insertar_firma('2026.1', 'PRESENCIAL', firma_duplicada);
  verifica_vista('N', 'dos firmas verificables en plazo requieren aclaración');
  ROLLBACK TO antes_de_ambiguedad;
  UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
   WHERE id_consentimiento = firma_nueva;
  verifica_vista('N', 'revocar la nueva firma no rehabilita las firmas sin método');
  ROLLBACK TO prueba_consentimiento;

  -- Los duplicados históricos sin método no deben contarse como firmas utilizables.
  SELECT COUNT(*), COUNT(CASE WHEN con_metodo > 1 THEN 1 END) INTO n, ambiguos FROM (
    SELECT id_socio, version_texto,
           COUNT(CASE WHEN REGEXP_LIKE(metodo_verificacion, '[^[:space:]]') THEN 1 END) con_metodo
      FROM tb_consentimiento_lopdp
     WHERE revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)
     GROUP BY id_socio, version_texto HAVING COUNT(*) > 1);
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO grupos en plazo con duplicados por socio/versión: ' || n);
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO de ellos, con más de una firma con método: ' || ambiguos);
  SELECT COUNT(*) INTO n FROM tb_consulta_externa x JOIN tb_solicitud_credito s ON s.id_solicitud = x.id_solicitud
    JOIN tb_consentimiento_lopdp c ON c.id_consentimiento = x.id_consentimiento
   WHERE c.id_socio <> s.id_socio;
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO consultas con autorización de otro socio: ' || n);
  SELECT COUNT(*) INTO n FROM tb_consentimiento_lopdp
   WHERE revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)
     AND NOT REGEXP_LIKE(NVL(metodo_verificacion, ' '), '[^[:space:]]');
  DBMS_OUTPUT.PUT_LINE('DIAGNOSTICO autorizaciones en plazo sin método (solo historial): ' || n);
  DBMS_OUTPUT.PUT_LINE('AL-30 integridad de persistencia: OK; diagnósticos requieren interpretación de negocio');
END;
/
