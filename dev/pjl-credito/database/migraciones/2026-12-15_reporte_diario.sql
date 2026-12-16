-- =====================================================================
--  2026-12-15 · Reporte diario (CU-6.3) y consultas recientes al buró (Nanocrédito v2)
--  REP_DIARIO: foto diaria de gestión y pérdida esperada que genera PKG_CREDITO desde el programador.
--  TB_CONSULTA_EXTERNA.CONSULTAS_30D: dato opcional del buró; NULL = no informado (las filas previas quedan en NULL).
--  Solo añade objetos: no cambia ni borra datos. Idempotente.
--  Después: 03_pkg_credito.sql y 2026-12-15_reporte_diario_validacion.sql · Reversión: 2026-12-15_reporte_diario_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'REP_DIARIO';
  IF n = 0 THEN
    EXECUTE IMMEDIATE q'[CREATE TABLE rep_diario (
      fecha             DATE           CONSTRAINT pk_rep_diario PRIMARY KEY CONSTRAINT ck_rep_diario_dia CHECK (fecha = TRUNC(fecha)),
      periodo           CHAR(7)        NOT NULL,
      contenido         CLOB           NOT NULL CONSTRAINT ck_rep_diario_json CHECK (contenido IS JSON),
      generado          TIMESTAMP      DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL
    )]';
  END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONSULTA_EXTERNA' AND column_name = 'CONSULTAS_30D';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_consulta_externa ADD (consultas_30d NUMBER(3) CONSTRAINT ck_cext_consultas CHECK (consultas_30d >= 0))';
  END IF;
END;
/
PROMPT Migración 2026-12-15 aplicada: REP_DIARIO y CONSULTAS_30D. Ejecute 03_pkg_credito.sql y la validación.
