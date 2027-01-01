-- =====================================================================
--  Validación de 2027-01-01_accesos_y_datos_personales.sql. Falla (ORA-20931) si falta un objeto o una regla. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE exige (p_esperado NUMBER, p_que VARCHAR2) IS
  BEGIN
    IF n <> p_esperado THEN RAISE_APPLICATION_ERROR(-20931, p_que || ': ' || n || ' de ' || p_esperado || '.'); END IF;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name = 'TB_USUARIO' AND column_name IN ('CEDULA','SUB_IDP','ALIAS','EMERGENCIA'))
      OR (table_name = 'TB_SOLICITUD_CREDITO' AND column_name IN ('ESTADO_PREVIO'))
      OR (table_name = 'TB_PAGO' AND column_name IN ('CLAVE_IDEMPOTENCIA','COMPROBANTE'))
      OR (table_name = 'TB_CONSENTIMIENTO_LOPDP' AND column_name IN ('FIRMADO_EN','HUELLA_TEXTO','REEMPLAZADO'))
      OR (table_name = 'INT_RETO_WEBAUTHN' AND column_name IN ('OPERACION'));
  exige(11, 'Columnas nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE status = 'ENABLED' AND validated = 'VALIDATED'
     AND constraint_name IN ('CK_COB_RECAUDO_ESTADO','CK_COB_RECAUDO_MONTO','CK_COB_RECAUDO_RESUELTO','CK_LOP_PEDIDO_AGENCIA','CK_LOP_PEDIDO_CANAL',
       'CK_LOP_PEDIDO_ESTADO','CK_LOP_PEDIDO_IMPUGNA','CK_LOP_PEDIDO_MOTIVO','CK_LOP_PEDIDO_RESPUESTA','CK_LOP_PEDIDO_RESULT',
       'CK_LOP_PEDIDO_TIPO','CK_LOP_SUPRESION_CAUSA','CK_LOP_SUPRESION_PEDIDO','CK_LOP_TEXTO_TIPO','CK_SOC_CAMBIO_DATO',
       'CK_SOC_CAMBIO_ESTADO','CK_SOC_CAMBIO_INTENTOS','FK_COB_RECAUDO_CREDITO','FK_COB_RECAUDO_PAGO','FK_COB_RECAUDO_PROPONE',
       'FK_COB_RECAUDO_RESUELVE','FK_LOP_PEDIDO_SOCIO','FK_LOP_PEDIDO_SOLICITUD','FK_LOP_PEDIDO_USUARIO','FK_LOP_SUPRESION_PEDIDO',
       'FK_LOP_SUPRESION_SOL','FK_SOC_CAMBIO_SOCIO','PK_COB_RECAUDO','PK_LOP_PEDIDO','PK_LOP_SUPRESION',
       'PK_LOP_TEXTO','PK_SOC_CAMBIO','PK_LOP_ARCHIVO','FK_LOP_ARCHIVO_SOL','CK_USUARIO_EMERGENCIA','CK_USUARIO_CEDULA',
       'CK_SOL_SUSPENDIDA','CK_CONSENT_REEMPLAZADO');
  exige(38, 'Restricciones nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE (constraint_name = 'CK_SOL_ESTADO' AND search_condition_vc LIKE '%SUSPENDIDA%') OR (constraint_name = 'CK_INT_AVISO_TIPO' AND search_condition_vc LIKE '%PEDIDO%');
  exige(2, 'Estados y avisos ampliados');
  SELECT COUNT(*) INTO n FROM user_indexes
   WHERE status = 'VALID' AND index_name IN ('UK_LOP_PEDIDO_ABIERTO','UK_LOP_PEDIDO_IMPUGNA','IX_LOP_PEDIDO_SOCIO','IX_COB_RECAUDO_CREDITO','UK_COB_RECAUDO_COMPROBANTE','UK_SOC_CAMBIO_PENDIENTE','UK_USUARIO_SUB_IDP','UK_USUARIO_ALIAS','UK_PAGO_CLAVE','UK_PAGO_COMPROBANTE','UK_CONSENT_VIGENTE','UK_SOL_ORIGEN_EN_CURSO');
  exige(12, 'Índices');
  SELECT COUNT(*) INTO n FROM user_triggers WHERE status = 'ENABLED' AND trigger_name IN ('TRG_LOP_PEDIDO','TRG_LOP_SUPRESION','TRG_LOP_TEXTO');
  exige(3, 'Disparadores');
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID' AND object_name IN ('TRG_LOP_PEDIDO','TRG_LOP_SUPRESION','TRG_LOP_TEXTO');
  exige(0, 'Disparadores inválidos');
  EXECUTE IMMEDIATE q'[SELECT COUNT(*) FROM lop_texto WHERE version = '2026.2' AND huella = LOWER(RAWTOHEX(STANDARD_HASH(contenido, 'SHA256')))]' INTO n;
  exige(2, 'Textos publicados con su huella');
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'BK_V210_USUARIO' AND column_name = 'CLAVE_HASH';
  exige(0, 'Copias con el hash de la clave');
  SELECT COUNT(*) INTO n FROM par_definicion WHERE codigo = 'CONSERVACION_SIN_CREDITO_MESES';
  exige(1, 'Definición de la conservación');
END;
/
PROMPT Validación accesos y datos personales: OK
