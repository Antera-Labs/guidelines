# Arquitectura · PJL Crédito

Implementa el SAD de Antera Labs (ISO/IEC/IEEE 42010, 4+1 vistas) con el stack que definió la cooperativa: React, Angular, Groovy y Oracle. El backend respeta el patrón **Borde-Control-Entidad** del SAD.

El SAD completo está en [docs/DAS.md](../../../docs/DAS.md) (versión 1.6.0). Allí, lo que este prototipo implementa está marcado como *Implementado* y lo que el SAD define pero aún no existe (Identity Server, API Manager, ESB, Message Queue, BPMN, motor de ML en Python, Nube Privada IaaS) como *Objetivo*. Las secciones que describen este prototipo son la [7.4 (endpoints)](../../../docs/DAS.md#74-interfaces-de-la-core-api-invocadas-en-los-flujos), la [8.6 (capa → ruta)](../../../docs/DAS.md#86-correspondencia-con-el-prototipo-uat-devpjl-credito), la [9.4 (topología)](../../../docs/DAS.md#94-topología-del-prototipo-uat) y la [10 (datos)](../../../docs/DAS.md#10-vista-de-datos).

## Vista de despliegue

Es la topología del prototipo UAT ([DAS §9.4](../../../docs/DAS.md#94-topología-del-prototipo-uat)). La topología objetivo en la Nube Privada IaaS está en la [§9 del DAS](../../../docs/DAS.md#9-vista-de-despliegue).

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
  A -- REST --> C
  A -- REST --> P
  A -- REST con LOPDP --> X
```

Las apps nunca hablan directo con Oracle, con el core ni con la nube privada: todo pasa por core-api. En desarrollo, los sistemas de la cooperativa y los externos son simuladores de core-api (`/sim/**`) alimentados por el mismo generador que la base.

## Value Stream → pantallas → API → base

| Etapa (SAD) | Subetapas | Web Trx (Angular) | App del socio (React) | Endpoint | Oracle |
|---|---|---|---|---|---|
| **1 · Solicitud y captación** (CU-01) | 1.1 Recepción · 1.2 KYC · 1.3 Documental | *Nueva solicitud* (las 10 secciones del formulario en papel, 8 pasos); *Expediente* → Validar identidad, Subir documentos | *Solicitar* (4 pasos con firma LOPDP); *Seguimiento* → «Verificar mis datos» y documentos | `POST /solicitudes`, `POST /movil/solicitudes`, `…/kyc`, `…/documentos` | `tb_solicitud_credito`, `tb_actividad_economica`, `tb_conyuge`, `tb_referencia`, `tb_bien`, `tb_situacion_financiera`, `tb_consentimiento_lopdp`, `tb_validacion_kyc`, `tb_documento` |
| **2 · Recolección y consolidación** (CU-02) | 2.1 Internos (core) · 2.2 Externos · 2.3 Integración | *Expediente* → Validar datos internos, Validar datos externos y calcular el score; pestaña *Datos y buró* | *Enviar a evaluación* | `POST /solicitudes/{id}/datos-internos`, `POST /solicitudes/{id}/datos-externos`, `POST /movil/solicitudes/{id}/envio` | `tb_datos_internos`, `tb_consulta_externa` (FK obligatoria al consentimiento), `tb_feature_vector_local` |
| **3 · Evaluación y score** (CU-03) | 3.1 Filtros · 3.2 Capacidad · 3.3 Modelo · 3.4 Segmentación | Pestaña *Evaluación*: score sobre la rampa A–E, filtros, cuota/ingreso y factores | Arco de etapas | (dentro de `…/datos-externos`) | `tb_evaluacion` (factores en JSON) |
| **4 · Decisión crediticia** (CU-04) | 4.1 Matriz · 4.2 Comité · 4.3 Condiciones | Derivar al comité; *Comité de crédito*; definir condiciones | Oferta en la hoja inferior | `POST /decisiones/{id}/comite`, `PUT /decisiones/{id}/comite/fallo`, `PUT /decisiones/{id}/condiciones` | `tb_decision`, `tb_condicion_credito` |
| **5 · Formalización y desembolso** (CU-05) | 5.1 Aceptación · 5.2 Desembolso | Aceptación y firmas, **Desembolsar** (acredita en el core) o «El socio rechaza las condiciones» | **Acepto la oferta** o «No me interesa esta oferta» | `POST /formalizaciones`, `POST /desembolsos`, `PATCH /solicitudes/{id}` (`DESISTIDA`), `POST /movil/solicitudes/{id}/aceptacion` | `PKG_CREDITO.DESEMBOLSAR` → `tb_credito`, `tb_cuota` |
| **6 · Seguimiento y cobranza** (CU-06) | 6.1 Monitoreo · 6.2 Cobranza · 6.3 Provisiones | *Cartera y cobranza*, *Crédito* (asignar y ejecutar cobranza), *Provisiones* | *Tu crédito* y **Pagar cuota** (débito en el core) | `/cartera`, `…/pagos`, `POST /cobranzas`, `PUT /cobranzas/{id}`, `/cartera/monitoreo`, `/provisiones`; scheduler diario | `PKG_CREDITO.REGISTRAR_PAGO`, `ACTUALIZAR_CARTERA`, `CALCULAR_PROVISIONES`; `tb_pago`, `tb_alerta_cartera`, `tb_gestion_cobranza`, `tb_provision`; listas `LST_CARTERA_ACTIVA`, `LST_MORA_4M` |

Cada transición queda registrada con `PKG_CREDITO.AVANZAR_ETAPA` en `tb_historial_solicitud`, que alimenta la línea de tiempo del personal y la del socio (`visible_socio`).

## Trazabilidad con el SAD: CU ↔ subetapa ↔ SD ↔ endpoint ↔ tabla

Los casos de uso son los de la [§4 del DAS](../../../docs/DAS.md#4-vista-de-casos-de-uso) y los diagramas de secuencia, los de la [§7.2](../../../docs/DAS.md#72-procesos-y-flujos-clave-diagramas-de-secuencia). Los endpoints cuelgan de `/api/v1`; la lista completa, con roles y su equivalente en el SAD, está en la [§7.4](../../../docs/DAS.md#74-interfaces-de-la-core-api-invocadas-en-los-flujos).

| Caso de uso (SAD) | Subetapa (`tb_subetapa`) | SD | Endpoint | Tablas |
|---|---|---|---|---|
| CU-1.1 Recepción de solicitud | 1.1 | SD-01 | `POST /solicitudes`, `POST /movil/solicitudes` | `tb_solicitud_credito`, `tb_actividad_economica`, `tb_conyuge`, `tb_referencia`, `tb_bien`, `tb_situacion_financiera`, `tb_consentimiento_lopdp` |
| CU-1.2 Validación de identidad (KYC) | 1.2 | SD-01 | `POST …/kyc` (personal y app): cédula, nombres y fecha de nacimiento contra el Registro Civil, sin biometría | `tb_validacion_kyc` |
| CU-1.3 Recolección documental | 1.3 | SD-01 | `POST …/documentos` (personal y app) | `tb_documento` |
| CU-2.1 Validar datos internos | 2.1 | SD-02 | `POST /solicitudes/{id}/datos-internos`; en la app, `POST /movil/solicitudes/{id}/envio` encadena CU-2.1 a CU-4.1 | `tb_datos_internos` |
| CU-2.2 Validar datos externos (AVAL) | 2.2 | SD-02 | `POST /solicitudes/{id}/datos-externos` (exige 2.2) | `tb_consulta_externa` |
| CU-2.3 Centralizar y limpiar datos | 2.3 | SD-02 | (mismo `…/datos-externos`) | `tb_feature_vector_local` (vector `vars-pjl-v1`), `tb_evaluacion` (calidad de datos) |
| CU-3.1 Aplicar filtros de política | 3.1 | SD-03 | (mismo `…/datos-externos`) | `tb_evaluacion` (`filtro_*`) |
| CU-3.2 Analizar capacidad de pago | 3.2 | SD-03 | (mismo `…/datos-externos`) | `tb_evaluacion` (cuota/ingreso, endeudamiento, flujo) |
| CU-3.3 Segmentar riesgo (AVAL) | **3.3 Modelo + 3.4 Segmentación** | SD-03 (CU-3.3 y CU-3.4) | (mismo `…/datos-externos`) | `tb_evaluacion` (PD, score, categoría, factores) |
| CU-4.1 Evaluar en matriz de decisión | 4.1 | SD-04 | (mismo `…/datos-externos`) | `tb_decision` (`MATRIZ_AUTOMATICA`) |
| CU-4.2 Revisión manual / comité | 4.2 | SD-04 | `POST /decisiones/{id}/comite` (el analista deriva la zona gris o el monto alto), `PUT /decisiones/{id}/comite/fallo` | `tb_decision` (`COMITE`) |
| CU-4.3 Definir condiciones por línea | 4.3 | SD-04 | `PUT /decisiones/{id}/condiciones` | `tb_condicion_credito` |
| CU-5.1 Validar expediente | (verificaciones previas de la formalización) | SD-05 | `POST /formalizaciones` exige solicitud `APROBADA` con condiciones definidas | `tb_solicitud_credito`, `tb_condicion_credito` |
| CU-5.2 Instrumentar y firmar operación | 5.1 Aceptación del cliente | SD-05 | `POST /formalizaciones` [cliente acepta], `POST /movil/solicitudes/{id}/aceptacion`; `PATCH /solicitudes/{id}` `DESISTIDA` [cliente rechaza] | `tb_condicion_credito` (aceptación, contrato, pagaré, garantías) |
| CU-5.3 Desembolsar y legalizar crédito | 5.2 Desembolso | SD-05 | `POST /desembolsos` | `tb_credito`, `tb_cuota` (`PKG_CREDITO.DESEMBOLSAR`) |
| CU-6.1 Descargar y monitorear cartera | 6.1 | SD-06 | `GET /cartera` (`LST_CARTERA_ACTIVA`), `POST /cartera/monitoreo` y el scheduler diario (`Programador`, 02:00), `GET /alertas` | `tb_credito`, `tb_alerta_cartera` (`ACTUALIZAR_CARTERA`) |
| CU-6.2 Gestionar cobranza y visitas | 6.2 | SD-06 | `POST /cobranzas` (Cartera asigna), `PUT /cobranzas/{id}` (el gestor ejecuta), `GET /cobranzas/visitas` (`LST_MORA_4M`), pagos | `tb_gestion_cobranza`, `tb_pago` (`REGISTRAR_PAGO`) |
| CU-6.3 Calcular previsiones y reportes | 6.3 | SD-06 | `GET /provisiones`, `POST /provisiones/calculo` y el scheduler diario (02:30) | `tb_provision` (`CALCULAR_PROVISIONES`) |

Diferencias con el SAD que se documentan y no se corrigen en el código ([DAS, Anexo A](../../../docs/DAS.md#anexo-a-adecuaciones-respecto-al-sad-word)):

- **CU-03:** la §4 del SAD tiene tres subcasos; la §7 del SAD y este prototipo tienen cuatro (filas A-11 y A-19). El score es híbrido: el buró es un insumo y el modelo `logit-pjl-v1.2` calcula la PD y el score (fila A-02).
- **CU-05:** el SAD tiene tres subcasos y `tb_subetapa` dos (fila A-12). Alinear el catálogo sería un cambio de código con migración.

## Motor de evaluación (`MotorScoring.groovy`)

- **3.1 Filtros knock-out:** edad y plazo (de 18 a 75 años al vencimiento), flujo disponible positivo, sin deuda vencida en el sistema financiero, cuota/ingreso total ≤ 50 % y listas UAFE/OFAC/ONU satisfactorias.
- **3.2 Capacidad:** cuota francesa con la tasa del tarifario, relación cuota/ingreso, endeudamiento (pasivos/activos) y flujo disponible.
- **3.3 Modelo:** regresión logística (`logit-pjl-v1.2`) que da la PD. El score es 500 + 72,13 · ln((1 − PD)/PD), acotado entre 0 y 1000. Cada variable guarda su aporte para explicar el resultado.
- **3.4 Segmentación:** cortes A ≥ 720, B ≥ 650, C ≥ 580, D ≥ 500, E < 500.
- **4.1 Matriz:** A o B con monto ≤ $20,000.00 y cuota/ingreso ≤ 40 % → aprobado (estado `APROBADA`, espera condiciones en 4.3). E o un filtro fallido → rechazo. El resto (zona gris C/D o ratio alto) → `SUJETO_VERIFICACION`: el analista lo deriva al comité (SD-04).
- **4.3 Condiciones:** las define el analista, el riesgo o el comité con `PUT /decisiones/{id}/condiciones`. El motor propone la tasa referencial más un ajuste por riesgo (A −0,50, B 0, C +0,75, D +1,50), recorta el cupo para que la cuota/ingreso no pase de 40 % y sugiere la garantía según el monto, el producto y los bienes declarados.

Los coeficientes son **ilustrativos**: deben recalibrarse con la cartera histórica de la cooperativa (SAD, capacidad 7).

## Seguridad

| Riesgo (OWASP) | Control |
|---|---|
| Control de acceso roto | Roles por endpoint con `@PreAuthorize`; en `/movil/**` todo se filtra por el `idSocio` del token (404 ante recursos ajenos) |
| Fallas criptográficas | JWT RS256 (SAD §12.1) con clave RSA de 2048 bits o más; claves con PBKDF2 o BCrypt; hash SHA-256 de cada documento y de la firma LOPDP |
| Inyección | SQL con parámetros nombrados; filtros armados solo desde fragmentos fijos |
| Diseño inseguro | El consentimiento LOPDP es precondición del buró, también en la base (FK) |
| Configuración | CSP, `X-Frame-Options`, `nosniff` y `Referrer-Policy` en nginx; CORS cerrado; `/sim/**` solo con el perfil `simulador` |
| Registro y monitoreo | `tb_auditoria` (login, KYC, motor, comité, desembolso, pagos, consentimientos) |
