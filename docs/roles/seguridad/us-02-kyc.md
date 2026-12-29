# US-02 · CU-1.2 · Validación de identidad (KYC)

Validación del 28 y 29/12/2026 por Seguridad (Alberto Herrera). El código venía de [Antera-Labs/guidelines#31](https://github.com/Antera-Labs/guidelines/pull/31), fusionado en staging el 28/12. La revisión encontró diez desvíos, corregidos en la rama `fix/us-02-kyc`.

Las rutas son relativas a `dev/pjl-credito/`. La última corrida, con staging integrado, está en [us-02-kyc-2026-12-29.log](../../../dev/pjl-credito/docs/compliance/evidencias/us-02-kyc-2026-12-29.log); las pruebas en el navegador son del [28/12](../../../dev/pjl-credito/docs/compliance/evidencias/us-02-kyc-2026-12-28.log). El Registro Civil y las listas son simulados: esto no valida la integración real.

## Criterios de aceptación

| Criterio | Resultado | Evidencia |
|---|---|---|
| Datos y código correctos: 200 y paso a 1.3 | Cumple | `ValidacionIdentidadTest` y E2E |
| Código erróneo: 422, 5 intentos y sin bloquear la solicitud | Cumple | E2E: ocho envíos simultáneos dejan 5 fallos |
| Registro Civil sin código: 502 | Cumple. No gasta intentos | `ValidacionIdentidadTest` |
| Coincidencia PLA/FT: 422, `BLOQUEADA` y derivada a Cumplimiento | Cumple tras la corrección, también si el código falla o falta | `ValidacionIdentidadTest` y E2E |
| El socio no ve la lista | Cumple tras la corrección | `app.test.ts` y navegador |
| Solo se guarda S/N, sin código ni hash, tampoco en logs | Cumple. La columna del hash se elimina | E2E en Oracle y búsqueda en el log de core-api |
| Simulador solo en desarrollo y UAT | Cumple, sin cambios | `GuardiaSimulador` |

## Desvíos corregidos

1. Un KYC aprobado se podía repetir en 1.3 y degradar el resultado. Ahora responde 409.
2. Un código erróneo o ausente cortaba antes de mirar las listas y la coincidencia PLA/FT se perdía.
3. Se podían subir documentos sin KYC aprobado.
4. La app mostraba al socio «Solicitud bloqueada» y «No aprobada». Ahora dice «En revisión».
5. Agotados los intentos, igual se consultaba a los servicios externos.
6. Agotados los intentos, nadie podía continuar la solicitud. El Jefe de Agencia puede autorizar otros 5, con un motivo que queda en `tb_auditoria`.
7. OpenAPI no declaraba el 502 y decía que el código erróneo bloqueaba la solicitud.
8. Las webs enviaban el código vacío, y `web-trx` daba por validada una identidad observada.
9. `tb_validacion_kyc` conservaba `codigo_dactilar_hash`, siempre vacía.
10. El KYC retenía una conexión de la base y la fila de la solicitud mientras respondían el Registro Civil y las listas, y pedía otra conexión para auditar. Con varias validaciones a la vez podía agotar el pool. Ahora consulta fuera de la transacción y, al guardar, vuelve a revisar el estado y los intentos. Es el mismo problema que [Antera-Labs/guidelines#60](https://github.com/Antera-Labs/guidelines/pull/60) corrigió en las consultas al buró.

## Validación de Base de datos (Martin Ruiz): pendiente

La rama no se fusiona sin este visto bueno. Qué revisar:

- `database/01_esquema.sql` y `database/migraciones/2026-12-28_sin_hash_dactilar*.sql` (migración, reversión y validación).
- La migración se detiene si alguna fila tiene un valor en la columna; no lo borra.
- Orden de despliegue: primero core-api y después la migración, porque la versión anterior todavía escribe la columna.

La rama choca con [Antera-Labs/guidelines#59](https://github.com/Antera-Labs/guidelines/pull/59), fusionado en `rol/base-datos` el 29/12 y todavía no en staging. Conserva `codigo_dactilar_hash` como columna histórica, y estos archivos la esperan: `2026-12-14_sad_v2_1_0_validacion.sql` (la corre el CI), `2026-12-26_biometria_webauthn_dactilar_validacion.sql`, `biometria_migracion_test.sh` y el README de migraciones. Git los une sin conflicto, pero fallarán sin la columna. Hay que decidir si la columna se elimina; si es así, el segundo rol que integre en staging ajusta esos archivos.

También le corresponde un fallo anterior a esta rama: `2026-12-15_garantia_respaldada_validacion.sql` exige 29 tablas `tb_*` y hay 30 desde el PR 31. Por eso `migraciones_test.sh` termina con dos pasos en rojo (3 y 4).

## Queda fuera

- La integración real con el Registro Civil depende del convenio institucional.
- La cooperativa debe confirmar que el Jefe de Agencia es quien autoriza más intentos.
