# 06 · Trazabilidad arquitectónica (ISO/IEC/IEEE 42010, modelo 4+1)

| Vista | Preocupación principal | Partes interesadas | Artefactos del SAD | Evidencia en el repositorio | Estado |
|---|---|---|---|---|---|
| Escenarios (+1) | Que el flujo de valor CU-01…CU-06 funcione | Socios, asesores, analistas, comité, operaciones, cartera | §4 CU-01…CU-06 | E2E 32/32 (Docker y kind), `riesgos_sad.py`, Playwright; [05](05-trazabilidad-vista-procesos.md) | Verificado (prototipo, simuladores) |
| Lógica | Responsabilidades por etapa (BCE) | Arquitectura, desarrollo | §5 DC-00…DC-06 | [04](04-trazabilidad-vista-logica.md), [13](13-mapeo-clases-dc.md) (45 clases, una por una) | Verificado (mapeo individual; fusión de motores documentada) |
| Procesos | Concurrencia, asincronía, idempotencia | Arquitectura, operación | §7 SD-00…SD-06, Tabla 7.3 | `EvaluacionServicio`, `CandadoProgramador`, E2E, `riesgos_sad.py` (concurrencia, caída y recuperación, réplicas) | Verificado |
| Desarrollo | Organización del código y contratos | Desarrollo, DevSecOps | §8, Tabla 8.1b | Estructura del monorepo, `shared/`, `docs/openapi-v1.yaml`, CI | Verificado (7 workflows vs 6) |
| Física | Despliegue, aislamiento, escalado | Infraestructura, seguridad | §9 | `docker-compose.yml`, `k8s/`, [09](09-informe-infraestructura.md) | Compose levantado con E2E; K8s **desplegado y verificado en kind local** (no en el clúster institucional) |
| Datos (vista complementaria) | Integridad, LOPDP | DBA, cumplimiento | §10 | `database/`, migraciones, validación | Verificado en Oracle Free 23 |
| Seguridad (transversal) | Confidencialidad, LOPDP, PLA/FT | Cumplimiento, seguridad | §12 | [08](08-informe-seguridad.md) | Parcial ([Objetivo] pendientes; CVE resueltos con Spring Boot 4, desviación de versión pendiente de aprobación) |

Decisiones que respaldan estas vistas: [docs/adr](../adr/README.md).
