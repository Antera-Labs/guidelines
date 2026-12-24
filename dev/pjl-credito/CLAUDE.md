# CLAUDE.md · pjl-credito

Prototipo del SAD v2.1.0 (Cooperativa Padre Julián Lorente). **El SAD prevalece sobre el código y sobre este archivo.**
El SAD oficial es el v2.1.0. El v2.2.0 (`docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx`, en la raíz del repositorio) es una **propuesta sin aprobar**: no lo uses para dar un requisito por cumplido.
El estado de conformidad está en `docs/compliance/` (empieza por `PROGRESS.md` y `33-informe-final-entrega.md`).

## Comandos (desde esta carpeta)

| Qué | Comando |
|---|---|
| Todo en Docker | `make up` · `make down` · `make reset` |
| Pruebas | `./scripts/run-tests.sh api` · `ml` · `web` · `movil` · `todo` |
| Contratos OpenAPI y tipos TS | `python3 scripts/generar_contratos.py` (CI: `--verificar`) |
| Datos de prueba | `python3 -I scripts/generar_datos_prueba.py` → `database/05_datos_prueba.sql` |
| E2E CU-01…06 | `python3 -I tests/e2e/flujo_sad.py --api http://localhost:8080` (con el sistema levantado) |
| E2E a través del WAF | `docker compose --profile waf up -d --build`, luego `python3 -I tests/e2e/flujo_sad.py --api http://localhost:8089 --sim http://localhost:8080` |
| E2E de riesgo A–M (autorización, IDOR, cobranza, SD-06, respaldo GLM, caída y recuperación, concurrencia, novación, parámetros, ESB y asientos contables, auditoría inmutable, mora propia, garantía respaldada y contraoferta del Nanocrédito) | `PJL_E2E_ORACLE_CONEXION=… python3 -I tests/e2e/riesgos_sad.py --oracle-contenedor <oracle> --ml-contenedor … --api-contenedor … --programador-rapido --exigir-completo` (crons rápidos exportados antes de `up`). En kind: `--oracle-exec … --k8s-namespace … --k8s-caida-pod … --api-caida …` (lo hace `verificar.sh`) |
| Navegador real (Playwright) | ver `tests/navegador/README.md` |
| Migración `tb_dictamen_scoring` | `python3 -I tests/database/dictamen_scoring_test.py --oracle-contenedor <oracle>` |
| Migraciones «garantía respaldada», «campos obligatorios» y «PD no determinada» (base desechable: cambia el esquema) | `PJL_E2E_ORACLE_CONEXION=… bash tests/database/migraciones_test.sh <oracle-desechable>` |
| Indicadores INC-01 e INC-02 (datos controlados y `ROLLBACK`) | `PJL_E2E_ORACLE_CONEXION=… python3 -I tests/database/inclusion_cartera_test.py --oracle-contenedor <oracle>` |
| Rendimiento experimental | `python3 -I tests/rendimiento/medir_latencia.py --api … [--ml …]` (no mide los ASR institucionales) |
| Mediciones de los ASR (disponibilidad, colocación, dictamen automático) | `python3 -I tests/rendimiento/medir_asr.py --api http://127.0.0.1:8080 …` (en Windows usa `127.0.0.1`, no `localhost`: la resolución IPv6 añade 2 s) |
| Sensibilidad del dictamen (motores reales, parámetros experimentales) | `python3 -I tests/rendimiento/sensibilidad_dictamen.py --oracle-contenedor … --medicion <json de medir_asr> --salida …` |
| DAST (OWASP ZAP, solo contra una pila desechable) | `bash tests/dast/ejecutar_zap.sh <red> <url-interna> <url-externa> <informe.json>` |
| Observabilidad (Prometheus, Grafana, OTel, Loki) | `make up-observabilidad` y `python3 -I tests/observabilidad/verificar_observabilidad.py [--prometheus … --grafana … --api …]` (sin argumentos: solo promtool) |
| WAF (ModSecurity CRS) | `python3 -I tests/waf/ataques_waf.py --waf http://localhost:8089 --waf-contenedor pjl-credito-waf-1` (traslado al WAF institucional: `docs/operacion-waf.md`) |
| BPMN y API Manager | `python3 scripts/generar_bpmn.py --verificar` · `python3 -I tests/iac/validar_bpmn.py` · `python3 -I tests/iac/validar_api_manager.py [--kong]` |
| JDBC sobre TLS (crea y elimina su propio Oracle) | `bash tests/database/jdbc_tls_test.sh pjl-credito-oracle:2.1.0-local pjl-credito-core-api:2.1.0-local` |
| Contraste con los Excel (los libros nunca van a Git) | instrucciones al inicio de `tests/excel/contraste_excel.py`; el motor corre con `./gradlew contrasteExcel` |
| Cobertura de Python y pruebas de los generadores | `bash scripts/cobertura_python.sh <informe.xml>` (dependencias: `tests/scripts/requirements.txt`) |
| TDE (base desechable) | `python3 -I tests/database/tde_activacion_test.py --oracle-contenedor <oracle-desechable>` |
| App nativa [Objetivo] | `cd app-nativa && npm install && npm run typecheck && npm test` (Node ≥ 22.18 y openssl) |
| Diagramas del SAD desde el código | `python3 scripts/generar_diagramas_sad.py` (CI: `--verificar`); figuras de casos de uso: `scripts/generar_figuras_cu.py` |
| Word del SAD v2.2.0 (propuesta) | `scripts/generar_sad_v2_2_0.py` (usa `sad_word.py` y el original v2.1.0, que no se modifica) y luego `python3 -I tests/documentacion/verificar_sad_word.py --nuevo … --original …` |
| Conformidad | `python3 -I docs/compliance/calcular_conformidad.py` (falla si una evidencia no existe) |
| CI local (sin GitHub) | `bash tests/ci/reproducir_ci_local.sh [etapas]` desde esta carpeta (ver `docs/compliance/16-validacion-ci-local.md`) |
| K8s (solo YAML) | `kubectl apply --dry-run=client -k k8s/` |
| K8s real (kind) | `deployments/kind-local/README.md` → `verificar.sh` (elimina pods: solo corre si el contexto es un clúster kind) |

## Reglas

- **BCE** en core-api: `frontera/` (REST, sin lógica) → `control/` (servicios, motores) → `entidad/` (Oracle). `integracion/` son adaptadores; `simulador/` solo con el perfil `simulador`.
- **Contratos:** el origen único es `scripts/generar_contratos.py`. No edites a mano `docs/openapi-v1.yaml`, `shared/contracts/src/index.ts` ni los `contratos.ts` de las apps. Si cambias un endpoint, regenéralos; `ContratoOpenApiTest` lo exige.
- **Sin endpoints públicos** para CU-03, CU-4.1, CU-6.1 ni CU-6.3 (SAD Tabla 7.3). La evaluación la dispara el evento `DatosConsolidados`, y el monitoreo y las provisiones, el `Programador` con candado en Oracle.
- **Oracle `SCORE_PJL`:** 29 tablas `tb_*` del SAD, 12 `V_*`, 3 `LST_*`, `PKG_CREDITO`, más los complementarios `PAR_*` (parámetros versionados), `INT_MENSAJE_SALIDA` (bandeja hacia el ESB) y `REP_DIARIO` (reporte diario de CU-6.3). `tb_auditoria` es de solo inserción (disparadores): no la actualices ni la borres. Un cambio de esquema = edición de `01…04` **y** una migración en `database/migraciones/` con reversión y validación. Las tablas se cargan con `NLS_LENGTH_SEMANTICS=CHAR`.
- **Scoring:** PD maestra = 0,60 × interna + 0,40 × buró. No inventes coeficientes, tasas ni parámetros institucionales: los del Nanocrédito viven en `tb_producto_credito.parametros_json` (producto 25) y los pendientes en `PAR_VALOR` (`OFICIAL` vs `SINTETICO_UAT`, doble control). En producción, sin valor `OFICIAL` la decisión se bloquea. Lo que falte se registra en `docs/compliance/10-dependencias-y-bloqueos.md` y `17-requisitos-institucionales-pendientes.md`. Ningún LLM decide. Las fórmulas se verifican contra los Excel de la cooperativa en `EquivalenciaExcelTest` (los libros nunca van a Git). Pricing y RAROC son cosas distintas: sin capital económico y costo del capital oficiales, el RAROC es `null`. En producción solo interviene un modelo ML con `aptoProduccion = true`; si no, decide el GLM v15 (`docs/compliance/24-…`).
- **Controles de crédito:** la mora propia vigente es filtro duro; la garantía solo puntúa con un documento validado, con tipo y valor; el Monto Esperado va de 0 a lo aprobado. No muevas umbrales para acercarte al 80 % de dictamen automático (`30-analisis-dictamen-automatico.md`).
- **Contabilidad (INT-06):** `ContabilidadServicio` publica asientos con DEBE = HABER por la bandeja. Las cuentas van como `PENDIENTE_INSTITUCIONAL`: no inventes un plan de cuentas.
- **Diagramas:** si cambias clases, rutas, tablas o flujos, regenéralos; la CI falla si no coinciden con el código.
- **Integraciones:** los simuladores no son integraciones reales; no los presentes como tales. `GuardiaSimulador` impide usarlos en producción.
- **Seguridad:** sin secretos en Git, imágenes ni logs. Contenedores sin root. Cada endpoint lleva `@PreAuthorize`, y `/movil/**` filtra por el `idSocio` del token.
- **Versiones:** core-api usa Spring Boot 4.1 / Groovy 5 para cerrar CVE-2026-47884/47890; el SAD dice Boot 3.5 / Groovy 4. Es una desviación pendiente de aprobación (ADR-0007, MR-06 bloqueado): no la presentes como conformidad. No vuelvas a Boot 3.5 sin una corrección OSS de esos CVE.
- **Trivy:** el criterio del release es CRITICAL/HIGH con corrección = 0 y **sin exclusiones** (`.trivyignore` no se usa).
- **Integraciones:** solo se reintentan consultas GET (`PoliticaIntegracion`); acreditaciones y débitos nunca. El IdP externo (`PJL_IDP_*`) es preparación [Objetivo], desactivada por defecto.
- **Redis** es [Opcional] y está deshabilitado: nada puede depender de él.
- No declares un ASR (99,9 %, 40 %, 80 %, < 300 ms) como cumplido sin una medición registrada en `docs/compliance/07-informe-pruebas.md`. Las métricas de UAT sintético no son mediciones del ASR.
- **[Objetivo]:** distingue preparación verificada, implementación técnica local y despliegue operativo institucional (`docs/compliance/15-…`). Validar en local no es desplegar; TDE no está activo en ninguna base del proyecto.
- Al cerrar una tarea que cambie la conformidad, actualiza `docs/compliance/PROGRESS.md` y `02-matriz-trazabilidad.csv`. Cada requisito verificado enlaza un archivo de evidencia concreto.
