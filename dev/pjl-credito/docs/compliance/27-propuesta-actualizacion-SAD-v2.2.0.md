# 27 · Propuesta de actualización del SAD a la versión 2.2.0

> **Ya está aplicada en el Word** [SAD v2.2.0](../../../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx), también como propuesta. La lista vigente de cambios es la [matriz 31](31-matriz-cambios-SAD-v2.2.0.csv). Este documento explica el motivo de los primeros.

Fecha: 2026-12-15. **Es una propuesta.** El SAD oficial sigue siendo el v2.1.0: no se modificó y prevalece sobre el código. La v2.2.0 no tiene validez hasta que la apruebe quien corresponda en el SAD («Control y Metadatos del Documento»).

Cada cambio dice dónde va, qué texto hay hoy, cuál se propone y con qué evidencia. «Nuevo» significa que el SAD no dice nada al respecto.

## 1. Decisiones que necesitan aprobación

| # | Decisión | Si se aprueba | Si se rechaza |
|---|---|---|---|
| D-1 | Spring Boot 4.1.3 / Groovy 5 en lugar de 3.5 / 4 (ADR-0007) | Se aplican los cambios C-02, C-03, C-06 y C-12; MR-06 se cierra | Se vuelve a 3.5 y quedan abiertas CVE-2026-47884 y CVE-2026-47890, sin corrección pública en esa línea ([18](18-propuesta-actualizacion-tecnologica-sad.md)) |
| D-2 | Estado intermedio «Preparado» para los componentes [Objetivo] ya probados en local | Se aplican C-05 y C-07 | Se quedan como «Objetivo» |
| D-3 | Excluir del uso en producción todo modelo ML sin acta de aprobación | Se aplica C-10 | Hay que definir otro control |

## 2. Cambios de texto

### Portada e historial

**C-01 · Resumen de cambios.** Fila nueva, después de la 2.1.0:

> 2.2.0 | *(fecha de aprobación)* | *(autor)* | Actualización tecnológica de core-api a Spring Boot 4.1 / Groovy 5 por seguridad (ADR-0007). Trazabilidad con los módulos financieros v15 y Nanocrédito v2. Distinción entre margen de pricing y RAROC. Reporte diario y backtesting del Nanocrédito (CU-6.3). Reglas de aprobación de modelos ML. Parámetros institucionales versionados. Bandeja de salida hacia el ESB. Estado «Preparado» para los componentes objetivo verificados en local.

La portada cambia «Versión: 2.1.0 (Oficial)» por «2.2.0» solo al aprobarse.

### §2 · Representación arquitectónica

**C-02 · Tabla 2.1, capa 2.**
Hoy: «core-api (Groovy 4 / Spring Boot 3.5 con KISS GLM v15 y Nanocrédito v2) + scoring-ml (FastAPI, XGBoost, RAG TF-IDF)».
Propuesto: «core-api (**Groovy 5 / Spring Boot 4.1** con KISS GLM v15 y Nanocrédito v2) + scoring-ml (FastAPI, XGBoost, RAG TF-IDF)».
Evidencia: `core-api/build.gradle`, ADR-0007, [trivy-imagenes](evidencias/trivy-imagenes-2026-12-15.txt).

**C-03 · Tabla 8.1b, capa 2, y §9.4, fila core-api.** El mismo cambio de versiones.

**C-04 · Tabla 8.1b, capa 7.**
Hoy: «6 flujos CI/CD y SAST (CodeQL, CodeNarc, SpotBugs, Trivy)».
Propuesto: «**7 flujos** (build, ci-cd, pr-policy, release, rollback, sast, sonarqube) y 4 rulesets».
Evidencia: [github-controles](evidencias/github-controles-2026-12-15.log).

**C-05 · Tabla 2.1 y Tabla 8.4, columna Estado.** Usar tres estados: **Implementado** (opera en el prototipo), **Preparado** (implementado y probado en local, sin operar en la cooperativa) y **Objetivo** (sin preparar).

| Componente (Tabla 8.4) | Hoy | Propuesto | Evidencia |
|---|---|---|---|
| Reverse Proxy / Balancer | Implementado / Objetivo (WAF IaaS) | Implementado; WAF: Preparado | [waf](evidencias/waf-2026-12-15.log) |
| Identity Server | Objetivo | Preparado (OIDC con MFA por `amr`, probado contra un IdP local) | `IdpFederadoTest` |
| API Manager | Objetivo | Preparado (configuración declarativa validada) | [iac-bpmn-api-manager](evidencias/iac-bpmn-api-manager-2026-12-15.log) |
| ESB y conectores | Objetivo (simuladores) | Preparado: CloudEvents y bandeja de salida; las integraciones reales siguen en Objetivo | `riesgos_sad.py` §J |
| Business Process Server | Objetivo | Preparado (modelo BPMN de las 6 etapas, validado) | ídem API Manager |
| Message Queue | Objetivo | Sin cambio: solo existe el contrato de mensajes | — |
| BI / Monitoring / Log Storage | Parcial | Reportes diarios: Implementado. APM y Log Storage: Preparado | [observabilidad](evidencias/observabilidad-2026-12-15.log) |

### §3 · Objetivos y restricciones

**C-06 · Restricción nueva:** «La línea de Spring Framework en uso debe tener soporte público de seguridad. Una vulnerabilidad crítica o alta con corrección disponible bloquea la publicación, sin exclusiones».

**C-07 · Cómo se mide cada ASR** (el SAD fija las metas, pero no el método):

| ASR | Texto propuesto |
|---|---|
| < 300 ms | «Percentil 95 del tiempo de inferencia de scoring-ml, sin contar la red» |
| −40 % | «Mediana de horas entre solicitud y desembolso, frente a la línea base *(a entregar por la cooperativa, con período y fuente)*» |
| 80 % | «Solicitudes que superan los filtros de política y reciben dictamen sin comité. Se calcula por mes y por producto» |
| 99,9 % | «Disponibilidad de `/api/**` en ventanas de 30 días» |

Las mediciones locales están en [25](25-mediciones-atributos-calidad.md).

### §4 · Casos de uso y metodología

**C-08 · §4.3, «Pricing Ajustado por Riesgo (RAROC)».** Hoy mezcla dos cálculos. Se propone separarlos:

> **Pricing:** TNA objetivo = fondeo + gasto operativo + PD maestra × LGD + margen. Los techos legales se convierten de TEA a TNA con 12 × ((1 + TEA)^(1/12) − 1).
> **RAROC:** (tasa − fondeo − gasto operativo − PD × LGD) / capital económico. Se compara con el costo del capital. Solo se calcula con parámetros oficiales vigentes.

Evidencia: [22 §2](22-trazabilidad-fuentes-financieras.md).

**C-09 · §4.4, Nanocrédito.** Añadir: «Más de 3 consultas al buró en 30 días restan 5 puntos. La mezcla de PD es 60/40, no la 50/50 del módulo Excel. Sin la antigüedad mínima definida, el caso va a verificación manual».

**C-10 · §4.3, modelo ML.** Añadir: «En producción solo interviene un modelo con acta de aprobación (`apto_produccion`). Sin él, la PD interna es la del KISS GLM v15». Motivo: el modelo entrenado con la cartera real no pasó la calibración ([24](24-entrenamiento-validacion-ml.md)).

**C-11 · CU-06, CU-6.3.** Añadir: «El programador genera el reporte diario de gestión y pérdida esperada, y CoreAPI lo publica al analista. También se publica el backtesting del Nanocrédito».

### §6 a §9 · Vistas lógica, de procesos, de implementación y de despliegue

| # | Lugar | Cambio propuesto |
|---|---|---|
| C-12 | §6.3 | Añadir las clases de la sección 3 de este documento |
| C-13 | Tabla 7.3 | Añadir los `GET /api/v1/reportes/**` como consultas. No son endpoints de ejecución de CU-6.3 |
| C-14 | §7.3, Tabla 7.2 | Nuevo: el evento de negocio se guarda en la misma transacción que el dato (bandeja `INT_MENSAJE_SALIDA`) y se envía después, con reintentos |
| C-15 | §7.3 | Nuevo: el programador usa un candado en Oracle; con varias réplicas, solo una ejecuta cada tarea |
| C-16 | §9.4 | Nuevo: la base y los pods guardan los instantes de la bandeja en UTC, con independencia de la zona del servidor |
| C-17 | Tabla 9.1 | Añadir, como «Preparado», Prometheus, Grafana, OpenTelemetry Collector, Loki y ModSecurity CRS |

### §10 · Vista de datos

**C-18 · §10.1.** Hoy: «29 tablas transaccionales». Propuesto: «29 tablas transaccionales `tb_*`, más tablas de apoyo: parámetros versionados (`PAR_DEFINICION`, `PAR_VALOR`), bandeja de mensajes (`INT_MENSAJE_SALIDA`) y reporte diario (`REP_DIARIO`)».

**C-19 · §10.3.** Añadir `tb_consulta_externa.consultas_30d` (opcional) y los diccionarios de las tablas de apoyo.

**C-20 · Auditoría.** Añadir: «`tb_auditoria` es de solo inserción; la base rechaza UPDATE, DELETE y TRUNCATE». Evidencia: [auditoria-solo-insercion](evidencias/auditoria-solo-insercion-2026-12-15.log).

**C-21 · `tb_dictamen_scoring`.** El SAD dice que fue sustituida. Añadir que los registros históricos se respaldan sin transformar, porque no tienen las columnas obligatorias de `tb_evaluacion`.

### §11 y §12 · Calidad y seguridad

**C-22 · §12.2, A02.** Hoy TLS 1.3 figura como [Objetivo]. Propuesto: «[Implementado] TLS 1.3 en el Ingress, con certificado de prueba. [Objetivo] Certificado institucional, TDE en Oracle».

**C-23 · §12.2, A05/A09.** Hoy: «[Objetivo] Log Storage inmutable». Propuesto: «[Preparado] Recolección central de logs en local. [Objetivo] Almacén inmutable con retención legal».

**C-24 · §12.1.** Nuevo: «En producción, la aplicación no arranca con simuladores y bloquea la decisión si falta un parámetro oficial».

## 3. Diagramas que hay que actualizar

| Diagrama | Qué añadir (elementos que existen en el código) |
|---|---|
| **DC-00, DC-03** | `MotorScoring` (pricing y `raroc`), `MotorNanocredito`, `EvaluacionServicio` → `ScoringMlCliente` con la condición `aptoProduccion`, y `ParametroServicio` como proveedor de parámetros |
| **DC-06** | `ReporteServicio` → `BacktestingNano`; `ReporteController` → `ReporteServicio`; `Programador` → `ReporteServicio`. Entidad `RepDiario` |
| **SD-03** | Fragmento `alt`: [respuesta de scoring-ml apta] usa XGBoost; [sin respuesta o no apta en producción] usa KISS GLM v15 |
| **SD-05** | Después de acreditar: guardar `CreditoDesembolsado` en la bandeja, en la misma transacción. `par`: envío posterior al ESB |
| **SD-06** | Tras calcular provisiones: `Programador` → `ReporteServicio.generarDiario` → `PKG_CREDITO.generar_reporte_diario` → `REP_DIARIO`. Luego el analista consulta `GET /reportes/diarios` |
| **Figura 8.1 (componentes)** | Bandeja de salida entre core-api y el ESB. Colector → Prometheus, Loki y Grafana |
| **Figura 9.1 (despliegue)** | WAF delante del Ingress. Nodo de observabilidad. Versiones de core-api |
| **Modelo de datos (§10.2)** | `PAR_DEFINICION` 1–N `PAR_VALOR`, `INT_MENSAJE_SALIDA`, `REP_DIARIO` |

La correspondencia entre clases del SAD y código está en [13](13-mapeo-clases-dc.md).

## 4. Inconsistencias del propio SAD v2.1.0

Conviene corregirlas en la misma revisión:

1. La numeración salta de la sección 4 a la 6: no hay sección 5.
2. El historial (1.4.0) dice que se elimina «el scoring con LLM y RAG», pero §2 y §4.3 describen un RAG TF-IDF. Aclarar que lo eliminado es el LLM.
3. SD-06 llama «provisiones contables» a lo que CU-06 llama «previsiones». Unificar el término.
4. §2 dice que el WAF, el ESB y el API Manager integran la capa de plataforma; la Tabla 2.1 los marca como Objetivo.
5. CU-04 asigna CU-4.3 al `AsesorNegocios`; DC-04, SD-04 y la Tabla 7.3, al `AnalistaCredito`. Lo decide la cooperativa.
6. SD-03 dice que el rechazo por política no calcula capacidad ni score, pero §10.3 exige esos datos en `tb_evaluacion`.
7. SD-01 dice que el guardarraíl «cifra los datos»; §12.2 deja el cifrado en reposo como [Objetivo].

## 5. Lo que esta propuesta no cambia

- Las metas de los ASR.
- La regla PD maestra = 60 % interna + 40 % buró.
- La exclusión de biometría y de NoSQL.
- Los seis casos de uso y sus subcasos.
- La clasificación [Objetivo] de las integraciones reales y de las plataformas institucionales.
