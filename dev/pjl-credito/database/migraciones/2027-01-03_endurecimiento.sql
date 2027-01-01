-- =====================================================================
--  2027-01-03 · Endurecimiento de pagos, auditoría y parámetros
--  1) TB_PAGO: una referencia no se repite en el mismo crédito; 2) TB_AUDITORIA: petición de origen e índice por entidad;
--  3) PAR_VALOR: el retiro de un parámetro lo propone una persona y lo resuelve otra; 4) TB_SOLICITUD_CREDITO: constancia
--  del aviso a terceros. Antes de cambiar nada se detiene (ORA-20960) si hay referencias de pago repetidas o si la base no
--  usa AL32UTF8. No modifica ni borra datos. Idempotente: si se corta, se ejecuta otra vez.
--  Después: 2027-01-03_endurecimiento_validacion.sql · Reversión: …_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER SESSION SET NLS_LENGTH_SEMANTICS = CHAR;
DECLARE
  n       NUMBER;
  v_texto VARCHAR2(4000);
  PROCEDURE columna (p_tabla VARCHAR2, p_columna VARCHAR2, p_definicion VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD (' || p_definicion || ')'; END IF;
  END;
  PROCEDURE restriccion (p_tabla VARCHAR2, p_nombre VARCHAR2, p_regla VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE table_name = p_tabla AND constraint_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' ADD CONSTRAINT ' || p_nombre || ' ' || p_regla; END IF;
  END;
  PROCEDURE indice (p_nombre VARCHAR2, p_sentencia VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = p_nombre;
    IF n = 0 THEN EXECUTE IMMEDIATE p_sentencia; END IF;
  END;
BEGIN
  -- Las huellas de los textos legales son SHA-256 en UTF-8: otro juego de caracteres daría huellas distintas
  SELECT value INTO v_texto FROM nls_database_parameters WHERE parameter = 'NLS_CHARACTERSET';
  IF v_texto <> 'AL32UTF8' THEN
    RAISE_APPLICATION_ERROR(-20960, 'La base usa ' || v_texto || ' y el sistema necesita AL32UTF8. Migre el juego de caracteres antes de continuar.');
  END IF;
  SELECT COUNT(*), SUBSTR(LISTAGG('crédito ' || id_credito || ' referencia ' || referencia || ' (' || veces || ')', '; ' ON OVERFLOW TRUNCATE)
                          WITHIN GROUP (ORDER BY id_credito, referencia), 1, 1000)
    INTO n, v_texto
    FROM (SELECT id_credito, referencia, COUNT(*) AS veces FROM tb_pago WHERE referencia IS NOT NULL
           GROUP BY id_credito, referencia HAVING COUNT(*) > 1);
  IF n > 0 THEN
    RAISE_APPLICATION_ERROR(-20960, 'Hay ' || n || ' referencias de pago repetidas en el mismo crédito. Revise con Contabilidad si son cobros ' ||
                            'duplicados y corríjalos; no se cambió nada: ' || v_texto);
  END IF;
  columna('TB_AUDITORIA', 'ID_CORRELACION', 'id_correlacion VARCHAR2(64)');
  columna('TB_SOLICITUD_CREDITO', 'AVISO_TERCEROS', 'aviso_terceros TIMESTAMP');
  columna('PAR_VALOR', 'RETIRO_PROPUESTO_POR', 'retiro_propuesto_por VARCHAR2(40)');
  columna('PAR_VALOR', 'FECHA_RETIRO_PROPUESTO', 'fecha_retiro_propuesto TIMESTAMP');
  columna('PAR_VALOR', 'MOTIVO_RETIRO', 'motivo_retiro VARCHAR2(200)');
  columna('PAR_VALOR', 'RETIRO_RESUELTO_POR', 'retiro_resuelto_por VARCHAR2(40)');
  restriccion('PAR_VALOR', 'CK_PAR_VALOR_RETIRO_4OJOS', 'CHECK (retiro_resuelto_por IS NULL OR (retiro_propuesto_por IS NOT NULL AND retiro_resuelto_por <> retiro_propuesto_por))');
  restriccion('PAR_VALOR', 'CK_PAR_VALOR_RETIRO_ESTADO', q'[CHECK (retiro_propuesto_por IS NULL OR estado IN ('VIGENTE','RETIRADO'))]');
  indice('UK_PAGO_REFERENCIA', 'CREATE UNIQUE INDEX uk_pago_referencia ON tb_pago (CASE WHEN referencia IS NOT NULL THEN id_credito END, referencia)');
  indice('IX_AUDITORIA_ENTIDAD', 'CREATE INDEX ix_auditoria_entidad ON tb_auditoria (entidad, id_entidad, accion, fecha)');
  EXECUTE IMMEDIATE q'~CREATE OR REPLACE TRIGGER trg_par_valor
BEFORE INSERT OR UPDATE ON par_valor FOR EACH ROW
DECLARE
  v_def     par_definicion%ROWTYPE;
  v_usuario VARCHAR2(40);
  v_accion  VARCHAR2(60);
BEGIN
  SELECT * INTO v_def FROM par_definicion WHERE codigo = :NEW.codigo;
  IF :NEW.valor NOT BETWEEN v_def.minimo AND v_def.maximo THEN
    RAISE_APPLICATION_ERROR(-20710, 'El valor ' || :NEW.valor || ' de ' || :NEW.codigo || ' está fuera del rango válido [' ||
                            v_def.minimo || ', ' || v_def.maximo || '] ' || v_def.unidad || '.');
  END IF;
  IF v_def.ambito = 'PRODUCTO' AND :NEW.id_producto IS NULL THEN
    RAISE_APPLICATION_ERROR(-20711, 'El parámetro ' || :NEW.codigo || ' se define por producto.');
  END IF;
  IF UPDATING AND (:NEW.valor <> :OLD.valor OR :NEW.codigo <> :OLD.codigo OR :NEW.version <> :OLD.version
                   OR :NEW.origen <> :OLD.origen OR NVL(:NEW.id_producto, -1) <> NVL(:OLD.id_producto, -1)) THEN
    RAISE_APPLICATION_ERROR(-20712, 'Un valor registrado no se modifica: registre una versión nueva.');
  END IF;
  IF UPDATING AND :OLD.estado IN ('RECHAZADO','RETIRADO') AND :NEW.estado <> :OLD.estado THEN
    RAISE_APPLICATION_ERROR(-20713, 'Un valor ' || :OLD.estado || ' no cambia de estado.');
  END IF;
  IF INSERTING THEN
    v_usuario := SUBSTR(:NEW.propuesto_por, 1, 40);
    v_accion := 'PARAMETRO_PROPUESTO';
  ELSIF :NEW.retiro_propuesto_por IS NOT NULL AND :NEW.retiro_resuelto_por IS NULL AND :NEW.estado = 'VIGENTE'
        AND (:OLD.retiro_propuesto_por IS NULL OR :OLD.retiro_resuelto_por IS NOT NULL) THEN
    v_usuario := :NEW.retiro_propuesto_por;
    v_accion := 'PARAMETRO_RETIRO_PROPUESTO';
  ELSIF :NEW.retiro_resuelto_por IS NOT NULL AND :OLD.retiro_resuelto_por IS NULL THEN
    v_usuario := :NEW.retiro_resuelto_por;
    v_accion := CASE WHEN :NEW.estado = 'RETIRADO' THEN 'PARAMETRO_RETIRADO' ELSE 'PARAMETRO_RETIRO_RECHAZADO' END;
  ELSE
    v_usuario := SUBSTR(NVL(:NEW.aprobado_por, :NEW.propuesto_por), 1, 40);
    v_accion := 'PARAMETRO_' || :NEW.estado;
  END IF;
  -- PKG_CREDITO.MARCAR_ORIGEN deja la IP de la persona y su petición; con SQL directo queda la del cliente de la base
  INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle, ip_origen, id_correlacion)
  VALUES (v_usuario, v_accion, 'PAR_VALOR', TO_CHAR(:NEW.id_valor),
          SUBSTR(:NEW.codigo || ' v' || :NEW.version || ' = ' || TO_CHAR(:NEW.valor, 'TM9', 'NLS_NUMERIC_CHARACTERS=''.,''') ||
                 ' (' || :NEW.origen || ', producto ' || NVL(TO_CHAR(:NEW.id_producto), 'todos') || ', desde ' ||
                 TO_CHAR(:NEW.vigente_desde, 'YYYY-MM-DD') || NVL2(:NEW.vigente_hasta, ' hasta ' || TO_CHAR(:NEW.vigente_hasta, 'YYYY-MM-DD'), '') ||
                 ') ' || :NEW.motivo, 1, 1000),
          SUBSTR(NVL(SYS_CONTEXT('USERENV', 'CLIENT_IDENTIFIER'), SYS_CONTEXT('USERENV', 'IP_ADDRESS')), 1, 45),
          SYS_CONTEXT('USERENV', 'CLIENT_INFO'));
END;~';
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
  -- PKG_CREDITO.MARCAR_ORIGEN deja la IP de la persona y su petición; con SQL directo queda la del cliente de la base
  INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle, ip_origen, id_correlacion)
  VALUES (v_usuario,
          'PEDIDO_TITULAR_' || :NEW.estado, 'LOP_PEDIDO', TO_CHAR(:NEW.id_pedido),
          :NEW.tipo || NVL2(:NEW.id_solicitud, ' de la solicitud ' || :NEW.id_solicitud, '') || NVL2(:NEW.resultado, ': ' || :NEW.resultado, ''),
          SUBSTR(NVL(SYS_CONTEXT('USERENV', 'CLIENT_IDENTIFIER'), SYS_CONTEXT('USERENV', 'IP_ADDRESS')), 1, 45),
          SYS_CONTEXT('USERENV', 'CLIENT_INFO'));
END;~';
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);   -- el DDL invalida lo que depende de estas tablas
END;
/
PROMPT Migración 2027-01-03 aplicada: pagos, auditoría y parámetros. Ejecute la validación.
