-- =====================================================================
--  Reversión de una migración, desde database/ y como el dueño del esquema:
--    @migraciones/revertir.sql 2027-01-02_permisos_y_version
--  Ejecuta su _rollback.sql y, solo si termina bien, la quita de VER_ESQUEMA para que migrar.sql pueda reponerla.
--  Revierta de la más reciente a la más antigua.
-- =====================================================================
-- Sin el guion de reversión no se toca VER_ESQUEMA
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE ON
SET VERIFY OFF
DEFINE pjl_reversion = &1
@@&pjl_reversion._rollback.sql
SET DEFINE ON
DELETE FROM ver_esquema WHERE migracion = '&pjl_reversion';
COMMIT;
