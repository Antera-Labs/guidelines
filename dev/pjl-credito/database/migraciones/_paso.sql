-- Uso interno de migrar.sql: aplica la migración &1 si VER_ESQUEMA no la registra.
SET DEFINE ON
SET VERIFY OFF
COLUMN pjl_paso NEW_VALUE pjl_paso NOPRINT
SELECT CASE WHEN COUNT(*) = 0 THEN '_aplicar' ELSE '_omitir' END AS pjl_paso FROM ver_esquema WHERE migracion = '&1';
@@&pjl_paso..sql &1
