-- Verificación de Oracle TDE (SAD §12, arquitectura objetivo). SOLO LECTURA: no crea wallets ni cifra nada.
-- Se ejecuta como SYSDBA en el CDB (o con SELECT_CATALOG_ROLE en la PDB):
--   sqlplus -S / as sysdba @iac/oracle/tde-verificacion.sql
-- TDE se considera activo solo si: WALLET status = OPEN, y los tablespaces de SCORE_PJL tienen ENCRYPTED = YES
-- (o las columnas sensibles aparecen en dba_encrypted_columns). La activación (keystore, clave maestra,
-- cifrado en línea de tablespaces) es tarea del DBA institucional con licencia Advanced Security y respaldo
-- previo; no se automatiza aquí (oracle-institucional.yml solo valida la configuración).
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200
ALTER SESSION SET CONTAINER = FREEPDB1;
SELECT 'WALLET|' || wrl_type || '|' || status || '|' || wallet_type FROM v$encryption_wallet;
SELECT 'TABLESPACE|' || tablespace_name || '|' || encrypted FROM dba_tablespaces ORDER BY 1;
SELECT 'TABLESPACE_SCORE_PJL|' || t.tablespace_name || '|' || t.encrypted
  FROM dba_tablespaces t WHERE t.tablespace_name IN (SELECT default_tablespace FROM dba_users WHERE username = 'SCORE_PJL');
SELECT 'COLUMNAS_CIFRADAS|' || COUNT(*) FROM dba_encrypted_columns WHERE owner = 'SCORE_PJL';
SELECT 'VEREDICTO|' || CASE
         WHEN (SELECT COUNT(*) FROM v$encryption_wallet WHERE status = 'OPEN') > 0
          AND (SELECT COUNT(*) FROM dba_tablespaces t
                WHERE t.tablespace_name IN (SELECT default_tablespace FROM dba_users WHERE username = 'SCORE_PJL')
                  AND t.encrypted = 'YES') > 0
         THEN 'TDE_ACTIVO' ELSE 'TDE_NO_ACTIVO' END FROM dual;
EXIT
