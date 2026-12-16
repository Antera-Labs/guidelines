-- =====================================================================
--  2026-12-16 · Evaluaciones sin PD determinada (Nanocrédito sin historial en el buró, ADR 0008)
--  Vuelve a crear las vistas: V_BANDEJA_SOLICITUDES, V_EXPEDIENTE_SOLICITUD, V_EVALUACION_SCORING y V_DECISION_CREDITO
--  devuelven NULL en PD, score, categoría y punto de corte cuando el modelo es «nano-digital-v2-sin-pd».
--  Ejecútela desde database/, como indica el README. No cambia tablas ni toca filas. Idempotente.
--  Aplíquela antes de desplegar el core-api que escribe ese modelo.
--  Después: 2026-12-16_pd_no_determinada_validacion.sql · Reversión: 2026-12-16_pd_no_determinada_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
@04_vistas.sql
EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, compile_all => FALSE)
PROMPT Migración 2026-12-16 aplicada: evaluaciones sin PD determinada. Ejecute la validación.
