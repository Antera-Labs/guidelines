-- Uso interno de migrar.sql. La anotación ocurre solo si la migración termina: sus errores cortan el guion.
DEFINE pjl_migracion = &1
PROMPT == Aplicando &pjl_migracion
@@&pjl_migracion..sql
SET DEFINE ON
@@_anotar.sql &pjl_migracion
