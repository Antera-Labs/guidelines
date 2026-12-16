-- [Objetivo] Oracle TDE · fase 1 de 2: ubicación del keystore (requiere reiniciar la base de datos).
-- Ejecutar como SYSDBA en el CDB:  sqlplus -S / as sysdba @tde-activacion-fase1.sql /ruta/protegida/wallet
-- Requisitos (17-requisitos-institucionales-pendientes): licencia Advanced Security en Enterprise Edition (Oracle
-- Free la incluye solo para desarrollo), respaldo RMAN completo previo, ventana de mantenimiento y la custodia de la
-- clave del keystore definida por la cooperativa (HSM / OKV o keystore de software con doble custodia).
-- Probado solo en una base desechable (tests/database/tde_activacion_test.py): no acredita TDE institucional.
WHENEVER SQLERROR EXIT FAILURE
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200 VERIFY OFF
SELECT 'VERSION|' || banner_full FROM v$version;
SELECT 'SPFILE|' || NVL(value, 'SIN_SPFILE') FROM v$parameter WHERE name = 'spfile';
SELECT 'WALLET_ROOT_ACTUAL|' || NVL(value, '-') FROM v$parameter WHERE name = 'wallet_root';
ALTER SYSTEM SET WALLET_ROOT = '&1' SCOPE = SPFILE;
SELECT 'SIGUIENTE|Reiniciar (SHUTDOWN IMMEDIATE; STARTUP) y ejecutar tde-activacion-fase2.sql' FROM dual;
EXIT
