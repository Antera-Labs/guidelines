-- =====================================================================
--  Validación de 2027-01-02_permisos_y_version.sql y del esquema completo. Falla (ORA-20941) si falta un objeto, si
--  PJL_APP puede cambiar o borrar la auditoría o si queda algún objeto inválido. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  invalidos VARCHAR2(4000);
  PROCEDURE exige (p_esperado NUMBER, p_que VARCHAR2) IS
  BEGIN
    IF n <> p_esperado THEN RAISE_APPLICATION_ERROR(-20941, p_que || ': ' || n || ' de ' || p_esperado || '.'); END IF;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'VER_ESQUEMA';
  exige(3, 'Columnas de VER_ESQUEMA');
  SELECT COUNT(*) INTO n FROM user_triggers WHERE trigger_name = 'TRG_AUDITORIA_FECHA' AND status = 'ENABLED';
  exige(1, 'Disparador de la fecha de auditoría');
  SELECT COUNT(*) INTO n FROM all_users WHERE username = 'PJL_APP';
  IF n = 1 THEN
    SELECT COUNT(*) INTO n FROM user_tab_privs_made
     WHERE grantee = 'PJL_APP' AND table_name = 'TB_AUDITORIA' AND privilege IN ('READ','INSERT');
    exige(2, 'PJL_APP lee e inserta en la auditoría');
    SELECT COUNT(*) INTO n FROM user_tab_privs_made
     WHERE grantee = 'PJL_APP' AND (privilege NOT IN ('READ','SELECT','INSERT','UPDATE','DELETE','EXECUTE')
        OR (table_name = 'TB_AUDITORIA' AND privilege NOT IN ('READ','INSERT')));
    exige(0, 'Permisos de PJL_APP fuera de lo previsto');
    SELECT COUNT(*) INTO n FROM user_tab_privs_made WHERE grantee = 'PJL_APP' AND table_name = 'PKG_CREDITO' AND privilege = 'EXECUTE';
    exige(1, 'PJL_APP ejecuta PKG_CREDITO');
  END IF;
  SELECT LISTAGG(object_type || ' ' || object_name, ', ' ON OVERFLOW TRUNCATE) WITHIN GROUP (ORDER BY object_name), COUNT(*)
    INTO invalidos, n FROM user_objects WHERE status <> 'VALID' AND object_name NOT LIKE 'BK\_%' ESCAPE '\';
  exige(0, 'Objetos inválidos (' || invalidos || ')');
END;
/
PROMPT Validación permisos y versión: OK
