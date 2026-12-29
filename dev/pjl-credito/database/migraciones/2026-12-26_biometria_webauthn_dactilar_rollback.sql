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
  PROCEDURE exige_sin_datos(p_sql VARCHAR2, p_objeto VARCHAR2) IS
  BEGIN
    EXECUTE IMMEDIATE p_sql INTO n;
    IF n > 0 THEN
      RAISE_APPLICATION_ERROR(-20910, 'Reversión detenida: existen datos en ' || p_objeto);
    END IF;
  END;
  PROCEDURE quita_columna(p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    IF hay_columna(p_tabla, p_columna) THEN
      EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna;
    END IF;
  END;
BEGIN
  -- Comprobar TODOS los datos antes de ejecutar DDL (que confirma implícitamente).
  IF hay_tabla('TB_CREDENCIAL_WEBAUTHN') THEN
    exige_sin_datos('SELECT COUNT(*) FROM tb_credencial_webauthn', 'TB_CREDENCIAL_WEBAUTHN');
  END IF;
  IF hay_tabla('INT_RETO_WEBAUTHN') THEN
    exige_sin_datos('SELECT COUNT(*) FROM int_reto_webauthn', 'INT_RETO_WEBAUTHN');
  END IF;
  IF hay_columna('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA') THEN
    exige_sin_datos(q'~SELECT COUNT(*) FROM tb_consentimiento_lopdp WHERE verificado_biometria <> 'N' OR verificado_biometria IS NULL~', 'VERIFICADO_BIOMETRIA');
  END IF;
  IF hay_columna('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION') THEN
    exige_sin_datos('SELECT COUNT(*) FROM tb_consentimiento_lopdp WHERE metodo_verificacion IS NOT NULL', 'METODO_VERIFICACION');
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO') THEN
    exige_sin_datos(q'~SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_validado <> 'N' OR codigo_dactilar_validado IS NULL~', 'CODIGO_DACTILAR_VALIDADO');
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_HASH') THEN
    exige_sin_datos('SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_hash IS NOT NULL', 'CODIGO_DACTILAR_HASH');
  END IF;
  IF hay_columna('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO') THEN
    exige_sin_datos('SELECT COUNT(*) FROM tb_validacion_kyc WHERE metodo_biometrico_dispositivo IS NOT NULL', 'METODO_BIOMETRICO_DISPOSITIVO');
  END IF;

  IF hay_tabla('INT_RETO_WEBAUTHN') THEN EXECUTE IMMEDIATE 'DROP TABLE int_reto_webauthn'; END IF;
  IF hay_tabla('TB_CREDENCIAL_WEBAUTHN') THEN EXECUTE IMMEDIATE 'DROP TABLE tb_credencial_webauthn'; END IF;
  quita_columna('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA');
  quita_columna('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION');
  quita_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO');
  quita_columna('TB_VALIDACION_KYC','CODIGO_DACTILAR_HASH');
  quita_columna('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO');
  UPDATE tb_subetapa SET capacidades = 'Verificación de cédula y datos contra el Registro Civil; consulta en listas restrictivas (PLA/FT)'
   WHERE id_subetapa = '1.2' AND capacidades = 'Verificación de cédula, datos civiles y código dactilar (filtro knock-out) contra Registro Civil; consulta en listas restrictivas (PLA/FT)';
  COMMIT;
END;
/
PROMPT Reversión biometría aplicada.
