# PROGRESS · Alineación con el SAD v2.1.0

Última actualización: 2026-12-16 (contraofertas del Nanocrédito). Rama local `feat/scoring-sin-historial-buro`, con PR hacia `staging`. La sexta iteración ya está en `staging` (PR #12).
Referencia: SAD v2.1.0 («SAD_Padre_Julian_Lorente_v8_K»). Informe de cierre: [33](33-informe-final-entrega.md).

## Punto de control (para reanudar sin repetir trabajo)

<!-- CONTROL -->
**2026-12-15 · sexta iteración (verificación final).** Informe de cierre: [33](33-informe-final-entrega.md).

| Etapa | Estado | Documento |
|---|---|---|
| Auditoría independiente | Hecha: 11 defectos, corregidos | [28](28-auditoria-independiente-final.md) |
| Los 21 pendientes, uno por uno | Hecha: 0 con trabajo técnico pendiente | [29](29-resolucion-requisitos-pendientes.md) |
| Dictamen automático | Hecha: 33,3 %, con causas y sensibilidad | [30](30-analisis-dictamen-automatico.md) |
| Calibración del modelo | Hecha: ningún método cumple; sigue el GLM v15 | [24](24-entrenamiento-validacion-ml.md) |
| SAD v2.2.0 y diagramas | Hecha, **pendiente de aprobación** | [docs/V9](../../../../docs/V9/README.md), [31](31-matriz-cambios-SAD-v2.2.0.csv) |
| Auditoría cruzada | Hecha: 37 de 37 cambios coherentes; ningún requisito eliminado | [32](32-auditoria-cruzada-codigo-SAD.md) |
| Pruebas sobre el código final | Hechas, incluidas Kubernetes (51/51) y DAST | [07 §22](07-informe-pruebas.md) |
| SonarQube local | Hecho: 2 avisos abiertos para revisión humana, cobertura 92,5 % sin contar core-api | [08 §7](08-informe-seguridad.md) |
| Contraste con los Excel | Hecho: 6.432 de 6.432 cifras | [22 §6](22-trazabilidad-fuentes-financieras.md) |

**Siguiente paso:** revisión de la persona responsable. Faltan el push, la aprobación del SAD v2.2.0 y las entregas de la cooperativa ([17](17-requisitos-institucionales-pendientes.md)).

Recursos temporales: la pila y el clúster `pjl-v210-verif` y el SonarQube local están eliminados. Cachés reutilizables: volúmenes `pjl-gradle-cache`, `pjl-npm-cache`, `pjl-trivy-cache` e imágenes `pjl-credito-*:2.1.0-local`. No son de este trabajo y no se tocan: contenedores `pjl-sad-prueba-*`, volúmenes `pjl-credito_oracle-datos` y `credito-app_oracle-datos`.

**2026-12-16 · revisión del score alterno.** El socio sin historial en el buró ya no recibe un score supuesto ([ADR 0008](../adr/0008-socio-sin-historial-buro.md)); pruebas en [07 §25](07-informe-pruebas.md). La conformidad no cambia: 82 de 103. Quedan para Riesgos las decisiones de [17 §E](17-requisitos-institucionales-pendientes.md).

**2026-12-16 · correcciones de la revisión técnica.** Cinco observaciones del PR #13 corregidas en la misma rama ([11](11-registro-modificaciones.md)); pruebas en [07 §26](07-informe-pruebas.md). La conformidad no cambia. Falta una metodología aprobada para la PD del Nanocrédito sin buró.

**2026-12-16 · contraofertas del Nanocrédito.** Una contraoferta con menos plazo podía pasar el límite de carga y dejar la solicitud en 3.1. Corregido en la misma rama ([35](35-tercera-revision-contraofertas.md)); pruebas en [07 §27](07-informe-pruebas.md). La conformidad no cambia.

**2026-12-21 · TLS y red interna repetidos en kind.** Tras el cambio del Ingress (PR #18): **60/60**, E2E 32/32 y riesgos 108/108 ([09](09-informe-infraestructura.md), [k8s-kind](evidencias/k8s-kind-2026-12-21.log)). Se corrigieron un corte de scoring-ml al apagar pods y una lectura simultánea del simulador. La conformidad no cambia.

**2026-12-22 · WAF (US-68).** Reglas corregidas y probadas en local ([07 §28](07-informe-pruebas.md)) y guía de traslado ([operacion-waf](../operacion-waf.md)). La conformidad no cambia: SEC-11 sigue bloqueado hasta que TI decida la posición (D-24) y active el WAF institucional.

**2026-12-29 · Aprobación del modelo de PD (US-72).** La marca `apto_produccion` ya no basta: hacen falta los criterios cumplidos, el acta y el mismo archivo validado ([11](11-registro-modificaciones.md)); pruebas en [07 §30](07-informe-pruebas.md). La conformidad no cambia: ningún modelo está aprobado y en producción decide el GLM v15.

**2026-12-28 · KYC (US-02, CU-1.2).** Diez desvíos corregidos, el último el 2026-12-29 ([11](11-registro-modificaciones.md)); pruebas en [07 §29](07-informe-pruebas.md). La conformidad no cambia: el Registro Civil y las listas siguen simulados. Faltan la validación de la migración por Base de datos, acordar con ella qué se hace con la columna del hash, que el PR #59 conserva, y que la cooperativa confirme quién autoriza más intentos.

## Métrica

Fuente: `python3 -I docs/compliance/calcular_conformidad.py` sobre [02](02-matriz-trazabilidad.csv).
La métrica principal es la **estricta**: requisitos verificados entre requisitos obligatorios aplicables. Los bloqueados cuentan en el denominador.

**Vigente (2026-12-15): 79,6 % estricto, 82 de 103.** Prototipo 89,2 % (74/83) · preparación objetivo 100 % (12/12) · despliegue operativo 0 % (0/12) · documental 100 % (8/8) · seguridad 84,6 % (11/13) · integraciones reales 12,5 % (1/8).

Evolución hasta la segunda iteración:

| | Inicio de la segunda iteración | Final de la segunda iteración |
|---|---|---|
| Requisitos en la matriz | 103 (101 obligatorios aplicables y 2 opcionales) | 105 (103 obligatorios aplicables y 2 opcionales). Se añaden MR-06 e INF-09; no se elimina ninguno |
| **Cumplimiento verificado estricto** | **59,4 %** (60/101) | **76,7 %** (79/103) |
| Prototipo funcional (SAD «Implementado») | 78,0 % ponderado (53 verificados, 20 sin verificar) | **85,5 %** estricto (71/83) |
| Preparación objetivo (SAD «Objetivo») | 6,8 % ponderado | **0 %** estricto (0/12): nada [Objetivo] está desplegado; la preparación está en [14](14-preparacion-arquitectura-objetivo.md) |
| Arquitectónica y documental | 90,6 % ponderado | **100 %** (8/8) |
| Avance ponderado (1 / 0,5 / 0,25; secundario, no es conformidad) | — | 79,4 % |

## Lo que se hizo en la segunda iteración (2026-12-14)

| Frente | Resultado | Evidencia |
|---|---|---|
| CVE-2026-47884 y CVE-2026-47890 | **Resueltos** con la migración a Spring Boot 4.1.3, Framework 7.0.11 y Groovy 5.0.8. Las 4 imágenes quedan con 0 CRITICAL y 0 HIGH corregibles, sin `.trivyignore`. La migración es una desviación del SAD («Spring Boot 3.5 / Groovy 4») pendiente de aprobación: ADR-0007, **MR-06 bloqueado**. Desde el 2026-12-21 usa 4.1.4 por CVE-2026-118028 (Tomcat) | [trivy-core-api](evidencias/trivy-core-api-2026-12-21.txt), [trivy-imagenes](evidencias/trivy-imagenes-2026-12-14.txt), [trivy-core-api-boot4](evidencias/trivy-core-api-boot4-2026-12-14.txt), [ADR-0007](../adr/0007-spring-boot-4-por-seguridad.md) |
| Los 20 requisitos «implementado no verificado» | Quedan 2 sin verificar, los dos de CI remoto (DSO-01 y DSO-05). El resto se verificó con pruebas que leen Oracle, auditoría y estados (no solo códigos HTTP), o se reclasificó en la matriz con su motivo. Se corrigieron 2 IDOR (`desistir` y `pagar`) | [07 §10–13](07-informe-pruebas.md) |
| E2E de riesgo (`riesgos_sad.py`) | Autorización horizontal y vertical, IDOR, cobranza, novación, concurrencia, idempotencia, caída y recuperación, respaldo GLM v15 y SD-06: Docker 42/42 (antes de añadir la sección de novación) y kind 40/40 (con ella) | [riesgos](evidencias/riesgos-2026-12-14.log), [riesgos-k8s](evidencias/riesgos-k8s-2026-12-14.log) |
| Navegador real (Playwright, Chromium) | 42/42 contra el Ingress de kind, en web-trx (Angular) y app-socio (React) | [navegador-kind](evidencias/navegador-kind-2026-12-14.log) |
| Kubernetes real (kind, 1 nodo) | 44/45 en el despliegue completo. La única falla es de datos de prueba y se corrigió (riesgos 40/40 después). Verificados: TLS 1.3, NetworkPolicies aplicadas, HPA hasta 4 y 6 réplicas bajo carga, autorrecuperación, rolling update y rollback, persistencia de Oracle, E2E y SD-06 con réplicas reales | [09](09-informe-infraestructura.md), [k8s-kind](evidencias/k8s-kind-2026-12-14.log) |
| Resiliencia de integraciones | `PoliticaIntegracion` (tiempos y reintentos configurables y validados). Solo se reintentan los GET; acreditaciones y débitos nunca | `IntegracionResilienciaTest` 6/6 |
| Preparación del IdP externo (SSO, MFA) | `DecodificadorJwt`: emisor, rol y `amr` validados. Desactivado por defecto | `DecodificadorJwtTest` 6/6, [14](14-preparacion-arquitectura-objetivo.md) |
| Mapeo de clases DC/SD | 45 filas, sin clases vacías | [13](13-mapeo-clases-dc.md) |
| `tb_dictamen_scoring` | Migración de inspección, respaldo y plantilla condicional, probada en Oracle. DB-10 queda **bloqueado**: falta la estructura real | [dictamen-scoring](evidencias/dictamen-scoring-2026-12-14.log) |
| TDE | Verificado como **no activo**: `VEREDICTO|TDE_NO_ACTIVO` | [tde-verificacion](evidencias/tde-verificacion-2026-12-14.log) |
| Terraform / Ansible | `validate`, `fmt` y `ansible-lint` OK. **No se aplicó nada** | [iac-validacion](evidencias/iac-validacion-2026-12-14.log) |
| Rendimiento | Inferencia p95 12,4 ms (ASR-01 < 300 ms). API p95 entre 92 y 144 ms en kind. **No mide** los ASR institucionales | [rendimiento-kind](evidencias/rendimiento-kind-2026-12-14.log), [07 §13](07-informe-pruebas.md) |
| CI | Nuevos pasos en el job `integracion`: riesgos, dictamen y rendimiento. actionlint OK. **Pendientes de ejecución en GitHub** | `.github/workflows/ci-cd.yml` |

## Batería final (2026-12-14)

| Prueba | Resultado |
|---|---|
| core-api: `gradlew clean test codenarcMain codenarcTest spotbugsMain bootJar` | JUnit **39/39**. CodeNarc 0 P1. SpotBugs: 1 nota informativa (SERVLET_HEADER). bootJar OK |
| scoring-ml: pytest | 9/9 |
| web-trx (`ng build --configuration production`) · app-socio (`vite build` + PWA) | OK · OK |
| `generar_contratos.py --verificar` | 54 operaciones · 17 esquemas · sin cambios |
| `flujo_sad.py` (Docker y kind) | 32/32 · 32/32 |
| `riesgos_sad.py` (Docker, sin la sección de novación · kind, con ella) | 42/42 · 40/40 (3 omitidas en kind: controlan contenedores Docker) |
| Playwright en kind | 42/42 |
| `verificar.sh` en kind | 44/45 (la falla es de datos de prueba; corregida) |
| Trivy, 4 imágenes (CRITICAL y HIGH con corrección) | 0 / 0 |
| kustomize (base y overlay) y `apply --dry-run=server` | OK |
| actionlint · shellcheck · búsqueda de secretos | OK · OK · OK |

## Desviaciones registradas (requieren aprobación; no se presentan como conformidad)

- **MR-06**: Spring Boot 4.1 y Groovy 5 frente a Boot 3.5 y Groovy 4 del SAD. Motivo: los CVE no tienen corrección OSS en 6.2.x. ADR-0007; necesita aprobación arquitectónica.
- **7 workflows** frente a los 6 del SAD. Se conservan los 7 controles; los rulesets están activos en GitHub (MR-05 verificado).
- **Fusión de motores**: MotorReglasPoliticas, MotorFinancieroCapacidad y MotorSegmentacionRiesgo están dentro de MotorScoring, con la responsabilidad intacta ([13](13-mapeo-clases-dc.md)).

## Bloqueos (no se resuelven desde el repositorio)

- Parámetros institucionales (CU3-08): antigüedad mínima del Nanocrédito, tasa de desgravamen y componentes completos del RAROC. Afectan también a CU5-01 y CU5-03.
- Integraciones reales INT-01…05: core bancario, AVAL, Registro Civil, SB/SEPS y UAFE. Contabilidad (INT-06): adaptador listo, sin plan de cuentas.
- Estructura real de `tb_dictamen_scoring` (DB-10).
- [Objetivo] sin infraestructura: ESB, MQ, API Manager, IdP, LDAP, SAML2, WAF, TDE, logs inmutables, APM y app nativa React Native (INT-07, SEC-10, SEC-11, INF-07, INF-09, FE-04).
- ASR-02, ASR-03 y ASR-04 (99,9 %, −40 %, 80 %): necesitan operación real y una línea base.

## Acciones externas necesarias

1. Aprobación (o rechazo) arquitectónica de ADR-0007 y MR-06. Mientras falte, no hay conformidad tecnológica completa.
2. Entrega de los parámetros institucionales y de los contratos de integración, con credenciales en un gestor de secretos.
3. Estructura y datos reales de `tb_dictamen_scoring` para ejecutar su transformación.
4. Ejecutar en GitHub el job `integracion` y CodeQL (DSO-01, DSO-05). Requiere push, **no autorizado en esta iteración**.
5. Infraestructura [Objetivo] y medición de los ASR en operación.

---

## Historial · primera iteración (conservado sin cambios)


Última actualización: 2026-12-14. Rama `feat/alineacion-sad-v2.1.0` (sin commit). Referencia: SAD v2.1.0 («SAD_Padre_Julian_Lorente_v8_K»).

## Fases

| Fase | Estado | Evidencia |
|---|---|---|
| 1 Auditoría y plan | Hecha | [01](01-auditoria-inicial.md), [02](02-matriz-trazabilidad.csv) (103 requisitos), [03](03-plan-implementacion.md) |
| 2 Monorepo (Tabla 8.1b) | Hecha | web-trx, app-socio, core-api, scoring-ml, nginx, k8s, database, docs/openapi-v1.yaml, shared/contracts, **shared/core-security (shared-core-security.jar)** |
| 3 Oracle `SCORE_PJL` | Hecha y verificada | Instalación limpia, migración, reversión y re-ejecución en Oracle Free 23; `2026-12-14_sad_v2_1_0_validacion.sql` OK |
| 4 Endpoints (Tabla 7.3) | Hecha y verificada | E2E 32/32 (`evidencias/e2e-2026-12-14.log`) |
| 5 scoring-ml / PD 60/40 / Nanocrédito v2 | Hecha y verificada | pytest 9/9 (p95 de inferencia < 300 ms en laboratorio); JUnit 24/24 |
| 6 Frontends | Compilan (web y movil OK); guardas RBAC; contratos [Objetivo] de la app nativa | Sin pruebas de interfaz en navegador |
| 7 Integraciones | Solo simuladores (dev/UAT), con guardia contra producción (verificada) | Las integraciones reales están **bloqueadas** |
| 8 Seguridad | JWT RS256, BCrypt con recifrado, RBAC, LOPDP 403, PLA/FT 422, CSP, sin root | SSO/LDAP/MFA/WAF/TDE: pendientes [Objetivo] |
| 9 Infraestructura | Compose válido; K8s 26 objetos válidos (dry-run y kubeconform); **no desplegado** | IaC sin validar (no hay terraform ni ansible) |
| 10 DevSecOps | CI: OpenAPI, kubeconform, Oracle+E2E, contextos de build; actionlint y shellcheck OK | Los jobs nuevos **no se han ejecutado en GitHub** |
| 11 Pruebas y trazabilidad | Hecha | [04](04-trazabilidad-vista-logica.md)–[07](07-informe-pruebas.md) |
| 12 Auditoría final y porcentajes | Hecha | [12](12-informe-cumplimiento-final.md): prototipo 78,0 % · objetivo 6,8 % · documental 90,6 % |

## Vulnerabilidades (Trivy, CRITICAL/HIGH con corrección)

| Imagen | Antes | Después | Tratamiento |
|---|---|---|---|
| core-api | 10 C / 26 H | **2 C abiertas** | Spring Boot 3.5.16, Tomcat 10.1.63, Jackson 2.21.10 y `apt-get upgrade`. Quedan CVE-2026-47884 y CVE-2026-47890 (spring-webmvc 6.2.19; solo hay corrección en 7.0.9). No son alcanzables (no hay XsltView ni SSE), pero **falta decidir**: migrar a Spring Boot 4 o aceptar formalmente el riesgo. Hasta entonces, el release bloquea core-api. |
| web-trx · app-socio | 3 C / 75 H | 0 | nginx-unprivileged 1.31-alpine y `apk upgrade`; arranque, `/healthz`, proxy `/api` y CSP verificados |
| scoring-ml | 0 | 0 | — |

## Bloqueos y pendientes institucionales

- Parámetros: antigüedad mínima del Nanocrédito (hoy deriva a zona gris), tasa de desgravamen (NULL = 0) y componentes completos del RAROC.
- CU-05: alcance de los pendientes de garantía real y del Monto Esperado.
- Estructura real de `tb_dictamen_scoring` desconocida: la migración la respalda, pero la transformación no se ha probado.
- Contratos y acceso al core, AVAL, Registro Civil, SB/SEPS, UAFE y contabilidad: no disponibles.
- Hay 7 workflows y el SAD nombra 6: se registra como desviación.
- ASR: 99,9 %, −40 % y 80 % sin medir (requieren operación real).

## Pendiente

1. Decisión sobre los 2 CVE de Spring (ver arriba).
2. Ejecutar en GitHub los jobs nuevos del CI (integración Oracle+E2E, kubeconform, build con `.build-contexts`).
3. Ampliar pruebas: UI (Playwright), cobranza, novación, recuperación tras caída, MORA_CRITICA, autorización por recurso.
