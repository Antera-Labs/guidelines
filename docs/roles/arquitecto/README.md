# Rol: Arquitecto de Software y Líder Técnico

| Campo | Detalle |
|---|---|
| **Responsable** | Andrés Sebastián Cárdenas Armijos (`@AndresCardenas05`) |
| **Equipo / Proyecto** | Antera Labs · Sistema de Scoring de Crédito — Cooperativa de Ahorro y Crédito Padre Julián Lorente Ltda. (`PJL Crédito`) |
| **Rama permanente** | [`rol/arquitecto`](https://github.com/Antera-Labs/guidelines/tree/rol/arquitecto) |
| **Flujo DevOps** | `docs/…` / `feat/…` → `rol/arquitecto` (squash) → `staging` (merge commit) → `main` (promoción y release) |
| **Referencias base** | [`CONTRIBUTING.md`](../../../CONTRIBUTING.md) · [`docs/roles/README.md`](../README.md) · [`dev/pjl-credito/docs/ARQUITECTURA.md`](../../../dev/pjl-credito/docs/ARQUITECTURA.md) |

---

## 1. Alcance y rol como articulador

Como **Arquitecto de Software y Líder Técnico**, actúo como articulador transversal de los seis roles del equipo (Arquitectura, Seguridad, Front-End, Back-End, UX/UI y Base de Datos). Mi responsabilidad es garantizar que el repositorio refleje con fidelidad la arquitectura definida en el SAD (ISO/IEC/IEEE 42010:2022, vistas 4+1 de Kruchten), que los microservicios mantengan contratos limpios y desacoplados, y que la integración continua (CI/CD) valide cada aporte antes de llegar a `staging` y `main`.

### Carpetas bajo gobernanza directa de Arquitectura

| Carpeta / artefacto | Propósito arquitectónico |
|---|---|
| [`docs/sad/`](../../sad/) y [`docs/diagramas/plantuml/`](../../diagramas/plantuml/) | Documento de Arquitectura de Software vigente ([SAD v13 · v2.4.0](../../sad/SAD_Padre_Julian_Lorente_v13.docx)), 31 figuras y 29 artefactos PlantUML/SVG de las vistas 4+1 |
| [`docs/diagramas/despliegue/`](../../diagramas/despliegue/) | Topología de despliegue oficial v5 (`despliegue_pjl_v5.drawio`, `despliegue_pjl_v5.png`) |
| [`dev/pjl-credito/docs/ARQUITECTURA.md`](../../../dev/pjl-credito/docs/ARQUITECTURA.md) | Especificación técnica ejecutable: Value Stream, trazabilidad CU ↔ subetapa ↔ SD ↔ endpoint ↔ tabla y motor híbrido |
| [`dev/pjl-credito/docs/adr/`](../../../dev/pjl-credito/docs/adr/README.md) | Registro de 9 Decisiones de Arquitectura (ADR 0001 a ADR 0009) |
| [`dev/pjl-credito/docs/openapi-v1.yaml`](../../../dev/pjl-credito/docs/openapi-v1.yaml) y [`dev/pjl-credito/shared/contracts/`](../../../dev/pjl-credito/shared/contracts/) | Contrato único REST/JSON (68 operaciones) que desacopla presentación, gateway y backend |
| [`dev/pjl-credito/k8s/`](../../../dev/pjl-credito/k8s/README.md), [`dev/pjl-credito/iac/`](../../../dev/pjl-credito/iac/) y [`dev/pjl-credito/deployments/`](../../../dev/pjl-credito/deployments/) | Manifiestos Kubernetes, Infraestructura como Código (Terraform, Ansible, Kong API Manager, BPMN, observabilidad) y topologías Compose / Kind / Release |

### Normas y estándares gobernados desde Arquitectura

- **ISO/IEC/IEEE 42010:2022:** separación por puntos de vista (*viewpoints*), trazabilidad 4+1 y ADRs versionados.
- **ISO/IEC 25010:** atributos de calidad (latencia ML < 300 ms, resiliencia con *fallback* GLM v15, seguridad por diseño, mantenibilidad verificada con SonarQube).
- **ISO/IEC 42001:2023 e ISO/IEC 25012:2008:** gobierno del modelo ML (`apto_produccion`, métricas de validación/calibración, explicabilidad SHAP + RAG, 0 PII en Git e imágenes).
- **LOPDP, OWASP Top 10 y SEPS:** consentimiento LOPDP como precondición en API y FK en Oracle, biometría WebAuthn sin almacenar plantillas biométricas (SEPS-CE art. 5 num. 3), control de acceso por rol (`@PreAuthorize`) y auditoría inmutable (`tb_auditoria`).

---

## 2. Arquitectura orientada a microservicios y modularidad

La solución sigue una **arquitectura orientada a microservicios desacoplados**, donde las aplicaciones cliente nunca acceden directamente a Oracle, al motor de Machine Learning ni a servicios externos: toda interacción pasa por `core-api` (protegido por `nginx`/WAF y gobernado por `Kong` como API Manager).

```mermaid
flowchart TB
  subgraph Presentacion["Capa de Presentación (Front-End / UX-UI)"]
    WT["web-trx (Angular)\nPersonal de crédito · :8081"]
    AS["app-socio (React PWA)\nSocio solicitante · :8082"]
  end

  subgraph Borde["Perímetro, Gateway y Contratos"]
    NG["nginx + WAF ModSecurity\nCSP / HSTS / Proxy /api"]
    KG["Kong 3.x DB-less (iac/api-manager)\n68 rutas OpenAPI · Rate limit · Correlation-ID"]
  end

  subgraph Microservicios["Microservicios de Negocio (Back-End)"]
    CA["core-api :8080\nGroovy / Spring Boot 4\nPatrón Borde-Control-Entidad · JWT RS256 · WebAuthn"]
    ML["scoring-ml :8000\nPython / FastAPI\nXGBoost (PD + SHAP) + RAG políticas"]
  end

  subgraph Persistencia["Capa de Datos (Base de Datos)"]
    OR[("Oracle 23ai · SCORE_PJL\n30 tablas tb_* + int_reto_webauthn\n12 vistas v_* · PKG_CREDITO")]
  end

  subgraph Externos["Ecosistema Institucional y Externo"]
    CO["Core Bancario · Nube Privada"]
    EX["Registro Civil · Buró AVAL · SB/SEPS · PLA/FT"]
  end

  WT --> NG
  AS --> NG
  NG --> KG
  KG --> CA
  CA -- "JDBC / PL-SQL" --> OR
  CA -- "REST interno (timeout 3 s, fallback GLM v15)" --> ML
  CA -- "REST + Idempotency-Key" --> CO
  CA -- "REST paralelo + Consentimiento LOPDP" --> EX
```

### Catálogo de módulos y dependencias (`dev/pjl-credito/`)

| Módulo / Servicio | Tecnología real | Responsabilidad | Depende de |
|---|---|---|---|
| `core-api/` | Groovy + Spring Boot 4 (JDK 21 / Gradle) | Orquestación de las 6 etapas del crédito (CU-01 a CU-06), autenticación JWT RS256 + WebAuthn/FIDO2, KYC + código dactilar, motor KISS GLM v15 / Nanocrédito v2, auditoría y programadores diarios | Oracle (`SCORE_PJL`), `scoring-ml`, integraciones Core/Externos (`/sim/**` en dev) |
| `scoring-ml/` | Python 3.12 + FastAPI + XGBoost + scikit-learn | Inferencia de probabilidad de impago (`POST /v1/pd`) con contribuciones SHAP nativas (< 300 ms) y explicación RAG sobre normativa cooperativa (`POST /v1/explicacion`) | Base de conocimiento `conocimiento/` y artefacto de modelo montado en `/app/modelos` (nunca versionado en Git) |
| `web-trx/` | Angular + TypeScript | Plataforma web transaccional para los 10 roles internos (Asesor, Analista, Riesgo, Comité, Operaciones, Cartera, Cobranza, Jefe de Agencia, Cumplimiento, Admin) | `shared/contracts` (generado desde `openapi-v1.yaml`) → `core-api` vía `nginx` |
| `app-socio/` | React + Vite + TypeScript (PWA) | App móvil/PWA del socio: simulador, firma LOPDP, solicitud con licitud de fondos, biometría WebAuthn, seguimiento, aceptación de oferta y pago idempotente | `shared/contracts` → `core-api` vía `nginx` |
| `shared/contracts/` | TypeScript (generado por `scripts/generar_contratos.py`) | Fuente única de tipos y DTOs compartidos entre `web-trx` y `app-socio` a partir de `docs/openapi-v1.yaml` | `dev/pjl-credito/docs/openapi-v1.yaml` |
| `database/` | Oracle SQL / PL-SQL (`01_esquema.sql`, `PKG_CREDITO`, migraciones) | Esquema relacional único `SCORE_PJL`, vistas `v_*`, integridad LOPDP por FK, candados de concurrencia y paquete transaccional `PKG_CREDITO` | Motor Oracle 23ai |
| `nginx/` | Nginx + ModSecurity WAF | Reverse proxy, cabeceras de seguridad (CSP, HSTS, `nosniff`, `X-Frame-Options`) y reglas WAF | `web-trx`, `app-socio`, `core-api` |
| `iac/` y `k8s/` | Terraform, Ansible, Kong DB-less, BPMN 2.0, Kustomize | Provisión de infraestructura objetivo, configuración de API Gateway (`kong.yaml`), definición de proceso (`proceso-credito-pjl.bpmn`), observabilidad y manifiestos Kubernetes (`NetworkPolicy`, `PDB`, `Ingress` TLS 1.3) | Contrato `openapi-v1.yaml` y artefactos publicados en GHCR |

### Decisiones de modularidad clave

1. **Patrón Borde–Control–Entidad en `core-api`:** separación estricta entre controladores REST (`frontera/`), reglas de negocio y orquestación (`control/`), y acceso a datos Oracle (`entidad/`).
2. **Aislamiento de `scoring-ml` con degradación elegante:** `core-api` invoca a `scoring-ml` con un *timeout* de 3 segundos; si el microservicio de ML no responde o el modelo no tiene marca `apto_produccion`, `core-api` resuelve automáticamente con el motor GLM v15 sin detener la operación ni romper contratos.
3. **Contrato como fuente única de verdad (*Contract-First*):** `docs/openapi-v1.yaml` (68 operaciones) alimenta `scripts/generar_contratos.py` (tipos TS en `shared/contracts`, `web-trx` y `app-socio`), `iac/api-manager/kong.yaml` y las pruebas de sincronización en CI (`validar_api_manager.py`).
4. **Eventos internos desacoplados:** al consolidar datos en CU-02 (`AFTER_COMMIT`), `core-api` publica `DatosConsolidados` para disparar la evaluación asíncrona (CU-03 / CU-4.1) con recuperación automática cada 5 minutos.

---

## 3. Correspondencia con las Vistas de Implementación y Despliegue (4+1)

| Vista 4+1 (SAD / ISO 42010) | Artefacto de diseño en el repositorio | Correspondencia real en `dev/pjl-credito/` |
|---|---|---|
| **Escenarios (Casos de Uso)** | [`docs/diagramas/plantuml/cu-01.svg`](../../diagramas/plantuml/cu-01.svg), [`cu-03.svg`](../../diagramas/plantuml/cu-03.svg) y [`ARQUITECTURA.md`](../../../dev/pjl-credito/docs/ARQUITECTURA.md) | 6 etapas / 19 historias principales (CU-1.1 a CU-6.3) trazadas extremo a extremo en `web-trx`, `app-socio` y `core-api` |
| **Vista Lógica y Procesos** | [`sd-00.puml`](../../diagramas/plantuml/sd-00.puml) a [`sd-06.puml`](../../diagramas/plantuml/sd-06.puml), [`dc-00.puml`](../../diagramas/plantuml/dc-00.puml) a [`dc-06.puml`](../../diagramas/plantuml/dc-06.puml), [`scoring-hibrido.puml`](../../diagramas/plantuml/scoring-hibrido.puml), [`ciclo-vida-modelo.puml`](../../diagramas/plantuml/ciclo-vida-modelo.puml) | Paquetes `frontera/`, `control/`, `entidad/` en `core-api`, `scoring-ml/src/` y flujo `iac/bpmn/proceso-credito-pjl.bpmn` |
| **Vista de Implementación (Componentes)** | [`arquitectura-general.puml`](../../diagramas/plantuml/arquitectura-general.puml), [`componentes.puml`](../../diagramas/plantuml/componentes.puml), [`seguridad-integraciones.puml`](../../diagramas/plantuml/seguridad-integraciones.puml) | Módulos `web-trx/`, `app-socio/`, `core-api/`, `scoring-ml/`, `shared/contracts/`, `nginx/`, `database/` validados por `scripts/run-tests.sh` |
| **Vista de Despliegue** | [`docs/diagramas/despliegue/despliegue_pjl_v5.drawio`](../../diagramas/despliegue/despliegue_pjl_v5.drawio), [`despliegue_pjl_v5.png`](../../diagramas/despliegue/despliegue_pjl_v5.png), [`despliegue.puml`](../../diagramas/plantuml/despliegue.puml), [`topologias-canal.puml`](../../diagramas/plantuml/topologias-canal.puml) | **Prototipo UAT verificable:** `docker-compose.yml`, `deployments/release/`, `deployments/kind-local/` y `k8s/` (Deployments, HPA/PDB, NetworkPolicies, Ingress TLS 1.3). **Objetivo institucional:** `iac/terraform/`, `iac/ansible/`, `iac/api-manager/` y `iac/waf/` |
| **Vista de Datos** | [`er-1.puml`](../../diagramas/plantuml/er-1.puml), [`er-2.puml`](../../diagramas/plantuml/er-2.puml), [`er-3.puml`](../../diagramas/plantuml/er-3.puml) | `database/01_esquema.sql` (30 tablas `tb_*` + `int_reto_webauthn`, 12 vistas `v_*`), `PKG_CREDITO` y migraciones versionadas en `database/migraciones/` |

---

## 4. Decisiones técnicas relevantes (ADRs)

Todas las decisiones arquitectónicas están registradas y versionadas en [`dev/pjl-credito/docs/adr/`](../../../dev/pjl-credito/docs/adr/README.md):

| ADR | Decisión | Justificación e impacto |
|---|---|---|
| [ADR 0001](../../../dev/pjl-credito/docs/adr/0001-oracle-unico-score-pjl.md) | Esquema Oracle único `SCORE_PJL` | Garantiza integridad referencial (incluyendo FK obligatoria a `tb_consentimiento_lopdp`) y atomicidad en `PKG_CREDITO`. |
| [ADR 0002](../../../dev/pjl-credito/docs/adr/0002-pd-hibrida-60-40.md) | PD maestra híbrida 60 % interna / 40 % buró | Combina poder predictivo propio (XGBoost/GLM v15) con comportamiento externo del buró AVAL. |
| [ADR 0003](../../../dev/pjl-credito/docs/adr/0003-evaluacion-asincrona.md) | Evaluación asíncrona por evento `DatosConsolidados` | Desacopla la recolección externa del motor de scoring, con ejecución idempotente y reintento automático. |
| [ADR 0004](../../../dev/pjl-credito/docs/adr/0004-simuladores-solo-dev-uat.md) | Simuladores externos solo en perfiles `dev`/`uat` | Impide que `/sim/**` quede expuesto en producción; validado por Kong y pruebas de seguridad. |
| [ADR 0005](../../../dev/pjl-credito/docs/adr/0005-redis-opcional.md) | Redis opcional | Reduce complejidad operativa en despliegue inicial; el estado crítico multi-réplica (retos WebAuthn, candados) se persiste en Oracle. |
| [ADR 0006](../../../dev/pjl-credito/docs/adr/0006-kubernetes-y-programador-distribuido.md) | Kubernetes con réplicas y programador distribuido | Permite escalar `core-api` (2–4 réplicas) asegurando ejecución única de jobs nocturnos (monitoreo 02:00, provisiones 02:30) mediante candado en Oracle. |
| [ADR 0007](../../../dev/pjl-credito/docs/adr/0007-spring-boot-4-por-seguridad.md) | Adopción de Spring Boot 4 en `core-api` | Elimina vulnerabilidades críticas presentes en Spring Boot 3.5 manteniendo compatibilidad con Groovy y JDK 21. |
| [ADR 0008](../../../dev/pjl-credito/docs/adr/0008-socio-sin-historial-buro.md) | Evaluación del socio sin historial en buró | Evita inventar un score de buró inexistente: deriva a `SUJETO_VERIFICACION` (o usa solo PD interna en KISS) mejorando inclusión financiera. |
| [ADR 0009](../../../dev/pjl-credito/docs/adr/0009-biometria-webauthn-y-codigo-dactilar.md) | Biometría multiplataforma WebAuthn/FIDO2 y código dactilar | Reemplaza el almacenamiento de plantillas biométricas (prohibido por SEPS-CE art. 5 num. 3) por llaves públicas WebAuthn con retos en Oracle (`int_reto_webauthn`) y filtro *knock-out* de código dactilar (solo resultado `S/N`, sin hash reversible). |

---

## 5. Articulación e integración con los demás roles

El flujo de trabajo DevOps (`feat/*` → `rol/<rol>` → `staging` → `main`) garantiza trazabilidad individual por rol y coherencia global bajo mi coordinación:

| Rol hermano | Responsable | Qué entrega Arquitectura | Qué recibe Arquitectura |
|---|---|---|---|
| **Seguridad** | Alberto Herrera (`rol/seguridad`) | ADRs de seguridad (0004, 0007, 0009), diseño de `NetworkPolicy`/TLS 1.3, arquitectura WebAuthn sin plantillas, revisión de PRs de pipeline y ramas por rol (`#41`, `#39`) | Auditorías OWASP/LOPDP (como las 11 observaciones cerradas en PR `#31`), Quality Gate de SonarQube, CodeQL/FindSecBugs y reportes de seguridad |
| **Front-End** | Josué Pardo (`rol/frontend`) | Contrato único `openapi-v1.yaml` (68 ops), tipos generados en `shared/contracts/`, revisión arquitectónica de PRs (`#29`, `#30`, `#33`–`#38`, `#40`) | Implementación desacoplada de `web-trx` (Angular) y `app-socio` (React PWA), pruebas unitarias/E2E y mejoras de CI (`#35`) |
| **Back-End** | Anthony Romero (`rol/backend`) | Patrón Borde–Control–Entidad, especificación de endpoints y contratos de integración (`core-socio`, `scoring-ml`), gobierno del backlog técnico | Servicios `core-api` y `scoring-ml`, pruebas de contrato/reglas de negocio (`#42`) y orquestación de las 6 etapas |
| **UX/UI** | Ronald Calderón (`rol/ux-ui`) | Alineación entre el Value Stream (CU-01 a CU-06), estados reales del expediente y permisos por rol | Tokens de diseño (`assets/tokens.css`), `DESIGN.md`, `PRODUCT.md` y validación UX de flujos críticos |
| **Base de datos** | Martin Ruiz (`rol/base-datos`) | Modelo lógico y trazabilidad ER ↔ SAD, requisitos de concurrencia multi-réplica (`int_reto_webauthn`, candados) y migraciones reversibles | Esquema Oracle `SCORE_PJL` (30 tablas `tb_*`, 12 vistas `v_*`), paquete `PKG_CREDITO`, scripts de migración y linaje de datos |

---

## 6. Evidencias verificables (GitHub, CI/CD, ML y Jira)

### A. Aportes y revisiones en GitHub
- **Implementación arquitectónica principal — [PR #31](https://github.com/Antera-Labs/guidelines/pull/31) *(fusionado en `staging`)*:** biometría WebAuthn/FIDO2 y validación de código dactilar (ADR 0009), retos multi-réplica en Oracle (`int_reto_webauthn`), auditoría en transacciones independientes (`REQUIRES_NEW`), sincronización de las 68 operaciones OpenAPI/Kong/contratos TS y actualización de los diagramas SAD, superando revisión de Seguridad (`astalberto`), CodeNarc (0 hallazgos), FindSecBugs, SonarQube Quality Gate y pruebas Oracle + E2E + WAF + DAST.
- **Articulación y revisión técnica de PRs del equipo:** revisión y aprobación arquitectónica de [PR #29](https://github.com/Antera-Labs/guidelines/pull/29), [PR #30](https://github.com/Antera-Labs/guidelines/pull/30), [PR #33](https://github.com/Antera-Labs/guidelines/pull/33), [PR #34](https://github.com/Antera-Labs/guidelines/pull/34), [PR #35](https://github.com/Antera-Labs/guidelines/pull/35), [PR #36](https://github.com/Antera-Labs/guidelines/pull/36), [PR #37](https://github.com/Antera-Labs/guidelines/pull/37), [PR #38](https://github.com/Antera-Labs/guidelines/pull/38) y [PR #41](https://github.com/Antera-Labs/guidelines/pull/41), además de diagnóstico arquitectónico de desincronización de `kong.yaml` en [PR #42](https://github.com/Antera-Labs/guidelines/pull/42).

### B. Integración y Entrega Continua (CI/CD)
- Workflows activos en [`.github/workflows/`](../../../.github/workflows/): `pr-policy.yml` (gobierno de ramas `rol/*`, `staging`, `main` y Conventional Commits), `ci-cd.yml` (detección por módulo, pruebas unitarias, contrato de herramientas, Compose/K8s/Terraform/Ansible, integración Oracle + E2E + WAF + DAST y `ci-ok`), `sast.yml` (CodeQL, CodeNarc, FindSecBugs) y `sonarqube.yml` (Quality Gate en `staging`).
- Verificación reproducible en local mediante `dev/pjl-credito/scripts/run-tests.sh` y `dev/pjl-credito/tests/ci/reproducir_ci_local.sh`.

### C. Entrenamiento del modelo candidato (sin PII en el repositorio)
- Se ejecutó un entrenamiento experimental en Google Colab sobre el consolidado histórico sin identificadores directos de cartera (**0 PII**; ningún archivo Excel, cifra interna de cartera ni artefacto entrenado se versiona en Git) usando el pipeline oficial de `scoring-ml`:
  - Modelo candidato: `xgb-pjl-real-20261227` (25 variables `vars-ml-v1`, 591 árboles) y análisis SHAP como insumo para la revisión de variables sensibles (`D-10`).
  - **Estado de gobierno (ISO/IEC 42001 · `AL-98`):** **NO apto para producción (`apto: false`)**. La evaluación temporal y por socios distintos (`validar.py`, registrada en `AL-98` y documentada en `docs/roles/seguridad/us-72-modelo-aprobado.md`) no cumplió el criterio de error máximo de calibración (`0.0472 > 0.02`). El paso a producción permanece bloqueado en `core-api` / `scoring-ml` hasta completar la recalibración y contar con el **acta firmada por Riesgos**.
  - Carga técnica comprobada en local dentro del contenedor `scoring-ml` en modo experimental (`GET /salud` → `modelo: xgb-pjl-real-20261227`, `pasajes: 19`), manteniendo el respaldo GLM v15 como red de seguridad.

### D. Gobernanza del backlog en Jira (`AL`)
- Supervisión y validación de la reorganización del tablero Jira (**108 claves preservadas**, **6 épicas funcionales `AL-15`–`AL-20`**, **19 historias principales** alineadas al SAD) y seguimiento de tareas propias:
  - **Completadas (`Listo`):** `AL-10`, `AL-75` (contratos y seguridad compartidos), `AL-76` (Docker Compose completo), `AL-77` (Kubernetes con escalado y recuperación) y `AL-81` (trazabilidad 4+1 y ADRs).
  - **En seguimiento (`En curso` / `Por hacer`):** `AL-90` (API Manager institucional — 68 rutas validadas en Kong), `AL-91` (BPMN), `AL-99` (políticas de riesgo con evidencia Colab/SHAP), `AL-101` (inclusión y cartera — PR `#13` verificado) y `AL-103` (aprobación final del SAD tras cierre del sprint).

---

## 7. Guía rápida para exponer desde este repositorio

1. **Punto de partida:** abrir [`docs/roles/README.md`](../README.md) y esta página (`docs/roles/arquitecto/README.md`) para mostrar la organización por ramas `rol/*` y el rol articulador del Arquitecto.
2. **Microservicios y contratos:** mostrar el diagrama Mermaid de la §2, [`dev/pjl-credito/docs/ARQUITECTURA.md`](../../../dev/pjl-credito/docs/ARQUITECTURA.md) y [`dev/pjl-credito/docs/openapi-v1.yaml`](../../../dev/pjl-credito/docs/openapi-v1.yaml) (68 operaciones que generan `shared/contracts/` y `kong.yaml`).
3. **Vistas 4+1 y Despliegue:** abrir [`docs/diagramas/despliegue/despliegue_pjl_v5.png`](../../diagramas/despliegue/despliegue_pjl_v5.png), [`docs/diagramas/plantuml/`](../../diagramas/plantuml/), [`docs/sad/`](../../sad/) y [`dev/pjl-credito/k8s/`](../../../dev/pjl-credito/k8s/README.md).
4. **Decisiones técnicas (ADRs):** abrir [`dev/pjl-credito/docs/adr/0009-biometria-webauthn-y-codigo-dactilar.md`](../../../dev/pjl-credito/docs/adr/0009-biometria-webauthn-y-codigo-dactilar.md) y [`0007-spring-boot-4-por-seguridad.md`](../../../dev/pjl-credito/docs/adr/0007-spring-boot-4-por-seguridad.md) junto con el [PR #31](https://github.com/Antera-Labs/guidelines/pull/31).
5. **Flujo DevOps y CI/CD:** mostrar [`CONTRIBUTING.md`](../../../CONTRIBUTING.md), los checks en verde de GitHub Actions (`pr-policy`, `ci-ok`, SonarQube Quality Gate) y los PRs integrados en `staging`.
