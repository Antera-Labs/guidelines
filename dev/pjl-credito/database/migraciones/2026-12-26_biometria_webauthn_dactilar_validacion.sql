-- AL-68 / AL-69: comprobación de solo lectura del delta de biometría (SAD v12).
-- Acepta los flags CHAR(1) de instalación limpia y VARCHAR2(1) del despliegue original.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  PROCEDURE exige(p_ok BOOLEAN, p_msg VARCHAR2) IS
  BEGIN
    IF NOT p_ok THEN RAISE_APPLICATION_ERROR(-20909, 'Biometría: ' || p_msg); END IF;
    DBMS_OUTPUT.PUT_LINE('  ok  ' || p_msg);
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables
   WHERE table_name IN ('TB_CREDENCIAL_WEBAUTHN','INT_RETO_WEBAUTHN');
  exige(n = 2, 'tablas de credencial y reto');

  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name, column_name) IN (
     ('TB_CONSENTIMIENTO_LOPDP','VERIFICADO_BIOMETRIA'),
     ('TB_VALIDACION_KYC','CODIGO_DACTILAR_VALIDADO'),
     ('TB_CREDENCIAL_WEBAUTHN','ACTIVA'))
     AND data_type IN ('CHAR','VARCHAR2') AND char_length = 1 AND nullable = 'N';
  exige(n = 3, 'indicadores S/N de longitud 1 obligatorios');

  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name, column_name) IN (
     ('TB_CONSENTIMIENTO_LOPDP','METODO_VERIFICACION'),
     ('TB_VALIDACION_KYC','METODO_BIOMETRICO_DISPOSITIVO'))
     AND data_type = 'VARCHAR2' AND char_length = 40 AND nullable = 'Y';
  exige(n = 2, 'métodos opcionales de verificación');

  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH'
     AND NOT (data_type = 'VARCHAR2' AND char_length = 128 AND nullable = 'Y');
  exige(n = 0, 'columna histórica del hash ausente (US-02) o nullable de compatibilidad');

  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE ((table_name = 'TB_CREDENCIAL_WEBAUTHN' AND constraint_name = 'PK_CRED_WEBAUTHN' AND constraint_type = 'P')
       OR (table_name = 'TB_CREDENCIAL_WEBAUTHN' AND constraint_name = 'UK_CRED_WEBAUTHN_ID' AND constraint_type = 'U')
       OR (table_name = 'INT_RETO_WEBAUTHN' AND constraint_name = 'PK_RETO_WEBAUTHN' AND constraint_type = 'P')
       OR (table_name = 'TB_CONSENTIMIENTO_LOPDP' AND constraint_name = 'CK_CONSENT_BIOMETRIA' AND constraint_type = 'C')
       OR (table_name = 'TB_VALIDACION_KYC' AND constraint_name = 'CK_KYC_DACTILAR' AND constraint_type = 'C')
       OR (table_name = 'TB_CREDENCIAL_WEBAUTHN' AND constraint_name = 'CK_CRED_WEBAUTHN_ACTIVA' AND constraint_type = 'C'))
     AND status = 'ENABLED' AND validated = 'VALIDATED';
  exige(n = 6, 'PK, unicidad y checks habilitados y validados');

  SELECT COUNT(*) INTO n FROM user_constraints a JOIN user_constraints b
     ON b.constraint_name = a.r_constraint_name
   WHERE a.constraint_name IN ('FK_CRED_WEBAUTHN_SOCIO','FK_RETO_WEBAUTHN_SOCIO')
     AND a.constraint_type = 'R' AND a.status = 'ENABLED' AND a.validated = 'VALIDATED'
     AND a.delete_rule = 'CASCADE' AND b.table_name = 'TB_SOCIO';
  exige(n = 2, 'FK de credencial y reto al socio');

  SELECT COUNT(*) INTO n FROM user_tab_identity_cols
   WHERE table_name = 'TB_CREDENCIAL_WEBAUTHN' AND column_name = 'ID_CREDENCIAL'
     AND generation_type = 'BY DEFAULT';
  exige(n = 1, 'identidad de credencial');

  -- No imprimir datos personales ni valores de hash.
  -- La migración 2026-12-28_sin_hash_dactilar (US-02) elimina la columna: solo se consulta si todavía existe.
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH';
  IF n = 1 THEN EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tb_validacion_kyc WHERE codigo_dactilar_hash IS NOT NULL' INTO n; END IF;
  exige(n = 0, 'sin hash dactilar persistido');

  SELECT COUNT(*) INTO n FROM tb_subetapa WHERE id_subetapa = '1.2'
     AND capacidades = 'Verificación de cédula, datos civiles y código dactilar (filtro knock-out) contra Registro Civil; consulta en listas restrictivas (PLA/FT)';
  exige(n = 1, 'catálogo KYC alineado con el delta');
END;
/
PROMPT Validación biometría: OK
