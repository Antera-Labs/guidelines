-- =====================================================================
--  Migración: pago sugerido con mora (A4, bloque 2 del plan de correcciones)
--  Declara PKG_CREDITO.MORA_CUOTA en la especificación y agrega MORA y
--  PENDIENTE_CON_MORA a V_TABLA_AMORTIZACION. Sin cambios de tablas: vuelve a
--  crear el paquete y las vistas. Ejecutar como CREDITO_APP desde esta carpeta.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF

@@../oracle/03_pkg_credito.sql
@@../oracle/04_vistas.sql
