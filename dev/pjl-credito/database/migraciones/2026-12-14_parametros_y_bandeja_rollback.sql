-- =====================================================================
--  Reversión de 2026-12-14_parametros_y_bandeja.sql
--  Respalda antes en BK_PAR_VALOR y BK_INT_MENSAJE_SALIDA (no se pierde ningún valor aprobado ni evento),
--  borra el disparador y las tablas PAR_* / INT_*. Después ejecute el 03_pkg_credito.sql de la versión anterior.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF
DECLARE
  PROCEDURE si_existe (t VARCHAR2, sql_txt VARCHAR2) IS n NUMBER;
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = t;
    IF n = 1 THEN EXECUTE IMMEDIATE sql_txt; END IF;
  END;
BEGIN
  si_existe('PAR_VALOR', 'CREATE TABLE bk_par_valor AS SELECT p.*, LOCALTIMESTAMP AS fecha_respaldo FROM par_valor p');
  si_existe('INT_MENSAJE_SALIDA', 'CREATE TABLE bk_int_mensaje_salida AS SELECT m.*, LOCALTIMESTAMP AS fecha_respaldo FROM int_mensaje_salida m');
  FOR t IN (SELECT trigger_name FROM user_triggers WHERE trigger_name = 'TRG_PAR_VALOR') LOOP
    EXECUTE IMMEDIATE 'DROP TRIGGER ' || t.trigger_name;
  END LOOP;
  si_existe('PAR_VALOR', 'DROP TABLE par_valor PURGE');
  si_existe('PAR_DEFINICION', 'DROP TABLE par_definicion PURGE');
  si_existe('INT_MENSAJE_SALIDA', 'DROP TABLE int_mensaje_salida PURGE');
END;
/
PROMPT Reversión PAR_* / INT_*: respaldo en BK_PAR_VALOR y BK_INT_MENSAJE_SALIDA
