-- =====================================================================
--  2026-12-15 · tb_auditoria de solo inserción (SAD v2.1.0, SEC-11 «logs inmutables», preparación verificable)
--  Para bases creadas antes de esta fecha. No toca datos: crea dos disparadores (idempotente, CREATE OR REPLACE).
--    TRG_AUDITORIA_SOLO_INSERCION  UPDATE / DELETE → ORA-20790
--    TRG_AUDITORIA_SIN_TRUNCATE    TRUNCATE TABLE tb_auditoria → ORA-20791
--  Después: 2026-12-15_auditoria_solo_insercion_validacion.sql · Reversión: …_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
CREATE OR REPLACE TRIGGER trg_auditoria_solo_insercion
BEFORE UPDATE OR DELETE ON tb_auditoria
BEGIN
  RAISE_APPLICATION_ERROR(-20790, 'tb_auditoria es de solo inserción: un registro de auditoría no se modifica ni se borra.');
END;
/
CREATE OR REPLACE TRIGGER trg_auditoria_sin_truncate
BEFORE TRUNCATE ON SCHEMA
BEGIN
  IF ora_dict_obj_name = 'TB_AUDITORIA' THEN
    RAISE_APPLICATION_ERROR(-20791, 'tb_auditoria no se vacía: es de solo inserción.');
  END IF;
END;
/
PROMPT Migración 2026-12-15 aplicada: tb_auditoria de solo inserción. Ejecute la validación.
