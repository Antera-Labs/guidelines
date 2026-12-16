-- =====================================================================
--  Reversión de 2026-12-15_bandeja_utc.sql: vuelve a LOCALTIMESTAMP (y al defecto de zona horaria). Use también el
--  Mensajeria.groovy anterior. Las filas PENDIENTE se reprograman para ahora; ningún evento se borra.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER TABLE int_mensaje_salida MODIFY (creado DEFAULT LOCALTIMESTAMP, proximo_intento DEFAULT LOCALTIMESTAMP);
UPDATE int_mensaje_salida SET proximo_intento = LOCALTIMESTAMP WHERE estado = 'PENDIENTE';
COMMIT;
PROMPT Reversión 2026-12-15 (bandeja UTC) aplicada.
