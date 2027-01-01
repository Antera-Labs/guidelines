-- =====================================================================
--  2027-01-01 · Accesos y datos personales
--  1) tb_usuario: cédula del personal, alias, enlace con el proveedor de identidad y cuenta de emergencia; 2) solicitudes SUSPENDIDA;
--  3) tb_pago: clave y comprobante únicos; 4) una sola autorización vigente por socio, con la huella de su texto;
--  5) LOP_TEXTO, LOP_PEDIDO, LOP_SUPRESION, LOP_ARCHIVO_BORRAR, COB_RECAUDO y SOC_CAMBIO_CONTACTO; 6) la copia de usuarios pierde el hash de la clave.
--  No elimina expedientes ni revoca autorizaciones: de las repetidas deja vigente la más reciente. Idempotente.
--  En ventana de mantenimiento, con el core-api anterior detenido: no conoce la regla de una sola autorización vigente ni el
--  texto nuevo. Aplíquela antes del core-api nuevo. Después: 03_pkg_credito.sql, 04_vistas.sql y la validación.
--  Reversión: 2027-01-01_accesos_y_datos_personales_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
DECLARE
  n NUMBER;
  PROCEDURE columna (p_tabla VARCHAR2, p_columna VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD (' || p_definicion || ')'; END IF;
  END;
  PROCEDURE regla (p_tabla VARCHAR2, p_nombre VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD CONSTRAINT ' || p_definicion; END IF;
  END;
  PROCEDURE indice (p_nombre VARCHAR2, p_ddl VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE p_ddl; END IF;
  END;
  PROCEDURE tabla (p_nombre VARCHAR2, p_ddl VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE p_ddl; END IF;
  END;
  -- Cambia la lista de valores de una regla existente, solo si aún no incluye el valor nuevo
  PROCEDURE ampliar (p_tabla VARCHAR2, p_nombre VARCHAR2, p_valor VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = p_nombre AND search_condition_vc LIKE '%''' || p_valor || '''%';
    IF n > 0 THEN RETURN; END IF;
    SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = p_nombre;
    IF n > 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP CONSTRAINT ' || p_nombre; END IF;
    EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD CONSTRAINT ' || p_nombre || ' CHECK (' || p_definicion || ')';
  END;
BEGIN
  columna('TB_USUARIO', 'CEDULA', q'~cedula VARCHAR2(10)~');
  columna('TB_USUARIO', 'SUB_IDP', q'~sub_idp VARCHAR2(255)~');
  columna('TB_USUARIO', 'ALIAS', q'~alias VARCHAR2(40)~');
  columna('TB_USUARIO', 'EMERGENCIA', q'~emergencia CHAR(1) DEFAULT 'N' NOT NULL~');
  columna('TB_SOLICITUD_CREDITO', 'ESTADO_PREVIO', q'~estado_previo VARCHAR2(15)~');
  columna('TB_PAGO', 'CLAVE_IDEMPOTENCIA', q'~clave_idempotencia VARCHAR2(80)~');
  columna('TB_PAGO', 'COMPROBANTE', q'~comprobante VARCHAR2(40)~');
  columna('TB_CONSENTIMIENTO_LOPDP', 'FIRMADO_EN', q'~firmado_en VARCHAR2(40)~');
  columna('TB_CONSENTIMIENTO_LOPDP', 'HUELLA_TEXTO', q'~huella_texto CHAR(64)~');
  columna('TB_CONSENTIMIENTO_LOPDP', 'REEMPLAZADO', q'~reemplazado CHAR(1) DEFAULT 'N' NOT NULL~');
  columna('INT_RETO_WEBAUTHN', 'OPERACION', q'~operacion VARCHAR2(200)~');
  ampliar('TB_SOLICITUD_CREDITO', 'CK_SOL_ESTADO', 'SUSPENDIDA', q'~estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','ACREDITANDO','RECHAZADA','DESEMBOLSADA','DESISTIDA','ANULADA','SUSPENDIDA')~');
  ampliar('INT_AVISO', 'CK_INT_AVISO_TIPO', 'PEDIDO', q'~tipo IN ('INGRESO','PAGO','DESEMBOLSO','CLAVE','CONTACTO','AUTORIZACION','PEDIDO')~');
  regla('TB_USUARIO', 'CK_USUARIO_EMERGENCIA', q'~ck_usuario_emergencia CHECK (emergencia IN ('S','N'))~');
  regla('TB_USUARIO', 'CK_USUARIO_CEDULA', q'~ck_usuario_cedula CHECK (cedula IS NULL OR REGEXP_LIKE(cedula, '^[0-9]{10}$'))~');
  regla('TB_SOLICITUD_CREDITO', 'CK_SOL_SUSPENDIDA', q'~ck_sol_suspendida CHECK ((estado = 'SUSPENDIDA' AND estado_previo IS NOT NULL) OR (estado <> 'SUSPENDIDA' AND estado_previo IS NULL))~');
  regla('TB_CONSENTIMIENTO_LOPDP', 'CK_CONSENT_REEMPLAZADO', q'~ck_consent_reemplazado CHECK (reemplazado IN ('S','N'))~');
  -- El índice de la operación de origen también cuenta las suspendidas
  SELECT COUNT(*) INTO n FROM user_ind_expressions WHERE index_name = 'UK_SOL_ORIGEN_EN_CURSO';
  IF n > 0 THEN
    FOR x IN (SELECT column_expression FROM user_ind_expressions WHERE index_name = 'UK_SOL_ORIGEN_EN_CURSO') LOOP
      IF INSTR(x.column_expression, 'SUSPENDIDA') = 0 THEN EXECUTE IMMEDIATE 'DROP INDEX uk_sol_origen_en_curso'; END IF;
    END LOOP;
  END IF;
  indice('UK_SOL_ORIGEN_EN_CURSO', q'~CREATE UNIQUE INDEX uk_sol_origen_en_curso ON tb_solicitud_credito (CASE WHEN estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','ACREDITANDO','SUSPENDIDA') THEN id_credito_origen END)~');
  -- Queda una autorización por socio: la más reciente. Las demás se marcan reemplazadas, no revocadas
  EXECUTE IMMEDIATE q'~UPDATE tb_consentimiento_lopdp c SET reemplazado = 'S'
   WHERE revocado = 'N' AND reemplazado = 'N'
     AND EXISTS (SELECT 1 FROM tb_consentimiento_lopdp o WHERE o.id_socio = c.id_socio AND o.revocado = 'N' AND o.reemplazado = 'N'
                    AND (o.fecha_otorgamiento > c.fecha_otorgamiento OR (o.fecha_otorgamiento = c.fecha_otorgamiento AND o.id_consentimiento > c.id_consentimiento)))~';
  COMMIT;
  tabla('LOP_TEXTO', q'~CREATE TABLE lop_texto (
  tipo              VARCHAR2(12)   NOT NULL CONSTRAINT ck_lop_texto_tipo CHECK (tipo IN ('AUTORIZACION','AVISO')),
  version           VARCHAR2(10)   NOT NULL,
  contenido         VARCHAR2(4000) NOT NULL,
  huella            CHAR(64)       NOT NULL,            -- SHA-256 del contenido en UTF-8
  publicado         TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  CONSTRAINT pk_lop_texto PRIMARY KEY (tipo, version)
)~');
  tabla('LOP_PEDIDO', q'~CREATE TABLE lop_pedido (
  id_pedido         NUMBER         GENERATED BY DEFAULT AS IDENTITY CONSTRAINT pk_lop_pedido PRIMARY KEY,
  id_socio          NUMBER         NOT NULL CONSTRAINT fk_lop_pedido_socio REFERENCES tb_socio,
  tipo              VARCHAR2(13)   NOT NULL CONSTRAINT ck_lop_pedido_tipo CHECK (tipo IN ('ACCESO','RECTIFICACION','ELIMINACION','OPOSICION','PORTABILIDAD','IMPUGNACION')),
  id_solicitud      NUMBER         CONSTRAINT fk_lop_pedido_solicitud REFERENCES tb_solicitud_credito,
  motivo            VARCHAR2(1000),
  estado            VARCHAR2(10)   DEFAULT 'RECIBIDO' NOT NULL CONSTRAINT ck_lop_pedido_estado CHECK (estado IN ('RECIBIDO','RESUELTO')),
  fecha_pedido      TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  fecha_limite      DATE           NOT NULL,
  canal             VARCHAR2(10)   DEFAULT 'MOVIL' NOT NULL CONSTRAINT ck_lop_pedido_canal CHECK (canal IN ('MOVIL','AGENCIA')),
  registrado_por    VARCHAR2(40)   NOT NULL,
  respaldo          VARCHAR2(120),                      -- referencia del formulario firmado, si se pide en agencia
  resultado         VARCHAR2(10)   CONSTRAINT ck_lop_pedido_result CHECK (resultado IN ('ACEPTADO','NEGADO')),
  respuesta         VARCHAR2(1000),
  id_usuario        NUMBER         CONSTRAINT fk_lop_pedido_usuario REFERENCES tb_usuario,
  respondido_por    VARCHAR2(40),
  fecha_respuesta   TIMESTAMP,
  CONSTRAINT ck_lop_pedido_impugna CHECK ((tipo = 'IMPUGNACION' AND id_solicitud IS NOT NULL AND motivo IS NOT NULL)
    OR (tipo <> 'IMPUGNACION' AND id_solicitud IS NULL)),
  CONSTRAINT ck_lop_pedido_motivo CHECK (tipo NOT IN ('RECTIFICACION','OPOSICION') OR motivo IS NOT NULL),
  CONSTRAINT ck_lop_pedido_agencia CHECK (canal = 'MOVIL' OR respaldo IS NOT NULL),
  CONSTRAINT ck_lop_pedido_respuesta CHECK ((estado = 'RECIBIDO' AND resultado IS NULL AND respuesta IS NULL)
    OR (estado = 'RESUELTO' AND resultado IS NOT NULL AND respuesta IS NOT NULL AND respondido_por IS NOT NULL AND fecha_respuesta IS NOT NULL))
)~');
  tabla('LOP_SUPRESION', q'~CREATE TABLE lop_supresion (
  id_solicitud      NUMBER         CONSTRAINT pk_lop_supresion PRIMARY KEY CONSTRAINT fk_lop_supresion_sol REFERENCES tb_solicitud_credito,
  causa             VARCHAR2(10)   NOT NULL CONSTRAINT ck_lop_supresion_causa CHECK (causa IN ('PLAZO','PEDIDO')),
  id_pedido         NUMBER         CONSTRAINT fk_lop_supresion_pedido REFERENCES lop_pedido,
  politica          VARCHAR2(80)   NOT NULL,            -- valor y versión del parámetro que la autorizó
  filas             NUMBER(5)      NOT NULL,
  archivos          NUMBER(5)      NOT NULL,
  fecha             TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  CONSTRAINT ck_lop_supresion_pedido CHECK ((causa = 'PEDIDO' AND id_pedido IS NOT NULL) OR (causa = 'PLAZO' AND id_pedido IS NULL))
)~');
  tabla('LOP_ARCHIVO_BORRAR', q'~CREATE TABLE lop_archivo_borrar (                        -- archivos de expedientes eliminados que siguen en la nube
  uri               VARCHAR2(400)  CONSTRAINT pk_lop_archivo PRIMARY KEY,
  id_solicitud      NUMBER         NOT NULL CONSTRAINT fk_lop_archivo_sol REFERENCES tb_solicitud_credito,
  creado            TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  ultimo_intento    TIMESTAMP
)~');
  tabla('COB_RECAUDO', q'~CREATE TABLE cob_recaudo (
  id_recaudo        NUMBER         GENERATED BY DEFAULT AS IDENTITY CONSTRAINT pk_cob_recaudo PRIMARY KEY,
  id_credito        NUMBER         NOT NULL CONSTRAINT fk_cob_recaudo_credito REFERENCES tb_credito,
  monto             NUMBER(12,2)   NOT NULL CONSTRAINT ck_cob_recaudo_monto CHECK (monto > 0),
  comprobante       VARCHAR2(40)   NOT NULL,
  estado            VARCHAR2(10)   DEFAULT 'PROPUESTO' NOT NULL CONSTRAINT ck_cob_recaudo_estado CHECK (estado IN ('PROPUESTO','CONFIRMADO','RECHAZADO')),
  propuesto_por     NUMBER         NOT NULL CONSTRAINT fk_cob_recaudo_propone REFERENCES tb_usuario,
  fecha             TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  resuelto_por      NUMBER         CONSTRAINT fk_cob_recaudo_resuelve REFERENCES tb_usuario,
  fecha_resolucion  TIMESTAMP,
  motivo            VARCHAR2(300),
  id_pago           NUMBER         CONSTRAINT fk_cob_recaudo_pago REFERENCES tb_pago,
  CONSTRAINT ck_cob_recaudo_resuelto CHECK ((estado = 'PROPUESTO' AND resuelto_por IS NULL AND id_pago IS NULL)
    OR (estado = 'CONFIRMADO' AND resuelto_por IS NOT NULL AND resuelto_por <> propuesto_por AND id_pago IS NOT NULL)
    OR (estado = 'RECHAZADO' AND resuelto_por IS NOT NULL AND resuelto_por <> propuesto_por AND motivo IS NOT NULL AND id_pago IS NULL))
)~');
  tabla('SOC_CAMBIO_CONTACTO', q'~CREATE TABLE soc_cambio_contacto (
  id_cambio         NUMBER         GENERATED BY DEFAULT AS IDENTITY CONSTRAINT pk_soc_cambio PRIMARY KEY,
  id_socio          NUMBER         NOT NULL CONSTRAINT fk_soc_cambio_socio REFERENCES tb_socio,
  correo            VARCHAR2(120),
  celular           VARCHAR2(15),
  hash_codigo       CHAR(64)       NOT NULL,            -- el código solo lo conoce el socio
  intentos          NUMBER(2)      DEFAULT 0 NOT NULL CONSTRAINT ck_soc_cambio_intentos CHECK (intentos >= 0),
  estado            VARCHAR2(10)   DEFAULT 'PENDIENTE' NOT NULL CONSTRAINT ck_soc_cambio_estado CHECK (estado IN ('PENDIENTE','CONFIRMADO','ANULADO')),
  pedido_por        VARCHAR2(40)   NOT NULL,
  ip_origen         VARCHAR2(45),
  creado            TIMESTAMP      DEFAULT LOCALTIMESTAMP NOT NULL,
  expira            TIMESTAMP      NOT NULL,
  resuelto          TIMESTAMP,
  CONSTRAINT ck_soc_cambio_dato CHECK (correo IS NOT NULL OR celular IS NOT NULL)
)~');
  indice('UK_LOP_PEDIDO_ABIERTO', q'~CREATE UNIQUE INDEX uk_lop_pedido_abierto ON lop_pedido (CASE WHEN tipo <> 'IMPUGNACION' AND estado = 'RECIBIDO' THEN id_socio END, CASE WHEN tipo <> 'IMPUGNACION' AND estado = 'RECIBIDO' THEN tipo END)~');
  indice('UK_LOP_PEDIDO_IMPUGNA', q'~CREATE UNIQUE INDEX uk_lop_pedido_impugna ON lop_pedido (CASE WHEN tipo = 'IMPUGNACION' THEN id_solicitud END)~');
  indice('IX_LOP_PEDIDO_SOCIO', q'~CREATE INDEX ix_lop_pedido_socio ON lop_pedido (id_socio, fecha_pedido)~');
  indice('UK_COB_RECAUDO_COMPROBANTE', q'~CREATE UNIQUE INDEX uk_cob_recaudo_comprobante ON cob_recaudo (CASE WHEN estado <> 'RECHAZADO' THEN comprobante END)~');
  indice('IX_COB_RECAUDO_CREDITO', q'~CREATE INDEX ix_cob_recaudo_credito ON cob_recaudo (id_credito, estado)~');
  indice('UK_SOC_CAMBIO_PENDIENTE', q'~CREATE UNIQUE INDEX uk_soc_cambio_pendiente ON soc_cambio_contacto (CASE WHEN estado = 'PENDIENTE' THEN id_socio END)~');
  indice('UK_USUARIO_SUB_IDP', q'~CREATE UNIQUE INDEX uk_usuario_sub_idp ON tb_usuario (sub_idp)~');
  indice('UK_USUARIO_ALIAS', q'~CREATE UNIQUE INDEX uk_usuario_alias ON tb_usuario (LOWER(alias))~');
  indice('UK_PAGO_CLAVE', q'~CREATE UNIQUE INDEX uk_pago_clave ON tb_pago (clave_idempotencia)~');
  indice('UK_PAGO_COMPROBANTE', q'~CREATE UNIQUE INDEX uk_pago_comprobante ON tb_pago (comprobante)~');
  indice('UK_CONSENT_VIGENTE', q'~CREATE UNIQUE INDEX uk_consent_vigente ON tb_consentimiento_lopdp (CASE WHEN revocado = 'N' AND reemplazado = 'N' THEN id_socio END)~');
  -- Una copia de respaldo no necesita el hash de la clave
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'BK_V210_USUARIO' AND column_name = 'CLAVE_HASH';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE bk_v210_usuario DROP COLUMN clave_hash'; END IF;
  EXECUTE IMMEDIATE q'~CREATE OR REPLACE TRIGGER trg_lop_pedido
BEFORE INSERT OR UPDATE OR DELETE ON lop_pedido FOR EACH ROW
DECLARE
  v_usuario  tb_auditoria.usuario%TYPE;
BEGIN
  IF DELETING THEN
    RAISE_APPLICATION_ERROR(-20720, 'Un pedido del titular no se borra: es la constancia de su trámite.');
  END IF;
  IF UPDATING AND :OLD.estado = 'RESUELTO' THEN
    RAISE_APPLICATION_ERROR(-20721, 'El pedido ya fue respondido y no se modifica.');
  END IF;
  IF UPDATING AND (:NEW.id_pedido <> :OLD.id_pedido OR :NEW.id_socio <> :OLD.id_socio OR :NEW.tipo <> :OLD.tipo OR NVL(:NEW.id_solicitud, -1) <> NVL(:OLD.id_solicitud, -1)
                   OR :NEW.motivo <> :OLD.motivo OR (:NEW.motivo IS NULL AND :OLD.motivo IS NOT NULL) OR (:NEW.motivo IS NOT NULL AND :OLD.motivo IS NULL)
                   OR :NEW.fecha_limite <> :OLD.fecha_limite OR :NEW.canal <> :OLD.canal OR :NEW.registrado_por <> :OLD.registrado_por
                   OR NVL(:NEW.respaldo, '-') <> NVL(:OLD.respaldo, '-') OR :NEW.fecha_pedido <> :OLD.fecha_pedido) THEN
    RAISE_APPLICATION_ERROR(-20722, 'Lo que pidió el titular no se modifica: solo se registra la respuesta.');
  END IF;
  v_usuario := CASE WHEN INSERTING THEN :NEW.registrado_por ELSE NVL(:NEW.respondido_por, 'sistema') END;
  -- Sin cédula ni texto libre: tb_auditoria no se puede corregir después
  INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle, ip_origen)
  VALUES (v_usuario,
          'PEDIDO_TITULAR_' || :NEW.estado, 'LOP_PEDIDO', TO_CHAR(:NEW.id_pedido),
          :NEW.tipo || NVL2(:NEW.id_solicitud, ' de la solicitud ' || :NEW.id_solicitud, '') || NVL2(:NEW.resultado, ': ' || :NEW.resultado, ''),
          SYS_CONTEXT('USERENV', 'IP_ADDRESS'));
END;~';
  EXECUTE IMMEDIATE q'~CREATE OR REPLACE TRIGGER trg_lop_supresion
BEFORE UPDATE OR DELETE ON lop_supresion FOR EACH ROW
BEGIN
  RAISE_APPLICATION_ERROR(-20723, 'La constancia de una eliminación no se modifica ni se borra.');
END;~';
  EXECUTE IMMEDIATE q'~CREATE OR REPLACE TRIGGER trg_lop_texto
BEFORE UPDATE OR DELETE ON lop_texto FOR EACH ROW
BEGIN
  RAISE_APPLICATION_ERROR(-20724, 'Un texto publicado no se modifica ni se borra: publique otra versión.');
END;~';
  INSERT INTO par_definicion SELECT 'CONSERVACION_SIN_CREDITO_MESES', 'Meses que se conserva el expediente de una solicitud cerrada sin crédito antes de eliminar sus datos personales',
    'meses desde el cierre', 1, 600, 'GLOBAL', 'N', 'No se elimina ningún dato, ni por plazo ni por pedido del titular.', 'Legal'
    FROM dual WHERE NOT EXISTS (SELECT 1 FROM par_definicion WHERE codigo = 'CONSERVACION_SIN_CREDITO_MESES');
  EXECUTE IMMEDIATE q'~INSERT INTO lop_texto (tipo, version, contenido, huella)
  SELECT 'AUTORIZACION', '2026.2', c, LOWER(RAWTOHEX(STANDARD_HASH(c, 'SHA256'))) FROM (SELECT 'Autorizo de manera expresa a la Cooperativa de Ahorro y Crédito «Padre Julián Lorente Ltda.» para que consulte mi información en la central de riesgo y en el buró de crédito, mientras esta autorización esté vigente, con el fin de evaluar mis solicitudes y dar seguimiento a mis créditos.' || CHR(10) || CHR(10) ||
    'En cumplimiento de la Ley Orgánica de Protección de Datos Personales, autorizo el tratamiento de mis datos de identidad, contacto, actividad económica, crediticios y transaccionales. La evaluación usa un cálculo automático; puedo pedir que una persona revise el resultado.' || CHR(10) || CHR(10) ||
    'Vigencia: 24 meses. Puedo revocarla cuando quiera desde la app o en una agencia. Si la revoco, mis solicitudes en trámite quedan suspendidas, sin que eso cuente como un rechazo.' AS c FROM dual)
   WHERE NOT EXISTS (SELECT 1 FROM lop_texto WHERE tipo = 'AUTORIZACION' AND version = '2026.2')~';
  EXECUTE IMMEDIATE q'~INSERT INTO lop_texto (tipo, version, contenido, huella)
  SELECT 'AVISO', '2026.2', c, LOWER(RAWTOHEX(STANDARD_HASH(c, 'SHA256'))) FROM (SELECT 'Responsable: Cooperativa de Ahorro y Crédito «Padre Julián Lorente Ltda.».' || CHR(10) || CHR(10) ||
    'Para qué usamos tus datos: identificarte, evaluar tus solicitudes de crédito, administrar tus créditos y cumplir las obligaciones legales de la cooperativa.' || CHR(10) || CHR(10) ||
    'Qué datos usamos: identidad, contacto, actividad económica, situación financiera, los documentos que cargas y tu información en el buró y la central de riesgo. La verificación con huella o rostro ocurre en tu teléfono: no recibimos ni guardamos tu biometría.' || CHR(10) || CHR(10) ||
    'Decisiones automáticas: un cálculo propone el resultado de tu solicitud. Puedes pedir que una persona lo revise.' || CHR(10) || CHR(10) ||
    'Tus derechos: acceder a tus datos, corregirlos, eliminarlos, oponerte a su uso, recibir una copia y revocar tu autorización. Pídelo desde tu perfil en la app o en cualquier agencia; respondemos en un plazo de 15 días.' || CHR(10) || CHR(10) ||
    'Este texto es provisional hasta que la cooperativa apruebe el definitivo.' AS c FROM dual)
   WHERE NOT EXISTS (SELECT 1 FROM lop_texto WHERE tipo = 'AVISO' AND version = '2026.2')~';
  COMMIT;
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);   -- el DDL invalida las vistas y el paquete que dependen
END;
/
PROMPT Migración 2027-01-01 aplicada: accesos y datos personales. Ejecute 03_pkg_credito.sql, 04_vistas.sql y la validación.
