-- Uso interno de migrar.sql: registra la migración &1 como aplicada.
SET DEFINE ON
INSERT INTO ver_esquema (migracion) SELECT '&1' FROM dual WHERE NOT EXISTS (SELECT 1 FROM ver_esquema WHERE migracion = '&1');
COMMIT;
