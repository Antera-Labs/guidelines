-- Verificación de Oracle TDE (SAD §12, arquitectura objetivo). SOLO LECTURA: no crea wallets ni cifra nada.
-- Se ejecuta como SYSDBA en el CDB (o con SELECT_CATALOG_ROLE en la PDB):
--   sqlplus -S / as sysdba @iac/oracle/tde-verificacion.sql
-- TDE se considera activo solo si el WALLET está OPEN y TODOS los tablespaces con datos de SCORE_PJL (los de sus segmentos y
-- el predeterminado) tienen ENCRYPTED = YES: uno solo sin cifrar deja datos en claro. Sin segmentos no hay nada que verificar
-- y el veredicto es TDE_NO_ACTIVO. Las columnas cifradas se informan, pero no bastan. La activación (keystore, clave maestra,
-- cifrado en línea de tablespaces) es tarea del DBA institucional con licencia Advanced Security y respaldo
-- previo; no se automatiza aquí (oracle-institucional.yml solo valida la configuración).
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200
ALTER SESSION SET CONTAINER = FREEPDB1;
SELECT 'WALLET|' || wrl_type || '|' || status || '|' || wallet_type FROM v$encryption_wallet;
SELECT 'TABLESPACE|' || tablespace_name || '|' || encrypted FROM dba_tablespaces ORDER BY 1;
SELECT 'TABLESPACE_SCORE_PJL|' || t.tablespace_name || '|' || t.encrypted
  FROM dba_tablespaces t
 WHERE t.tablespace_name IN (SELECT tablespace_name FROM dba_segments WHERE owner = 'SCORE_PJL'
                             UNION SELECT default_tablespace FROM dba_users WHERE username = 'SCORE_PJL')
 ORDER BY 1;
SELECT 'COLUMNAS_CIFRADAS|' || COUNT(*) FROM dba_encrypted_columns WHERE owner = 'SCORE_PJL';
SELECT 'VEREDICTO|' || CASE
         WHEN (SELECT COUNT(*) FROM v$encryption_wallet WHERE status = 'OPEN') > 0
          AND (SELECT COUNT(*) FROM dba_segments WHERE owner = 'SCORE_PJL') > 0
          AND (SELECT COUNT(*) FROM dba_tablespaces t
                WHERE t.tablespace_name IN (SELECT tablespace_name FROM dba_segments WHERE owner = 'SCORE_PJL'
                                            UNION SELECT default_tablespace FROM dba_users WHERE username = 'SCORE_PJL')
                  AND t.encrypted <> 'YES') = 0
         THEN 'TDE_ACTIVO' ELSE 'TDE_NO_ACTIVO' END FROM dual;
EXIT
