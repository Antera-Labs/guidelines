-- =====================================================================
--  Reversión de 2026-12-30_operaciones_core_y_sesion.sql. No borra datos: se detiene (ORA-20918) si hay solicitudes en
--  ACREDITANDO, operaciones con el core o documentos revisados. Antes despliegue el core-api anterior. Idempotente.
--  Después: 03_pkg_credito.sql y 04_vistas.sql de la versión anterior.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE quitar (p_tabla VARCHAR2, p_columna VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = p_tabla AND column_name = p_columna;
    IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE ' || p_tabla || ' DROP COLUMN ' || p_columna || ' CASCADE CONSTRAINTS'; END IF;
  END;
  PROCEDURE vacio (p_objeto VARCHAR2, p_consulta VARCHAR2) IS
  BEGIN
    EXECUTE IMMEDIATE p_consulta INTO n;
    IF n > 0 THEN RAISE_APPLICATION_ERROR(-20918, n || ' ' || p_objeto || ': la versión anterior no los admite.'); END IF;
  END;
BEGIN
  vacio('solicitudes en ACREDITANDO', q'[SELECT COUNT(*) FROM tb_solicitud_credito WHERE estado = 'ACREDITANDO']');
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'INT_OPERACION_CORE';
  IF n = 1 THEN
    vacio('operaciones con el core', 'SELECT COUNT(*) FROM int_operacion_core');
  END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_DOCUMENTO' AND column_name = 'REVISADO_POR';
  IF n = 1 THEN
    vacio('documentos revisados', 'SELECT COUNT(*) FROM tb_documento WHERE revisado_por IS NOT NULL');
  END IF;
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'INT_OPERACION_CORE';
  IF n = 1 THEN EXECUTE IMMEDIATE 'DROP TABLE int_operacion_core PURGE'; END IF;
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_DOC_REVISION';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_documento DROP CONSTRAINT ck_doc_revision'; END IF;
  quitar('TB_DOCUMENTO', 'OBSERVACION_REVISION');
  quitar('TB_DOCUMENTO', 'FECHA_REVISION');
  quitar('TB_DOCUMENTO', 'REVISADO_POR');
  quitar('TB_USUARIO', 'VERSION_SESION');
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SOL_ESTADO' AND search_condition_vc LIKE '%ACREDITANDO%';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_solicitud_credito DROP CONSTRAINT ck_sol_estado';
    EXECUTE IMMEDIATE q'[ALTER TABLE tb_solicitud_credito ADD CONSTRAINT ck_sol_estado CHECK (estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','RECHAZADA','DESEMBOLSADA','DESISTIDA','ANULADA'))]';
  END IF;
END;
/
PROMPT Reversión 2026-12-30 aplicada.
