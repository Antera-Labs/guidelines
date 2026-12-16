# 01 · Auditoría inicial

- **Fecha:** 2026-12-14 · **Línea base:** rama `feat/alineacion-sad-v2.1.0` sobre `703ec18` (repositorio Antera-Labs/guidelines).
- **Referencia:** SAD v2.1.0 (`SAD_Padre_Julian_Lorente_v8_K.pdf`, 84 páginas). Donde el SAD, el prompt y el código difieren, prevalece el SAD.
- **Método:** lectura completa del SAD, inspección del repositorio, compilación y pruebas de la línea base, y búsqueda sistemática de cada requisito en el código (`git grep` sobre `HEAD`).

## Estado de la línea base

| Área | Encontrado en `703ec18` | Brecha frente al SAD |
|---|---|---|
| Monorepo (Tabla 8.1b) | Código en `src/UIs`, `src/Services`, `src/Database`, `src/Shared`; Compose partido en `deployments/docker-compose/` | Rutas distintas a las de la Tabla 8.1b; no existía `shared-core-security.jar`, `nginx/` ni `k8s/` |
| Oracle (§10) | 29 tablas, 9 `V_*` + 3 `LST_*`, `PKG_CREDITO`; PK `NUMBER(p) … BY DEFAULT ON NULL AS IDENTITY` | Faltaban 3 vistas `V_*`; `tb_socio.cedula` en vez de `identificacion`; sin `pd_interna/pd_buro/pd_maestra`, `score_num`, `categoria VARCHAR2(2)`, `tasa_raroc`, `factores_json`; `tb_decision` sin `id_evaluacion`, `veredicto_maestro`, `acta_comite`, `usuario_dec`; sin legalización, desgravamen ni novación; sin plan para `tb_dictamen_scoring` |
| Endpoints (Tabla 7.3) | 54 operaciones | Consentimiento devolvía **428** (SAD: 403); KYC sin 422 ni bloqueo PLA/FT; documentos 200 (SAD: 201); **`POST /cartera/monitoreo` y `POST /provisiones/calculo` expuestos** (CU-6.1/6.3 sin endpoint público); evaluación síncrona dentro de `datos-externos`; condiciones definibles antes del fallo del comité; sin legalización por el Jefe de Agencia |
| CU-02 / CU-03 | Consultas externas secuenciales | Sin `CompletableFuture`, sin evento `DatosConsolidados`, sin idempotencia ni recuperación |
| Scoring | KISS GLM v15 con PD maestra 60/40; Nanocrédito **50/50** con parámetros en código | El SAD fija 60/40 para todo el motor híbrido; parámetros del Producto 25 deben vivir en Oracle |
| Roles | 8 roles | Faltaban `JEFE_AGENCIA` (CU-05) y `CUMPLIMIENTO` (PLA/FT) |
| scoring-ml | Puerto 8090, sin sondas separadas, inferencia no medida | SAD: 8000; ASR de inferencia < 300 ms sin medición |
| Seguridad | JWT RS256, PBKDF2/BCrypt, CSP | Imágenes de core-api y scoring-ml como root; simuladores sin protección contra producción |
| Infraestructura | Compose; sin Kubernetes | Falta el namespace `pjl-credito`, HPA, Ingress, NetworkPolicies (§9) |
| Programador | Monitoreo y provisiones en todas las réplicas (se pedía activarlo en una sola) | Sin bloqueo distribuido |
| DevSecOps | 7 workflows, 4 rulesets; CodeQL, CodeNarc, SpotBugs, Trivy | SAD nombra 6 flujos; sin validación de OpenAPI, SQL ni K8s en CI |
| Documentación | README y ARQUITECTURA con rutas antiguas; sin ADR, sin CLAUDE.md, sin `docs/compliance` | — |

## Componentes objetivo e integraciones

Core bancario, AVAL, Registro Civil, SB/SEPS, UAFE y contabilidad existían **solo como simuladores** (`/sim/**`). ESB, MQ, API Manager, Identity Server, SSO/LDAP, BPMN y WAF no existían. Ninguno se presenta como operativo en este informe.

El detalle atómico (103 requisitos, estado inicial y final) está en [02-matriz-trazabilidad.csv](02-matriz-trazabilidad.csv).
