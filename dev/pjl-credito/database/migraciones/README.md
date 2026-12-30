# Migraciones del esquema `SCORE_PJL`

Una base **nueva** no necesita migraciones: `01_esquema.sql` … `04_vistas.sql` ya traen la versión vigente del esquema, incluyendo el delta de SAD v12 / ADR 0009.
Estos scripts llevan una base **existente** de una versión a la siguiente sin perder datos.

| Fecha | Script | Para bases creadas antes de… | Después ejecutar |
|---|---|---|---|
| 2026-11-15 | `2026-11-15_recuperacion_clave.sql` | la recuperación de clave por correo | — |
| 2026-12-10 | `2026-12-10_alineacion_sad_v7.sql` | la alineación con el SAD v7 | `04_vistas.sql` |
| 2026-12-10 | `2026-12-10_motor_kiss_glm_v15.sql` | el motor KISS GLM v15 | `04_vistas.sql` |
| 2026-12-10 | `2026-12-10_cu05_tres_subcasos.sql` | los tres subcasos de CU-05 | `03_pkg_credito.sql`, `04_vistas.sql` |
| 2026-12-14 | `2026-12-14_sad_v2_1_0.sql` | la alineación con el **SAD v2.1.0** | `03_pkg_credito.sql`, `04_vistas.sql`, `2026-12-14_sad_v2_1_0_validacion.sql` |
| 2026-12-14 | `2026-12-14_parametros_y_bandeja.sql` | los parámetros institucionales versionados (`PAR_*`) y la bandeja de salida al ESB (`INT_MENSAJE_SALIDA`) | `03_pkg_credito.sql`, `2026-12-14_parametros_y_bandeja_validacion.sql` · reversión: `…_rollback.sql` (respalda en `BK_PAR_VALOR` y `BK_INT_MENSAJE_SALIDA`) |
| 2026-12-15 | `2026-12-15_bandeja_utc.sql` | la bandeja de salida en UTC (defecto de zona horaria hallado en kind) | `2026-12-15_bandeja_utc_validacion.sql` · reversión: `…_rollback.sql` |
| 2026-12-15 | `2026-12-15_auditoria_solo_insercion.sql` | `tb_auditoria` de solo inserción (UPDATE/DELETE → ORA-20790, TRUNCATE → ORA-20791) | `2026-12-15_auditoria_solo_insercion_validacion.sql` · reversión: `…_rollback.sql` (solo borra los disparadores) |
| 2026-12-15 | `2026-12-15_reporte_diario.sql` | el reporte diario de gestión y pérdida esperada (`REP_DIARIO`, CU-6.3) y `tb_consulta_externa.consultas_30d` (Nanocrédito v2) | `03_pkg_credito.sql`, `2026-12-15_reporte_diario_validacion.sql` · reversión: `…_rollback.sql` (respalda en `BK_REP_DIARIO` y `BK_CEXT_CONSULTAS_30D`) |
| 2026-12-15 | `2026-12-15_garantia_respaldada.sql` | la garantía respaldada del expediente (`tb_documento.garantia` y `valor_garantia`, CU-1.3) y el control del Monto Esperado en `PKG_CREDITO` | `03_pkg_credito.sql`, `2026-12-15_garantia_respaldada_validacion.sql` · reversión: `…_rollback.sql` (respalda en `BK_DOC_GARANTIA`) |
| 2026-12-15 | `2026-12-15_campos_obligatorios.sql` | los campos que el SAD §10 declara obligatorios (`tb_socio.actividad_economica`; `tb_evaluacion.pd_interna`, `pd_buro`, `tasa_raroc`, `factores_json`) | `2026-12-15_campos_obligatorios_validacion.sql` · reversión: `…_rollback.sql` |
| 2026-12-16 | `2026-12-16_pd_no_determinada.sql` (ejecuta `04_vistas.sql`) | las evaluaciones del Nanocrédito sin PD determinada (ADR 0008): las vistas `V_*` devuelven NULL en lugar del relleno de las columnas obligatorias. Antes del `core-api` nuevo | `2026-12-16_pd_no_determinada_validacion.sql` · reversión: `…_rollback.sql` (se detiene si ya hay evaluaciones sin PD) y el `04_vistas.sql` anterior |
| 2026-12-19 | `2026-12-19_bloqueo_acceso.sql` | el bloqueo del ingreso tras 3 intentos fallidos (`tb_usuario.intentos_fallidos` y `bloqueado_hasta`). Antes del `core-api` nuevo | `2026-12-19_bloqueo_acceso_validacion.sql` · reversión: `…_rollback.sql` (con el `core-api` anterior ya desplegado) |
| 2026-12-26 | `2026-12-26_biometria_webauthn_dactilar.sql` | WebAuthn, consentimiento y validación KYC (ADR 0009) | `2026-12-26_biometria_webauthn_dactilar_validacion.sql`; reversión: `…_rollback.sql` (se detiene si hay datos nuevos) |
| 2026-12-28 | `2026-12-28_comportamiento_no_informado.sql` | el valor `NO_INFORMADO` de `tb_datos_internos.comportamiento`, para un socio con créditos cuyo comportamiento no informa el core (AL-39). Antes del `core-api` nuevo | `2026-12-28_comportamiento_no_informado_validacion.sql` · reversión: `…_rollback.sql` (se detiene si ya hay filas con ese valor) |
| 2026-12-28 | `2026-12-28_sin_hash_dactilar.sql` | elimina `tb_validacion_kyc.codigo_dactilar_hash`, siempre vacía: el KYC solo guarda S/N (US-02). Después del `core-api` nuevo; se detiene si alguna fila tiene valor | `2026-12-28_sin_hash_dactilar_validacion.sql` · reversión: `…_rollback.sql` (repone la columna vacía) |
| 2026-12-29 | `2026-12-29_validaciones_datos_y_cobranza.sql` | restricción `ck_sit_no_negativo` en `tb_situacion_financiera`, `tb_condicion_credito.version` y `tb_alerta_cartera.{atendida_por,fecha_atencion}`. Antes del `core-api` nuevo | `04_vistas.sql`, `2026-12-29_validaciones_datos_y_cobranza_validacion.sql` · reversión: `…_rollback.sql` (restaura solo columnas negativas desde `BK_SIT_NEGATIVOS`; eliminar `BK_SIT_NEGATIVOS` con `DROP TABLE bk_sit_negativos PURGE;` tras validar en producción, plazo máximo 30 días) |

## Biometría WebAuthn (SAD v12 / ADR 0009)

En una instalación nueva no se reaplica el delta: se valida. En una instalación antigua, detener el core-api, respaldar y ejecutar, como SCORE_PJL desde database/:

```sql
@migraciones/2026-12-26_biometria_webauthn_dactilar.sql
@migraciones/2026-12-26_biometria_webauthn_dactilar_validacion.sql
```

La reejecución omite las tablas y columnas ya existentes y mantiene variantes del catálogo sin sobrescribirlas (la validación señalará una divergencia). Los flags creados originalmente como VARCHAR2(1) son compatibles con CHAR(1): no se modifica su tipo en bases ya desplegadas. La columna histórica de hash, si existe, debe estar vacía; no se muestran sus valores. La elimina `2026-12-28_sin_hash_dactilar.sql` (US-02), y las validaciones aceptan la base con o sin ella. Esta migración ya no la crea.

La reversión exige copia de seguridad, versión anterior del core-api y una ventana sin escrituras. `2026-12-26_biometria_webauthn_dactilar_rollback.sql` se detiene antes de ejecutar DDL si existe cualquier credencial, reto o información de verificación no predeterminada. No debe utilizarse para borrar datos. Ante una falla parcial, revise el diccionario y repita la operación solo después de resolver la causa. Para probar ida, vuelta, repetición y rechazo de reversión con datos, utilice `tests/database/biometria_migracion_test.sh` en una base desechable recién inicializada y sin core-api activo. Oracle confirma DDL de forma implícita; no hay rollback transaccional del esquema.

## Procedimiento para el SAD v2.1.0 (con respaldo y reversión)

Conectado como `SCORE_PJL` en SQL*Plus o SQLcl, desde `database/`. En Compose, el contenedor `oracle` monta esta carpeta en `/opt/pjl/sql`.

```sql
-- 0. Respaldo completo (obligatorio fuera de desarrollo), desde el servidor de base de datos:
--    expdp SCORE_PJL schemas=SCORE_PJL directory=DATA_PUMP_DIR dumpfile=score_pjl_pre_v210.dmp
@migraciones/2026-12-14_sad_v2_1_0.sql            -- 1. cambia el esquema y crea las tablas BK_V210_* de respaldo
@03_pkg_credito.sql                               -- 2. paquete nuevo
@04_vistas.sql                                    --    vistas nuevas
@migraciones/2026-12-14_sad_v2_1_0_validacion.sql -- 3. debe terminar con «Validación SAD v2.1.0: OK»
```

**Integridad.** La validación comprueba las 30 tablas, las 12 vistas `V_*`, las 3 `LST_*`, `PKG_CREDITO` válido, las columnas y los tipos exigidos por el SAD (`identificacion` VARCHAR2(13) UNIQUE, `pd_*` NUMBER(6,5), `categoria` VARCHAR2(2), FK `tb_decision.id_evaluacion`…), las identidades `BY DEFAULT` y que no quedan objetos inválidos. Si algo falla, termina con error (`WHENEVER SQLERROR EXIT`).

**Idempotencia.** Cada paso consulta el diccionario antes de actuar. Volver a ejecutar la migración sobre una base ya migrada no aplica ningún DDL.

**Reversión.** Si la validación falla:

```sql
@migraciones/2026-12-14_sad_v2_1_0_rollback.sql   -- restaura las columnas anteriores desde BK_V210_*
-- y luego 03_pkg_credito.sql y 04_vistas.sql de la versión anterior:
--   git show <tag-anterior>:dev/pjl-credito/database/03_pkg_credito.sql > /tmp/03.sql
```

Los datos escritos después de la migración en columnas nuevas no se conservan en la reversión: para ellos está el `expdp`. Las tablas `BK_V210_*` se borran a mano solo después de validar en UAT (no forman parte de las 29 del SAD).

**`tb_dictamen_scoring`.** Si la base tiene la tabla del modelo del SAD v1, la migración la conserva íntegra como `BK_V210_DICTAMEN_SCORING`. **No pasa sus filas a `tb_evaluacion` ni a `tb_decision`**, porque el modelo v1 no tiene sus columnas obligatorias. Para comparar los datos está `2026-12-14_dictamen_scoring_inspeccion.sql`, de solo lectura. La estructura real en la base de la cooperativa no se conoce (ver `docs/compliance/10-dependencias-y-bloqueos.md`).

## Verificado

En Oracle Free 23 (`gvenzl/oracle-free:23-slim-faststart`) el 2026-12-14: migración de una base con el esquema y los datos de la versión anterior, validación OK, reversión (conteos iguales y 0 objetos inválidos), segunda migración y re-ejecución sin cambios. Detalle en `docs/compliance/07-informe-pruebas.md`.
