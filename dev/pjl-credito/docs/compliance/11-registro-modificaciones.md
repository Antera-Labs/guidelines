# 11 · Registro de modificaciones

Rama `feat/alineacion-sad-v2.1.0`, sin commit. Base `703ec18`. `git diff HEAD --shortstat` (antes de esta documentación): 208 archivos, +2310 / −1736, más 26 rutas nuevas sin seguimiento. Las reubicaciones se hicieron con `git mv`, de modo que conservan la historia.

| Área | Cambios |
|---|---|
| Monorepo | `src/UIs/web` → `web-trx`; `src/UIs/movil` → `app-socio`; `src/Services/*` → `core-api`, `scoring-ml`; `src/Database/oracle` → `database`; `src/Shared/contracts` → `shared/contracts`; `deployments/docker-compose/*` → `docker-compose.yml`; `.env.example` a la raíz del producto |
| Nuevo | `nginx/`, `k8s/`, `iac/`, `database/Dockerfile`, `database/migraciones/2026-12-14_sad_v2_1_0{,_rollback,_validacion}.sql` + README, `shared/core-security/`, `shared/contracts/src/movil-nativa.ts`, `tests/e2e/flujo_sad.py`, `docs/adr/`, `docs/compliance/`, `CLAUDE.md`, `core-api/.build-contexts` |
| core-api | `EvaluacionServicio` (evento `DatosConsolidados`), `EjecucionConfig`, `GuardiaSimulador`, `Programador` con `CandadoProgramador`; `SolicitudServicio` (403, PLA/FT, paralelismo, comité, CU-05); `Controladores` y `MovilController` (201, 422, validación, legalización; sin monitoreo ni cálculo de provisiones); `SeguridadConfig` (roles nuevos, despacho de error, sondas); recifrado BCrypt; `Cedula` movida a shared-core-security; Spring Boot 3.5.16, Tomcat 10.1.63, Jackson 2.21.10; Dockerfile sin root, con parches de SO y el contexto de la biblioteca |
| Base de datos | `01…05` alineados (identidades, columnas, 3 vistas nuevas, PKG con legalización, desgravamen, novación, duplicados, `MORA_CRITICA`); parámetros del Producto 25 en `parametros_json`; recompilación en `05` |
| scoring-ml | Puerto 8000, `/salud/live`, `/salud/ready`, `inferenciaMs`; imagen multi-etapa sin root; conocimiento actualizado a v2.1.0 (60/40) |
| Motor | Nanocrédito 60/40 (`nano-digital-v2-h6040`), parámetros desde Oracle, redondeo a 2 decimales |
| web-trx | Vista de evaluación (PD 60/40, RAROC), comité con acta obligatoria, CU-05 completo, estado `BLOQUEADA`, guardas `requiereRol`, sin disparos manuales; nginx 1.31 |
| app-socio | Estado `BLOQUEADA`, KYC 422, evaluación pendiente; nginx 1.31 |
| Contratos | `generar_contratos.py`: roles, estados, códigos 403/422/409/502, endpoints nuevos y retirados |
| CI (raíz) | `ci-cd.yml`: OpenAPI sincronizado, kubeconform, job `integracion` (Oracle + validación + E2E) en `ci-ok`; `build.yml`: contextos de build con nombre; `detect-projects.sh`: `shared/` dispara los servicios |
| Documentación | README, `docs/ARQUITECTURA.md`, `docs/DAS.md` (solo hechos de implementación: rutas, puerto 8000, shared-core-security) |

No se eliminaron datos sin migración y respaldo, no se deshabilitaron pruebas ni controles, no se creó ninguna exclusión de vulnerabilidades y no se modificó el SAD.

## Segunda iteración (directiva de cierre de brechas)

Rama local `feat/sad-v2.1.0-spring-boot-4`, creada desde el árbol de trabajo anterior y **sin commit ni push**.

| Área | Cambios |
|---|---|
| Seguridad / versiones | Spring Boot 4.1.3 (Framework 7.0.11, Security 7.1.3, Tomcat 11.0.27, Jackson 3.1.8) y Groovy 5.0.8 en core-api y shared-core-security; `spring-boot-starter-webmvc`; sin overrides de versión; `write-dates-as-timestamps` retirado (Jackson 3, ISO-8601 por defecto). ADR-0007 |
| core-api | IDOR: `desistir` y `pagar` del canal del socio responden 404 ante lo ajeno (antes 403); `pagar` ya no falla con NPE si el crédito no existe. `PoliticaIntegracion` y reintentos de GET en `ClienteHttp`. `DecodificadorJwt` para un IdP institucional opcional (SSO/OIDC + MFA) |
| Pruebas nuevas | `tests/e2e/riesgos_sad.py` (autorización vertical y horizontal, cobranza CU-6.2, concurrencia, respaldo GLM, caída y recuperación, programador SD-06, novación CU-5.2); `tests/navegador/navegador_sad.py` (Playwright); `tests/database/dictamen_scoring_test.py`; `tests/rendimiento/medir_latencia.py`; JUnit `IntegracionResilienciaTest`, `DecodificadorJwtTest` y el nivel Plata del Nanocrédito |
| Base de datos | `2026-12-14_dictamen_scoring_inspeccion.sql` (solo lectura); cabecera de la migración corregida (la tabla v1 se conserva intacta) |
| Kubernetes | `k8s/oracle.yaml`: initContainer `base-inicial`, que copia la base precreada al PVC vacío (en kind fallaba con ORA-01081). `deployments/kind-local/` (clúster, overlay, `verificar.sh`, README) |
| IaC | `iac/ansible`: variable sin caracteres no ASCII y `requirements.yml` (`ansible.posix`); `iac/oracle/tde-verificacion.sql` |
| CI (raíz) | `ci-cd.yml` → job `integracion`: `riesgos_sad.py`, la prueba de `tb_dictamen_scoring` y la medición de rendimiento |
| Conformidad | `calcular_conformidad.py` reescrito (métrica estricta primaria, por dominio); matriz con MR-06 e INF-09; documentos 13 (mapeo de clases) y 14 (arquitectura objetivo) |
| Documentación | `docs/DAS.md` (versión de core-api), README, PRODUCT.md, CLAUDE.md |

Tampoco en esta iteración se crearon exclusiones de Trivy (se denegó crear `.trivyignore` y no se reintentó), se deshabilitaron pruebas, se borraron datos ni se modificó el SAD.

## Tercera iteración (2026-12-14 → 2026-12-15) · cierre final de conformidad

Misma rama local, **sin commit, push, merge ni cambio de rama**.

| Área | Cambios |
|---|---|
| Parámetros institucionales | Tablas `PAR_DEFINICION` y `PAR_VALOR`, disparador `TRG_PAR_VALOR` (rango, ámbito, versión inmutable, auditoría), `PKG_CREDITO.parametro` y `parametro_origen`, y bloqueo en producción sin valor `OFICIAL`. Servicio `ParametroServicio` con doble control y API `/api/v1/parametros`. Migración `2026-12-14_parametros_y_bandeja` con reversión y validación |
| Integraciones | `ClienteHttp`: contratos JSON Schema (10), `Idempotency-Key`, circuito `Interruptor`, auditoría enmascarada y métricas `pjl_integracion_*`. Bandeja de salida `INT_MENSAJE_SALIDA` con relevo CloudEvents 1.0 hacia el ESB (`Mensajeria.groovy`), ESB simulado idempotente, `FiltroCorrelacion` (`X-Correlation-Id`) |
| Identidad | `DecodificadorJwt`: mapa de grupos del IdP a roles (`PJL_IDP_MAPA_GRUPOS`); `IdpFederadoTest` con un IdP JWKS local |
| Observabilidad | Micrometer Prometheus, `IndicadoresAsr` (`pjl_dictamenes_total`, `pjl_colocacion_horas`), temporizador de inferencia, trazas OTLP; `iac/observabilidad` (Prometheus, 14 reglas ASR con pruebas promtool, Grafana, OTel); perfil `observabilidad` y `make up-observabilidad` |
| Arquitectura objetivo | `iac/api-manager/kong.yaml` (generado), `iac/bpmn` (generado por `scripts/generar_bpmn.py`), `iac/waf` (CRS 4.31, perfil `waf`), TDE (`iac/oracle/tde-activacion-*`, `tde-reversion`), Terraform reestructurado con `terraform test`, rol Ansible `oracle_endurecimiento` con prueba de convergencia; `app-nativa/` (React Native: almacén seguro, Certificate Pinning SPKI, contratos) |
| Auditoría | `tb_auditoria` de solo inserción (`TRG_AUDITORIA_SOLO_INSERCION`, `TRG_AUDITORIA_SIN_TRUNCATE`); migración `2026-12-15_auditoria_solo_insercion` con reversión y validación |
| Imágenes | `database/Dockerfile` aplica los parches del sistema operativo (29 HIGH con corrección → 0). Trivy 0 CRITICAL/HIGH en las 5 imágenes, sin exclusiones |
| Pruebas | `riesgos_sad.py`: secciones I (parámetros), J (ESB), K (auditoría inmutable), equivalentes de E y F en Kubernetes y `--exigir-completo`; `flujo_sad.py --sim`; `tests/waf`, `tests/observabilidad`, `tests/iac`, `tests/database/tde_activacion_test.py`, `tests/ci/reproducir_ci_local.sh`; JUnit `ParametrosInstitucionalesTest`, `IntegracionContratosTest`, `MensajeriaTest`, `IdpFederadoTest` |
| Kubernetes | `verificar.sh`: una sola batería E2E (crons rápidos, dos pods, `riesgos` A–K sin omisiones, `rollout undo`). `k8s/configmap.yaml` con las variables de mensajería y APM (desactivadas en producción); el overlay de kind activa el ESB simulado |
| CI (raíz) | `ci-cd.yml`: `riesgos` con todas las secciones y `--exigir-completo`; pasos de BPMN, API Manager, promtool, Terraform y Ansible en el job `producto`. `build.yml`: severidad de Trivy fija en CRITICAL,HIGH (antes, una variable del repositorio podía rebajarla) |
| Compose | Variables `PJL_PROGRAMADOR_*` pasadas solo si se exportan (pruebas) |
| Conformidad | Matriz con estado y evidencia de preparación y de operación; calculadora con 7 indicadores independientes; documentos 15, 16, 17 y 18 |

En esta iteración tampoco hubo exclusiones de Trivy, pruebas deshabilitadas, datos borrados ni cambios al SAD.

## Revisión del score alterno (2026-12-16)

Rama `feat/scoring-sin-historial-buro`, con PR hacia `staging`.

| Área | Cambios |
|---|---|
| Motores | El socio sin score en el buró pasa a verificación manual. Antes se asumía un score de 600 ([ADR 0008](../adr/0008-socio-sin-historial-buro.md)) |
| Contrato del buró | `score` admite `null`. El simulador puede responder 404 para un socio (`PUT /sim/externos/{cedula}/buro/historial`) |
| Pantallas | El expediente y la metodología muestran «Sin historial» |
| Métricas | `iac/observabilidad/inclusion-y-cartera.sql` |
| SAD v2.2.0 (propuesta) | Sección 4.7; tablas 4.3, 10.2 y 11.3; límites de los modelos y del 60/40; diagramas 4.7, 7.3 y 10.3 |

No cambian los pesos, los umbrales, el esquema ni el estado de ningún requisito.

## Correcciones de la revisión técnica (2026-12-16)

| Área | Cambios |
|---|---|
| Nanocrédito sin buró | PD, score, categoría y TNA óptima «no determinados» (modelo `nano-digital-v2-sin-pd`). Antes recibía la PD de rechazo de 22 %. La capacidad se valida con el flujo: antes, un cupo de 0 por falta de nivel no distinguía a quien no puede pagar |
| Póliza sin buró | Los filtros de capacidad y endeudamiento prevalecen. Antes la póliza los saltaba. Se corrigió el caso de prueba que daba eso por bueno |
| Vistas | `V_BANDEJA_SOLICITUDES`, `V_EXPEDIENTE_SOLICITUD`, `V_EVALUACION_SCORING` y `V_DECISION_CREDITO` ocultan el relleno. Migración `2026-12-16_pd_no_determinada`, con validación y reversión |
| INC-01 | Cuatro clases: `BURO`, `SIN_HISTORIAL`, `SIN_CONSULTA` e `INFORMACION_INSUFICIENTE`. Una evaluación antigua sin score real ya no cuenta como «con buró». INC-01b cuenta las fallas del buró |
| INC-02 | Categorías excluyentes que suman el total: aprobadas, verificación, elegibilidad, política, capacidad, riesgo y no clasificable. El rango y la antigüedad van en elegibilidad. Las columnas cambian; ningún programa las consumía |
| Pantallas | El expediente muestra «No determinado» y el puntaje disponible |

Con buró, los motores dan el mismo resultado que antes en 4.000 casos sintéticos. No cambian los pesos, los umbrales, los parámetros ni el estado de ningún requisito.

## Contraofertas del Nanocrédito (2026-12-16)

| Área | Cambios |
|---|---|
| Motor | La contraoferta respeta los límites de cuota y de carga al plazo del nivel: baja el monto o rechaza por capacidad. Antes fallaba al guardarse y la solicitud quedaba en 3.1 |
| Recuperación de SD-03 | Un fallo no transitorio se audita y se intenta tres veces. Después la evaluación espera al analista. El registro del fallo captura solo errores de base de datos y de transacción |
| CI | La caché de Gradle se guarda solo en los push a `staging` y `main`; los PR la leen |
| Pruebas | Seis en `MotorScoringTest`, además de la que reproduce el defecto, y la sección M de `riesgos_sad.py` |
| SAD v2.2.0 (propuesta) | §4.4, §7 (recuperación, CU-4.3 y tabla de alternativas) y figuras 4.7 y 7.3 |

Detalle en [35](35-tercera-revision-contraofertas.md). No cambian los umbrales, los parámetros, el esquema ni el estado de ningún requisito.

## WAF (2026-12-22, US-68)

| Área | Cambios |
|---|---|
| Reglas | 10010: el CRS no inspecciona la clave de acceso (antes solo se excluían SQLi y XSS). 10001: la ruta se decodifica y normaliza antes de comparar |
| Log | `SecAuditLogParts AHZ`: sin cabeceras ni cuerpos |
| Pruebas y CI | 12 controles nuevos en `ataques_waf.py`, y 6 más tras la revisión del PR para `/auth/recuperar/restablecer` (estos no están en la evidencia del 22 de diciembre; los ejecuta el CI). El job de integración ejecuta los ataques y el E2E a través del WAF |
| Traslado | [operacion-waf](../operacion-waf.md): posición (D-24), ajustes, pruebas institucionales y reversión |

SEC-11 sigue bloqueado: falta el WAF institucional.

## Recuperación de la clave (2026-12-28, US-02)

| Área | Cambios |
|---|---|
| Auditoría | Abrir el enlace y los intentos con uno vencido, usado o desconocido quedan en `tb_auditoria`, con el motivo y sin el token. Antes solo quedaban el pedido y el cambio |
| Límite por cuenta | El pedido bloquea la fila de la cuenta antes de contar: varios pedidos simultáneos ya no pasan de 3 enlaces |
| Límite por IP | Se cuenta en `tb_auditoria` y vale entre réplicas y tras un reinicio. El contador en memoria queda para las ráfagas |
| Pruebas | `RecuperacionClaveTest` (10) y 10 comprobaciones en la sección A de `riesgos_sad.py`, con Oracle y Mailpit |

No cambian el esquema, los endpoints ni el contrato. Pendientes en el [checklist de US-02](../../../../docs/roles/seguridad/us-02-recuperacion-clave.md).

## Validación de identidad, KYC (2026-12-28, US-02 · CU-1.2)

| Área | Cambios |
|---|---|
| KYC aprobado | Repetirlo responde 409. Antes se podía repetir en 1.3 y el resultado podía degradarse |
| PLA/FT | La coincidencia bloquea y deriva aunque el código dactilar falle o el Registro Civil no lo entregue. Antes esos casos respondían antes de mirar las listas |
| Intentos | El límite y el formato se revisan antes de consultar a los servicios externos |
| Conexiones (2026-12-29) | El Registro Civil y las listas se consultan fuera de la transacción. Al guardar se vuelven a revisar el estado y los intentos, y el fallo se audita en esa misma transacción. Antes cada KYC retenía una conexión durante la consulta y pedía otra para auditar |
| Desbloqueo | Endpoint nuevo `POST /solicitudes/{id}/kyc/desbloqueo`, solo para el Jefe de Agencia y con motivo; queda en `tb_auditoria` |
| Documentos | No se suben antes de un KYC aprobado (409) |
| Privacidad | El socio lee «En revisión» en su historial y en el arco de etapas. Antes decían «bloqueada» y «No aprobada» |
| Esquema | Se elimina `tb_validacion_kyc.codigo_dactilar_hash`, siempre vacía (`2026-12-28_sin_hash_dactilar.sql`, después del core-api nuevo) |
| Contrato | OpenAPI declara el 502 y distingue los dos 422; el esquema del Registro Civil admite `codigoDactilar` |
| Webs | No envían el código vacío; `web-trx` distingue la identidad observada de la validada |

Evidencias y pendientes en el [checklist de US-02 (KYC)](../../../../docs/roles/seguridad/us-02-kyc.md).

## Aprobación del modelo de PD (2026-12-29, US-72)

| Área | Cambio |
|---|---|
| scoring-ml | `aptoProduccion` exige la marca, los cinco criterios, el acta y la huella SHA-256 del archivo. Antes bastaba la marca |
| `validar.py` | Escribe `criterios_cumplidos` y `sha256_modelo` en los metadatos del candidato. Los criterios no cambian |
| `GET /v1/modelo` | Devuelve la aprobación efectiva y lo que falta (`impedimentos_produccion`) |
| core-api | La evaluación guarda la versión del modelo ignorado (`detalle.riesgo.modeloIgnorado`). Antes solo iba al log |

Pendientes en el [checklist de US-72](../../../../docs/roles/seguridad/us-72-modelo-aprobado.md).
