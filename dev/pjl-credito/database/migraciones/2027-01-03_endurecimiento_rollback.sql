-- =====================================================================
--  Reversión de 2027-01-03_endurecimiento.sql. No borra datos: se detiene (ORA-20961) si hay retiros de parámetros propuestos
--  o constancias de aviso a terceros. TB_AUDITORIA.ID_CORRELACION se conserva: es parte de la bitácora y la versión anterior
--  la admite vacía. Orden: 1) core-api anterior, 2) 03_pkg_credito.sql y 04_vistas.sql de la versión anterior, 3) este archivo.
--  Idempotente. Úsela con: @migraciones/revertir.sql 2027-01-03_endurecimiento
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE vacio (p_objeto VARCHAR2, p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN
      EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM ' || p_tabla || ' WHERE ' || p_columna || ' IS NOT NULL' INTO n;
      IF n > 0 THEN RAISE_APPLICATION_ERROR(-20961, n || ' ' || p_objeto || ': la versión anterior no los admite.'); END IF;
    END IF;
  END;
  PROCEDURE quitar (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna; END IF;
  END;
  PROCEDURE quitar_restriccion (p_nombre VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_constraints WHERE table_name = 'PAR_VALOR' AND constraint_name = p_nombre;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE par_valor DROP CONSTRAINT ' || p_nombre; END IF;
  END;
  PROCEDURE quitar_indice (p_nombre VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = p_nombre;
    IF n = 1 THEN EXECUTE IMMEDIATE 'DROP INDEX ' || p_nombre; END IF;
  END;
BEGIN
  vacio('retiros de parámetros', 'PAR_VALOR', 'RETIRO_PROPUESTO_POR');
  vacio('constancias de aviso a terceros', 'TB_SOLICITUD_CREDITO', 'AVISO_TERCEROS');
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
  ELSE
    v_usuario := SUBSTR(NVL(:NEW.aprobado_por, :NEW.propuesto_por), 1, 40);
    v_accion := 'PARAMETRO_' || :NEW.estado;
  END IF;
  INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle, ip_origen)
  VALUES (v_usuario, v_accion, 'PAR_VALOR', TO_CHAR(:NEW.id_valor),
          SUBSTR(:NEW.codigo || ' v' || :NEW.version || ' = ' || TO_CHAR(:NEW.valor, 'TM9', 'NLS_NUMERIC_CHARACTERS=''.,''') ||
                 ' (' || :NEW.origen || ', producto ' || NVL(TO_CHAR(:NEW.id_producto), 'todos') || ', desde ' ||
                 TO_CHAR(:NEW.vigente_desde, 'YYYY-MM-DD') || NVL2(:NEW.vigente_hasta, ' hasta ' || TO_CHAR(:NEW.vigente_hasta, 'YYYY-MM-DD'), '') ||
                 ') ' || :NEW.motivo, 1, 1000),
          SYS_CONTEXT('USERENV', 'IP_ADDRESS'));
END;~';
  quitar_restriccion('CK_PAR_VALOR_RETIRO_4OJOS');
  quitar_restriccion('CK_PAR_VALOR_RETIRO_ESTADO');
  quitar('TB_SOLICITUD_CREDITO', 'AVISO_TERCEROS');
  quitar('PAR_VALOR', 'RETIRO_PROPUESTO_POR');
  quitar('PAR_VALOR', 'FECHA_RETIRO_PROPUESTO');
  quitar('PAR_VALOR', 'MOTIVO_RETIRO');
  quitar('PAR_VALOR', 'RETIRO_RESUELTO_POR');
  quitar_indice('UK_PAGO_REFERENCIA');
  quitar_indice('IX_AUDITORIA_ENTIDAD');
  DBMS_UTILITY.COMPILE_SCHEMA(schema => USER, compile_all => FALSE);
END;
/
PROMPT Reversión 2027-01-03 aplicada.
