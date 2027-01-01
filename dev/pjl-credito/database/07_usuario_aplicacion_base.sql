-- =====================================================================
--  Crea PJL_APP (si falta), su CURRENT_SCHEMA, el rol de la copia de auditoría y sus permisos. Lo llaman
--  07_usuario_aplicacion.sql y la carga de Compose, con &pjl_clave definida y CURRENT_SCHEMA = dueño del esquema.
--  La clave solo se usa al crear el usuario: repetirlo no la cambia.
-- =====================================================================
SET DEFINE ON
SET VERIFY OFF
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM all_users WHERE username = 'PJL_APP';
  IF n = 0 THEN
    IF q'~&pjl_clave~' IS NULL OR INSTR(q'~&pjl_clave~', '"') > 0 THEN
      RAISE_APPLICATION_ERROR(-20942, 'Falta la clave de PJL_APP, o contiene comillas dobles.');
    END IF;
    EXECUTE IMMEDIATE 'CREATE USER pjl_app IDENTIFIED BY "' || q'~&pjl_clave~' || '"';
  END IF;
  EXECUTE IMMEDIATE 'GRANT CREATE SESSION TO pjl_app';
  -- Salida para la copia externa de la auditoría: TI asigna este rol a la cuenta del recolector
  SELECT COUNT(*) INTO n FROM dba_roles WHERE role = 'PJL_COPIA_AUDITORIA';
  IF n = 0 THEN EXECUTE IMMEDIATE 'CREATE ROLE pjl_copia_auditoria'; END IF;
  EXECUTE IMMEDIATE 'GRANT CREATE SESSION TO pjl_copia_auditoria';
  EXECUTE IMMEDIATE 'GRANT READ ON ' || SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') || '.tb_auditoria TO pjl_copia_auditoria';
  -- core-api nombra los objetos sin esquema: su sesión resuelve en el del dueño. El disparador no es de PJL_APP,
  -- así que no puede cambiarlo ni retirarlo
  EXECUTE IMMEDIATE 'CREATE OR REPLACE TRIGGER system.trg_pjl_app_esquema AFTER LOGON ON pjl_app.SCHEMA BEGIN '
    || 'EXECUTE IMMEDIATE ''ALTER SESSION SET CURRENT_SCHEMA = ' || SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') || '''; END;';
END;
/
UNDEFINE pjl_clave
@@07_permisos_aplicacion.sql
SET DEFINE OFF
