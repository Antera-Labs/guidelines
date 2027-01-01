-- =====================================================================
--  Guion maestro de migraciones: lleva una base existente a la versión vigente del esquema.
--  Ejecutar desde database/, conectado como el dueño del esquema (SCORE_PJL), con respaldo previo y core-api detenido:
--    sqlplus SCORE_PJL@//host:1521/servicio @migraciones/migrar.sql
--  Aplica por fecha las migraciones que no estén en VER_ESQUEMA y registra cada una al terminar. Si se corta o una se
--  detiene, se corrige la causa y se ejecuta otra vez: continúa desde donde quedó. Una migración nueva se añade aquí, en
--  02_catalogos.sql (bases nuevas) y en tests/database/cobertura_plsql.mjs; VER_ESQUEMA se consulta al arrancar core-api.
--  Termina con código distinto de 0 si una migración o una validación falla, o si queda algún objeto inválido.
-- =====================================================================
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE ON
SET VERIFY OFF
SET SERVEROUTPUT ON
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;

DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'VER_ESQUEMA';
  IF n = 0 THEN
    EXECUTE IMMEDIATE q'[CREATE TABLE ver_esquema (
  migracion     VARCHAR2(80)  CONSTRAINT pk_ver_esquema PRIMARY KEY,
  aplicada      TIMESTAMP     DEFAULT LOCALTIMESTAMP NOT NULL,
  aplicada_por  VARCHAR2(128) DEFAULT USER NOT NULL
)]';
  END IF;
END;
/

-- 1. Cambios de esquema y de datos, en orden de fecha
@@_paso.sql 2026-11-15_recuperacion_clave
@@_paso.sql 2026-12-10_alineacion_sad_v7
@@_paso.sql 2026-12-10_motor_kiss_glm_v15
@@_paso.sql 2026-12-10_cu05_tres_subcasos
@@_paso.sql 2026-12-14_sad_v2_1_0
@@_paso.sql 2026-12-14_parametros_y_bandeja
@@_paso.sql 2026-12-15_auditoria_solo_insercion
@@_paso.sql 2026-12-15_bandeja_utc
@@_paso.sql 2026-12-15_campos_obligatorios
@@_paso.sql 2026-12-15_garantia_respaldada
@@_paso.sql 2026-12-15_reporte_diario
-- Solo recrea las vistas, y las vigentes necesitan columnas posteriores: se cargan una vez, en el paso 2
@@_anotar.sql 2026-12-16_pd_no_determinada
@@_paso.sql 2026-12-19_bloqueo_acceso
@@_paso.sql 2026-12-26_biometria_webauthn_dactilar
@@_paso.sql 2026-12-28_comportamiento_no_informado
@@_paso.sql 2026-12-28_sin_hash_dactilar
@@_paso.sql 2026-12-29_validaciones_datos_y_cobranza
@@_paso.sql 2026-12-30_operaciones_core_y_sesion
@@_paso.sql 2026-12-31_cartera_avisos_y_decision
@@_paso.sql 2027-01-01_accesos_y_datos_personales

-- 2. Paquete y vistas vigentes (se cargan siempre: son repetibles)
PROMPT == Paquete y vistas vigentes
@03_pkg_credito.sql
@04_vistas.sql
SET DEFINE ON
EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, compile_all => FALSE)

-- 3. Permisos, versión y endurecimiento. Se registran al final: core-api no arranca contra una migración a medias
@@2027-01-02_permisos_y_version.sql
@@2027-01-03_endurecimiento.sql

PROMPT == Validaciones
@@2026-12-14_parametros_y_bandeja_validacion.sql
@@2026-12-14_sad_v2_1_0_validacion.sql
@@2026-12-15_auditoria_solo_insercion_validacion.sql
@@2026-12-15_bandeja_utc_validacion.sql
@@2026-12-15_campos_obligatorios_validacion.sql
@@2026-12-15_garantia_respaldada_validacion.sql
@@2026-12-15_reporte_diario_validacion.sql
@@2026-12-16_pd_no_determinada_validacion.sql
@@2026-12-19_bloqueo_acceso_validacion.sql
@@2026-12-26_biometria_webauthn_dactilar_validacion.sql
@@2026-12-28_comportamiento_no_informado_validacion.sql
@@2026-12-28_sin_hash_dactilar_validacion.sql
@@2026-12-29_validaciones_datos_y_cobranza_validacion.sql
@@2026-12-30_operaciones_core_y_sesion_validacion.sql
@@2026-12-31_cartera_avisos_y_decision_validacion.sql
@@2027-01-01_accesos_y_datos_personales_validacion.sql
@@2027-01-02_permisos_y_version_validacion.sql
@@2027-01-03_endurecimiento_validacion.sql
SET DEFINE ON
@@_anotar.sql 2027-01-02_permisos_y_version
@@_anotar.sql 2027-01-03_endurecimiento
PROMPT Esquema en la versión 2027-01-03_endurecimiento.
