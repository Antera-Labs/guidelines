-- [Objetivo] Oracle TDE · reversión: descifra en línea el tablespace de SCORE_PJL. El keystore y sus claves se
-- conservan (los respaldos cifrados las necesitan). Ejecutar como SYSDBA con el keystore abierto.
WHENEVER SQLERROR EXIT FAILURE
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200
ALTER SESSION SET CONTAINER = FREEPDB1;
ALTER TABLESPACE USERS ENCRYPTION ONLINE DECRYPT;
SELECT 'CIFRADO|' || tablespace_name || '|' || encrypted FROM dba_tablespaces WHERE tablespace_name = 'USERS';
EXIT
