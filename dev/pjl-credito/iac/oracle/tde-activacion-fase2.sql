-- [Objetivo] Oracle TDE · fase 2 de 2: keystore, clave maestra, auto-login local y cifrado en línea de USERS (SCORE_PJL).
-- Ejecutar como SYSDBA en el CDB, una sola vez, tras la fase 1 y el reinicio. La clave del keystore se lee de la
-- entrada estándar (ACCEPT … HIDE): no queda en la línea de comandos, el historial ni los registros.
--   printf '%s\n' "$CLAVE_KEYSTORE" | sqlplus -S / as sysdba @tde-activacion-fase2.sql
-- Después: tde-verificacion.sql debe dar VEREDICTO|TDE_ACTIVO. Reversión del cifrado: tde-reversion.sql (el keystore
-- se conserva: sin él no se pueden restaurar los respaldos cifrados).
WHENEVER SQLERROR EXIT FAILURE
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200 VERIFY OFF ECHO OFF
ACCEPT clave_keystore CHAR PROMPT '' HIDE
ALTER SYSTEM SET TDE_CONFIGURATION = 'KEYSTORE_CONFIGURATION=FILE' SCOPE = BOTH;
ADMINISTER KEY MANAGEMENT CREATE KEYSTORE IDENTIFIED BY "&clave_keystore";
ADMINISTER KEY MANAGEMENT SET KEYSTORE OPEN IDENTIFIED BY "&clave_keystore" CONTAINER = ALL;
ADMINISTER KEY MANAGEMENT SET KEY USING TAG 'pjl-credito-inicial' IDENTIFIED BY "&clave_keystore" WITH BACKUP USING 'previo-clave-inicial' CONTAINER = ALL;
-- Auto-login LOCAL: el keystore abre solo en este servidor al arrancar (no sirve copiado a otra máquina)
ADMINISTER KEY MANAGEMENT CREATE LOCAL AUTO_LOGIN KEYSTORE FROM KEYSTORE IDENTIFIED BY "&clave_keystore";
UNDEFINE clave_keystore
ALTER SESSION SET CONTAINER = FREEPDB1;
ALTER TABLESPACE USERS ENCRYPTION ONLINE USING 'AES256' ENCRYPT;
SELECT 'CIFRADO|' || tablespace_name || '|' || encrypted FROM dba_tablespaces WHERE tablespace_name = 'USERS';
EXIT
