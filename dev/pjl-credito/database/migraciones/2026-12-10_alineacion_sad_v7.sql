-- =====================================================================
--  Migración: alineación con el SAD v7 (1.5.0)
--  Para bases creadas antes del 2026-12-10. Las nuevas ya lo traen en 01_esquema.sql
--  y 04_vistas.sql. Ejecutar conectado como el dueño del esquema (SCORE_PJL, o
--  PJL_CREDITO en las bases anteriores: core-api usa el de PJL_DB_USER).
--  Después, volver a ejecutar 04_vistas.sql completo para recrear las vistas.
--
--  1. CU-1.2 (SAD v7): el KYC valida los datos contra el Registro Civil, sin biometría.
--  2. SD-05: estado DESISTIDA (PATCH /solicitudes/{id}).
--  3. SD-06: la cobranza se asigna (POST /cobranzas) y luego se ejecuta (PUT /cobranzas/{id}).
--  4. CU-2.3: vector de variables consolidado (tb_feature_vector_local).
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF

DECLARE
  n NUMBER;
  PROCEDURE columna (p_tabla VARCHAR2, p_columna VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD (' || p_definicion || ')'; END IF;
  END;
  PROCEDURE sin_columna (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna || ' CASCADE CONSTRAINTS'; END IF;
  END;
  PROCEDURE admite_nulo (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna AND nullable = 'N';
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' MODIFY (' || p_columna || ' NULL)'; END IF;
  END;
  PROCEDURE regla (p_tabla VARCHAR2, p_nombre VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD CONSTRAINT ' || p_definicion; END IF;
  END;
  PROCEDURE sin_regla (p_tabla VARCHAR2, p_nombre VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = p_nombre;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP CONSTRAINT ' || p_nombre; END IF;
  END;
  PROCEDURE tabla (p_nombre VARCHAR2, p_ddl VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE p_ddl; END IF;
  END;
BEGIN
  -- 1. KYC sin biometría
  columna('TB_VALIDACION_KYC', 'FECHA_NACIMIENTO_RC', 'fecha_nacimiento_rc DATE');
  columna('TB_VALIDACION_KYC', 'DATOS_VALIDADOS', 'datos_validados CHAR(1)');
  -- Las validaciones anteriores se aceptan como datos validados si la identidad quedó aprobada.
  EXECUTE IMMEDIATE q'[UPDATE tb_validacion_kyc SET datos_validados = CASE WHEN resultado = 'APROBADO' THEN 'S' ELSE 'N' END WHERE datos_validados IS NULL]';
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'DATOS_VALIDADOS' AND nullable = 'Y';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_validacion_kyc MODIFY (datos_validados NOT NULL)'; END IF;
  regla('TB_VALIDACION_KYC', 'CK_KYC_DATOS', q'[ck_kyc_datos CHECK (datos_validados IN ('S','N'))]');
  sin_regla('TB_VALIDACION_KYC', 'CK_KYC_BIO');
  sin_columna('TB_VALIDACION_KYC', 'BIOMETRIA_VALIDADA');
  sin_columna('TB_VALIDACION_KYC', 'SIMILITUD_BIOMETRICA');

  -- 2. Estado DESISTIDA. Si la restricción ya lo admite no se toca: una versión posterior admite más estados
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SOL_ESTADO' AND search_condition_vc LIKE '%DESISTIDA%';
  IF n = 0 THEN
    sin_regla('TB_SOLICITUD_CREDITO', 'CK_SOL_ESTADO');
    regla('TB_SOLICITUD_CREDITO', 'CK_SOL_ESTADO', q'[ck_sol_estado CHECK (estado IN ('EN_PROCESO','EN_COMITE','APROBADA','RECHAZADA','DESEMBOLSADA','DESISTIDA','ANULADA'))]');
  END IF;

  -- 3. Cobranza asignada y ejecutada
  columna('TB_GESTION_COBRANZA', 'ID_ALERTA', 'id_alerta NUMBER(10) CONSTRAINT fk_gestion_alerta REFERENCES tb_alerta_cartera ON DELETE SET NULL');
  columna('TB_GESTION_COBRANZA', 'ESTADO', q'[estado VARCHAR2(10) DEFAULT 'EJECUTADA' NOT NULL CONSTRAINT ck_gestion_estado CHECK (estado IN ('ASIGNADA','EJECUTADA'))]');
  columna('TB_GESTION_COBRANZA', 'ID_ASIGNADO_POR', 'id_asignado_por NUMBER(8) CONSTRAINT fk_gestion_asigna REFERENCES tb_usuario');
  columna('TB_GESTION_COBRANZA', 'FECHA_ASIGNACION', 'fecha_asignacion TIMESTAMP');
  admite_nulo('TB_GESTION_COBRANZA', 'ACCION');
  admite_nulo('TB_GESTION_COBRANZA', 'RESULTADO');
  regla('TB_GESTION_COBRANZA', 'CK_GESTION_EJECUTADA', q'[ck_gestion_ejecutada CHECK (estado = 'ASIGNADA' OR (accion IS NOT NULL AND resultado IS NOT NULL))]');

  -- 4. Vector de variables (CU-2.3)
  tabla('TB_FEATURE_VECTOR_LOCAL', q'[CREATE TABLE tb_feature_vector_local (
    id_vector             NUMBER(10)    GENERATED BY DEFAULT ON NULL AS IDENTITY CONSTRAINT pk_feature_vector PRIMARY KEY,
    id_solicitud          NUMBER(10)    NOT NULL CONSTRAINT fk_vector_solicitud REFERENCES tb_solicitud_credito ON DELETE CASCADE,
    version_variables     VARCHAR2(20)  NOT NULL,
    variables             CLOB          NOT NULL CONSTRAINT ck_vector_json CHECK (variables IS JSON),
    valores_imputados     NUMBER(2)     DEFAULT 0 NOT NULL,
    fecha                 TIMESTAMP     DEFAULT LOCALTIMESTAMP NOT NULL,
    CONSTRAINT uk_vector_solicitud UNIQUE (id_solicitud)
  )]');
  COMMIT;
END;
/
