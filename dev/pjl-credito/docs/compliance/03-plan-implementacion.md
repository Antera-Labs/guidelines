# 03 · Plan de implementación

Orden seguido (cada paso se compiló y probó antes del siguiente). Estado al 2026-12-14.

| # | Paso | Requisitos | Estado |
|---|---|---|---|
| 1 | Reorganizar el monorepo según la Tabla 8.1b (`git mv`, sin perder historia) y actualizar scripts, CI y devcontainer | MR-01 | Hecho |
| 2 | Esquema Oracle v2.1.0 + migración idempotente con respaldo, validación y reversión | DB-* | Hecho |
| 3 | Endpoints de la Tabla 7.3 y retiro de los públicos de CU-6.1/6.3 | API-* | Hecho |
| 4 | Evaluación por evento (`DatosConsolidados`), paralelismo, idempotencia, recuperación | CU2-* | Hecho |
| 5 | Motor 60/40 en ambos motores; parámetros del Producto 25 en Oracle | CU3-* | Hecho |
| 6 | Comité con acta; CU-05 completo (validación, tipo de operación, legalización, desgravamen) | CU4/CU5 | Hecho (parámetros pendientes) |
| 7 | Programador con candado en Oracle | CU6-05 | Hecho |
| 8 | scoring-ml en 8000, sondas, `inferenciaMs`, imagen sin root | CU3-04, ASR-01 | Hecho |
| 9 | Frontends (CU-05, bloqueo, PD 60/40, RAROC, guardas RBAC) | FE-* | Hecho; falta prueba de UI |
| 10 | `shared-core-security.jar` | MR-02 | Hecho |
| 11 | Kubernetes, nginx gateway, Dockerfiles sin root, IaC [Objetivo] | INF-* | YAML validado; no desplegado |
| 12 | CI: OpenAPI, kubeconform, Oracle + E2E, contextos de build | DSO-* | Agregado; no ejecutado en GitHub |
| 13 | Tratamiento de vulnerabilidades (Trivy) | SEC-13 | Parcial: 2 CVE de Spring abiertos |
| 14 | Documentación, ADR, compliance | DOC-* | Hecho |

## Trabajo siguiente (por prioridad)

1. **Decidir los CVE-2026-47884/47890** (spring-webmvc 6.2.19): migrar a Spring Boot 4 / Spring Framework 7.0.9, o aceptación formal de riesgo por la cooperativa. Hasta entonces el release bloquea la imagen de core-api (correcto).
2. Ejecutar en GitHub los jobs nuevos y corregir lo que aparezca.
3. Pruebas de UI (Playwright) para las guardas RBAC, la vista de evaluación y CU-05.
4. Ampliar el E2E: novación/refinanciamiento, cobranza, autorización por recurso, MORA_CRITICA y recuperación tras caída.
5. Con los parámetros institucionales: antigüedad mínima, tasa de desgravamen, RAROC completo.
6. Con acceso institucional: adaptadores reales (vía ESB), despliegue en el clúster, IdP/SSO.
