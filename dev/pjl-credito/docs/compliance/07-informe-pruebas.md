# 07 · Informe de pruebas

Todas ejecutadas el 2026-12-14 en Windows 11 + Docker Desktop. «Verificado» significa ejecutado con resultado observado; lo no ejecutado se indica como tal.

## 1. Construcción

| Qué | Comando | Resultado |
|---|---|---|
| Todo el producto | `./scripts/run-tests.sh api`, `ml`, `web`, `movil` | OK los cuatro |
| Imágenes | `docker build` de core-api (con `--build-context shared-core-security=…`), scoring-ml, web-trx, app-socio, database | OK; usuarios 10001 / 10001 / 101 / 101 |

## 2. Unitarias, contrato y calidad

| Suite | Resultado |
|---|---|
| core-api JUnit (`MotorScoringTest`, `ContratoOpenApiTest`, `SeguridadCompartidaTest`) | **24 pruebas, 0 fallos**, también tras subir a Spring Boot 3.5.16 |
| scoring-ml pytest | **9 passed**; incluye sondas, 60/40 en la base de conocimiento y `test_inferencia_medida_y_bajo_el_asr` (p95 de `inferenciaMs` < 300 ms sobre 50 llamadas, **laboratorio**) |
| Contrato OpenAPI | `generar_contratos.py --verificar`: 54 operaciones · 17 esquemas · sin cambios |
| Tipos compartidos | `tsc --strict` sobre `shared/contracts/src` (incluye `movil-nativa.ts`): 0 errores |
| CodeNarc | main: 0 P1, 13 P2, 14 P3 · test: 0 P1, 1 P2, 7 P3 (umbral del build: 0 P1) |
| SpotBugs + FindSecBugs | 0 hallazgos. La IP de auditoría ya no se lee de `X-Forwarded-For`: Tomcat la toma solo de los proxies de confianza (`PJL_PROXIES_CONFIABLES`, `ProxiesConfiablesTest`). `FiltroCorrelacion` excluido: el header pasa por lista blanca |

## 3. Oracle y migraciones (Oracle Free 23)

| Prueba | Resultado |
|---|---|
| Instalación limpia `01…05` + validación | «Validación SAD v2.1.0: OK», 0 objetos inválidos |
| Imagen `database/Dockerfile` | init 01–05, INVALIDOS=0, «DATABASE IS READY» |
| Migración de una base con esquema y datos anteriores + 03 + 04 + validación | OK |
| Reversión | Columnas anteriores restauradas; conteos iguales (socios 60, evaluaciones 60, decisiones 65, créditos 40); 0 inválidos |
| Re-migración y re-ejecución sobre base ya migrada | Sin DDL aplicado; validación OK |
| Dependencias PostgreSQL/MongoDB/Qdrant | 0 coincidencias en código y configuración |
| `tb_dictamen_scoring` | **No probado**: ninguna base de prueba tiene la tabla |

## 4. Extremo a extremo (CU-01…CU-06)

`python3 -I tests/e2e/flujo_sad.py --api …` contra core-api + scoring-ml + Oracle reales, integraciones simuladas: **32/32**. Detalle en [evidencias/e2e-2026-12-14.log](evidencias/e2e-2026-12-14.log). Incluye seguridad (401/403), LOPDP 403 (determinista: revoca y vuelve a firmar), KYC 422 PLA/FT para personal y socio, 60/40, idempotencia, comité con acta, desembolso concurrente [201, 409], legalización, desistimiento y Nanocrédito sin antigüedad parametrizada → zona gris. Sin Redis.

## 5. Programador distribuido

Dos réplicas de core-api (`replica-a`, `replica-b`) con el cron cada 15 s sobre la misma base: solo una ejecutó 6.1 y 6.3; `tb_subetapa` registró fecha y réplica; una auditoría por tipo; sin bloqueos persistentes en `v$locked_object`.

## 6. Frontends

Compilación de producción verde (web-trx y app-socio). Las imágenes arrancan sobre nginx 1.31: `/healthz` 200, proxy `/api` 200, cabeceras CSP, `X-Frame-Options: DENY`, `nosniff`. **No hay pruebas de interfaz en navegador** (guardas RBAC, vista de evaluación, CU-05).

## 7. Seguridad funcional

- `GuardiaSimulador`: con `SPRING_PROFILES_ACTIVE=simulador` y `PJL_ENTORNO=produccion` core-api **no arranca** («no puede activarse en producción»).
- Recifrado BCrypt: los usuarios que iniciaron sesión tienen `{bcrypt}`; uno sin sesión conserva `{pbkdf2…}`.
- `devops/scripts/archivos-sensibles.sh`: sin hallazgos.

## 8. Infraestructura

`kubectl apply --dry-run=client -k k8s/`: 26 objetos. `kubeconform -strict` (K8s 1.33): 26/26 válidos. `docker compose config -q` (desarrollo y release): OK. **Nada desplegado en un clúster.**

## 9. CI

actionlint y shellcheck sin hallazgos. Los jobs nuevos (integración Oracle + E2E, OpenAPI, kubeconform, contextos de build) **no se han ejecutado en GitHub**; el comando de validación SQL del job se probó localmente.

## No ejecutado (primera iteración)

Rendimiento y carga, resiliencia (caída de scoring-ml durante una corrida E2E, caída entre commit y evento), pruebas de UI, cobranza y novación en E2E, TLS 1.3 con certificado, CodeQL local, ASR 99,9 % / 40 % / 80 %.

---

# Segunda iteración · 2026-12-14 (directiva de cierre de brechas)

Lo anterior se conserva como registro de la primera iteración. Aquí, lo ejecutado después de migrar core-api a
Spring Boot 4.1.3 (ADR-0007). Cada fila tiene un registro en `evidencias/`.

## 10. Unitarias y calidad (Spring Boot 4.1.3 / Groovy 5.0.8)

| Suite | Resultado |
|---|---|
| core-api JUnit | **39 pruebas, 0 fallos**: `ConsultasParalelasTest` 2 (buró y SB/SEPS en paralelo, CU-2.2), `MotorScoringTest` 21 (incluye el nivel Plata del Nanocrédito), `ContratoOpenApiTest` 1, `SeguridadCompartidaTest` 3, `IntegracionResilienciaTest` 6, `DecodificadorJwtTest` 6 ([junit-core-api](evidencias/junit-core-api-2026-12-14.log)) |
| CodeNarc | 0 P1 en main y test (umbral del build) |
| Trivy (4 imágenes, criterio del release, sin exclusiones) | **0 CRITICAL / 0 HIGH** en core-api, scoring-ml, web-trx y app-socio ([trivy-imagenes](evidencias/trivy-imagenes-2026-12-14.txt)) |
| actionlint (workflows con los pasos nuevos) | Sin hallazgos |
| shellcheck `deployments/kind-local/verificar.sh` | Sin hallazgos |
| Terraform 1.13.5 / Ansible 2.19.15 | `validate` Success; `--syntax-check` y `ansible-lint` (production) sin hallazgos ([iac-validacion](evidencias/iac-validacion-2026-12-14.log)) |

## 11. E2E sobre Docker Compose (Oracle real, integraciones simuladas)

| Prueba | Resultado |
|---|---|
| `flujo_sad.py` (1 réplica y 2 réplicas con crons rápidos) | **32/32** ([e2e-boot4](evidencias/e2e-boot4-2026-12-14.log)) |
| `riesgos_sad.py` con `--ml-contenedor --api-contenedor --programador-rapido` | **42/42, 0 omitidas** ([riesgos](evidencias/riesgos-2026-12-14.log)): autorización vertical (10) y JWT manipulado; IDOR (5 → 404) sin efectos; cobranza CU-6.2 completa; concurrencia (5 → 1 evaluación); respaldo GLM con scoring-ml detenido y vuelta a XGBoost; caída de core-api tras el commit → una sola decisión al recuperar; SD-06 con 2 réplicas (una ejecución diaria, categorías, MORA_CRITICA, provisiones Σ API = Σ Oracle) |
| `dictamen_scoring_test.py` | Tabla v1 sintética (4 casos) y variante UUID: inspección, migración idempotente, respaldo íntegro y validación OK ([dictamen-scoring](evidencias/dictamen-scoring-2026-12-14.log)) |

## 12. Kubernetes real (kind) y navegador

| Prueba | Resultado |
|---|---|
| `deployments/kind-local/verificar.sh` (corrida final) | **44/45** ([k8s-kind](evidencias/k8s-kind-2026-12-14.log)). La única falla: la segunda pasada de `riesgos_sad.py` (la de SD-06) no encontró datos para la novación, porque la primera había usado el único crédito apto. Sus comprobaciones de SD-06 con réplicas reales pasaron todas. Se rehízo la sección de novación para que cree su propia operación de origen |
| `riesgos_sad.py` en kind tras esa corrección | **40/40** (3 omitidas que requieren controlar contenedores Docker: respaldo GLM, caída y recuperación, y SD-06, ya verificadas en §11 y en la corrida anterior) ([riesgos-k8s](evidencias/riesgos-k8s-2026-12-14.log)) |
| `flujo_sad.py` en kind | **32/32** |
| Playwright (Chromium) contra el Ingress de kind | **42/42** ([navegador-kind](evidencias/navegador-kind-2026-12-14.log)): guardas RBAC, interceptor JWT, pantallas de CU-01…CU-06 por rol, carga diferida, CU-05 con OPERACIONES, evaluación con 5 C's, RAROC, modelo, filtros y decisión; app-socio con consentimientos LOPDP (revocables), simulador, originación sin biometría, seguimiento, PWA (manifiesto y service worker) y 403 en el canal del personal; sin errores JS ni violaciones de CSP |

## 13. Rendimiento (experimental; no son los ASR institucionales)

`tests/rendimiento/medir_latencia.py` contra el despliegue en kind (un nodo de Docker Desktop, 8 GB; port-forward a
un pod de cada Service; 16 clientes concurrentes). Datos sintéticos e integraciones simuladas
([rendimiento-kind](evidencias/rendimiento-kind-2026-12-14.log)).

| Operación | p50 | p95 | p99 | Errores | Rendimiento |
|---|---|---|---|---|---|
| `GET /api/v1/solicitudes` (bandeja) | 91,8 ms | 142,3 ms | 158,2 ms | 0/300 | 167 req/s |
| `GET /api/v1/cartera` | 59,9 ms | 92,0 ms | 100,7 ms | 0/300 | 248 req/s |
| `GET /api/v1/solicitudes/{id}` (expediente) | 98,0 ms | 144,0 ms | 173,6 ms | 0/300 | 154 req/s |
| `POST /api/v1/auth/login` (BCrypt, costo deliberado) | 579,5 ms | 851,0 ms | 999,3 ms | 0/100 | 26 req/s |
| `POST /v1/pd` scoring-ml (red + modelo) | 45,5 ms | 70,6 ms | 81,5 ms | 0/300 | 333 req/s |
| **Inferencia XGBoost (`inferenciaMs`)** | 4,97 ms | **12,42 ms** | 18,65 ms | — | — |
| Dictamen SD-02 → SD-03 (`datos-externos`, 10 solicitudes) | 67,8 ms | 124,6 ms | — | — | — |

Lectura: el **ASR < 300 ms de inferencia (ASR-01) se cumple con holgura en este entorno** (p95 12,4 ms), como en el
laboratorio. La proporción de dictamen automático en la muestra (9 de 10: 3 aprobados, 6 rechazados, 1 a comité) es de
datos sintéticos: **no es el ASR del 80 %**, que se mide sobre solicitudes viables reales. Escalabilidad: el HPA llevó
core-api a 4 y scoring-ml a 6 réplicas bajo carga (09 §7). 99,9 % de disponibilidad y −40 % de tiempo de colocación
no se pueden medir sin operación real; los mecanismos que los soportan (réplicas, PDB, sondas, rolling update sin
cortes, autorrecuperación, recuperación de evaluaciones) están verificados en 09 y en §11.

## Lo que sigue sin ejecutarse

- Los jobs de CI en GitHub (integración con `riesgos_sad.py`, prueba de `tb_dictamen_scoring`, rendimiento): validados
  con actionlint y ejecutados localmente; **pendientes de verificación remota** (no se hizo push).
- CodeQL local.
- ASR de operación (99,9 %, −40 %, 80 %): requieren producción y una línea base.
- Integraciones reales e IdP real: bloqueadas por falta de contratos y credenciales institucionales.

# Tercera iteración · 2026-12-15 (directiva de cierre final)

Todo en local, sin commit ni push. Las integraciones son **simuladas**; ningún resultado de esta sección es una medición de producción.

## 14. Unitarias y contratos (core-api, Boot 4.1.3)

JUnit **63/63** (tras la corrección de la bandeja UTC): ConsultasParalelas 2, ContratoOpenApi 1, DecodificadorJwt 6, IdpFederado 6, IntegracionContratos 6, IntegracionResiliencia 6, Mensajeria 6, MotorScoring 21, ParametrosInstitucionales 6, SeguridadCompartida 3.

CodeNarc: P1 0 en main y en test. SpotBugs: 2 notas `SERVLET_HEADER`, en `UsuarioActual` y `FiltroCorrelacion`. En los dos casos la cabecera solo va a la bitácora, y en el caso de la correlación se valida con una expresión regular. Contratos: 58 operaciones y 19 esquemas (`generar_contratos.py --verificar`).

## 15. Docker Compose con base nueva (pila `pjl-v210-verif`, 2 réplicas de core-api)

| Prueba | Resultado | Evidencia |
|---|---|---|
| E2E CU-01…06 (`flujo_sad.py`) | **32/32** | [e2e-flujo-docker](evidencias/e2e-flujo-docker-2026-12-15.log) |
| E2E de riesgo A–K, estricto (`--exigir-completo`, base recién instalada con 29 `TB_*` y los 2 disparadores de auditoría) | **65/65, 0 omitidas**: autorización vertical y horizontal, IDOR, cobranza, SD-06, respaldo GLM con scoring-ml detenido, caída de core-api y recuperación SD-03, concurrencia, novación, parámetros institucionales, ESB y auditoría inmutable | [e2e-riesgos-docker](evidencias/e2e-riesgos-docker-2026-12-15.log) |
| WAF ModSecurity CRS 4.31 | **21/21**, y E2E a través del WAF **32/32** (sin falsos positivos) | [waf](evidencias/waf-2026-12-15.log) |
| APM local (Prometheus, Grafana, OTel) | **20/20**: métricas ASR generadas y raspadas, 14 reglas evaluadas, trazas recibidas por el colector, correlación | [observabilidad](evidencias/observabilidad-2026-12-15.log) |
| Migración `2026-12-15_auditoria_solo_insercion` sobre una base **existente** | Validación previa falla (esperado); migración ×2 (idempotente); validación 6/6; reversión; nueva migración y validación OK | [auditoria-solo-insercion](evidencias/auditoria-solo-insercion-2026-12-15.log) |
| `tb_dictamen_scoring` con estructuras `SINTETICO-PRUEBA` | 9/9 | [dictamen-scoring](evidencias/dictamen-scoring-2026-12-15.log) |

**Datos de prueba agotados (observado y explicado).** Varias corridas de `riesgos_sad.py` sobre la **misma** base agotan los socios aptos. En la tercera corrida, el filtro de endeudamiento rechazó a todos los «socios libres» y fallaron 3 comprobaciones que necesitan un crédito aprobado (novación, parámetros, ESB): 52/55, 0 omitidas. Es una propiedad de los datos sintéticos, no del sistema. La batería estricta se ejecuta una vez por base nueva, como en el job `integracion` del CI y en kind. Esto también explica el 44/45 de la iteración anterior.

**Métrica en memoria tras un reinicio (observado y explicado).** Después de la prueba F (core-api-1 se mata y se reinicia), `pjl_colocacion_horas` vuelve a 0 hasta el siguiente desembolso: los contadores de Micrometer viven en memoria, y `increase()` y `rate()` toleran el reinicio. La verificación se repitió después de un flujo con desembolsos y dio 20/20. En Kubernetes, Prometheus tiene que raspar cada pod (descubrimiento de pods), no el Service.

## 16. Otras verificaciones locales

| Prueba | Resultado | Evidencia |
|---|---|---|
| Trivy, 5 imágenes (CRITICAL/HIGH con corrección, sin exclusiones) | 0 / 0 en core-api, scoring-ml, web-trx, app-socio y oracle | [trivy-imagenes](evidencias/trivy-imagenes-2026-12-15.txt) |
| TDE en una base desechable | 13/13 | [tde-activacion](evidencias/tde-activacion-2026-12-15.log) |
| BPMN y API Manager (Kong 3.9.1 en vivo) | Generadores sincronizados; validadores OK (40 comprobaciones) | [iac-bpmn-api-manager](evidencias/iac-bpmn-api-manager-2026-12-15.log) |
| Terraform y Ansible | `terraform test` 4/4; lint production 0 fallas; convergencia idempotente | [iac-terraform-ansible](evidencias/iac-terraform-ansible-2026-12-15.log) |
| App nativa (React Native) | `tsc` OK; 12/12 pruebas; `npm audit` 0 | [app-nativa](evidencias/app-nativa-2026-12-15.log) |

# Cuarta iteración · 2026-12-15 (directiva de recuperación)

Sobre el código final, en local, sin commit ni push. Estas cifras reemplazan a las de las secciones 14 a 16 cuando la prueba es la misma: los archivos de evidencia se volvieron a generar.

## 17. Resultados

| Prueba | Resultado | Evidencia |
|---|---|---|
| JUnit de core-api | **74/74**, 11 de ellas de equivalencia con los libros Excel | [ci-local](evidencias/ci-local-2026-12-15.log), [23](23-validacion-modelos-financieros.md) |
| pytest de scoring-ml | **15/15** | [ci-local](evidencias/ci-local-2026-12-15.log) |
| App nativa | 12/12 | [ci-local](evidencias/ci-local-2026-12-15.log) |
| Contratos OpenAPI | 61 operaciones, 19 esquemas, sincronizados | [ci-local](evidencias/ci-local-2026-12-15.log) |
| E2E CU-01…06 | **32/32** | [e2e-flujo-docker](evidencias/e2e-flujo-docker-2026-12-15.log) |
| E2E de riesgo A–K, estricto, base nueva | **67/67**, 0 omitidas (2 nuevas, del reporte diario) | [e2e-riesgos-docker](evidencias/e2e-riesgos-docker-2026-12-15.log) |
| WAF | 21/21 ataques y E2E 32/32 a través del WAF | [waf](evidencias/waf-2026-12-15.log) |
| DAST (OWASP ZAP) | 0 alertas altas o medias; ningún 5xx | [dast](evidencias/dast-2026-12-15.log) |
| Observabilidad, con almacén de logs | 24/24, 4 de ellas del almacén de logs | [observabilidad](evidencias/observabilidad-2026-12-15.log) |
| Navegador (Playwright) en Docker | **42/42** | [navegador-docker](evidencias/navegador-docker-2026-12-15.log) |
| Migración del reporte diario | Validación, reversión, migración repetida y validación final | [reporte-diario](evidencias/reporte-diario-2026-12-15.log) |
| Trivy, 5 imágenes finales | 0 CRITICAL y 0 HIGH, sin exclusiones | [trivy-imagenes](evidencias/trivy-imagenes-2026-12-15.txt) |
| CI local | 10/10 etapas | [16](16-validacion-ci-local.md) |
| Kubernetes (kind) | **46/46**, con E2E 32/32 y riesgos 67/67 sin omisiones | [k8s-kind](evidencias/k8s-kind-2026-12-15.log) |
| Mediciones de los ASR | Ver [25](25-mediciones-atributos-calidad.md) | [mediciones](evidencias/mediciones-2026-12-15.json) |

## 18. Defectos encontrados al probar y corregidos

| Defecto | Cómo apareció | Corrección |
|---|---|---|
| En producción, el modelo XGBoost sintético habría intervenido en la PD | Revisión del flujo con `evaluarMotor` | core-api ignora los modelos sin `aptoProduccion`; prueba `enProduccionUnModeloNoAprobadoNoInterviene` |
| El Nanocrédito que falla un filtro recibía nivel BRONCE | Equivalencia con el libro (E29) | Sin nivel |
| La CSP bloqueaba una fuente de `app-socio` | Playwright: 41/42 | `vite.config.ts` ya no incrusta fuentes; la CSP no cambió |
| core-api intentaba publicar métricas OTLP en un destino inexistente, con un aviso por minuto | Logs | Desactivado: las métricas salen por Prometheus |

**Corridas fallidas que no eran del producto:** la primera prueba de navegador se hizo desde un origen que CORS rechaza, con razón (403). La primera de DAST no interpretó la URL del contrato. Las dos se repitieron bien configuradas.

No se repitieron, porque nada de lo que prueban cambió: TDE en base desechable, migración de `tb_dictamen_scoring` y convergencia de Ansible. Sus evidencias son del mismo día.

## 19. Lo que no se ejecutó

- GitHub Actions sobre los cambios locales, incluido CodeQL (exige push).
- Integraciones reales, IdP real y cualquier prueba en infraestructura de la cooperativa.
- Compilación nativa para Android e iOS.

# Quinta iteración · 2026-12-15 (auditoría final y SAD v2.2.0)

Sobre el código final. Reemplaza las cifras anteriores de las mismas pruebas.

## 20. Resultados

| Prueba | Resultado | Evidencia |
|---|---|---|
| JUnit de core-api | **84/84** | [junit](evidencias/junit-core-api-2026-12-15-v22.log) |
| pytest de scoring-ml · app nativa | 15/15 · 12/12 | [ci-local](evidencias/ci-local-2026-12-15-v22.log) |
| E2E CU-01…06, base nueva | 32/32 | [flujo](evidencias/e2e-flujo-docker-2026-12-15-v22.log) |
| E2E de riesgo A–L, estricto | **72/72**, 0 omitidas | [riesgos](evidencias/e2e-riesgos-docker-2026-12-15-v22.log) |
| Validación del esquema Oracle, base nueva | 3 validaciones correctas | [validación](evidencias/validacion-oracle-2026-12-15-v22.log) |
| Migraciones del 2026-12-15: ida, vuelta y repetición | 11 pasos, todos como se esperaba | [migraciones](evidencias/migraciones-2026-12-15-v22.log) |
| Navegador (Playwright) | 42/42 | [navegador](evidencias/navegador-docker-2026-12-15-v22.log) |
| WAF | 21/21 y E2E 32/32 a través del WAF | [waf](evidencias/waf-2026-12-15-v22.log) |
| Observabilidad | 25/25 | [observabilidad](evidencias/observabilidad-2026-12-15-v22.log) |
| Trivy, 5 imágenes | 0 CRITICAL y 0 HIGH con corrección | [trivy](evidencias/trivy-imagenes-2026-12-15-v22.txt) |
| CI local, con el script corregido | 10/10 etapas | [16](16-validacion-ci-local.md) |

La primera corrida de observabilidad falló por una falsa alarma del detector de datos sensibles. Se corrigió el detector y se repitió sobre los mismos registros ([28 §2](28-auditoria-independiente-final.md)).

Después de la prueba de navegador solo cambió el formato de `expediente.html`, sin tocar su contenido. La compilación y las pruebas de `web-trx` se repitieron; Playwright no.

## 21. Evidencias anteriores que siguen valiendo, y su límite

- **Kubernetes (kind), 46/46:** es del código previo a esta iteración. Los manifiestos no cambiaron; las imágenes sí.
- **DAST:** es del código previo. Desde entonces no hay endpoints nuevos.
- **TDE, Ansible, `tb_dictamen_scoring` y app nativa:** nada de lo que prueban cambió.

# Sexta iteración · 2026-12-15 (verificación final)

Todo se repitió sobre el código final, con las cinco imágenes reconstruidas y bases nuevas. Los registros llevan el sufijo `-final`; sus horas están en UTC, por eso muchos dicen 16 de diciembre.

## 22. Resultados

| Prueba | Resultado | Evidencia |
|---|---|---|
| JUnit de core-api | **84/84**, 0 omitidas | [junit](evidencias/junit-core-api-2026-12-15-final.log) |
| Vitest de web-trx · de app-socio | **49/49 · 29/29** (antes había 3 y 0) | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| pytest de scoring-ml · de los generadores | 27/27 · 27/27 | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| App nativa · scripts de la CI | 12/12 · 58/58 | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| E2E CU-01 a CU-06 | 32/32 | [flujo](evidencias/e2e-flujo-docker-2026-12-15-final.log) |
| E2E de riesgo A–L | 72/72, 0 omitidas | [riesgos](evidencias/e2e-riesgos-docker-2026-12-15-final.log) |
| Esquema de Oracle | 3 validaciones correctas | [validación](evidencias/validacion-oracle-2026-12-15-final.log) |
| Navegador, en Docker y por el Ingress de kind | 42/42 y 42/42 | [docker](evidencias/navegador-docker-2026-12-15-final.log), [kind](evidencias/navegador-kind-2026-12-15-final.log) |
| WAF | 21/21, y 32/32 a través de él | [waf](evidencias/waf-2026-12-15-final.log) |
| Observabilidad | 25/25 en la segunda corrida | [observabilidad](evidencias/observabilidad-2026-12-15-final.log) |
| DAST | 0 alertas altas o medias, 0 respuestas 5xx | [dast](evidencias/dast-2026-12-15-final.log) |
| Trivy, 5 imágenes | 0 CRITICAL y 0 HIGH con corrección | [trivy](evidencias/trivy-imagenes-2026-12-15-final.txt) |
| JDBC sobre TLS (prueba nueva) | 4/4 | [jdbc-tls](evidencias/jdbc-tls-2026-12-15-final.log) |
| Kubernetes en kind | **51/51**, con E2E 32/32 y riesgos 72/72 | [k8s-kind](evidencias/k8s-kind-2026-12-15-final.log), [09](09-informe-infraestructura.md) |
| Contraste con los Excel | 6.432 de 6.432 cifras | [22 §6](22-trazabilidad-fuentes-financieras.md) |
| CI local | 10/10 etapas | [16](16-validacion-ci-local.md) |
| SonarQube local | 2 avisos abiertos, cobertura 92,5 % | [sonar](evidencias/sonar-local-2026-12-15-final.json), [08 §7](08-informe-seguridad.md) |

## 23. Corridas que no cuentan como aprobadas

- **Riesgos, primera corrida:** se cortó al reiniciarse la sesión de trabajo. Se repitió todo desde cero, con otra base.
- **Observabilidad, primera corrida: 24/25.** `pjl_colocacion_horas` marcaba 0 porque la prueba de riesgos reinicia core-api y sus contadores viven en memoria. Se repitió sin cambiar la prueba, después de otro desembolso.

## 24. Lo que no se repitió

Migraciones, TDE, Ansible contra un host, `tb_dictamen_scoring` y la medición del dictamen automático conservan su evidencia anterior. Nada de lo que prueban cambió desde entonces.

## 25. Socio sin historial en el buró (2026-12-16)

Pruebas del cambio descrito en el [ADR 0008](../adr/0008-socio-sin-historial-buro.md), en una pila Docker propia con datos sintéticos.

| Prueba | Resultado | Evidencia |
|---|---|---|
| JUnit de core-api | 88/88 (4 nuevas) | [junit](evidencias/junit-core-api-2026-12-16-sin-historial.log) |
| Vitest y compilación de web-trx | Correctos. Aviso: `expediente.css` pesa 12,11 kB y el límite de aviso es 12 kB | `run-tests.sh web` |
| E2E CU-01 a CU-06 | 32/32 | [flujo](evidencias/e2e-flujo-docker-2026-12-16-sin-historial.log) |
| E2E de riesgo A–L | 73/73 (1 nueva) | [riesgos](evidencias/e2e-riesgos-docker-2026-12-16-sin-historial.log) |
| `inclusion-y-cartera.sql` en Oracle | Las cuatro consultas se ejecutan. Sus cifras son sintéticas y no se informan | — |

La primera corrida de riesgo dio 72/73: el caso de prueba nuevo declaraba pocos bienes y el filtro de endeudamiento del 70 % lo rechazó, como debía. Se corrigió el dato de prueba, no el motor.

No se repitieron Kubernetes, WAF, DAST, Trivy ni la prueba en navegador: su evidencia es del código anterior a este cambio.

## 26. Correcciones de la revisión técnica (2026-12-16)

Cinco observaciones sobre el [ADR 0008](../adr/0008-socio-sin-historial-buro.md) y los indicadores INC-01 e INC-02. Pila Docker propia, creada desde cero con las imágenes reconstruidas, datos sintéticos e integraciones simuladas.

| Prueba | Resultado | Evidencia |
|---|---|---|
| JUnit de core-api | 96/96 | [junit](evidencias/junit-core-api-2026-12-16-revision.log) |
| INC-01 e INC-02 en Oracle, con datos controlados | 34/34 | [sql](evidencias/inclusion-cartera-2026-12-16-revision.log) |
| Migraciones: ida, vuelta, repetición y bloqueo | 15/15 pasos | [migraciones](evidencias/migraciones-2026-12-16-revision.log) |
| Validaciones del esquema, con una evaluación sin PD guardada | 8/8 | [validación](evidencias/validacion-oracle-2026-12-16-revision.log) |
| E2E CU-01 a CU-06 | 32/32 | [flujo](evidencias/e2e-flujo-docker-2026-12-16-revision.log) |
| E2E de riesgo A–L | 80/80 (7 nuevas) | [riesgos](evidencias/e2e-riesgos-docker-2026-12-16-revision.log) |
| Navegador real | 42/42 | [navegador](evidencias/navegador-docker-2026-12-16-revision.log) |
| CI local: formato, tipos, Vitest (51 y 29), contratos, CodeNarc, SpotBugs, Semgrep, secretos, IaC y Trivy | Correcta | [ci](evidencias/ci-local-2026-12-16-revision.log) |

Además, los motores dieron el mismo resultado antes y después en 4.000 casos sintéticos **con** buró (2.000 de cada uno). Es una comprobación de regresión, no una calibración.

La prueba de migraciones encontró un error en la migración nueva: no hallaba `04_vistas.sql` al ejecutarla como indica el README. Se corrigió antes de la corrida final.

Los montos e ingresos son datos de prueba: no validan ninguna política. No se repitieron Kubernetes, WAF ni DAST: su evidencia es del código anterior.

## 27. Contraofertas del Nanocrédito (2026-12-16)

Corrección descrita en [35](35-tercera-revision-contraofertas.md). Pila Docker propia con la base recién creada, datos sintéticos e integraciones simuladas.

| Prueba | Resultado | Evidencia |
|---|---|---|
| Solicitud bloqueada, antes y después en la misma base | Antes: 93 fallos y sigue en 3.1. Después: una evaluación y oferta de $131 | [registro](evidencias/contraoferta-bloqueada-2026-12-16.log) |
| JUnit de core-api | 107/107 (7 nuevas) | [junit](evidencias/junit-core-api-2026-12-16-contraoferta.log) |
| INC-01, INC-01b e INC-02 en Oracle | 38/38 | [sql](evidencias/inclusion-cartera-2026-12-16-contraoferta.log) |
| E2E CU-01 a CU-06 | 32/32 | [flujo](evidencias/e2e-flujo-docker-2026-12-16-contraoferta.log) |
| E2E de riesgo A–M | 87/87 (5 nuevas) | [riesgos](evidencias/e2e-riesgos-docker-2026-12-16-contraoferta.log) |
| Navegador real | 42/42 | [navegador](evidencias/navegador-docker-2026-12-16-contraoferta.log) |
| Validaciones del esquema | Sin fallas | [validación](evidencias/validacion-oracle-2026-12-16-contraoferta.log) |
| CI local, 8 etapas, con SpotBugs y Semgrep | Correcta | [ci](evidencias/ci-local-2026-12-16-contraoferta.log) |

Los motores dan el mismo resultado que antes en 4.000 casos sintéticos con buró. Ninguno necesitaba el ajuste.

La primera corrida de riesgo dio 86/87: el fallo provocado por la prueba nueva afectaba también a la consolidación y la solicitud no llegaba a 3.1. Se corrigió la prueba, no el código.

Las pruebas se repitieron después de integrar `staging` y de revisar la captura de excepciones de la recuperación. Salvo el registro de la solicitud bloqueada y la validación del esquema, la evidencia es de esa última corrida.

No se repitieron Kubernetes, WAF, DAST ni migraciones. No hay cambios de esquema.

## 28. WAF con las reglas corregidas (2026-12-22)

Pila Docker propia con base nueva, código de `staging` (PR #18 incluido), datos sintéticos e integraciones simuladas. Es el WAF local, no el institucional.

| Prueba | Resultado | Evidencia |
|---|---|---|
| Ataques, peticiones legítimas y log (`ataques_waf.py`) | 33/33 (12 nuevas) | [waf](evidencias/waf-2026-12-22.log) |
| Las mismas pruebas con la configuración anterior | 7 fallas de 33: detectan los defectos corregidos | [waf](evidencias/waf-2026-12-22.log) |
| E2E CU-01 a CU-06 a través del WAF | 32/32, sin falsos positivos | [waf](evidencias/waf-2026-12-22.log) |
| E2E de riesgo A–M, directo a core-api | 108/108 | [waf](evidencias/waf-2026-12-22.log) |

La prueba anterior (21/21) no veía tres defectos, ya corregidos: el WAF rechazaba claves legítimas con `;`, `$(` o `../`; su log guardaba el JWT de las peticiones registradas y fragmentos de esas claves; y `//actuator` o `/actuator;x=1` esquivaban la regla de rutas internas, aunque el gateway respondía 404. El job de integración del CI repite ahora estas pruebas.

## 29. Validación de identidad, KYC (2026-12-28 y 29)

Pila Docker propia con base nueva, datos sintéticos e integraciones simuladas. Resultados del [29/12](evidencias/us-02-kyc-2026-12-29.log), con staging integrado y el KYC sin transacción durante las consultas externas. El navegador y scoring-ml son del [28/12](evidencias/us-02-kyc-2026-12-28.log).

| Prueba | Resultado |
|---|---|
| core-api, con CodeNarc y SpotBugs | 231/231 (16 del KYC) |
| web-trx · app-socio · scoring-ml | 83/83 · 40/40 · 27/27 |
| E2E CU-01 a CU-06 | 46/46 |
| E2E de riesgo | 142/142 (7 nuevas), 0 omitidas |
| Migración `sin_hash_dactilar`: ida, vuelta, repetición y freno con datos | Correcta |
| `migraciones_test.sh` completo | 21 de 23 pasos |

Los pasos 3 y 4 de `migraciones_test.sh` fallan por una causa anterior: la validación del 2026-12-15 exige 29 tablas `tb_*` y hay 30 desde que el PR #31 agregó `tb_credencial_webauthn`. Queda para Base de datos.

No se repitieron Kubernetes, WAF ni DAST.

## 30. Aprobación del modelo de PD (2026-12-29)

US-72. Pruebas automáticas con carteras artificiales; ningún dato de la cooperativa. Resultados en [us-72](evidencias/us-72-modelo-aprobado-2026-12-29.log).

| Prueba | Resultado |
|---|---|
| scoring-ml | 44/44 (17 nuevas) |
| core-api, con CodeNarc y SpotBugs | 232/232 (1 nueva) |
| Contratos y diagramas | Sin cambios |

No se repitieron los E2E ni el navegador. Tampoco se evaluó una solicitud en un despliegue con el perfil de producción: exige las integraciones reales.
