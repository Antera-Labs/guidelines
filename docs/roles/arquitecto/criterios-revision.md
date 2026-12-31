# Criterios vivos de revisión — Rol de Arquitecto

Este archivo es leído automáticamente por `.github/workflows/architect-pr-review.yml` desde la rama base (nunca desde la rama del PR) para dar contexto arquitectónico actualizado a cada revisión automática. Cuando surjan nuevas tareas o reglas del sprint, basta con añadirlas aquí.

## 1. Invariantes de arquitectura (PJL Crédito / LorenteScore)
- **Patrón del núcleo (`dev/pjl-credito/core-api`):** Borde-Control-Entidad (`MovilController`, `BiometriaController`, `SimuladorController` → `Servicios` → `Repositorios`), sobre Spring Boot 4 / Groovy y Oracle 23ai.
- **Fuente única de contratos:** cualquier cambio en `dev/pjl-credito/docs/openapi-v1.yaml` debe mantenerse sincronizado con `dev/pjl-credito/shared/contracts/` y `dev/pjl-credito/iac/api-manager/kong.yaml` (68 operaciones).
- **Caché / infraestructura:** Redis permanece deshabilitado por ADR 0005 (`PJL_CACHE_REDIS_HABILITADO=false`); no introducir dependencias no aprobadas (como Render o brokers externos).
- **Biometría y firma (ADR 0009):** retos WebAuthn/FIDO2 persistidos en Oracle (`int_reto_webauthn`) para soporte multi-réplica; la auditoría corre en transacción independiente (`REQUIRES_NEW`).
- **Modelo ML (`scoring-ml`):** el modelo candidato `xgb-pjl-real-20261227` permanece `apto: false` (ISO/IEC 42001, `AL-98`) hasta recalibración y acta firmada por Riesgos; mantener respaldo GLM v15 y nunca subir artefactos `.joblib`/`.pkl`/`.xlsx`/`.ipynb` al repositorio.

## 2. Reglas transversales de seguridad y cumplimiento
- **OWASP Top 10:2025:** verificar `@PreAuthorize` / control de acceso en servidor (A01), no confiar en banderas enviadas por el cliente para biometría o verificación (A04), sanitizar entradas/salidas y prevenir inyecciones (A05).
- **LOPDP (Ecuador):** cero PII real de socios (cédulas, nombres, correos, teléfonos, archivos de cartera) en código, pruebas, logs o documentación. El consentimiento informado exige versión vigente (`2026.1`), no revocado y `metodo_verificacion` fijado en servidor; preservar historial sin borrar ni fabricar datos históricos.
- **ISO/IEC 27002 y 42010/25010:** sin secretos hardcodeados, sin exponer datos internos de Jira en el repositorio público y sin colisiones entre ramas de rol (`rol/arquitecto`, `rol/seguridad`, `rol/frontend`, `rol/backend`, `rol/ux-ui`, `rol/base-datos`).

## 3. Foco activo del sprint (entrega 06 de enero)
- **`AL-30` (Consentimiento LOPDP / Base de Datos):** preservar historial de autorizaciones duplicadas o sin `metodo_verificacion`, exigir `2026.1` + verificación válida en flujos nuevos y solicitar nueva firma cuando exista ambigüedad.
- **`AL-35` y `AL-51` (Front-End / Back-End):** validar alineación de DTOs/contratos entre `dev/pjl-credito/app-socio`, `dev/pjl-credito/web-trx` y `dev/pjl-credito/core-api`, y que no se rompa `ci-ok`.
- **Calidad CI/CD y SonarQube:** no excluir `**/database/**` de cobertura en `.github/workflows/sonarqube.yml` para preservar el reporte real `coverage/oracle.xml` (`DBMS_PROFILER`).
- **Flujo de integración:** `feat/* → rol/<rol>` (Squash and merge) y `rol/<rol> → staging → main` (Create a merge commit).
