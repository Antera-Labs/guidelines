# 17 · Requisitos que dependen de la cooperativa (pendientes institucionales)

Fecha: 2026-12-15. Estos requisitos **no se pueden cerrar desde el repositorio**. Ya se agotaron las alternativas locales: cada uno tiene la preparación verificada que se pudo hacer sin inventar valores, contratos ni credenciales. Lo que falta es una entrega o una decisión de la cooperativa. Siguen en el denominador del cálculo estricto ([PROGRESS](PROGRESS.md)).

Escala usada en todo el documento:

- **Preparación:** código, configuración o procedimiento listo y probado localmente.
- **Implementación técnica:** el componente funciona contra un sustituto local (simulador, contenedor desechable o clúster kind).
- **Despliegue operativo institucional:** el componente funciona en la infraestructura de la cooperativa, con sus datos y sus contratos. **Nada de esta columna está verificado.**

## A. Parámetros y datos institucionales

| Id | Qué falta | Quién lo entrega | Qué hay listo (preparación verificada) | Cómo se activa |
|---|---|---|---|---|
| CU3-08 | Valores oficiales de antigüedad mínima del Nanocrédito, tasa de desgravamen y componentes completos del RAROC (capital económico, costo de capital) | Riesgos, Gerencia, aseguradora | `PAR_DEFINICION` / `PAR_VALOR` con versión, vigencia, rango técnico, doble control (quien propone no aprueba), auditoría por disparador (también del SQL directo) y separación `OFICIAL` / `SINTETICO_UAT`. **En producción la decisión financiera se bloquea** si falta el valor oficial (ORA-207xx → 422). Se buscaron en los tres libros Excel entregados y **no están** ([22 §5](22-trazabilidad-fuentes-financieras.md)). Pruebas: `ParametrosInstitucionalesTest` 6/6 y `riesgos_sad.py` §I | El ADMIN propone el valor `OFICIAL` por `POST /api/v1/parametros/{codigo}/versiones` y otro ADMIN lo aprueba. No hace falta cambiar código |
| CU5-03 | Alcance de los pendientes de garantía real y del Monto Esperado (10 §A-04) | Crédito, Legal | Registro de los pendientes y del Monto Esperado (= monto − desgravamen − saldo de origen), con límites entre 0 y lo aprobado, verificado en Oracle (`riesgos_sad.py` §H e §I) | Confirmación por escrito del alcance. Si cambia, se ajusta la regla y su prueba |
| DB-10 | Estructura real y extracto de `tb_dictamen_scoring` de la base histórica | TI / DBA de la cooperativa | Inspección de solo lectura, respaldo íntegro `BK_V210_DICTAMEN_SCORING`, migración idempotente y conciliación con `tb_evaluacion` / `tb_decision`. Se probó con estructuras **sintéticas etiquetadas** (`SINTETICO-PRUEBA`) y con una variante de clave UUID incompatible ([dictamen-scoring](evidencias/dictamen-scoring-2026-12-15.log)). No se carga ninguna fila en `tb_evaluacion`: el modelo v1 no tiene sus columnas obligatorias | El DBA ejecuta la inspección sobre una copia de la base real. Con la tabla de equivalencias de claves que entregue la cooperativa, se decide qué se concilia y qué se conserva como respaldo |
| Extra (no está en el SAD) | Historial anonimizado con ingresos, antigüedad y ventas del negocio, movimientos de cuenta, resultado de pago y solicitudes rechazadas | TI, Crédito y Riesgos | Los campos del negocio ya se guardan en `tb_actividad_economica`; protocolo de validación en [24](24-entrenamiento-validacion-ml.md) | Se amplía el GLM v15 y se compara con y sin las variables alternativas |
| Extra (no está en el SAD) | Formato, destinatarios y canal, si se quiere **enviar** el reporte diario | Cartera, Riesgos | CU6-04 ya está verificado: el reporte se genera cada día y se publica al analista por API y web, como pide SD-06 ([reporte-diario](evidencias/reporte-diario-2026-12-15.log)) | Definición institucional del envío. **No se inventa** una lista de destinatarios |

## B. Integraciones con sistemas externos

En los tres niveles: el **adaptador** está implementado y verificado; el **contrato institucional** no está confirmado; la **integración real** no está validada. Los simuladores no son integraciones (`GuardiaSimulador` impide usarlos en producción).

| Id | Sistema | Adaptador implementado y verificado | Contrato institucional confirmado | Integración real validada |
|---|---|---|---|---|
| INT-01 | Core bancario | Sí: `ClienteHttp` + esquema JSON + `Idempotency-Key` en acreditación y débito, sin reintentos (`IntegracionContratosTest`, `IntegracionResilienciaTest`) | No | No |
| INT-02 | Buró AVAL | Sí (GET con reintentos, circuito, auditoría enmascarada) | No | No |
| INT-03 | Registro Civil | Sí | No | No |
| INT-04 | SB / SEPS | Sí | No | No |
| INT-05 | PLA/FT · UAFE | Sí | No | No |
| INT-06 | Contabilidad | Sí: `ContabilidadServicio` publica el asiento del desembolso, del pago y de la provisión por la bandeja, con DEBE = HABER (`ContabilidadTest` 5/5, `riesgos_sad.py` §J). Las cuentas van como `PENDIENTE_INSTITUCIONAL`: falta el plan de cuentas | No | No |
| INT-07 | ESB, MQ, API Manager, Identity Server, BPMN, WAF | Preparación verificada de cada pieza: ver [15](15-preparacion-arquitectura-objetivo.md) | No | No |

Para cada sistema, la cooperativa tiene que entregar cuatro cosas:

- la URL del ambiente UAT;
- las credenciales, por bóveda y nunca en Git;
- el contrato (esquema y códigos de error);
- un caso de prueba firmado.

Con eso, el adaptador se apunta por variable de entorno (`PJL_CORE_URL`, `PJL_EXTERNOS_URL` …). La prueba de contrato se repite contra el sistema real.

## C. Plataformas institucionales [Objetivo]

| Id | Qué falta | Preparación verificada | Evidencia |
|---|---|---|---|
| SEC-10 | IdP / SSO / LDAP / SAML2 / MFA de la cooperativa | Validación OIDC/JWT contra un IdP local (JWKS por HTTPS, emisor, rotación de claves, mapa de grupos a roles, MFA por `amr`, grupos ambiguos rechazados). Desactivado por defecto (`PJL_IDP_*`) | `IdpFederadoTest` 6/6, `DecodificadorJwtTest` 6/6 |
| SEC-11 | WAF institucional, TDE activo en la base de producción, almacenamiento inmutable de logs (WORM, retención legal) | WAF ModSecurity CRS 4.31: 33/33 (ataques, peticiones legítimas y log sin secretos) y 32/32 E2E sin falsos positivos. TI debe decidir su posición (D-24): opciones y preguntas en [operacion-waf](../operacion-waf.md). Procedimiento TDE (activación, autologin, reinicio, reversión) 13/13 en una base **desechable**. `tb_auditoria` de solo inserción (UPDATE/DELETE/TRUNCATE rechazados en Oracle) | [waf](evidencias/waf-2026-12-22.log), [tde-activacion](evidencias/tde-activacion-2026-12-15.log), `riesgos_sad.py` §K. **TDE no está activo en la base institucional** |
| INF-07 | Infraestructura institucional donde aplicar Terraform y Ansible | `terraform test` 4/4 con proveedor simulado; Ansible lint `production` 0 fallas, convergencia e idempotencia (changed=0) en un contenedor local | [iac-terraform-ansible](evidencias/iac-terraform-ansible-2026-12-15.log) |
| INF-09 | APM, Monitoring System y Log Storage institucionales | Métricas Prometheus, reglas ASR con pruebas `promtool`, Grafana, trazas OTLP recibidas por un colector local y **almacén de logs Loki** (JSON, búsqueda por correlación, retención de 30 días). La retención legal y la inmutabilidad las define la cooperativa | [observabilidad](evidencias/observabilidad-2026-12-15.log) |
| FE-04 | Compilación, firma y publicación de la app nativa. Huellas SPKI del certificado institucional y de la clave de respaldo | `app-nativa` (React Native 0.89): almacén seguro (Keychain/Keystore), Certificate Pinning SPKI con ≥ 2 huellas y TLS 1.3, contratos compartidos; `tsc` y 12/12 pruebas. La plantilla sin huellas bloquea la app | [app-nativa](evidencias/app-nativa-2026-12-15.log) |

## D. Calidad (ASR): mediciones solo posibles en operación

| Id | ASR | Mecanismo de medición verificado | Por qué no se declara cumplido |
|---|---|---|---|
| ASR-02 | Disponibilidad 99,9 % | `pjl:asr02:disponibilidad_5m`, alertas de consumo rápido y lento del presupuesto de error (promtool), réplicas, PDB, sondas, rolling update sin cortes | Requiere una ventana de operación real (30 días) |
| ASR-03 | −40 % en el tiempo de colocación | Histograma `pjl_colocacion_horas` (solicitud → desembolso) y la consulta `asr.sql` | Falta la **línea base** histórica de la cooperativa |
| ASR-04 | 80 % de dictamen automático en solicitudes viables | `pjl_dictamenes_total{viable}` y `pjl:asr04:dictamen_automatico_viables_7d`. En 240 solicitudes sintéticas dio 33,3 %: **no es el ASR**. 58 de 78 derivaciones al comité se deben a la antigüedad mínima sin definir ([30](30-analisis-dictamen-automatico.md)) | Requiere solicitudes reales |

ASR-01 (p95 de inferencia < 300 ms) sí está medido: 8,0 ms en Docker y 12,4 ms en kind.

## E. Decisiones pendientes

| Id | Decisión | Documento |
|---|---|---|
| MR-06 | Aprobar Spring Boot 4.1 / Groovy 5 en lugar de 3.5 / 4 | [18](18-propuesta-actualizacion-tecnologica-sad.md), ADR-0007 |
| — | Recoger en el SAD que hay 7 workflows y no 6. Los rulesets ya están activos en GitHub (MR-05 verificado) | [16](16-validacion-ci-local.md), [31](31-matriz-cambios-SAD-v2.2.0.csv) |
| — | Aprobar o rechazar el SAD v2.2.0 | [Word](../../../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx), [31](31-matriz-cambios-SAD-v2.2.0.csv) |
| — | Qué rol define las condiciones del crédito en CU-4.3 | [28 §3](28-auditoria-independiente-final.md) |
| — | Qué variables sensibles puede usar el modelo de PD y quién firma su aprobación. Alcanza también al GLM v15 (edad, estado civil) y al Nanocrédito (sexo, estado civil, cargas) | [24](24-entrenamiento-validacion-ml.md), SAD v2.2.0 §4.5 |
| — | Regla para el socio sin historial en el buró, o con historial corto. Hoy va a verificación manual si pasa los filtros. En el Nanocrédito falta además una metodología de PD sin buró: hoy queda «no determinada» | [ADR 0008](../adr/0008-socio-sin-historial-buro.md) |
| — | Ratificar el 60/40 con datos, y decidir si en el Nanocrédito el buró debe contar dos veces (puntaje y PD) | SAD v2.2.0 §4.3 y §4.4 |
| — | Si el SAD admite `NULL` en la PD, el score y la categoría de `tb_evaluacion` (§10.3) cuando no se pueden determinar. Hoy la tabla guarda un relleno marcado y las vistas lo ocultan | [ADR 0008](../adr/0008-socio-sin-historial-buro.md) |
| — | Confirmar que una póliza que cubre el monto se aprueba sin capacidad de pago cuando hay buró (regla del módulo v15), y no cuando falta | [ADR 0008](../adr/0008-socio-sin-historial-buro.md) |
| — | Línea base y metas de los indicadores de inclusión y de cartera | SAD v2.2.0 Tabla 11.3, `iac/observabilidad/inclusion-y-cartera.sql` |
| DSO-01, DSO-05 | Ejecutar CodeQL y el job `integracion` en GitHub Actions. Requiere push, que no está autorizado en esta iteración | [16](16-validacion-ci-local.md) |
