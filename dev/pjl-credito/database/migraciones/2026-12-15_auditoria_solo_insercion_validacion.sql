-- =====================================================================
--  Validación de tb_auditoria de solo inserción. Falla (ORA-20900) si algo no cumple. No deja datos ni borra nada:
--  el TRUNCATE solo se intenta después de comprobar que su disparador existe y está habilitado.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n      NUMBER;
  antes  NUMBER;
  PROCEDURE exige (ok BOOLEAN, que VARCHAR2) IS
  BEGIN
    IF NOT ok THEN RAISE_APPLICATION_ERROR(-20900, 'Validación auditoría: ' || que); END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || que);
  END;
  FUNCTION codigo (sql_txt VARCHAR2) RETURN NUMBER IS
  BEGIN
    EXECUTE IMMEDIATE sql_txt;
    ROLLBACK;
    RETURN 0;
  EXCEPTION WHEN OTHERS THEN
    ROLLBACK;
    -- El error de un disparador DDL llega envuelto en ORA-04088: se busca el código propio en la pila completa.
    IF INSTR(DBMS_UTILITY.FORMAT_ERROR_STACK, 'ORA-20791') > 0 THEN RETURN -20791; END IF;
    RETURN SQLCODE;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_triggers
   WHERE trigger_name IN ('TRG_AUDITORIA_SOLO_INSERCION', 'TRG_AUDITORIA_SIN_TRUNCATE') AND status = 'ENABLED';
  exige(n = 2, 'los disparadores TRG_AUDITORIA_SOLO_INSERCION y TRG_AUDITORIA_SIN_TRUNCATE están habilitados');
  SELECT COUNT(*) INTO n FROM user_objects WHERE object_type = 'TRIGGER' AND status <> 'VALID'
   AND object_name IN ('TRG_AUDITORIA_SOLO_INSERCION', 'TRG_AUDITORIA_SIN_TRUNCATE');
  exige(n = 0, 'los disparadores compilan');
  SELECT COUNT(*) INTO antes FROM tb_auditoria;
  INSERT INTO tb_auditoria (usuario, accion, entidad, detalle) VALUES ('validacion', 'VALIDACION_AUDITORIA', 'TB_AUDITORIA', 'inserción permitida');
  ROLLBACK;
  exige(codigo(q'[UPDATE tb_auditoria SET detalle = 'alterado' WHERE ROWNUM = 1]') = -20790, 'UPDATE rechazado (ORA-20790)');
  exige(codigo(q'[DELETE FROM tb_auditoria WHERE ROWNUM = 1]') = -20790, 'DELETE rechazado (ORA-20790)');
  exige(codigo('TRUNCATE TABLE tb_auditoria') = -20791, 'TRUNCATE rechazado (ORA-20791 dentro de ORA-04088)');
  SELECT COUNT(*) INTO n FROM tb_auditoria;
  exige(n = antes, 'ningún registro cambió (' || n || ' filas)');
  DBMS_OUTPUT.PUT_LINE('Validación auditoría de solo inserción: OK');
END;
/
