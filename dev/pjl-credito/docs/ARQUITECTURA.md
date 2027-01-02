# Arquitectura · PJL Crédito

Implementa el SAD de Antera Labs (ISO/IEC/IEEE 42010, 4+1 vistas) con el stack que definió la cooperativa: React, Angular, Groovy y Oracle. El backend respeta el patrón **Borde-Control-Entidad** del SAD.

La referencia normativa vigente es el **SAD v13 (v2.4.0)** ([Wiki del repositorio](https://github.com/Antera-Labs/guidelines/wiki) y [`docs/sad/SAD_Padre_Julian_Lorente_v13.docx`](../../../docs/sad/SAD_Padre_Julian_Lorente_v13.docx)); la conformidad histórica respecto a v2.1.0 está en [compliance/](compliance/12-informe-cumplimiento-final.md). Allí, lo que este prototipo implementa está marcado como *Implementado* y lo que el SAD define pero aún depende de entregas institucionales (Identity Server, API Manager, ESB, Message Queue, BPMN, Nube Privada IaaS) como *Preparado* u *Objetivo*. Las secciones clave para este prototipo son [§7.4 (endpoints)](https://github.com/Antera-Labs/guidelines/wiki/7-vista-de-procesos#74-interfaces-de-la-coreapi-invocadas-en-los-flujos), [§8 (implementación y rutas)](https://github.com/Antera-Labs/guidelines/wiki/8-vista-de-implementacion), [§9.4 (topología K8s)](https://github.com/Antera-Labs/guidelines/wiki/9-vista-de-despliegue#94-topología-de-despliegue-en-kubernetes-clúster-prototipo--uat) y [§10 (datos)](https://github.com/Antera-Labs/guidelines/wiki/10-vista-de-datos).

## Vista de despliegue

Es la topología del prototipo UAT ([SAD §9.4](https://github.com/Antera-Labs/guidelines/wiki/9-vista-de-despliegue#94-topología-de-despliegue-en-kubernetes-clúster-prototipo--uat)). La topología objetivo en la Nube Privada IaaS está en la [§9 del SAD](https://github.com/Antera-Labs/guidelines/wiki/9-vista-de-despliegue) y en [`docs/diagramas/despliegue/`](../../../docs/diagramas/despliegue/).

```mermaid
flowchart TB
  subgraph Cliente
    B1[Navegador del personal · Web Trx Angular]
    B2[Teléfono del socio · PWA React]
  end
  subgraph Servidor web
    N1[nginx :8081 · SPA + /api]
    N2[nginx :8082 · SPA + /api + service worker]
  end
  subgraph Negocio
    A[core-api :8080 · Groovy / Spring Boot · JWT]
    M[scoring-ml :8000 · Python · XGBoost + RAG]
  end
  subgraph Datos
    O[(Oracle · SCORE_PJL\ntablas, vistas V_*, PKG_CREDITO)]
  end
  subgraph Sistemas de la cooperativa
    C[Core bancario · API]
    P[Nube privada · información y expediente]
  end
  X[Servicios externos · buró, SB/SEPS, Registro Civil, listas]
  B1 --> N1 --> A
  B2 --> N2 --> A
  A -- JDBC --> O
  A -- REST interno, 3 s --> M
  A -- REST --> C
  A -- REST --> P
  A -- REST con LOPDP --> X
```

Las apps nunca hablan directo con Oracle, con el core, con la nube privada ni con scoring-ml: todo pasa por core-api. En desarrollo, los sistemas de la cooperativa y los externos son simuladores de core-api (`/sim/**`) alimentados por el mismo generador que la base.

## Value Stream → pantallas → API → base

| Etapa (SAD) | Subetapas | Web Trx (Angular) | App del socio (React) | Endpoint | Oracle |
|---|---|---|---|---|---|
| **1 · Solicitud y captación** (CU-01) | 1.1 Recepción · 1.2 KYC · 1.3 Documental | *Nueva solicitud* (las 10 secciones del formulario en papel, 8 pasos); *Expediente* → Validar identidad, Subir documentos | *Solicitar* (4 pasos con firma LOPDP); *Seguimiento* → «Verificar mis datos» y documentos | `POST /solicitudes` (201; 403 sin LOPDP), `POST /movil/solicitudes`, `…/kyc` (200; 422 y `BLOQUEADA` por PLA/FT), `…/documentos` (201) | `tb_solicitud_credito`, `tb_actividad_economica`, `tb_conyuge`, `tb_referencia`, `tb_bien`, `tb_situacion_financiera`, `tb_consentimiento_lopdp`, `tb_validacion_kyc`, `tb_documento` |
| **2 · Recolección y consolidación** (CU-02) | 2.1 Internos (core) · 2.2 Externos · 2.3 Integración | *Expediente* → Validar datos internos, Validar datos externos; pestaña *Datos y buró* | *Enviar a evaluación* | `POST /solicitudes/{id}/datos-internos`, `POST /solicitudes/{id}/datos-externos` (consultas en paralelo con `CompletableFuture`; publica `DatosConsolidados` tras el commit), `POST /movil/solicitudes/{id}/envio` | `tb_datos_internos`, `tb_consulta_externa` (FK obligatoria al consentimiento), `tb_feature_vector_local` |
| **3 · Evaluación y score** (CU-03) | 3.1 Filtros · 3.2 Capacidad · 3.3 Modelo · 3.4 Segmentación | Pestaña *Evaluación*: score sobre la rampa A–E, filtros, cuota/ingreso y factores | Arco de etapas | Sin endpoint público: `EvaluacionServicio` escucha `DatosConsolidados` (AFTER_COMMIT), es idempotente y el programador recupera las pendientes cada 5 min (un fallo no transitorio se intenta 3 veces) | `tb_evaluacion` (factores en JSON) |
| **4 · Decisión crediticia** (CU-04) | 4.1 Matriz · 4.2 Comité · 4.3 Condiciones | Derivar al comité; *Comité de crédito*; definir condiciones | Oferta en la hoja inferior | `POST /decisiones/{id}/comite`, `PUT /decisiones/{id}/comite/fallo`, `PUT /decisiones/{id}/condiciones` | `tb_decision`, `tb_condicion_credito` |
| **5 · Formalización y desembolso** (CU-05) | 5.1 Validar expediente · 5.2 Instrumentar y firmar · 5.3 Desembolsar y legalizar | Validar expediente y firmas, **Desembolsar** (acredita en el core) o «El socio rechaza las condiciones» | **Acepto la oferta** o «No me interesa esta oferta» | `POST /formalizaciones/validar`, `POST /formalizaciones`, `POST /desembolsos` (201; 409 si ya desembolsada o desistida), `PUT /desembolsos/{id}/legalizacion` (Jefe de Agencia), `PATCH /solicitudes/{id}` (`DESISTIDA`), `POST /movil/solicitudes/{id}/aceptacion` | `PKG_CREDITO.DESEMBOLSAR` (desgravamen, novación) → `tb_credito`, `tb_cuota`; `PKG_CREDITO.LEGALIZAR_PAGARE` |
| **6 · Seguimiento y cobranza** (CU-06) | 6.1 Monitoreo · 6.2 Cobranza · 6.3 Provisiones | *Cartera y cobranza*, *Crédito* (asignar y ejecutar cobranza), *Provisiones* | *Tu crédito* y **Pagar cuota** (débito en el core; un reintento lleva la misma `Idempotency-Key` y no se cobra dos veces) | `/cartera`, `…/pagos`, `POST /cobranzas`, `PUT /cobranzas/{id}`, `GET /provisiones`; monitoreo y provisiones solo por el programador diario (sin endpoint público) | `PKG_CREDITO.REGISTRAR_PAGO`, `ACTUALIZAR_CARTERA`, `CALCULAR_PROVISIONES`; `tb_pago`, `tb_alerta_cartera`, `tb_gestion_cobranza`, `tb_provision`; listas `LST_CARTERA_ACTIVA`, `LST_MORA_4M` |

Cada transición queda registrada con `PKG_CREDITO.AVANZAR_ETAPA` en `tb_historial_solicitud`, que alimenta la línea de tiempo del personal y la del socio (`visible_socio`).

## Trazabilidad con el SAD: CU ↔ subetapa ↔ SD ↔ endpoint ↔ tabla

Los casos de uso son los de la [§4 del SAD](https://github.com/Antera-Labs/guidelines/wiki/4-vista-de-casos-de-uso) y los diagramas de secuencia, los de la [§7.2](https://github.com/Antera-Labs/guidelines/wiki/7-vista-de-procesos#72-procesos-y-flujos-clave-diagramas-de-secuencia). Los endpoints cuelgan de `/api/v1`; la lista completa, con roles y su equivalente en el SAD, está en la [§7.4](https://github.com/Antera-Labs/guidelines/wiki/7-vista-de-procesos#74-interfaces-de-la-coreapi-invocadas-en-los-flujos).

| Caso de uso (SAD) | Subetapa (`tb_subetapa`) | SD | Endpoint | Tablas |
|---|---|---|---|---|
| CU-1.1 Recepción de solicitud | 1.1 | SD-01 | `POST /solicitudes`, `POST /movil/solicitudes` | `tb_solicitud_credito`, `tb_actividad_economica`, `tb_conyuge`, `tb_referencia`, `tb_bien`, `tb_situacion_financiera`, `tb_consentimiento_lopdp` |
| CU-1.2 Validación de identidad (KYC) | 1.2 | SD-01 | `POST …/kyc` (personal y app): cédula, nombres, fecha de nacimiento y código dactilar contra el Registro Civil, y listas PLA/FT; `POST …/kyc/desbloqueo` (Jefe de Agencia) tras 5 códigos erróneos | `tb_validacion_kyc` |
| CU-1.3 Recolección documental | 1.3 | SD-01 | `POST …/documentos` (personal y app) | `tb_documento` |
| CU-2.1 Validar datos internos | 2.1 | SD-02 | `POST /solicitudes/{id}/datos-internos`; en la app, `POST /movil/solicitudes/{id}/envio` encadena CU-2.1 a CU-4.1 | `tb_datos_internos` |
| CU-2.2 Validar datos externos (AVAL) | 2.2 | SD-02 | `POST /solicitudes/{id}/datos-externos` (exige 2.2; buró, SB/SEPS y listas en paralelo con tiempo límite → 502) | `tb_consulta_externa` |
| CU-2.3 Centralizar y limpiar datos | 2.3 | SD-02 | (mismo `…/datos-externos`) | `tb_feature_vector_local` (vector `vars-pjl-v2`), `tb_evaluacion` (calidad de datos) |
| CU-3.1 Aplicar filtros de política | 3.1 | SD-03 | Sin endpoint: evento `DatosConsolidados` | `tb_evaluacion` (`filtro_*`) |
| CU-3.2 Analizar capacidad de pago | 3.2 | SD-03 | Sin endpoint: evento `DatosConsolidados` | `tb_evaluacion` (cuota/ingreso, endeudamiento, flujo) |
| CU-3.3 Segmentar riesgo (AVAL) | **3.3 Modelo + 3.4 Segmentación** | SD-03 (CU-3.3 y CU-3.4) | Sin endpoint: evento `DatosConsolidados` | `tb_evaluacion` (PD, score, categoría, factores) |
| CU-4.1 Evaluar en matriz de decisión | 4.1 | SD-04 | Sin endpoint: evento `DatosConsolidados` | `tb_decision` (`MATRIZ_AUTOMATICA`, `id_evaluacion`, `veredicto_maestro`, `usuario_dec='MOTOR_SCORING'`) |
| CU-4.2 Revisión manual / comité | 4.2 | SD-04 | `POST /decisiones/{id}/comite` (el analista deriva la zona gris o el monto alto), `PUT /decisiones/{id}/comite/fallo` (acta obligatoria) | `tb_decision` (`COMITE`, `acta_comite`, `usuario_dec`, monto y plazo) |
| CU-4.3 Definir condiciones por línea | 4.3 | SD-04 | `PUT /decisiones/{id}/condiciones` (409 hasta que la matriz o el fallo del comité autorice) | `tb_condicion_credito` |
| CU-5.1 Validar expediente | 5.1 | SD-05 | `POST /formalizaciones/validar` (también al formalizar): verifica la aprobación de la matriz o del comité, revisa la ficha del socio en el core sin modificarla y controla la situación económica y las declaraciones (PEPS, licitud de fondos); con inconsistencias responde 409 y el expediente vuelve al asesor. La oferta y la aceptación del socio en la app (`POST /movil/solicitudes/{id}/aceptacion`) ocurren en esta subetapa | `tb_decision`, `tb_validacion_kyc`, `tb_situacion_financiera`, `tb_historial_solicitud` |
| CU-5.2 Instrumentar y firmar operación | 5.2 | SD-05 | `POST /formalizaciones` [cliente acepta]: tipo de operación (nueva, novación, refinanciamiento, reestructuración), contrato, pagaré, confirmación de las firmas contra la cédula (queda en la auditoría), garantías, pendientes de garantía y Monto Esperado; `PATCH /solicitudes/{id}` `DESISTIDA` [cliente rechaza] | `tb_condicion_credito` (aceptación, contrato, pagaré, garantías) |
| CU-5.3 Desembolsar y legalizar crédito | 5.3 | SD-05 | `POST /desembolsos`: acredita en el core (una sola vez), descuenta el desgravamen; `PUT /desembolsos/{id}/legalizacion`: el Jefe de Agencia legaliza el pagaré | `tb_credito`, `tb_cuota` (`PKG_CREDITO.DESEMBOLSAR`) |
| CU-6.1 Descargar y monitorear cartera | 6.1 | SD-06 | `GET /cartera` (`LST_CARTERA_ACTIVA`), `GET /alertas`; el monitoreo lo ejecuta solo el programador diario (02:00) con candado en Oracle | `tb_credito`, `tb_alerta_cartera` (`ACTUALIZAR_CARTERA`; `MORA_CRITICA` > 90 días) |
| CU-6.2 Gestionar cobranza y visitas | 6.2 | SD-06 | `POST /cobranzas` (Cartera asigna), `PUT /cobranzas/{id}` (el gestor ejecuta), `GET /cobranzas/visitas` (`LST_MORA_4M`), pagos | `tb_gestion_cobranza`, `tb_pago` (`REGISTRAR_PAGO`) |
| CU-6.3 Calcular previsiones y reportes | 6.3 | SD-06 | `GET /provisiones`; el cálculo PD×LGD×EAD lo ejecuta solo el programador diario (02:30) con candado en Oracle | `tb_provision` (`CALCULAR_PROVISIONES`) |

Diferencias con el SAD que se documentan y no se corrigen en el código (estado actualizado en [compliance/10-dependencias-y-bloqueos.md](compliance/10-dependencias-y-bloqueos.md)):

- **CU-03:** la §4 del SAD tiene tres subcasos; la §7 del SAD y este prototipo tienen cuatro (filas A-11 y A-19). El score es híbrido: la PD maestra combina la PD interna (XGBoost de scoring-ml o GLM v15) y la del buró (fila A-02).
- **CU-05:** los tres subcasos del SAD (5.1, 5.2, 5.3) existen en `tb_subetapa` desde la migración `2026-12-10_cu05_tres_subcasos.sql`.

## Motor de evaluación (metodología KISS GLM v15.0 de la cooperativa)

`MotorScoring.groovy` implementa el módulo «Scoring, Pricing RAROC v15.0 KISS TNA» de la cooperativa; `MotorNanocredito.groovy`, el módulo «Scoring Nanocrédito Digital v2». El motor que aplica lo decide el producto: el nanocrédito tiene subsegmento `Nanocrédito digital` (producto 25).

- **3.1 Filtros de política:** edad y plazo (de 18 a 75 años al vencimiento), sin deuda vencida ni demanda en el buró, listas UAFE/OFAC/ONU, cuota ≤ cuota máxima permisible y endeudamiento proyectado ≤ 70 %.
- **3.2 Capacidad:** ingreso líquido = ingresos − máx(gasto familiar declarado, piso INEC) − cuotas vigentes. El piso es la canasta de $558,50 (hogar de 4) escalada por miembros (cargas + 1). La cuota máxima es el 60 % del ingreso líquido en consumo y el 50 % en microcrédito. Endeudamiento proyectado = (pasivos + monto) / (activos + monto si es microcrédito); los activos son los declarados o, si son menos, los ahorros en la cooperativa.
- **3.3 Modelo:** la PD interna la da el **XGBoost** del servicio `scoring-ml`, entrenado con el consolidado de préstamos de la cooperativa (impago = mora máxima ≥ 90 días, cobro legal o cartera vendida). Si el servicio no responde en 3 s, la da el **GLM v15** (coeficientes del módulo por segmento). PD del buró: si no la entrega, se deriva del score con los puntos del módulo (710 → 18 %, 820 → 6,5 %). **PD maestra = 60 % interna + 40 % buró.** Score = 500 + 72,13 · ln((1 − PD)/PD).
- **3.4 Segmentación:** índice técnico de las **5 C's** (carácter 25 %, capacidad 30 %, capital 20 %, colateral 15 %, condiciones 10 %; mínimo 65) y categoría A–E por score (A ≥ 720, B ≥ 650, C ≥ 580, D ≥ 500).
- **Pricing RAROC (TNA):** LGD por prelación de la garantía (sin garantía 55 %, A11 45 %, A12 35 %, A13/A16 20 %, A17 10 %, back-to-back 0 %). TNA* = fondeo 6,5 % + gasto operativo 3,8 % + PD × LGD + margen 1,5 %. Techo legal = TEA máxima de la Junta en TNA (consumo 15,60 %; microcrédito minorista, simple y ampliada según el subsegmento). Tasa aplicable = máx(tarifario, mín(TNA*, techo)).
- **4.1 Veredicto maestro:** negado por política → `RECHAZADO`; back-to-back (A17, monto ≤ 90 % del DPF en productos con depósito a plazo) → aprobado; capacidad o endeudamiento → `RECHAZADO` con alternativa (monto máximo al plazo o plazo mínimo); dentro del apetito (4 % × 1,625 consumo, × 1,95 micro), 5 C's ≥ 65 y tasa que cubre TNA* → `APROBADO` (sobre $20.000, comité); compensación por pricing o 5 C's bajo 65 con tasa suficiente → `SUJETO_VERIFICACION`; riesgo fuera del apetito sin compensación bajo el techo → `RECHAZADO`.
- **4.3 Condiciones:** las define solo el analista con `PUT /decisiones/{id}/condiciones`. El motor propone la tasa del pricing y la garantía (la evaluada o la que piden el monto y los bienes). Si la cuota pasa la máxima responde 422 con el monto que sí cabe (alternativa A) y conserva la oferta anterior; el analista confirma el nuevo monto. La oferta informa el seguro de desgravamen (`seguroDesgravamen`: tasa y valor) a la Web Trx y al socio antes de que acepte, con la tasa vigente de `TASA_DESGRAVAMEN` que usa el desembolso; mientras la cooperativa no la defina (A-02) llega en `null` y se muestra «por confirmar».
- **Nanocrédito digital v2:** $50 a $520 y 1 a 6 meses; filtros duros (edad 21–70, buró limpio, identidad validada en el Registro Civil, cuota ≤ 25 % y carga total ≤ 60 %); puntaje 0–100 (buró 40, capacidad 30, estabilidad 20, inclusión 10); niveles Oro ≥ 85 ($520/6 m), Plata ≥ 72 ($300/4 m), Bronce ≥ 58 ($150/3 m); cupo = mín(nivel, flujo), reducido si la cuota al plazo del nivel no cabe en los límites de cuota y carga. Si aprueba, las condiciones son automáticas (contraoferta si excede el cupo) y la oferta llega al socio (5.1). Tasa 15,60 % TNA para dependientes formales y 25,12 % para los demás. «Mujer cabeza de hogar» se aproxima con sexo F, sin cónyuge y con cargas. Los parámetros (montos, plazos, niveles, tasas, antigüedad mínima) se leen de `tb_producto.parametros_json` del producto 25 en Oracle; sin ellos el motor no evalúa. La PD del Nanocrédito también es 60/40 (`nano-digital-v2-h6040`): el 50/50 del módulo v2 queda sustituido por el SAD. Si la antigüedad mínima no está parametrizada, el caso va a `SUJETO_VERIFICACION`.
- **Socio sin historial en el buró** ([ADR 0008](adr/0008-socio-sin-historial-buro.md)): primero se aplican los filtros, incluidas la capacidad y el endeudamiento; si los pasa, va a `SUJETO_VERIFICACION`, también con póliza. En el KISS la PD maestra es la interna. En el Nanocrédito la PD, el score, la categoría y la TNA óptima quedan sin determinar (modelo `nano-digital-v2-sin-pd`): la API y las vistas `V_*` devuelven `NULL`, y `tb_evaluacion` guarda un relleno en las columnas obligatorias.

Cada evaluación guarda en `tb_evaluacion.detalle` (JSON) la capacidad, la solvencia, las 5 C's, las tres PD, el pricing, el veredicto y la **explicación RAG** de scoring-ml (pasajes de `scoring-ml/conocimiento/`). La Web Trx la muestra en la pestaña Evaluación.

### Motor ML Scoring & RAG (`scoring-ml`)

| Endpoint | Qué hace |
|---|---|
| `POST /v1/pd` | PD y score con XGBoost y el aporte de cada variable (contribuciones SHAP nativas de XGBoost); `inferenciaMs` mide solo la inferencia (ASR < 300 ms) |
| `POST /v1/explicacion` | Explicación del dictamen con los pasajes de política que lo respaldan (TF-IDF sobre la base de conocimiento) |
| `GET /v1/modelo` | Versión, fuente, definición de impago y métricas de validación |
| `GET /salud` · `/salud/live` · `/salud/ready` | Estado; sondas de vida y de disponibilidad (503 sin base de conocimiento) |

Variables (`vars-ml-v1`): edad, monto, plazo, cuota, cuota/monto, segmento, estado civil, garantía, relación de dependencia y provincia. Son las que existen al originar y que registra la cartera histórica; ningún dato personal entra al modelo. El modelo entrenado con la cartera real **no se versiona** (`modelos/` está en `.gitignore`): se monta en `/app/modelos`. Sin él, el servicio usa el modelo base de la imagen, entrenado con una cartera sintética que sigue las relaciones del GLM v15.

```bash
# Entrenar con el consolidado de préstamos (no sale del equipo; solo agregados en metadatos.json)
docker build -t pjl-scoring-ml scoring-ml
docker run --rm -v "<carpeta del xlsx>:/datos:ro" -v "$PWD/scoring-ml/modelos:/salida" -u root \
  pjl-scoring-ml python -m entrenamiento.entrenar --excel /datos/<consolidado>.xlsx --salida /salida
```

## Seguridad

| Riesgo (OWASP) | Control |
|---|---|
| Control de acceso roto | Roles por endpoint con `@PreAuthorize`; en `/movil/**` todo se filtra por el `idSocio` del token (404 ante recursos ajenos) |
| Fallas criptográficas | JWT RS256 (SAD §12.1) con clave RSA de 2048 bits o más; claves en BCrypt (las PBKDF2 heredadas se recifran al iniciar sesión); hash SHA-256 de cada documento y de la firma LOPDP |
| Inyección | SQL con parámetros nombrados; filtros armados solo desde fragmentos fijos |
| Diseño inseguro | El consentimiento LOPDP es precondición de la solicitud (403) y del buró, también en la base (FK); PLA/FT bloquea (422) |
| Configuración | CSP, `X-Frame-Options`, `nosniff` y `Referrer-Policy` en nginx; CORS cerrado; `/sim/**` solo con el perfil `simulador` |
| Registro y monitoreo | `tb_auditoria` (login, KYC, motor, comité, desembolso, pagos, consentimientos) |
