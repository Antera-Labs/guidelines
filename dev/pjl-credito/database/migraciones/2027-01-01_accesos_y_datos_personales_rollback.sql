-- =====================================================================
--  Reversión de 2027-01-01_accesos_y_datos_personales.sql. No borra datos: se detiene (ORA-20932) si hay pedidos, constancias,
--  recaudos, archivos por borrar, cédulas del personal, cambios de contacto, solicitudes suspendidas, avisos nuevos o autorizaciones firmadas con el texto nuevo.
--  Orden: 1) core-api anterior, 2) 03_pkg_credito.sql y 04_vistas.sql de la versión anterior, 3) este archivo. Idempotente.
--  El hash de clave retirado de la copia no se repone.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE quitar (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna || ' CASCADE CONSTRAINTS'; END IF;
  END;
  PROCEDURE quitar_indice (p_nombre VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = p_nombre;
    IF n = 1 THEN EXECUTE IMMEDIATE 'DROP INDEX ' || p_nombre; END IF;
  END;
  -- Solo cuenta si la columna existe: la reversión se puede repetir
  PROCEDURE vacio (p_objeto VARCHAR2, p_tabla VARCHAR2, p_columna VARCHAR2, p_filtro VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN
      EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM ' || p_tabla || ' WHERE ' || p_filtro INTO n;
      IF n > 0 THEN RAISE_APPLICATION_ERROR(-20932, n || ' ' || p_objeto || ': la versión anterior no los admite.'); END IF;
    END IF;
  END;
BEGIN
  vacio('pedidos del titular', 'LOP_PEDIDO', 'ID_PEDIDO', '1 = 1');
  vacio('constancias de eliminación', 'LOP_SUPRESION', 'ID_SOLICITUD', '1 = 1');
  vacio('recaudos', 'COB_RECAUDO', 'ID_RECAUDO', '1 = 1');
  vacio('cambios de contacto', 'SOC_CAMBIO_CONTACTO', 'ID_CAMBIO', '1 = 1');
  vacio('solicitudes suspendidas', 'TB_SOLICITUD_CREDITO', 'ESTADO_PREVIO', 'estado_previo IS NOT NULL');
  vacio('archivos por borrar de la nube', 'LOP_ARCHIVO_BORRAR', 'URI', '1 = 1');
  vacio('pagos con clave', 'TB_PAGO', 'CLAVE_IDEMPOTENCIA', 'clave_idempotencia IS NOT NULL');
  vacio('pagos con comprobante', 'TB_PAGO', 'COMPROBANTE', 'comprobante IS NOT NULL');
  vacio('autorizaciones con el texto nuevo', 'TB_CONSENTIMIENTO_LOPDP', 'HUELLA_TEXTO', 'huella_texto IS NOT NULL');
  vacio('cuentas enlazadas al proveedor de identidad', 'TB_USUARIO', 'SUB_IDP', 'sub_idp IS NOT NULL');
  vacio('cuentas con alias', 'TB_USUARIO', 'ALIAS', 'alias IS NOT NULL');
  vacio('cuentas de emergencia', 'TB_USUARIO', 'EMERGENCIA', q'[emergencia = 'S']');
  vacio('cuentas con la cédula del personal', 'TB_USUARIO', 'CEDULA', 'cedula IS NOT NULL');
  vacio('avisos nuevos', 'INT_AVISO', 'ID_AVISO', q'[tipo IN ('CONTACTO','AUTORIZACION','PEDIDO')]');
  vacio('valores de la conservación', 'PAR_VALOR', 'CODIGO', q'[codigo = 'CONSERVACION_SIN_CREDITO_MESES']');
  DELETE FROM par_definicion WHERE codigo = 'CONSERVACION_SIN_CREDITO_MESES';
  COMMIT;
  FOR x IN (SELECT table_name FROM user_tables WHERE table_name IN ('LOP_ARCHIVO_BORRAR','LOP_SUPRESION','LOP_PEDIDO','LOP_TEXTO','COB_RECAUDO','SOC_CAMBIO_CONTACTO')
             ORDER BY CASE table_name WHEN 'LOP_SUPRESION' THEN 0 ELSE 1 END) LOOP
    EXECUTE IMMEDIATE 'DROP TABLE ' || x.table_name || ' PURGE';
  END LOOP;
  quitar_indice('UK_USUARIO_SUB_IDP');
  quitar_indice('UK_USUARIO_ALIAS');
  quitar_indice('UK_PAGO_CLAVE');
  quitar_indice('UK_PAGO_COMPROBANTE');
  quitar_indice('UK_CONSENT_VIGENTE');
  quitar('INT_RETO_WEBAUTHN', 'OPERACION');
  quitar('TB_CONSENTIMIENTO_LOPDP', 'REEMPLAZADO');
  quitar('TB_CONSENTIMIENTO_LOPDP', 'HUELLA_TEXTO');
  quitar('TB_CONSENTIMIENTO_LOPDP', 'FIRMADO_EN');
  quitar('TB_PAGO', 'COMPROBANTE');
  quitar('TB_PAGO', 'CLAVE_IDEMPOTENCIA');
  quitar('TB_SOLICITUD_CREDITO', 'ESTADO_PREVIO');
  quitar('TB_USUARIO', 'EMERGENCIA');
  quitar('TB_USUARIO', 'ALIAS');
  quitar('TB_USUARIO', 'SUB_IDP');
  quitar('TB_USUARIO', 'CEDULA');
  FOR x IN (SELECT constraint_name, table_name FROM user_constraints
             WHERE (constraint_name = 'CK_SOL_ESTADO' AND search_condition_vc LIKE '%SUSPENDIDA%') OR (constraint_name = 'CK_INT_AVISO_TIPO' AND search_condition_vc LIKE '%PEDIDO%')) LOOP
    EXECUTE IMMEDIATE 'ALTER TABLE ' || x.table_name || ' DROP CONSTRAINT ' || x.constraint_name;
  END LOOP;
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SOL_ESTADO';
  IF n = 0 THEN EXECUTE IMMEDIATE q'~ALTER TABLE tb_solicitud_credito ADD CONSTRAINT ck_sol_estado CHECK (estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','ACREDITANDO','RECHAZADA','DESEMBOLSADA','DESISTIDA','ANULADA'))~'; END IF;
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_INT_AVISO_TIPO';
  IF n = 0 THEN EXECUTE IMMEDIATE q'~ALTER TABLE int_aviso ADD CONSTRAINT ck_int_aviso_tipo CHECK (tipo IN ('INGRESO','PAGO','DESEMBOLSO','CLAVE'))~'; END IF;
  quitar_indice('UK_SOL_ORIGEN_EN_CURSO');
  EXECUTE IMMEDIATE q'~CREATE UNIQUE INDEX uk_sol_origen_en_curso ON tb_solicitud_credito (CASE WHEN estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','ACREDITANDO') THEN id_credito_origen END)~';
END;
/
PROMPT Reversión 2027-01-01 aplicada.
