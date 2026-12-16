-- =====================================================================
--  Reversión de 2026-12-15_auditoria_solo_insercion.sql: borra los dos disparadores. No toca ningún registro.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
BEGIN
  FOR t IN (SELECT trigger_name FROM user_triggers
             WHERE trigger_name IN ('TRG_AUDITORIA_SOLO_INSERCION', 'TRG_AUDITORIA_SIN_TRUNCATE')) LOOP
    EXECUTE IMMEDIATE 'DROP TRIGGER ' || t.trigger_name;
  END LOOP;
END;
/
PROMPT Reversión 2026-12-15 aplicada: tb_auditoria vuelve a admitir UPDATE, DELETE y TRUNCATE.
