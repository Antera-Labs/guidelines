-- =====================================================================
--  Validación de INT_MENSAJE_SALIDA en UTC. Falla (ORA-20900) si no cumple. No deja datos.
--  Comprueba que una fila escrita desde una sesión en otra zona horaria queda vencida para el relevo.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  n   NUMBER;
  def VARCHAR2(200);
  PROCEDURE exige (ok BOOLEAN, que VARCHAR2) IS
  BEGIN
    IF NOT ok THEN RAISE_APPLICATION_ERROR(-20900, 'Validación bandeja UTC: ' || que); END IF;
    DBMS_OUTPUT.PUT_LINE('  OK ' || que);
  END;
BEGIN
  FOR c IN (SELECT column_name, data_default FROM user_tab_columns
             WHERE table_name = 'INT_MENSAJE_SALIDA' AND column_name IN ('CREADO', 'PROXIMO_INTENTO')) LOOP
    def := UPPER(c.data_default);
    exige(INSTR(def, 'SYS_EXTRACT_UTC') > 0, c.column_name || ' por defecto en UTC');
  END LOOP;
  SAVEPOINT prueba_utc;
  EXECUTE IMMEDIATE q'[ALTER SESSION SET TIME_ZONE = '+09:00']';
  INSERT INTO int_mensaje_salida (id_evento, tipo, version_contrato, id_correlacion, clave_agregado, carga)
  VALUES ('validacion-utc', 'ec.coop.pjl.credito.Validacion.v1', '1', 'validacion', 'VALIDACION-UTC', '{}');
  EXECUTE IMMEDIATE q'[ALTER SESSION SET TIME_ZONE = '-05:00']';
  SELECT COUNT(*) INTO n FROM int_mensaje_salida
   WHERE id_evento = 'validacion-utc' AND proximo_intento <= SYS_EXTRACT_UTC(SYSTIMESTAMP);
  exige(n = 1, 'una fila escrita en UTC+9 está vencida para un relevo en UTC-5');
  ROLLBACK TO prueba_utc;
  DBMS_OUTPUT.PUT_LINE('Validación bandeja UTC: OK');
END;
/
