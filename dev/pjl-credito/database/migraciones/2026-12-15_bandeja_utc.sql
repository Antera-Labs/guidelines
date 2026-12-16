-- =====================================================================
--  2026-12-15 · INT_MENSAJE_SALIDA en UTC (corrige un defecto hallado en kind)
--  Antes, creado / proximo_intento usaban LOCALTIMESTAMP, que depende de la zona horaria de la sesión. En kind,
--  Oracle corría en UTC y core-api en America/Guayaquil: una fila escrita desde una sesión UTC quedaba 5 h
--  «en el futuro» para el relevo. Ahora todo se guarda y se compara en UTC (SYS_EXTRACT_UTC(SYSTIMESTAMP)).
--  Para bases que ya aplicaron 2026-12-14_parametros_y_bandeja.sql. Idempotente.
--  Las filas PENDIENTE se reprograman para ahora: a lo sumo se publican antes (el consumidor es idempotente por
--  id_evento); ningún evento se borra ni se reescribe. Las PUBLICADO / FALLIDO no se tocan.
--  Después: 2026-12-15_bandeja_utc_validacion.sql · Reversión: 2026-12-15_bandeja_utc_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER TABLE int_mensaje_salida MODIFY (creado DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP),
                                       proximo_intento DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP));
UPDATE int_mensaje_salida SET proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) WHERE estado = 'PENDIENTE';
COMMIT;
PROMPT Migración 2026-12-15 aplicada: INT_MENSAJE_SALIDA en UTC. Ejecute la validación.
