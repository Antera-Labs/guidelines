-- AL-69: reversión de biometría, SOLO tras desplegar el core-api anterior y respaldar.
-- No elimina información de negocio: se detiene antes del primer DDL si hay datos nuevos.
-- Ejecutar en ventana exclusiva, sin escrituras concurrentes. Nunca en producción sin autorización.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  FUNCTION hay_tabla(p_tabla VARCHAR2) RETURN BOOLEAN IS
    k NUMBER;
  BEGIN
    SELECT COUNT(*) INTO k FROM user_tables WHERE table_name = p_tabla;
    RETURN k = 1;
  END;
  FUNCTION hay_columna(p_tabla VARCHAR2, p_columna VARCHAR2) RETURN BOOLEAN IS
    k NUMBER;
  BEGIN
    SELECT COUNT(*) INTO k FROM user_tab_columns
     WHERE table_name = p_tabla AND column_name = p_columna;
    RETURN k = 1;
  END;
  PROCEDURE exige_sin_datos(p_cantidad NUMBER, p_objeto VARCHAR2) IS
  BEGIN
    IF p_cantidad > 0 THEN
      RAISE_APPLICATION_ERROR(-20910, 'Reversión detenida: existen datos en ' || p_objeto);
    END IF;
  END;
BEGIN
  -- Comprobar TODOS los datos antes de ejecutar DDL (que confirma implícitamente).
  -- La lista cerrada del diccionario identifica los objetos presentes; no se
  -- utiliza para construir SQL. Cada consulta sigue siendo una sentencia literal.
  FOR objetivo IN (
    SELECT CASE table_name WHEN 'TB_CREDENCIAL_WEBAUTHN' THEN 1 ELSE 2 END AS orden,
           table_name AS nombre
      FROM user_tables
     WHERE table_name IN ('TB_CREDENCIAL_WEBAUTHN','INT_RETO_WEBAUTHN')
    UNION ALL
    SELECT CASE column_name
             WHEN 'VERIFICADO_BIOMETRIA' THEN 3
             WHEN 'METODO_VERIFICACION' THEN 4
             WHEN 'CODIGO_DACTILAR_VALIDADO' THEN 5
             WHEN 'CODIGO_DACTILAR_HASH' THEN 6
             ELSE 7
           END AS orden, column_name AS nombre
      FROM user_tab_columns
     WHERE (table_name, column_name) IN (
       ('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA'),
       ('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION'),
       ('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO'),
       ('TB_VALIDACION_KYC','CODIGO_DACTILAR_HASH'),
       ('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO'))
    ORDER BY orden
  ) LOOP
    CASE objetivo.nombre
      WHEN 'TB_CREDENCIAL_WEBAUTHN' THEN
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_credencial_webauthn' INTO n;
      WHEN 'INT_RETO_WEBAUTHN' THEN
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM int_reto_webauthn' INTO n;
      WHEN 'VERIFICADO_BIOMETRIA' THEN
        EXECUTE IMMEDIATE q'~SELECT COUNT(*) FROM tb_consentimiento_lopdp WHERE verificado_biometria <> 'N' OR verificado_biometria IS NULL~' INTO n;
      WHEN 'METODO_VERIFICACION' THEN
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_consentimiento_lopdp WHERE metodo_verificacion IS NOT NULL' INTO n;
      WHEN 'CODIGO_DACTILAR_VALIDADO' THEN
        EXECUTE IMMEDIATE q'~SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_validado <> 'N' OR codigo_dactilar_validado IS NULL~' INTO n;
      WHEN 'CODIGO_DACTILAR_HASH' THEN
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_hash IS NOT NULL' INTO n;
      WHEN 'METODO_BIOMETRICO_DISPOSITIVO' THEN
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_validacion_kyc WHERE metodo_biometrico_dispositivo IS NOT NULL' INTO n;
      ELSE
        RAISE_APPLICATION_ERROR(-20913, 'Objeto inesperado en la protección de reversión');
    END CASE;
    exige_sin_datos(n, objetivo.nombre);
  END LOOP;

  IF hay_tabla('INT_RETO_WEBAUTHN') THEN EXECUTE IMMEDIATE 'DROP TABLE int_reto_webauthn'; END IF;
  IF hay_tabla('TB_CREDENCIAL_WEBAUTHN') THEN EXECUTE IMMEDIATE 'DROP TABLE tb_credencial_webauthn'; END IF;
  IF hay_columna('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA') THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_consentimiento_lopdp DROP COLUMN verificado_biometria';
  END IF;
  IF hay_columna('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION') THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_consentimiento_lopdp DROP COLUMN metodo_verificacion';
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO') THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc DROP COLUMN codigo_dactilar_validado';
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_HASH') THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc DROP COLUMN codigo_dactilar_hash';
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO') THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc DROP COLUMN metodo_biometrico_dispositivo';
  END IF;
  UPDATE tb_subetapa SET capacidades = 'Verificación de cédula y datos contra el Registro Civil; consulta en listas restrictivas (PLA/FT)'
   WHERE id_subetapa = '1.2' AND capacidades = 'Verificación de cédula, datos civiles y código dactilar (filtro knock-out) contra Registro Civil; consulta en listas restrictivas (PLA/FT)';
  COMMIT;
END;
/
PROMPT Reversión biometría aplicada.
