-- Ejecutar como dueño del esquema antes de desplegar la API que usa TABLA_SIMULADA.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF

@@../oracle/03_pkg_credito.sql

DECLARE
  v_invalidos NUMBER;
BEGIN
  SELECT COUNT(*) INTO v_invalidos FROM user_objects
   WHERE object_name = 'PKG_CREDITO' AND status <> 'VALID';
  IF v_invalidos > 0 THEN
    RAISE_APPLICATION_ERROR(-20000, 'PKG_CREDITO tiene errores de compilación');
  END IF;
END;
/
