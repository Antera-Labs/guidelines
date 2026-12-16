# Documento de Arquitectura de Software (SAD)

**Proyecto**: Sistema de Scoring de Crédito Basado en Analítica Predictiva y Variables Alternativas  
**Cliente / Empresa**: Cooperativa de Ahorro y Crédito Padre Julián Lorente  
**Docente Responsable**: Armando Augusto Cabrera Silva  
**Marco de Trabajo**: Aprendizaje Basado en Retos (CBL) - Proyecto Bimestral Ascendere  
**Estándar de Documentación**: ISO/IEC/IEEE 42010:2022 | Modelo 4+1 Vistas de Philippe Kruchten  
**Organización / Repositorio**: Antera Labs / UTPL (`Antera Labs / Proyecto-Ascendere`)  
**Versión**: 1.6.0 (Markdown: contenido del Word 1.5.0 más las adecuaciones del [Anexo A](#anexo-a-adecuaciones-respecto-al-sad-word))  
**Estado**: Aprobado para Desarrollo y Prototipado UAT  
**Fuente**: [SAD_Padre_Julian_Lorente_v7.docx](<V7/SAD_Padre_Julian_Lorente_v7.docx>) (1.5.0, 01/12/2026) · Implementación de referencia: [`dev/pjl-credito`](../dev/pjl-credito/)  

> **Cómo leer este documento.** La numeración es la del Word, incluido el salto de la sección 4 a la 6. Donde el SAD y el prototipo difieren se usan dos marcas: **Implementado** (lo que existe en el prototipo UAT `dev/pjl-credito`) y **Objetivo** (lo que define el SAD y aún no se implementa). Ninguna parte del SAD se elimina: lo que el prototipo no tiene queda como Objetivo. Cada adecuación está en el [Anexo A](#anexo-a-adecuaciones-respecto-al-sad-word) para llevarla al Word v8.

---

### Control y Metadatos del Documento

#### Aprobador(es) del Documento:
| **Nombre del Aprobador** | **Rol** |
| :--- | :--- |
| Armando Augusto Cabrera Silva | Docente Responsable & Evaluador del Reto (UTPL) |
| Andrés | Arquitecto de Software Principal & Líder Técnico (Antera Labs) |

#### Revisores del Documento:
| **Nombre del Revisor** | **Rol** |
| :--- | :--- |
| Andrés | Arquitecto de Software & Gobernanza Cloud |
| Anthony | Desarrollador BackEnd Lead (core-api Groovy) |
| Martín | Administrador de Base de Datos Lead (DBA Oracle) |
| Alberto | Oficial de Seguridad & DevSecOps Lead (LOPDP Guardrails) |
| Josué | Desarrollador FrontEnd Lead (Angular, React PWA) |
| Ronald | Diseñador UX/UI Lead (Figma & Sistema de Diseño) |

#### Resumen de Cambios:
| **Versión** | **Fecha** | **Creado por** | **Descripción Corta de los Cambios** |
| :--- | :--- | :--- | :--- |
| 0.1 | 12/10/2026 | Andrés | Borrador inicial del DAS bajo modelo 4+1 vistas. |
| 0.5 | 15/10/2026 | Equipo Antera | Separación de arquetipos de infraestructura Web y Móvil. |
| 1.0.0 | 19/10/2026 | Andrés | Versión oficial adaptada a la Plantilla SAD ISO/IEC/IEEE 42010. |
| 1.1.0 | 02/11/2026 | Anthony | Actualización de la Vista de Casos de Uso (CU-01 a CU-06, mapa de capacidades ArchiMate) y de la Vista Lógica (diagramas de clases DC-00 a DC-06 y diccionario de clases). |
| 1.2.0 | 25/11/2026 | Ronald | Actualización de la vista de implementación y diagrama de componentes de desarrollo e interpretación (Arquitectura EAI) |
| 1.3.0 | 25/11/2026 | Josué | Actualización de la Vista de Casos de Uso (CU-01 a CU-06) según el modelo ArchiMate v4 (Consulta AVAL), los diagramas de casos de uso corregidos V2 y la Especificación de Casos de Uso v4.0.0: el Score se obtiene del Buró AVAL (se elimina el scoring con LLM y RAG), CU-04 pasa al Asesor de Negocios y CU-05 y CU-06 se reestructuran en tres subcasos alineados a las subfases del modelo. |
| 1.4.0 | 25/11/2026 | Alberto | Actualización de la Vista de Procesos (sección 7) según el Diagrama de Secuencia v2: siete diagramas SD-00 a SD-06 trazados a CU-01…CU-06 y DC-01…DC-06, con tabla de trazabilidad, fragmentos de concurrencia y control (alt, opt, par, loop, break) y endpoints de la CoreAPI. Reemplaza el diagrama único de evaluación con XGBoost. |
| 1.5.0 | 01/12/2026 | Andrés | Actualización integral de la Vista de Despliegue Física (Sección 9) alineada a la Nube Privada IaaS y stack adaptado de la cooperativa (Angular SPA, React Native/PWA, NGINX/WAF, API Manager + LOPDP, Groovy/JVM, Oracle BD de Listas, Core Bancario App Core, Buró AVAL y Redis opcional). |
| 1.6.0 | 10/12/2026 | Anthony | Adaptación del SAD v7 (1.5.0) a Markdown. Adecua al prototipo `dev/pjl-credito` las secciones 3, 7.4, 10, 11 y 12; agrega la tabla de estado por capa (2), la correspondencia capa → ruta y plataforma (8.6), la topología del prototipo UAT (9.4) y el Anexo A con cada adecuación. Corrige los revisores y las erratas. |

---

## 1. INTRODUCCIÓN

### 1.1. Propósito
Este Documento de Arquitectura de Software (SAD) proporciona una visión integral, rigurosa y formal de la estructura del sistema de Scoring de Crédito para la Cooperativa de Ahorro y Crédito Padre Julián Lorente. Utiliza el Modelo de 4+1 Vistas de Philippe Kruchten y cumple estrictamente con el estándar internacional ISO/IEC/IEEE 42010:2022. Su objetivo es transmitir las decisiones arquitectónicas significativas a las partes interesadas (docente evaluador, directivos de la cooperativa, analistas de crédito y equipo de desarrollo), garantizando la trazabilidad entre los requisitos de negocio y la implementación en software.

### 1.2. Alcance
El sistema abarca la automatización inteligente del proceso de evaluación de riesgo crediticio para créditos de consumo y microcréditos. Integra la ingesta de información proveniente de burós tradicionales con variables alternativas locales (comportamiento transaccional, estabilidad de actividad comercial y patrones socioeconómicos regionales del sur del Ecuador). Incluye la clasificación de riesgo en tiempo real, la emisión de dictámenes automáticos (Aprobado, Rechazado o Sujeto a Verificación), la recomendación de límites crediticios y una interfaz de explicabilidad agéntica para el analista humano, todo operando bajo el estricto cumplimiento de la Ley Orgánica de Protección de Datos Personales (LOPDP) del Ecuador.

### 1.3. Referencias
| **#** | **Documento / Estándar** | **Resumen de Contenidos y Relevancia** |
| :--- | :--- | :--- |
| [REF1] | ISO/IEC/IEEE 42010:2022 | Estándar internacional para la especificación y organización de Descripciones Arquitectónicas. |
| [REF2] | ISO/IEC 25010:2011 (SQuaRE) | Modelo de calidad del producto de software (Seguridad, Eficiencia, Mantenibilidad, Usabilidad). |
| [REF3] | Ley Orgánica de Protección de Datos Personales (LOPDP) | Marco legal del Ecuador para la custodia, consentimiento y tratamiento de datos personales. |
| [REF4] | Microsoft Application Architecture Guide v2 | Directrices para la separación estricta entre capas lógicas (Layers) y físicas (Tiers). |
| [REF5] | Ulrich Business Capability Method | Metodología ágil para la elicitación de requisitos basada en el mapa de capacidades del negocio. |
| [REF6] | OWASP Top 10 Web (2021) / Mobile (2024) | Estándar de seguridad para la mitigación de riesgos en aplicaciones web y móviles. |

### 1.4. Visión General del Contenido del Documento
A continuación, el documento detalla la representación arquitectónica, los objetivos y restricciones, la especificación de casos de uso significativos y la descomposición del sistema a través de las 4+1 Vistas de Kruchten (Lógica, Procesos, Implementación, Despliegue y Casos de Uso). Posteriormente, aborda la Vista de Datos, la evaluación de atributos de calidad basados en el estándar ISO 25010 y las medidas de seguridad transversales bajo las directrices OWASP Web y Mobile.

---

## 2. REPRESENTACIÓN ARQUITECTÓNICA
La arquitectura del sistema sigue un enfoque modular, multicapa y desacoplado, organizado como un System-Monorepo de 7 capas que se despliega en la Nube Privada IaaS de la cooperativa. Está diseñada para soportar analítica predictiva con explicabilidad (RAG) y una integración controlada con el Core Bancario. Se organiza bajo el patrón Borde-Control-Entidad (BCE) e integra los arquetipos de diseño del Microsoft Application Architecture Guide v2:
* **Capa de Presentación (Objetos Borde / Boundary)**: Clientes independientes adaptados a su entorno: App Móvil de Socios en React Native (.apk/.ipa) y Portal Web SPA en Angular, con módulos lazy-loaded por etapa (CU-01 a CU-06). Ambos clientes usan Guards RBAC e Interceptores JWT y consumen únicamente Web Services en HTTPS/JSON, sin lógica transaccional crítica.
* **Capa de Negocio y Analítica (Objetos Control / Control)**: Backend Principal en Groovy sobre JVM (controladores REST, servicios y DTOs) con las reglas crediticias, los filtros knock-out y el cálculo de capacidad de pago. Incluye un Motor de ML Scoring y RAG en Python (Scikit-Learn/XGBoost) que calcula la PD y el Score (0–1000) con explicabilidad, y un Orquestador BPMN para las 6 etapas del flujo de valor.
* **Capa de Plataforma y Seguridad Transversal**: Reverse Proxy con WAF, Identity Server (SSO con SAML2/OAuth2/JWT e integración LDAP/AD), API Manager para el gobierno de los Web Services y Guardrail LOPDP. La completan un ESB y un Message Queue para la mediación hacia App Core, Buró AVAL, Registro Civil y PLA/FT.
* **Capa de Persistencia y Datos (Objetos Entidad / Entity)**: Oracle como base relacional principal, con acceso desacoplado mediante Listas SQL controladas (LST_SOCIOS, LST_CARTERA_ACTIVA, LST_MORA_4M) que protegen al Core Bancario. Redis funciona como caché opcional, sin dependencia NoSQL, y existe un Repositorio BI / Reporting y Auditoría LOPDP (PD × LGD × EAD).
* **Capa de Componentes Compartidos**: Contratos OpenAPI (openapi-v1.yaml), biblioteca JVM shared-core-security.jar y paquete NPM interno @pjl/shared-contracts. Esta capa centraliza los DTOs, las entidades de seguridad y los códigos de error.
* **Capa de Infraestructura y Despliegue**: Nube Privada IaaS aprovisionada con Terraform/Ansible y contenedores Docker orquestados con Docker Compose / Kubernetes para escalar horizontalmente. Cuenta con monitoreo APM y Log Storage, y con despliegue físico desacoplado para web y móvil.
* **Capa DevOps (CI/CD DevSecOps)**: Pipelines automatizados (.github/workflows/ci-cd.yml) con análisis estático en SonarQube, pruebas SAST/DAST, pruebas unitarias y de integración, verificación de LOPDP y release/rollback automatizado hacia QA y producción.


**Estado de cada capa en el prototipo UAT** (detalle de rutas en la sección 8.6):

| **Capa** | **Estado** | **Implementado (prototipo `dev/pjl-credito`)** | **Objetivo (aún sin implementar)** |
| :--- | :--- | :--- | :--- |
| Presentación | Implementado, parcial | Web Trx en Angular (`web-trx`) con rutas *lazy-loaded*, guards de sesión e interceptor JWT; App del socio en React como PWA instalable (`app-socio`). | App nativa React Native (`.apk`/`.ipa`). |
| Negocio y Analítica | Implementado, parcial | `core-api` en Groovy 5 + Spring Boot 4.1 (`frontera`, `control`, `entidad`, `integracion`). El motor aplica la metodología KISS GLM v15.0 de la cooperativa (`MotorScoring.groovy`: capacidad con piso INEC, 5 C's, PD maestra, pricing RAROC y veredicto maestro) y el nanocrédito digital v2 (`MotorNanocredito.groovy`). Motor ML Scoring & RAG en Python (`scoring-ml`): XGBoost entrenado con el consolidado de préstamos de la cooperativa y explicación RAG (TF-IDF sobre las políticas); si no responde, el GLM v15. La versión difiere de la del SAD (Groovy 4 / Spring Boot 3.5) para corregir CVE-2026-47884 y CVE-2026-47890; la desviación espera aprobación arquitectónica (ADR-0007 del prototipo). | Orquestador BPMN. Hoy el flujo avanza con `PKG_CREDITO.AVANZAR_ETAPA`. |
| Plataforma y Seguridad | Objetivo | nginx por app (SPA, proxy de `/api`, CSP); JWT emitido por `core-api`; consentimiento LOPDP exigido en `core-api` y en Oracle; integraciones REST directas. | Reverse Proxy con WAF, Identity Server (SSO + LDAP/AD), API Manager, ESB y Message Queue. |
| Persistencia y Datos | Implementado | Oracle, esquema `SCORE_PJL`: 29 tablas `tb_*`, 9 vistas `V_*` y las listas `LST_SOCIOS`, `LST_CARTERA_ACTIVA` y `LST_MORA_4M` (las «Listas SQL controladas») y el paquete `PKG_CREDITO`. Sin Redis. | Redis opcional; repositorio BI. |
| Componentes Compartidos | Implementado, parcial | `shared/contracts`: `openapi-v1.yaml` (54 operaciones) y `@pjl/shared-contracts` (tipos TypeScript que usan la Web Trx y la App del socio), generados por `scripts/generar_contratos.py` y comparados con los controladores por `ContratoOpenApiTest`; `shared/core-security`: `shared-core-security.jar` (roles, cédula, claves RSA del JWT, códigos de error), que `core-api` compila como build compuesta. | — |
| Infraestructura y Despliegue | Implementado, parcial | Imágenes Docker y Docker Compose (`deployments/docker-compose`): Oracle Free, `core-api`, `scoring-ml`, Web, Móvil y Mailpit. | Nube Privada IaaS con 3 subredes, Kubernetes, Terraform/Ansible, APM y Log Storage. |
| DevOps | Implementado, parcial | Workflows en `.github/workflows` (CI/CD, build con Trivy, SAST con CodeQL y CodeNarc, SonarQube, release y rollback). | Pruebas DAST. |

---

## 3. OBJETIVOS Y RESTRICCIONES ARQUITECTÓNICAS
| **Atributo de Calidad** | **Meta Arquitectónica (ASR)** | **Mecanismo / Táctica de Diseño** |
| :--- | :--- | :--- |
| Eficiencia en Tiempo | Inferencia de scoring predictivo en < 300 ms. | Motor de scoring en memoria dentro de la capa control de `core-api` (`MotorScoring.groovy`), sobre datos ya consolidados en Oracle (`tb_datos_internos`, `tb_consulta_externa`); las lecturas salen de vistas `V_*`. |
| Reducción de Tiempo | Reducir tiempo de colocación de crédito en un 40%. | Dictamen automático en tiempo real para el 80% de solicitudes viables: la matriz de decisión (CU-4.1) aprueba sin comité las categorías A y B con monto ≤ $20,000.00 y cuota/ingreso ≤ 40 %; solo la zona gris va al comité. |
| Seguridad / LOPDP | Cumplimiento estricto de la LOPDP Ecuador. | Consentimiento informado exigido antes de consultar el buró: lo verifica `core-api` y lo exige Oracle con la FK obligatoria `tb_consulta_externa.id_consentimiento`. El socio puede revocarlo; cada acción queda en `tb_auditoria`. |
| Disponibilidad | Disponibilidad del 99.9% en operación. | Contenedores Docker con reinicio automático (`restart: unless-stopped`) y nginx delante de cada app; estado de `core-api` en `/actuator/health`. Balanceo entre réplicas: Objetivo. |
| Mantenibilidad | Modificación del modelo ML sin alterar APIs. | El modelo XGBoost vive en `scoring-ml` y se reentrena con `entrenamiento/entrenar.py` sin tocar core-api; la versión queda en `tb_evaluacion.modelo` (p. ej. `xgb-pjl-real-AAAAMMDD+glm-v15` o `glm-kiss-v15`). Los parámetros de la metodología (apetito, fondeo, gasto operativo, margen RAROC, canasta INEC) están en `application.yml`. |
| Portabilidad | Ejecución idéntica en desarrollo y producción. | Imágenes Docker inmutables que publica el release y Docker Compose declarativo (`docker-compose.release.yaml`). Terraform: Objetivo. |


> Las metas (ASR) son las del Word. La columna «Mecanismo» describe cómo se cumplen en el prototipo; el mecanismo original del Word está en el Anexo A (fila A-01).

---

## 4. VISTA DE CASOS DE USO

Los casos de uso del sistema se derivan directamente del Mapa de Capacidades y Flujo de Valor del proceso crediticio de la Cooperativa (Consulta AVAL), modelado en ArchiMate 3.2 (Value Stream + Capability) en `modelo_score_crediticio_v4.archimate`: **6 etapas de negocio (CU-01 a CU-06), 18 subfases (tres por etapa) y sus capacidades asociadas**. Cada subfase del modelo se corresponde con un caso de uso base (CU-X.Y) y sus actividades con los subcasos «include» o «extend» de los diagramas. El Score crediticio no se calcula con un modelo propio: **se obtiene del Buró AVAL** en la validación de datos externos (CU-02) y se utiliza en la segmentación automática de riesgo (CU-03) y en la matriz de decisión (CU-04).

**Figura 4.0.** Vista General: Value Stream (Fases y Subfases) + Capability (Funcionalidades) — `modelo_score_crediticio_v4.archimate`

![Figura 4.0 — Value Stream + Capability (ArchiMate v4)](<V7/img/fig-4.0-value-stream.png>)

<details>
<summary>Versión en Mermaid de la Figura 4.0</summary>

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 14
    rankSpacing: 34
    padding: 8
    wrappingWidth: 2000
    subGraphTitleMargin:
      top: 4
      bottom: 34
---
flowchart TB
  %% Cuatro filas independientes con columnas del mismo ancho: fases, subfases, relación subfase-capacidad y capacidades.
  %% Mermaid no fija coordenadas: así las columnas quedan alineadas como en la figura original.
  classDef fase fill:#f4d08c,stroke:#a08a5a,color:#111
  classDef sub fill:#f5dca8,stroke:#a08a5a,color:#111
  classDef item fill:#f9ead6,stroke:#a08a5a,color:#111
  classDef aux fill:none,stroke:none
  classDef vacio fill:none,stroke:none,color:transparent
  subgraph R1[" "]
    direction LR
    P1>"<div style='min-width:1059px'>&nbsp;<br/>1. Solicitud y captación<br/>&nbsp;</div>"]:::fase
    P2>"<div style='min-width:1059px'>&nbsp;<br/>2. Recolección y consolidación de datos<br/>&nbsp;</div>"]:::fase
    P3>"<div style='min-width:1059px'>&nbsp;<br/>3. Evaluación y cálculo del score (AVAL)<br/>&nbsp;</div>"]:::fase
    P4>"<div style='min-width:1059px'>&nbsp;<br/>4. Decisión crediticia<br/>&nbsp;</div>"]:::fase
    P5>"<div style='min-width:1059px'>&nbsp;<br/>5. Formalización y desembolso<br/>&nbsp;</div>"]:::fase
    P6>"<div style='min-width:1059px'>&nbsp;<br/>6. Seguimiento y cobranza<br/>&nbsp;</div>"]:::fase
    P1 --> P2
    P2 --> P3
    P3 --> P4
    P4 --> P5
    P5 --> P6
  end
  subgraph R2[" "]
    direction LR
    S11>"<div style='min-width:295px'>&nbsp;<br/>1.1 Recepción de solicitud<br/>&nbsp;</div>"]:::sub
    S12>"<div style='min-width:295px'>&nbsp;<br/>1.2 Validación de identidad (KYC)<br/>&nbsp;</div>"]:::sub
    S13>"<div style='min-width:295px'>&nbsp;<br/>1.3 Recolección documental<br/>&nbsp;</div>"]:::sub
    S21>"<div style='min-width:295px'>&nbsp;<br/>2.1 Validación de Datos internos<br/>&nbsp;</div>"]:::sub
    S22>"<div style='min-width:295px'>&nbsp;<br/>2.2 Validación de Datos externos (AVAL)<br/>&nbsp;</div>"]:::sub
    S23>"<div style='min-width:295px'>&nbsp;<br/>2.3 Centralización y limpieza<br/>&nbsp;</div>"]:::sub
    S31>"<div style='min-width:295px'>&nbsp;<br/>3.1 Filtros de política (knock-out)<br/>&nbsp;</div>"]:::sub
    S32>"<div style='min-width:295px'>&nbsp;<br/>3.2 Análisis de capacidad de pago<br/>&nbsp;</div>"]:::sub
    S33>"<div style='min-width:295px'>&nbsp;<br/>3.3 Segmentación de riesgo (AVAL)<br/>&nbsp;</div>"]:::sub
    S41>"<div style='min-width:295px'>&nbsp;<br/>4.1 Matriz de decisión automatizada<br/>&nbsp;</div>"]:::sub
    S42>"<div style='min-width:295px'>&nbsp;<br/>4.2 Revisión manual / comité<br/>&nbsp;</div>"]:::sub
    S43>"<div style='min-width:295px'>&nbsp;<br/>4.3 Definición de condiciones por línea<br/>&nbsp;</div>"]:::sub
    S51>"<div style='min-width:295px'>&nbsp;<br/>5.1 Validación del expediente<br/>&nbsp;</div>"]:::sub
    S52>"<div style='min-width:295px'>&nbsp;<br/>5.2 Instrumentación y firma<br/>&nbsp;</div>"]:::sub
    S53>"<div style='min-width:295px'>&nbsp;<br/>5.3 Desembolso y legalización<br/>&nbsp;</div>"]:::sub
    S61>"<div style='min-width:295px'>&nbsp;<br/>6.1 Descarga y monitoreo de cartera<br/>&nbsp;</div>"]:::sub
    S62>"<div style='min-width:295px'>&nbsp;<br/>6.2 Gestión de cobranza y visitas<br/>&nbsp;</div>"]:::sub
    S63>"<div style='min-width:295px'>&nbsp;<br/>6.3 Previsiones y reportes diarios<br/>&nbsp;</div>"]:::sub
    S11 --> S12
    S12 --> S13
    S13 --> S21
    S21 --> S22
    S22 --> S23
    S23 --> S31
    S31 --> S32
    S32 --> S33
    S33 --> S41
    S41 --> S42
    S42 --> S43
    S43 --> S51
    S51 --> S52
    S52 --> S53
    S53 --> S61
    S61 --> S62
    S62 --> S63
  end
  subgraph R3[" "]
    direction LR
    C11["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C12["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C13["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C21["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C22["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C23["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C31["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C32["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C33["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C41["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C42["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C43["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C51["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C52["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C53["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C61["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C62["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C63["<div style='min-width:291px'><span style='font-size:40px'>↓ &nbsp; ⇡</span></div>"]:::aux
    C11 ~~~ C12
    C12 ~~~ C13
    C13 ~~~ C21
    C21 ~~~ C22
    C22 ~~~ C23
    C23 ~~~ C31
    C31 ~~~ C32
    C32 ~~~ C33
    C33 ~~~ C41
    C41 ~~~ C42
    C42 ~~~ C43
    C43 ~~~ C51
    C51 ~~~ C52
    C52 ~~~ C53
    C53 ~~~ C61
    C61 ~~~ C62
    C62 ~~~ C63
  end
  subgraph R4[" "]
    direction LR
    subgraph F11["F1.1 Recepción y Registro ▟<br/>Centralizado de Solicitud ▟<br/>&nbsp;"]
      direction TB
      I111["<div style='min-width:257px'>✓ Registro centralizado del ▟<br/>socio (atención simultánea) ▟<br/>&nbsp;</div>"]:::item
      I112["<div style='min-width:257px'>✓ Selección de línea (consumo ▟<br/>/ vivienda), monto y plazo ▟<br/>&nbsp;</div>"]:::item
      I113["<div style='min-width:257px'>✓ Validación de presupuesto de ▟<br/>línea y destino del crédito ▟<br/>&nbsp;</div>"]:::item
      I111 --> I112
      I112 --> I113
    end
    subgraph F12["F1.2 Validación de Identidad y ▟<br/>Autorización AVAL ▟<br/>&nbsp;"]
      direction TB
      I121["<div style='min-width:257px'>✓ Verificación de cédula de ▟<br/>identidad del socio ▟<br/>&nbsp;</div>"]:::item
      I122["<div style='min-width:257px'>✓ Validación biométrica y ▟<br/>autorización de consulta AVAL ▟<br/>&nbsp;</div>"]:::item
      I123["<div style='min-width:257px'>✓ Consulta en listas ▟<br/>restrictivas y control ▟<br/>(PLA/FT)</div>"]:::item
      I121 --> I122
      I122 --> I123
    end
    subgraph F13["F1.3 Simplificación y ▟<br/>Digitalización Documental ▟<br/>&nbsp;"]
      direction TB
      I131["<div style='min-width:257px'>✓ Recolección de justificación ▟<br/>de ingresos y roles de pago ▟<br/>&nbsp;</div>"]:::item
      I132["<div style='min-width:257px'>✓ Unificación de declaraciones ▟<br/>y seguros (reducción de 14 ▟<br/>docs)</div>"]:::item
      I133["<div style='min-width:257px'>✓ Registro digital de ▟<br/>respaldos y garantías ▟<br/>&nbsp;</div>"]:::item
      I131 --> I132
      I132 --> I133
    end
    subgraph F21["F2.1 Extracción de Datos ▟<br/>Internos de la Cooperativa ▟<br/>&nbsp;"]
      direction TB
      I211["<div style='min-width:257px'>✓ Consulta de historial ▟<br/>crediticio con la entidad ▟<br/>&nbsp;</div>"]:::item
      I212["<div style='min-width:257px'>✓ Evaluación de saldos, encaje ▟<br/>y ahorros del socio ▟<br/>&nbsp;</div>"]:::item
      I213["<div style='min-width:257px'>✓ Análisis de comportamiento ▟<br/>de pago y días de vencimiento ▟<br/>&nbsp;</div>"]:::item
      I211 --> I212
      I212 --> I213
    end
    subgraph F22["F2.2 Consulta a Buró AVAL y ▟<br/>Central de Riesgos ▟<br/>&nbsp;"]
      direction TB
      I221["<div style='min-width:257px'>✓ Consulta de score y reporte ▟<br/>crediticio en Buró AVAL ▟<br/>&nbsp;</div>"]:::item
      I222["<div style='min-width:257px'>✓ Consulta de endeudamiento y ▟<br/>central de riesgos (SB/SEPS) ▟<br/>&nbsp;</div>"]:::item
      I223["<div style='min-width:257px'>&nbsp;<br/>&nbsp;<br/>&nbsp;</div>"]:::vacio
      I221 --> I222
      I222 ~~~ I223
    end
    subgraph F23["F2.3 Centralización, Limpieza ▟<br/>y Estandarización ▟<br/>&nbsp;"]
      direction TB
      I231["<div style='min-width:257px'>✓ Depuración de registros e ▟<br/>inconsistencias (Interno + ▟<br/>AVAL)</div>"]:::item
      I232["<div style='min-width:257px'>✓ Prevención de pérdida de ▟<br/>datos en solicitudes ▟<br/>simultáneas</div>"]:::item
      I233["<div style='min-width:257px'>✓ Normalización de variables ▟<br/>para matrices automatizadas ▟<br/>&nbsp;</div>"]:::item
      I231 --> I232
      I232 --> I233
    end
    subgraph F31["F3.1 Motor de Reglas y ▟<br/>Políticas de Negocio ▟<br/>&nbsp;"]
      direction TB
      I311["<div style='min-width:257px'>✓ Validación de edad, ▟<br/>capacidad y vigencia de línea ▟<br/>&nbsp;</div>"]:::item
      I312["<div style='min-width:257px'>✓ Verificación de mora vigente ▟<br/>y vencimientos en AVAL ▟<br/>&nbsp;</div>"]:::item
      I313["<div style='min-width:257px'>✓ Control de umbral de ▟<br/>sobreendeudamiento del socio ▟<br/>&nbsp;</div>"]:::item
      I311 --> I312
      I312 --> I313
    end
    subgraph F32["F3.2 Cálculo Automatizado de ▟<br/>Indicadores Financieros ▟<br/>&nbsp;"]
      direction TB
      I321["<div style='min-width:257px'>✓ Cálculo automatizado de ▟<br/>ratio cuota / ingreso neto ▟<br/>&nbsp;</div>"]:::item
      I322["<div style='min-width:257px'>✓ Evaluación de endeudamiento ▟<br/>consolidado (Cooperativa + ▟<br/>AVAL)</div>"]:::item
      I323["<div style='min-width:257px'>✓ Determinación de flujo de ▟<br/>caja y liquidez disponible ▟<br/>&nbsp;</div>"]:::item
      I321 --> I322
      I322 --> I323
    end
    subgraph F33["F3.3 Clasificación y Rating de ▟<br/>Riesgo (AVAL) ▟<br/>&nbsp;"]
      direction TB
      I331["<div style='min-width:257px'>✓ Evaluación de puntos de ▟<br/>corte según Score AVAL ▟<br/>&nbsp;</div>"]:::item
      I332["<div style='min-width:257px'>✓ Asignación de categoría de ▟<br/>riesgo (A, B, C, D, E) ▟<br/>&nbsp;</div>"]:::item
      I333["<div style='min-width:257px'>&nbsp;<br/>&nbsp;<br/>&nbsp;</div>"]:::vacio
      I331 --> I332
      I332 ~~~ I333
    end
    subgraph F41["F4.1 Evaluación en Matriz de ▟<br/>Decisión Automatizada ▟<br/>&nbsp;"]
      direction TB
      I411["<div style='min-width:257px'>✓ Acceso directo de asesores a ▟<br/>matriz automatizada (Score ▟<br/>AVAL)</div>"]:::item
      I412["<div style='min-width:257px'>✓ Contrastación contra ▟<br/>política de riesgo y ▟<br/>presupuesto de línea</div>"]:::item
      I413["<div style='min-width:257px'>✓ Generación de dictamen ▟<br/>automático sin dependencia ▟<br/>externa</div>"]:::item
      I411 --> I412
      I412 --> I413
    end
    subgraph F42["F4.2 Gestión de Comité y ▟<br/>Revisión de Crédito ▟<br/>&nbsp;"]
      direction TB
      I421["<div style='min-width:257px'>✓ Análisis de casos en zona ▟<br/>gris o excepción de política ▟<br/>&nbsp;</div>"]:::item
      I422["<div style='min-width:257px'>✓ Evaluación y fallo de ▟<br/>aprobación para montos altos ▟<br/>&nbsp;</div>"]:::item
      I423["<div style='min-width:257px'>&nbsp;<br/>&nbsp;<br/>&nbsp;</div>"]:::vacio
      I421 --> I422
      I422 ~~~ I423
    end
    subgraph F43["F4.3 Estructuración de ▟<br/>Condiciones por Línea de ▟<br/>Crédito"]
      direction TB
      I431["<div style='min-width:257px'>✓ Diferenciación de tasa de ▟<br/>interés (consumo vs. vivienda) ▟<br/>&nbsp;</div>"]:::item
      I432["<div style='min-width:257px'>✓ Definición de plazo y cupo ▟<br/>aprobado según perfil AVAL ▟<br/>&nbsp;</div>"]:::item
      I433["<div style='min-width:257px'>✓ Establecimiento de garantías ▟<br/>y seguros requeridos ▟<br/>&nbsp;</div>"]:::item
      I431 --> I432
      I432 --> I433
    end
    subgraph F51["F5.1 Control Operativo del ▟<br/>Expediente Aprobado ▟<br/>&nbsp;"]
      direction TB
      I511["<div style='min-width:257px'>✓ Verificación de aprobación ▟<br/>(fábrica / comité) ▟<br/>&nbsp;</div>"]:::item
      I512["<div style='min-width:257px'>✓ Revisión de la ficha del ▟<br/>socio (datos, trabajo, ▟<br/>referencias)</div>"]:::item
      I513["<div style='min-width:257px'>✓ Control de situación ▟<br/>económica y declaraciones ▟<br/>(PEPS)</div>"]:::item
      I511 --> I512
      I512 --> I513
    end
    subgraph F52["F5.2 Instrumentación y Firma ▟<br/>de la Operación ▟<br/>&nbsp;"]
      direction TB
      I521["<div style='min-width:257px'>✓ Registro de la operación ▟<br/>según tipo (original / ▟<br/>renovación)</div>"]:::item
      I522["<div style='min-width:257px'>✓ Emisión de contrato, pagaré, ▟<br/>garantías y tabla de ▟<br/>amortización</div>"]:::item
      I523["<div style='min-width:257px'>✓ Firma del socio y validación ▟<br/>de firmas con cédula ▟<br/>&nbsp;</div>"]:::item
      I521 --> I522
      I522 --> I523
    end
    subgraph F53["F5.3 Desembolso y Legalización ▟<br/>&nbsp; ▟<br/>&nbsp;"]
      direction TB
      I531["<div style='min-width:257px'>✓ Acreditación en cuenta y ▟<br/>débito de valores ▟<br/>(desgravamen)</div>"]:::item
      I532["<div style='min-width:257px'>✓ Verificación del crédito ▟<br/>desembolsado ▟<br/>&nbsp;</div>"]:::item
      I533["<div style='min-width:257px'>✓ Legalización y carga de ▟<br/>pagarés al sistema ▟<br/>&nbsp;</div>"]:::item
      I531 --> I532
      I532 --> I533
    end
    subgraph F61["F6.1 Descarga, Filtrado y ▟<br/>Notificación de Cartera ▟<br/>&nbsp;"]
      direction TB
      I611["<div style='min-width:257px'>✓ Automatización de descarga ▟<br/>diaria de cartera (4 asesores) ▟<br/>&nbsp;</div>"]:::item
      I612["<div style='min-width:257px'>✓ Filtrado automático por ▟<br/>asesor, calificación de riesgo ▟<br/>y días de vencimiento</div>"]:::item
      I613["<div style='min-width:257px'>✓ Emisión de alertas y ▟<br/>notificaciones de cobranza ▟<br/>(sinergia proyecto externo)</div>"]:::item
      I611 --> I612
      I612 --> I613
    end
    subgraph F62["F6.2 Notificación en ▟<br/>Territorio, Renovaciones y ▟<br/>Recuperación"]
      direction TB
      I621["<div style='min-width:257px'>✓ Notificación de cobranza en ▟<br/>domicilio y seguimiento de ▟<br/>mora (~2 meses)</div>"]:::item
      I622["<div style='min-width:257px'>✓ Gestión de renovaciones y ▟<br/>acuerdos para socios sin ▟<br/>capacidad de pago</div>"]:::item
      I623["<div style='min-width:257px'>✓ Facilitación de recaudo en ▟<br/>notificación y cobranza ▟<br/>extrajudicial / judicial</div>"]:::item
      I621 --> I622
      I622 --> I623
    end
    subgraph F63["F6.3 Automatización de ▟<br/>Previsiones y ▟<br/>Retroalimentación al Score"]
      direction TB
      I631["<div style='min-width:257px'>✓ Cálculo automatizado de ▟<br/>previsiones (sin hojas de ▟<br/>cálculo)</div>"]:::item
      I632["<div style='min-width:257px'>✓ Generación automática de ▟<br/>reportes diarios de gestión y ▟<br/>pérdida esperada</div>"]:::item
      I633["<div style='min-width:257px'>✓ Retroalimentación de mora, ▟<br/>notificaciones y renovaciones ▟<br/>al score crediticio</div>"]:::item
      I631 --> I632
      I632 --> I633
    end
    F11 ~~~ F12
    F12 ~~~ F13
    F13 ~~~ F21
    F21 ~~~ F22
    F22 ~~~ F23
    F23 ~~~ F31
    F31 ~~~ F32
    F32 ~~~ F33
    F33 ~~~ F41
    F41 ~~~ F42
    F42 ~~~ F43
    F43 ~~~ F51
    F51 ~~~ F52
    F52 ~~~ F53
    F53 ~~~ F61
    F61 ~~~ F62
    F62 ~~~ F63
  end
  R1 ~~~ R2
  R2 ~~~ R3
  R3 ~~~ R4
  style R1 fill:transparent,stroke:transparent
  style R2 fill:transparent,stroke:transparent
  style R3 fill:transparent,stroke:transparent
  style R4 fill:transparent,stroke:transparent
  style F11 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F12 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F13 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F21 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F22 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F23 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F31 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F32 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F33 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F41 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F42 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F43 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F51 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F52 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F53 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F61 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F62 fill:#f5dca8,stroke:#a08a5a,color:#111
  style F63 fill:#f5dca8,stroke:#a08a5a,color:#111
  linkStyle 39,40,41,42,43,44,45,46,47,49,50,51,52,53,54,55,57,58,59,61,62,63,64,65,66,67,68,69,70,71,72,73,74 stroke:#5b4a1f,stroke-width:1.2px
```

</details>

### 4.1. Especificación de Casos de Uso
| **Código** | **Caso de Uso Clave** | **Actor Principal** | **Impacto y Requisito Arquitectónico** |
| :--- | :--- | :--- | :--- |
| CU-01 | Solicitud y Captación | SocioSolicitante (Socio Solicitante), AsesorNegocios (Asesor de Negocios - Captación) | Casos base: CU-1.1 Recepción de solicitud, CU-1.2 Validación de identidad (KYC), CU-1.3 Recolección documental. Actores secundarios / motores: BDSolicitudes (Base de Datos de Solicitudes — registro centralizado del socio), ServicioRegistroCivil (Servicio de Consulta al Registro Civil), OficialCumplimientoPLAFT (Oficial de Cumplimiento / Listas PLA-FT), RepositorioExpedienteDigital (Repositorio de Expediente Digital). |
| CU-02 | Recolección y Consolidación de Datos | AnalistaCreditoDatos (Analista de Crédito / Datos) | Casos base: CU-2.1 Validar datos internos, CU-2.2 Validar datos externos (AVAL), CU-2.3 Centralizar y limpiar datos. Actores secundarios / motores: CoreCooperativaDatosInternos (Core de la Cooperativa — BD de Datos Internos), BuroAVALCentralRiesgos (Buró AVAL y Central de Riesgos (SB/SEPS)), MotorIntegracionDatosConsolidados (Motor de Integración y BD de Datos Consolidados). |
| CU-03 | Evaluación y Cálculo del Score (AVAL) | AnalistaRiesgoCrediticio (Analista de Riesgo Crediticio — recibe y supervisa la calificación de riesgo calculada automáticamente por el sistema) | Casos base: CU-3.1 Aplicar filtros de política (Automático por el Sistema), CU-3.2 Analizar capacidad de pago (Automático por el Sistema), CU-3.3 Segmentar riesgo (AVAL) (Automático por el Sistema). Actores secundarios / motores: MotorReglasPoliticas (Motor de Reglas y BD de Políticas), MotorFinancieroCapacidad (Motor Financiero y BD de Capacidad de Pago), MotorSegmentacionRiesgo (Motor de Segmentación y BD de Calificaciones de Riesgo (AVAL)). |
| CU-04 | Decisión Crediticia | AsesorNegocios (Asesor de Negocios — acceso directo a la matriz automatizada), ComiteCreditoJefeCredito (Comité de Crédito / Jefe de Crédito) | Casos base: CU-4.1 Evaluar en matriz de decisión automatizada, CU-4.2 Realizar revisión manual / comité, CU-4.3 Definir condiciones por línea. Actores secundarios / motores: MotorMatrizDecision (Motor de Matriz de Decisión (BD Dictámenes)), BDResolucionesActasComite (BD de Resoluciones y Actas de Comité), BDTarifarioCondiciones (BD de Tarifario y Condiciones por Línea de Crédito). |
| CU-05 | Formalización y Desembolso | OficialOperaciones (Oficial de Operaciones), SocioSolicitante (Socio Solicitante), JefeAgencia (Jefe de Agencia) | Casos base: CU-5.1 Validar expediente, CU-5.2 Instrumentar y firmar operación, CU-5.3 Desembolsar y legalizar crédito. Actores secundarios / motores: CoreCooperativa (Core de la Cooperativa — Ficha del Socio, Cuentas y Cartera), SistemaContratosBDGarantias (Sistema de Contratos y BD de Garantías). |
| CU-06 | Seguimiento y Cobranza | AnalistaCarteraRiesgos (Analista de Cartera y Riesgos — asesores de cartera), GestorCobranza (Gestor de Cobranza / Personal de Campo) | Casos base: CU-6.1 Descargar y monitorear cartera, CU-6.2 Gestionar cobranza y visitas, CU-6.3 Calcular previsiones y reportes diarios (Automático por el Sistema). Actores secundarios / motores: BDMonitoreoCarteraMotorAlertas (BD de Monitoreo de Cartera y Motor de Alertas), SocioDeudorSistemaCobranza (Socio Deudor y Sistema de Cobranza), SistemaContableProvisionesScore (Sistema Contable, BD de Provisiones y Score Crediticio). |

#### CU-01: Solicitud y Captación

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-01 |
| **Límite del Sistema** | CU-01 — Sistema de Originación y Captación Crediticia — Etapa 1: Solicitud y Captación |
| **Actor Principal** | SocioSolicitante (Socio Solicitante), AsesorNegocios (Asesor de Negocios - Captación) |
| **Actor Secundario / Motores del Sistema** | BDSolicitudes (Base de Datos de Solicitudes — registro centralizado del socio), ServicioRegistroCivil (Servicio de Consulta al Registro Civil), OficialCumplimientoPLAFT (Oficial de Cumplimiento / Listas PLA-FT), RepositorioExpedienteDigital (Repositorio de Expediente Digital) |
| **Casos de Uso Base y Subcasos** | • CU-1.1 Recepción de solicitud: «include» Registro de datos del cliente, «include» Definición de monto y plazo, «include» Registro de destino del crédito<br> • CU-1.2 Validación de identidad (KYC): «include» Verificación de cédula de identidad, «include» Validación de datos del solicitante, «include» Consulta en listas restrictivas (PLA/FT)<br> • CU-1.3 Recolección documental: «include» Recolección de ingresos y roles de pago, «include» Recepción de declaraciones tributarias, «extend» Registro de respaldos y garantías |
| **Prioridad** | Alta (Must) |

**Descripción**

Primera etapa del flujo de valor del proceso crediticio de la Cooperativa, en la que el SocioSolicitante y el AsesorNegocios realizan el caso de uso CU-1.1 Recepción de solicitud (registro de datos del cliente, definición de monto y plazo con selección de línea de consumo o vivienda, y registro de destino del crédito con validación del presupuesto de línea) registrando la información de forma centralizada en la BDSolicitudes, lo que permite la atención simultánea del socio. A continuación, se ejecuta el caso de uso CU-1.2 Validación de identidad (KYC) mediante la verificación de cédula de identidad y la validación de datos del solicitante (nombres, fecha de nacimiento y vigencia de la cédula) contra el ServicioRegistroCivil, que incluye la autorización de la consulta al Buró AVAL, junto con la consulta en listas restrictivas (PLA/FT) por el OficialCumplimientoPLAFT. Finalmente, se ejecuta el caso de uso CU-1.3 Recolección documental mediante la recolección de ingresos y roles de pago, la recepción de declaraciones tributarias (con declaraciones y seguros unificados para reducir la cantidad de documentos solicitados) y el registro de respaldos y garantías en el RepositorioExpedienteDigital. **Entregables de la etapa:** solicitud registrada, cliente validado y expediente digital.

**Precondiciones**

- El SocioSolicitante acude o ingresa al canal de atención de la Cooperativa para presentar su solicitud junto al AsesorNegocios.

- La BDSolicitudes, el ServicioRegistroCivil, el OficialCumplimientoPLAFT y el RepositorioExpedienteDigital deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El SocioSolicitante inicia el caso de uso recepción de solicitud proporcionando la información para el registro de datos del cliente, la definición de monto y plazo y el registro de destino del crédito ante el AsesorNegocios. |
| **2** | El AsesorNegocios ejecuta la recepción de solicitud completando el registro de datos del cliente, la definición de monto y plazo y el registro de destino del crédito en la BDSolicitudes. |
| **3** | La BDSolicitudes almacena el registro de datos del cliente, la definición de monto y plazo y el registro de destino del crédito y habilita el caso de uso validación de identidad (KYC) al AsesorNegocios. |
| **4** | El AsesorNegocios inicia el caso de uso validación de identidad (KYC) solicitando la verificación de cédula de identidad y la validación de datos del solicitante en el ServicioRegistroCivil. |
| **5** | El ServicioRegistroCivil contrasta automáticamente el número de cédula y los datos personales registrados con la información oficial, completando la verificación de cédula de identidad y la validación de datos del solicitante; registra la autorización de consulta al Buró AVAL y remite la validación de identidad (KYC) al OficialCumplimientoPLAFT. |
| **6** | El OficialCumplimientoPLAFT completa la validación de identidad (KYC) realizando la consulta en listas restrictivas (PLA/FT) y habilita el caso de uso recolección documental al SocioSolicitante. |
| **7** | El SocioSolicitante realiza el caso de uso recolección documental entregando la recolección de ingresos y roles de pago, la recepción de declaraciones tributarias y el registro de respaldos y garantías en el RepositorioExpedienteDigital. |

**Postcondiciones**

- Queda registrada la recepción de solicitud con el registro de datos del cliente, la definición de monto y plazo y el registro de destino del crédito en la BDSolicitudes (CU-1.1).

- Queda completada la validación de identidad (KYC) mediante la verificación de cédula de identidad, la validación de datos del solicitante y la consulta en listas restrictivas (PLA/FT) (CU-1.2).

- Queda almacenado el expediente digital con la recolección de ingresos y roles de pago, declaraciones tributarias y respaldos y garantías en el RepositorioExpedienteDigital (CU-1.3).

#### CU-02: Recolección y Consolidación de Datos

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-02 |
| **Límite del Sistema** | CU-02 — Sistema de Recolección y Consolidación de Datos — Etapa 2: Recolección y Consolidación de Datos |
| **Actor Principal** | AnalistaCreditoDatos (Analista de Crédito / Datos) |
| **Actor Secundario / Motores del Sistema** | CoreCooperativaDatosInternos (Core de la Cooperativa — BD de Datos Internos), BuroAVALCentralRiesgos (Buró AVAL y Central de Riesgos (SB/SEPS)), MotorIntegracionDatosConsolidados (Motor de Integración y BD de Datos Consolidados) |
| **Casos de Uso Base y Subcasos** | • CU-2.1 Validar datos internos: «include» Consulta de historial con la entidad, «include» Evaluación de saldos y ahorros, «include» Análisis de comportamiento de pago interno<br> • CU-2.2 Validar datos externos (AVAL): «include» Consulta a buró de crédito (AVAL), «include» Consulta a central de riesgos (SB/SEPS)<br> • CU-2.3 Centralizar y limpiar datos: «include» Depuración de registros e inconsistencias, «extend» Imputación de valores faltantes, «include» Normalización y estandarización de variables |
| **Prioridad** | Alta (Must) |

**Descripción**

Segunda etapa del flujo de valor en la que el AnalistaCreditoDatos ejecuta el caso de uso CU-2.1 Validar datos internos consultando en el CoreCooperativaDatosInternos el historial crediticio del socio con la entidad, la evaluación de saldos, encaje y ahorros, y el análisis de comportamiento de pago y días de vencimiento, obteniendo el perfil interno. Seguidamente ejecuta el caso de uso CU-2.2 Validar datos externos (AVAL) mediante la consulta al buró de crédito (score y reporte crediticio del Buró AVAL) y la consulta de endeudamiento en la central de riesgos (SB/SEPS), obteniendo el reporte y Score AVAL. Finalmente, el MotorIntegracionDatosConsolidados ejecuta el caso de uso CU-2.3 Centralizar y limpiar datos, realizando la depuración de registros e inconsistencias (interno y AVAL), la imputación de valores faltantes y la normalización y estandarización de variables para las matrices automatizadas, previniendo la pérdida de datos cuando existen solicitudes simultáneas. **Entregable de la etapa:** dataset consolidado.

**Precondiciones**

- Deben haberse completado la recepción de solicitud, la validación de identidad (KYC), con la autorización de consulta AVAL, y la recolección documental del CU-01.

- El CoreCooperativaDatosInternos, el BuroAVALCentralRiesgos y el MotorIntegracionDatosConsolidados deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El AnalistaCreditoDatos inicia el caso de uso validar datos internos solicitando la consulta de historial con la entidad, la evaluación de saldos y ahorros y el análisis de comportamiento de pago interno en el CoreCooperativaDatosInternos. |
| **2** | El CoreCooperativaDatosInternos procesa la consulta de historial con la entidad, la evaluación de saldos y ahorros y el análisis de comportamiento de pago interno y entrega el perfil interno al AnalistaCreditoDatos. |
| **3** | El AnalistaCreditoDatos inicia el caso de uso validar datos externos (AVAL) solicitando la consulta a buró de crédito y la consulta a central de riesgos (SB/SEPS) al BuroAVALCentralRiesgos. |
| **4** | El BuroAVALCentralRiesgos procesa la consulta a buró de crédito y la consulta a central de riesgos (SB/SEPS) y remite el reporte y Score AVAL al MotorIntegracionDatosConsolidados. |
| **5** | El MotorIntegracionDatosConsolidados ejecuta automáticamente el caso de uso centralizar y limpiar datos realizando la depuración de registros e inconsistencias, la imputación de valores faltantes y la normalización y estandarización de variables y entrega el dataset consolidado al AnalistaCreditoDatos. |

**Postcondiciones**

- Queda validado el perfil interno con el historial con la entidad, los saldos y ahorros y el comportamiento de pago interno en el CoreCooperativaDatosInternos (CU-2.1).

- Queda validado el reporte y Score AVAL con la consulta a buró de crédito y a central de riesgos (SB/SEPS) en el BuroAVALCentralRiesgos (CU-2.2).

- Queda almacenado el dataset consolidado, depurado, imputado y normalizado, en el MotorIntegracionDatosConsolidados (CU-2.3).

#### CU-03: Evaluación y Cálculo del Score (AVAL)

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-03 |
| **Límite del Sistema** | CU-03 — Sistema de Evaluación y Cálculo del Score (AVAL) — Etapa 3: Evaluación y Cálculo del Score |
| **Actor Principal** | AnalistaRiesgoCrediticio (Analista de Riesgo Crediticio — recibe y supervisa la calificación de riesgo calculada automáticamente por el sistema) |
| **Actor Secundario / Motores del Sistema** | MotorReglasPoliticas (Motor de Reglas y BD de Políticas), MotorFinancieroCapacidad (Motor Financiero y BD de Capacidad de Pago), MotorSegmentacionRiesgo (Motor de Segmentación y BD de Calificaciones de Riesgo (AVAL)) |
| **Casos de Uso Base y Subcasos** | • CU-3.1 Aplicar filtros de política (Automático por el Sistema): «include» Validación de edad y capacidad mínima, «include» Verificación de mora vigente, «include» Control de umbral de sobreendeudamiento<br> • CU-3.2 Analizar capacidad de pago (Automático por el Sistema): «include» Cálculo de ratio cuota / ingreso, «include» Evaluación de nivel de endeudamiento, «include» Determinación de flujo de caja disponible<br> • CU-3.3 Segmentar riesgo (AVAL) (Automático por el Sistema): «include» Evaluación de puntos de corte (cut-offs), «include» Asignación a categoría de riesgo (A, B, C, D, E) |
| **Prioridad** | Alta (Must) |

**Descripción**

Tercera etapa del flujo de valor en la cual la evaluación se ejecuta de manera completamente automática por el sistema, sin que el AnalistaRiesgoCrediticio inicie ni calcule manualmente ninguna de sus actividades. El MotorReglasPoliticas inicia automáticamente el caso de uso CU-3.1 Aplicar filtros de política (validación de edad, capacidad mínima y vigencia de línea, verificación de mora vigente y vencimientos en AVAL y control del umbral de sobreendeudamiento), obteniendo el resultado aprobado / rechazado previo, y encadena el expediente hacia el MotorFinancieroCapacidad para ejecutar el caso de uso CU-3.2 Analizar capacidad de pago (cálculo del ratio cuota / ingreso neto, evaluación del endeudamiento consolidado Cooperativa + AVAL y determinación del flujo de caja y la liquidez disponible), obteniendo los indicadores financieros. Seguidamente, el MotorSegmentacionRiesgo ejecuta el caso de uso CU-3.3 Segmentar riesgo (AVAL), evaluando los puntos de corte (cut-offs) sobre el Score AVAL obtenido en la etapa 2 y asignando la categoría de riesgo (A, B, C, D, E). El Score no se calcula con un modelo propio de la Cooperativa: se toma el Score AVAL del buró. **Entregable de la etapa:** calificación de riesgo AVAL.

**Precondiciones**

- El dataset consolidado, con el perfil interno y el reporte y Score AVAL, debe encontrarse integrado y limpio tras el CU-02.

- El MotorReglasPoliticas, el MotorFinancieroCapacidad y el MotorSegmentacionRiesgo deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El MotorReglasPoliticas inicia y ejecuta automáticamente por el sistema el caso de uso aplicar filtros de política realizando la validación de edad y capacidad mínima, la verificación de mora vigente y el control de umbral de sobreendeudamiento y transfiere el expediente con el resultado aprobado / rechazado previo al MotorFinancieroCapacidad. |
| **2** | El MotorFinancieroCapacidad ejecuta automáticamente por el sistema el caso de uso analizar capacidad de pago realizando el cálculo de ratio cuota / ingreso, la evaluación de nivel de endeudamiento y la determinación de flujo de caja disponible y envía los indicadores financieros al MotorSegmentacionRiesgo. |
| **3** | El MotorSegmentacionRiesgo ejecuta automáticamente por el sistema el caso de uso segmentar riesgo (AVAL) mediante la evaluación de puntos de corte (cut-offs) según el Score AVAL y la asignación a categoría de riesgo (A, B, C, D, E) y entrega la calificación de riesgo al AnalistaRiesgoCrediticio. |

**Postcondiciones**

- El MotorReglasPoliticas deja ejecutado automáticamente el caso de uso CU-3.1 Aplicar filtros de política (validación de edad y capacidad mínima, verificación de mora vigente y control de umbral de sobreendeudamiento) con el resultado aprobado / rechazado previo.

- El MotorFinancieroCapacidad deja calculado automáticamente el caso de uso CU-3.2 Analizar capacidad de pago (ratio cuota / ingreso, nivel de endeudamiento y flujo de caja disponible).

- El MotorSegmentacionRiesgo deja ejecutado automáticamente el caso de uso CU-3.3 Segmentar riesgo (AVAL) y entrega la categoría de riesgo (A, B, C, D, E) al AnalistaRiesgoCrediticio.

> **Nota de adecuación sobre el score (D1, Anexo A, filas A-02 y A-19).** Esta sección del Word (1.3.0) dice que el score se obtiene del Buró AVAL, sin modelo propio, y define tres subcasos (3.1 a 3.3). Las secciones 6 y 7 (1.4.0, más recientes) y el prototipo tienen cuatro: 3.1 Filtros, 3.2 Capacidad, 3.3 Modelo y 3.4 Segmentación. Se adopta un **score híbrido** con la metodología KISS GLM v15.0 de la cooperativa: la PD maestra combina 60 % de la PD interna (XGBoost del Motor ML Scoring & RAG, entrenado con la cartera histórica, o el GLM v15 si el servicio no responde) y 40 % de la PD del buró (CU-2.2); de ella salen el score de 0 a 1000, el índice de las 5 C's y el pricing RAROC. El texto de CU-03 se conserva como está en el Word.

#### CU-04: Decisión Crediticia

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-04 |
| **Límite del Sistema** | CU-04 — Sistema de Dictamen y Comité de Crédito — Etapa 4: Decisión Crediticia |
| **Actor Principal** | AsesorNegocios (Asesor de Negocios — acceso directo a la matriz automatizada), ComiteCreditoJefeCredito (Comité de Crédito / Jefe de Crédito) |
| **Actor Secundario / Motores del Sistema** | MotorMatrizDecision (Motor de Matriz de Decisión (BD Dictámenes)), BDResolucionesActasComite (BD de Resoluciones y Actas de Comité), BDTarifarioCondiciones (BD de Tarifario y Condiciones por Línea de Crédito) |
| **Casos de Uso Base y Subcasos** | • CU-4.1 Evaluar en matriz de decisión automatizada: «include» Cruce de score vs. monto solicitado, «include» Contrastación contra política de riesgo, «include» Generación de dictamen automático<br> • CU-4.2 Realizar revisión manual / comité: «extend» Análisis de casos en zona gris, «extend» Evaluación y fallo para montos altos<br> • CU-4.3 Definir condiciones por línea: «include» Asignación de tasa de interés según riesgo, «include» Definición de plazo y cupo aprobado, «include» Establecimiento de garantías requeridas |
| **Prioridad** | Alta (Must) |

**Descripción**

Cuarta etapa del flujo de valor en la que el AsesorNegocios accede directamente a la matriz automatizada y ejecuta el caso de uso CU-4.1 Evaluar en matriz de decisión automatizada en el MotorMatrizDecision, realizando el cruce del Score AVAL contra el monto solicitado, la contrastación contra la política de riesgo y el presupuesto de línea y la generación del dictamen automático sin dependencia externa, obteniendo la recomendación. Cuando el caso se encuentra en zona gris, constituye una excepción de política o corresponde a un monto alto, el ComiteCreditoJefeCredito ejecuta el caso de uso CU-4.2 Realizar revisión manual / comité (análisis de casos en zona gris y evaluación y fallo para montos altos), registrando la resolución en la BDResolucionesActasComite. Finalmente, el AsesorNegocios ejecuta el caso de uso CU-4.3 Definir condiciones por línea en la BDTarifarioCondiciones, realizando la asignación de la tasa de interés según el riesgo (diferenciada entre consumo y vivienda), la definición del plazo y cupo aprobado según el perfil AVAL y el establecimiento de garantías y seguros requeridos. **Entregable de la etapa:** oferta crediticia por línea.

**Precondiciones**

- Debe haberse obtenido la calificación de riesgo AVAL (categoría A, B, C, D, E) y el resultado aprobado / rechazado previo de los filtros de política del CU-03.

- El MotorMatrizDecision, la BDResolucionesActasComite y la BDTarifarioCondiciones deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El AsesorNegocios inicia el caso de uso evaluar en matriz de decisión automatizada accediendo directamente al MotorMatrizDecision para el cruce de score vs. monto solicitado, la contrastación contra política de riesgo y la generación de dictamen automático. |
| **2** | El MotorMatrizDecision ejecuta automáticamente el cruce de score vs. monto solicitado, la contrastación contra política de riesgo y la generación de dictamen automático y deriva los casos en zona gris, de excepción de política o de montos altos al ComiteCreditoJefeCredito. |
| **3** | El ComiteCreditoJefeCredito realiza el caso de uso revisión manual / comité mediante el análisis de casos en zona gris y la evaluación y fallo para montos altos y registra la resolución en la BDResolucionesActasComite. |
| **4** | La BDResolucionesActasComite almacena la resolución del comité y habilita el caso de uso definir condiciones por línea al AsesorNegocios. |
| **5** | El AsesorNegocios inicia el caso de uso definir condiciones por línea realizando la asignación de tasa de interés según riesgo, la definición de plazo y cupo aprobado y el establecimiento de garantías requeridas en la BDTarifarioCondiciones. |
| **6** | La BDTarifarioCondiciones almacena la tasa de interés, el plazo y cupo aprobado y las garantías requeridas y entrega la oferta crediticia por línea al AsesorNegocios. |

**Postcondiciones**

- Queda registrada la evaluación en matriz de decisión automatizada con el cruce de score vs. monto solicitado, la contrastación contra política de riesgo y el dictamen automático en el MotorMatrizDecision (CU-4.1).

- Queda registrada, cuando aplique, la resolución del comité con el análisis de casos en zona gris y el fallo para montos altos en la BDResolucionesActasComite (CU-4.2).

- Queda definida la oferta crediticia por línea con la tasa de interés según riesgo, el plazo y cupo aprobado y las garantías requeridas en la BDTarifarioCondiciones (CU-4.3).

#### CU-05: Formalización y Desembolso

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-05 |
| **Límite del Sistema** | CU-05 — Sistema de Formalización y Desembolso — Etapa 5: Formalización y Desembolso |
| **Actor Principal** | OficialOperaciones (Oficial de Operaciones), SocioSolicitante (Socio Solicitante), JefeAgencia (Jefe de Agencia) |
| **Actor Secundario / Motores del Sistema** | CoreCooperativa (Core de la Cooperativa — Ficha del Socio, Cuentas y Cartera), SistemaContratosBDGarantias (Sistema de Contratos y BD de Garantías) |
| **Casos de Uso Base y Subcasos** | • CU-5.1 Validar expediente: «include» Verificación de aprobación (fábrica / comité), «include» Revisión de la ficha del socio, «include» Control de situación económica y declaraciones (PEPS)<br> • CU-5.2 Instrumentar y firmar operación: «include» Registro de la operación según tipo, «include» Emisión de contrato, pagaré, garantías y tabla de amortización, «include» Firma del socio y validación de firmas<br> • CU-5.3 Desembolsar y legalizar crédito: «include» Acreditación en cuenta y débito de valores, «include» Verificación del crédito desembolsado, «include» Legalización y carga de pagarés |
| **Prioridad** | Alta (Must) |

**Descripción**

Quinta etapa del flujo de valor donde el OficialOperaciones ejecuta el caso de uso CU-5.1 Validar expediente, revisando sin modificar la ficha del socio en el CoreCooperativa (identificación y contacto, laboral, situación económica, obligaciones y referencias, cumplimiento PEPS y soporte), verificando la aprobación de fábrica o comité y controlando la situación económica y las declaraciones; no rehace el análisis de capacidad de pago de la etapa 3 y, si hay inconsistencias, devuelve el expediente al asesor antes del desembolso. Posteriormente, ejecuta el caso de uso CU-5.2 Instrumentar y firmar operación en el SistemaContratosBDGarantias, registrando la operación según su tipo (original, novación, refinanciamiento o reestructuración), emitiendo el contrato, el pagaré, las garantías y la tabla de amortización y obteniendo la firma del SocioSolicitante con validación de firmas contra la cédula. Finalmente, ejecuta el caso de uso CU-5.3 Desembolsar y legalizar crédito en el CoreCooperativa, realizando la acreditación en la cuenta del socio con débito automático de valores (desgravamen), la verificación del estado desembolsado y, con el JefeAgencia, la legalización y carga de pagarés al sistema al cierre del día. Después del desembolso no se revisa nada en esta etapa; los errores se corrigen o se reingresan solo antes del desembolso. **Pendientes de confirmación según el modelo:** (a) si los créditos con garantía real (hipotecaria / prendaria) requieren un paso de constitución o inscripción antes del desembolso; (b) el alcance del campo Monto Esperado (posible perfil transaccional PLA/FT). **Entregable de la etapa:** crédito desembolsado.

**Precondiciones**

- Deben haberse completado la evaluación en matriz de decisión automatizada, la revisión manual / comité (cuando aplique) y la definición de condiciones por línea (oferta crediticia) del CU-04.

- El CoreCooperativa y el SistemaContratosBDGarantias deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El OficialOperaciones inicia el caso de uso validar expediente verificando la aprobación (fábrica / comité), revisando la ficha del socio y controlando la situación económica y declaraciones (PEPS) en el CoreCooperativa sin modificar su información. |
| **2** | El CoreCooperativa presenta la ficha del socio y confirma el expediente validado al OficialOperaciones, quien habilita el caso de uso instrumentar y firmar operación o, si hay inconsistencias, devuelve el expediente al asesor antes del desembolso. |
| **3** | El OficialOperaciones inicia el caso de uso instrumentar y firmar operación registrando la operación según tipo y emitiendo el contrato, el pagaré, las garantías y la tabla de amortización en el SistemaContratosBDGarantias. |
| **4** | El SistemaContratosBDGarantias genera el contrato, el pagaré, las garantías y la tabla de amortización y los entrega al SocioSolicitante para su firma. |
| **5** | El SocioSolicitante firma los documentos de la operación y el OficialOperaciones valida las firmas con la cédula, dejando la operación firmada. |
| **6** | El OficialOperaciones inicia el caso de uso desembolsar y legalizar crédito autorizando en el CoreCooperativa la acreditación en cuenta y el débito de valores y verificando el crédito desembolsado. |
| **7** | El CoreCooperativa ejecuta automáticamente por el sistema la acreditación en la cuenta del socio y el débito de valores (desgravamen) y entrega el crédito desembolsado y los pagarés al JefeAgencia para su legalización. |
| **8** | El JefeAgencia realiza la legalización de los pagarés y su carga al sistema, con escaneo al cierre del día, en el SistemaContratosBDGarantias. |

**Postcondiciones**

- Queda validado el expediente con la verificación de aprobación, la revisión de la ficha del socio y el control de situación económica y declaraciones (PEPS) en el CoreCooperativa (CU-5.1).

- Queda registrada la operación firmada con el contrato, el pagaré, las garantías y la tabla de amortización en el SistemaContratosBDGarantias (CU-5.2).

- Queda acreditado el crédito en la cuenta del socio con el débito de valores, verificado el estado desembolsado y cargados al sistema los pagarés legalizados (CU-5.3).

#### CU-06: Seguimiento y Cobranza

| **Campo** | **Contenido** |
| :--- | :--- |
| **ID del Caso de Uso** | CU-06 |
| **Límite del Sistema** | CU-06 — Sistema de Seguimiento, Cobranza y Previsiones — Etapa 6: Seguimiento y Cobranza |
| **Actor Principal** | AnalistaCarteraRiesgos (Analista de Cartera y Riesgos (asesores de cartera)), GestorCobranza (Gestor de Cobranza / Personal de Campo) |
| **Actor Secundario / Motores del Sistema** | BDMonitoreoCarteraMotorAlertas (BD de Monitoreo de Cartera y Motor de Alertas), SocioDeudorSistemaCobranza (Socio Deudor y Sistema de Cobranza), SistemaContableProvisionesScore (Sistema Contable, BD de Provisiones y Score Crediticio) |
| **Casos de Uso Base y Subcasos** | • CU-6.1 Descargar y monitorear cartera: «include» Descarga diaria de cartera, «include» Filtrado por asesor, riesgo y días de mora, «include» Emisión de alertas y notificaciones de cobranza<br> • CU-6.2 Gestionar cobranza y visitas: «include» Notificación presencial en domicilio (mora ~4 meses), «extend» Evaluación de renovaciones / reestructuración por incapacidad de pago, «extend» Gestión de recaudo y cobranza extrajudicial / judicial<br> • CU-6.3 Calcular previsiones y reportes diarios (Automático por el Sistema): «include» Cálculo automatizado de previsiones, «include» Reportes diarios de gestión y pérdida esperada, «include» Retroalimentación de mora y renovaciones al score |
| **Prioridad** | Alta (Must) |

**Descripción**

Sexta etapa del flujo de valor en la que el AnalistaCarteraRiesgos ejecuta el caso de uso CU-6.1 Descargar y monitorear cartera mediante la descarga diaria de cartera para los asesores, el filtrado automático por asesor, calificación de riesgo y días de mora (identificando atrasos críticos de hasta ~4 meses) y la emisión de alertas y notificaciones de cobranza y recordatorios preventivos, en articulación con la iniciativa Chatbot PJL de la Cooperativa sin atar el caso de uso a una implementación tecnológica específica. Seguidamente, el GestorCobranza ejecuta el caso de uso CU-6.2 Gestionar cobranza y visitas con la notificación presencial en el domicilio del deudor cuando acumula alrededor de 4 meses sin pagar, la evaluación de renovaciones (novación, refinanciamiento o reestructuración, conectadas con la subfase 5.2) para socios sin capacidad de pago y la gestión de recaudo y cobranza extrajudicial / judicial. Finalmente, el sistema ejecuta automáticamente el caso de uso CU-6.3 Calcular previsiones y reportes diarios, realizando el cálculo automatizado de previsiones contables sin hojas de cálculo manuales, la generación de reportes diarios de gestión y pérdida esperada y la retroalimentación de los días de mora acumulados, las notificaciones entregadas y las renovaciones al score crediticio para futuras evaluaciones. **Entregable de la etapa:** previsión y score actualizado.

**Precondiciones**

- Debe haberse completado el desembolso y la legalización del crédito (carga de pagarés) del CU-05, quedando la operación en la cartera activa.

- La BDMonitoreoCarteraMotorAlertas, el SocioDeudorSistemaCobranza y el SistemaContableProvisionesScore deben encontrarse operativos.

**Flujo Principal (Escenario de Éxito)**

| **Paso** | **Flujo de Interacción (Cadena de Entidades y Subcasos del Flujo de Valor)** |
| :--- | :--- |
| **1** | El AnalistaCarteraRiesgos inicia el caso de uso descargar y monitorear cartera solicitando la descarga diaria de cartera, el filtrado por asesor, riesgo y días de mora y la emisión de alertas y notificaciones de cobranza en la BDMonitoreoCarteraMotorAlertas. |
| **2** | La BDMonitoreoCarteraMotorAlertas ejecuta automáticamente la descarga diaria, el filtrado y la emisión de alertas y notificaciones y entrega la cartera filtrada, con los atrasos críticos identificados, al GestorCobranza. |
| **3** | El GestorCobranza inicia el caso de uso gestionar cobranza y visitas realizando la notificación presencial en domicilio, la evaluación de renovaciones o reestructuración por incapacidad de pago y la gestión de recaudo y cobranza extrajudicial / judicial con el SocioDeudorSistemaCobranza. |
| **4** | El SocioDeudorSistemaCobranza registra la notificación entregada, la renovación o el acuerdo de pago y el recaudo realizado y devuelve el resultado de recuperación o renovación al AnalistaCarteraRiesgos. |
| **5** | El AnalistaCarteraRiesgos inicia el caso de uso calcular previsiones y reportes diarios y el SistemaContableProvisionesScore ejecuta automáticamente el cálculo de previsiones, los reportes diarios de gestión y pérdida esperada y la retroalimentación de mora y renovaciones al score crediticio. |

**Postcondiciones**

- Queda descargada y filtrada la cartera activa y emitidas las alertas y notificaciones de cobranza en la BDMonitoreoCarteraMotorAlertas (CU-6.1).

- Quedan registradas la notificación en domicilio, la evaluación de renovaciones y la gestión de recaudo y cobranza extrajudicial / judicial, con el resultado de recuperación o renovación (CU-6.2).

- Quedan calculadas las previsiones, generados los reportes diarios de gestión y pérdida esperada y retroalimentado el score crediticio con la mora, las notificaciones y las renovaciones (CU-6.3).

### 4.2. Diagramas de Casos de Uso

**Figura 4.1.** CU-01: Solicitud y Captación

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Socio<br/>Solicitante</b>"]:::actor
  A2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Asesor de Negocios</b>"]:::actor
  subgraph SYS["<b>CU-01 — Sistema de Originación y Captación Crediticia — Etapa 1: Solicitud y Captación</b>"]
    U1(["<b>CU-1.1 Recepción de solicitud</b>"]):::base
    U2(["<b>CU-1.2 Validación de identidad (KYC)</b>"]):::base
    U3(["<b>CU-1.3 Recolección documental</b>"]):::base
    U1S1(["Registro de datos del cliente"]):::inc
    U1S2(["Definición de monto y plazo"]):::inc
    U1S3(["Registro de destino del crédito"]):::inc
    U2S1(["Verificación de cédula de identidad"]):::inc
    U2S2(["Validación biométrica del solicitante"]):::inc
    U2S3(["Consulta en listas restrictivas (PLA/FT)"]):::inc
    U3S1(["Recolección de ingresos y roles de pago"]):::inc
    U3S2(["Recepción de declaraciones tributarias"]):::inc
    U3S3(["Registro de respaldos y garantías"]):::ext
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Base de Datos de<br/>Solicitudes (centralizada)</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Servicio Biométrico y<br/>Registro Civil</b>"]:::actor
  M3["◯<br/>╱│╲<br/>╱ ╲<br/><b>Oficial de Cumplimiento<br/>/ Listas PLA-FT</b>"]:::actor
  M4["◯<br/>╱│╲<br/>╱ ╲<br/><b>Repositorio de<br/>Expediente Digital</b>"]:::actor
  A1 --- U1
  A2 --- U1
  A1 --- U2
  A2 --- U2
  A1 --- U3
  A2 --- U3
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S1
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S2
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S3
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S2
  U3 ~~~ U3S3
  U3S3 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U3
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U2S3 --- M3
  U3S1 --- M4
  U3S2 --- M4
  U3S3 --- M4
  linkStyle 0,1,2,3,4,5 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 6,7,8,9,10,11,12,13 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 15 stroke:#c2185b,stroke-width:1.5px
  linkStyle 16,17,18,19,20,21,22,23,24 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
```

<sub>Figura original del SAD v7: [fig-4.1-cu-01.png](<V7/img/fig-4.1-cu-01.png>)</sub>

**Figura 4.2.** CU-02: Recolección y Consolidación de Datos

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Analista de Crédito /<br/>Datos</b>"]:::actor
  subgraph SYS["<b>CU-02 — Sistema de Recolección y Consolidación de Datos — Etapa 2: Recolección y Consolidación de Datos</b>"]
    %% J*: puntos de paso invisibles para que los <<include>> entre casos base queden en la misma columna
    J1((" ")):::aux
    U1(["<b>CU-2.1 Validar datos internos</b>"]):::base
    U2(["<b>CU-2.2 Validar datos externos (AVAL)</b>"]):::base
    U3(["<b>CU-2.3 Centralizar y limpiar datos</b>"]):::base
    U1S1(["Consulta de historial con la entidad"]):::inc
    U1S2(["Evaluación de saldos y ahorros"]):::inc
    U1S3(["Análisis de comportamiento de pago interno"]):::inc
    U2S1(["Consulta a buró de crédito (AVAL)"]):::inc
    U2S2(["Consulta a central de riesgos (SB/SEPS)"]):::inc
    U3S1(["Depuración de registros e inconsistencias"]):::inc
    U3S2(["Imputación de valores faltantes"]):::ext
    U3S3(["Normalización y estandarización de variables"]):::inc
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Core de la Cooperativa<br/>(BD Datos Internos)</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Buró AVAL y Central de<br/>Riesgos (SB/SEPS)</b>"]:::actor
  M3["◯<br/>╱│╲<br/>╱ ╲<br/><b>Motor de Integración y<br/>BD de Datos Consolidados</b>"]:::actor
  A1 ---- U1
  A1 ---- U2
  J1 -.-|"<i>&lt;&lt;include&gt;&gt;</i>"| U2
  J1 -.-> U3
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S1
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 ~~~ U3S2
  U3S2 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U3
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S3
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U3S1 --- M3
  U3S2 --- M3
  U3S3 --- M3
  linkStyle 0,1 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 2,3 stroke:#b45309,stroke-width:1.5px
  linkStyle 4,5,6,7,8,9,12 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 11 stroke:#c2185b,stroke-width:1.5px
  linkStyle 13,14,15,16,17,18,19,20 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
```

<sub>Figura original del SAD v7: [fig-4.2-cu-02.png](<V7/img/fig-4.2-cu-02.png>)</sub>

**Figura 4.3.** CU-03: Evaluación y Cálculo del Score (AVAL)

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Analista de<br/>Riesgo Crediticio</b>"]:::actor
  subgraph SYS["<b>CU-03 — Sistema de Evaluación y Cálculo del Score (AVAL) — Etapa 3: Evaluación y Cálculo del Score</b>"]
    %% J*: puntos de paso invisibles para que los <<include>> entre casos base queden en la misma columna
    J1((" ")):::aux
    J2((" ")):::aux
    U1(["<b>CU-3.1 Aplicar filtros de política</b>"]):::base
    U2(["<b>CU-3.2 Analizar capacidad de pago</b>"]):::base
    U3(["<b>CU-3.3 Segmentar riesgo (AVAL)</b>"]):::base
    U1S1(["Validación de edad y capacidad mínima"]):::inc
    U1S2(["Verificación de mora vigente"]):::inc
    U1S3(["Control de umbral de sobreendeudamiento"]):::inc
    U2S1(["Cálculo de ratio cuota / ingreso"]):::inc
    U2S2(["Evaluación de nivel de endeudamiento"]):::inc
    U2S3(["Determinación de flujo de caja disponible"]):::inc
    U3S1(["Evaluación de puntos de corte (cut-offs)"]):::inc
    U3S2(["Asignación a categoría de riesgo (A, B, C, D, E)"]):::inc
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Motor de Reglas y<br/>BD de Políticas</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Motor Financiero y BD<br/>de Capacidad de Pago</b>"]:::actor
  M3["◯<br/>╱│╲<br/>╱ ╲<br/><b>Motor de Segmentación y<br/>BD de Calificaciones (AVAL)</b>"]:::actor
  A1 ---- U3
  J1 -.-|"<i>&lt;&lt;include&gt;&gt;</i>"| U1
  J1 -.-> U2
  J2 -.-|"<i>&lt;&lt;include&gt;&gt;</i>"| U2
  J2 -.-> U3
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S1
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S2
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S3
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S2
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U2S3 --- M2
  U3S1 --- M3
  U3S2 --- M3
  linkStyle 0 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 1,2,3,4 stroke:#b45309,stroke-width:1.5px
  linkStyle 5,6,7,8,9,10,11,12 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 13,14,15,16,17,18,19,20 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
```

<sub>Figura original del SAD v7: [fig-4.3-cu-03.png](<V7/img/fig-4.3-cu-03.png>)</sub>

**Figura 4.4.** CU-04: Decisión Crediticia

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Asesor de Negocios</b>"]:::actor
  A2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Comité de Crédito /<br/>Jefe de Crédito</b>"]:::actor
  subgraph SYS["<b>CU-04 — Sistema de Dictamen y Comité de Crédito — Etapa 4: Decisión Crediticia</b>"]
    U1(["<b>CU-4.1 Evaluar en matriz<br/>de decisión automatizada</b>"]):::base
    U2(["<b>CU-4.2 Realizar revisión manual /<br/>comité</b>"]):::base
    U3(["<b>CU-4.3 Definir condiciones por<br/>línea</b>"]):::base
    U1S1(["Cruce de score vs. monto solicitado"]):::inc
    U1S2(["Contrastación contra política de riesgo"]):::inc
    U1S3(["Generación de dictamen automático"]):::inc
    U2S1(["Análisis de casos en zona gris"]):::ext
    U2S2(["Evaluación y fallo para montos altos"]):::ext
    U3S1(["Asignación de tasa de interés según riesgo"]):::inc
    U3S2(["Definición de plazo y cupo aprobado"]):::inc
    U3S3(["Establecimiento de garantías requeridas"]):::inc
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Motor de Matriz de<br/>Decisión (BD Dictámenes)</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>BD de Resoluciones<br/>y Actas de Comité</b>"]:::actor
  M3["◯<br/>╱│╲<br/>╱ ╲<br/><b>BD de Tarifario y<br/>Condiciones por Línea</b>"]:::actor
  A1 --- U1
  A2 --- U2
  A1 --- U3
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 ~~~ U2S1
  U2S1 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U2
  U2 ~~~ U2S2
  U2S2 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S3
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U3S1 --- M3
  U3S2 --- M3
  U3S3 --- M3
  linkStyle 0,1,2 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 3,4,5,10,11,12 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 7,9 stroke:#c2185b,stroke-width:1.5px
  linkStyle 13,14,15,16,17,18,19,20 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
```

<sub>Figura original del SAD v7: [fig-4.4-cu-04.png](<V7/img/fig-4.4-cu-04.png>)</sub>

**Figura 4.5.** CU-05: Formalización y Desembolso

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Oficial de<br/>Operaciones</b>"]:::actor
  A2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Socio<br/>Solicitante</b>"]:::actor
  A3["◯<br/>╱│╲<br/>╱ ╲<br/><b>Jefe de<br/>Agencia</b>"]:::actor
  subgraph SYS["<b>CU-05 — Sistema de Formalización y Desembolso — Etapa 5: Formalización y Desembolso</b>"]
    U1(["<b>CU-5.1 Validar expediente</b>"]):::base
    U2(["<b>CU-5.2 Instrumentar y firmar<br/>operación</b>"]):::base
    U3(["<b>CU-5.3 Desembolsar y legalizar<br/>crédito</b>"]):::base
    U1S1(["Verificación de aprobación (fábrica / comité)"]):::inc
    U1S2(["Revisión de la ficha del socio"]):::inc
    U1S3(["Control de situación económica y declaraciones<br/>(PEPS)"]):::inc
    U2S1(["Registro de la operación según tipo"]):::inc
    U2S2(["Emisión de contrato, pagaré, garantías y tabla de<br/>amortización"]):::inc
    U2S3(["Firma del socio y validación de firmas"]):::inc
    U3S1(["Acreditación en cuenta y débito de valores"]):::inc
    U3S2(["Verificación del crédito desembolsado"]):::inc
    U3S3(["Legalización y carga de pagarés"]):::inc
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Core de la Cooperativa<br/>(Ficha, Cuentas y Cartera)</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Sistema de Contratos<br/>y BD de Garantías</b>"]:::actor
  A1 --- U1
  A1 --- U2
  A2 --- U2
  A1 --- U3
  A3 --- U3
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S1
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S2
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S3
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S3
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U2S3 --- M2
  U3S1 --- M1
  U3S2 --- M1
  U3S3 --- M2
  linkStyle 0,1,2,3,4 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 5,6,7,8,9,10,11,12,13 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 14,15,16,17,18,19,20,21,22 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
```

<sub>Figura original del SAD v7: [fig-4.5-cu-05.png](<V7/img/fig-4.5-cu-05.png>)</sub>

**Figura 4.6.** CU-06: Seguimiento y Cobranza

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 18
    rankSpacing: 60
    padding: 10
    wrappingWidth: 500
---
flowchart LR
  classDef base fill:#fff2cc,stroke:#d6b656,color:#111
  classDef inc fill:#d5e8d4,stroke:#82b366,color:#111
  classDef ext fill:#fce4ec,stroke:#c2185b,color:#111
  classDef actor fill:none,stroke:none
  classDef aux fill:none,stroke:none
  A1["◯<br/>╱│╲<br/>╱ ╲<br/><b>Analista de Cartera<br/>y Riesgos</b>"]:::actor
  A2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Gestor de Cobranza /<br/>Personal de Campo</b>"]:::actor
  X1(("<span style='font-size:1px'>&nbsp;</span>")):::aux
  subgraph SYS["<b>CU-06 — Sistema de Seguimiento, Cobranza y Previsiones — Etapa 6: Seguimiento y Cobranza</b>"]
    U1(["<b>CU-6.1 Descargar y monitorear<br/>cartera</b>"]):::base
    U2(["<b>CU-6.2 Gestionar cobranza y<br/>visitas</b>"]):::base
    U3(["<b>CU-6.3 Calcular previsiones y<br/>reportes diarios</b>"]):::base
    U1S1(["Descarga diaria de cartera"]):::inc
    U1S2(["Filtrado por asesor, riesgo y días de mora"]):::inc
    U1S3(["Emisión de alertas y notificaciones de cobranza"]):::inc
    U2S1(["Notificación presencial en domicilio (mora ~4<br/>meses)"]):::inc
    U2S2(["Evaluación de renovaciones / reestructuración por<br/>incapacidad de pago"]):::ext
    U2S3(["Gestión de recaudo y cobranza extrajudicial /<br/>judicial"]):::ext
    U3S1(["Cálculo automatizado de previsiones"]):::inc
    U3S2(["Reportes diarios de gestión y pérdida esperada"]):::inc
    U3S3(["Retroalimentación de mora y renovaciones al score"]):::inc
  end
  M1["◯<br/>╱│╲<br/>╱ ╲<br/><b>BD de Monitoreo de Cartera<br/>y Motor de Alertas</b>"]:::actor
  M2["◯<br/>╱│╲<br/>╱ ╲<br/><b>Socio Deudor y<br/>Sistema de Cobranza</b>"]:::actor
  M3["◯<br/>╱│╲<br/>╱ ╲<br/><b>Sistema Contable, BD de<br/>Provisiones y Score</b>"]:::actor
  A1 --- U1
  A2 --- U2
  A1 --- X1
  X1 --- U3
  A2 ~~~ X1
  A2 ~~~ X1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S1
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S2
  U1 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U1S3
  U2 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U2S1
  U2 ~~~ U2S2
  U2S2 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U2
  U2 ~~~ U2S3
  U2S3 -.->|"<i>&lt;&lt;extend&gt;&gt;</i>"| U2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S1
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S2
  U3 -.->|"<i>&lt;&lt;include&gt;&gt;</i>"| U3S3
  A1 ~~~ U2
  A2 ~~~ U3
  A2 ~~~ U3
  U1S1 --- M1
  U1S2 --- M1
  U1S3 --- M1
  U2S1 --- M2
  U2S2 --- M2
  U2S3 --- M2
  U3S1 --- M3
  U3S2 --- M3
  U3S3 --- M3
  linkStyle 0,1,2,3 stroke:#1d4ed8,stroke-width:1.5px
  linkStyle 6,7,8,9,14,15,16 stroke:#2e7d32,stroke-width:1.5px
  linkStyle 11,13 stroke:#c2185b,stroke-width:1.5px
  linkStyle 20,21,22,23,24,25,26,27,28 stroke:#b45309,stroke-width:1.5px
  style SYS fill:transparent,stroke:#64748b
  style X1 fill:#1d4ed8,stroke:#1d4ed8
```

<sub>Figura original del SAD v7: [fig-4.6-cu-06.png](<V7/img/fig-4.6-cu-06.png>)</sub>

---

## 6. VISTA LÓGICA

> **Nota de adecuación.** Las clases y el diccionario de esta sección son los del Word (1.1.0). Los identificadores `UUID` describen la arquitectura objetivo. El estereotipo de `AplicacionModeloScoring` decía «Automático LLM y RAG» y se corrigió, porque ningún LLM interviene en el dictamen; en el prototipo las claves son `NUMBER` con identidad de Oracle; `AplicacionModeloScoring` corresponde a `MotorScoring.groovy` (KISS GLM v15) y el motor «LLM y RAG», al servicio `scoring-ml` (XGBoost y RAG por recuperación TF-IDF, sin LLM externo) (secciones 4 y 10, Anexo A).

### 6.1. Visión General
La Vista Lógica representa la descomposición funcional del sistema en componentes de software y sus abstracciones de dominio. Aplica el patrón Borde-Control-Entidad (BCE) para garantizar que las responsabilidades de interfaz, lógica de cálculo e ingesta de datos permanezcan desacopladas.

### 6.2. Diagrama de Clases

**Figura 6.0.** DC-00: Diagrama de Clases General Integrado (6 Etapas)

```mermaid
---
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 40
    rankSpacing: 34
    padding: 12
    wrappingWidth: 700
---
flowchart TB
  classDef actor fill:#dbeafe,stroke:#1d4ed8,color:#111
  classDef ent fill:#fef3c7,stroke:#d97706,color:#111
  classDef aux fill:none,stroke:none
  %% R y los enlaces ~~~ son invisibles: solo mantienen alineados los seis carriles, como en la figura original.
  subgraph L6["<b>DC-06: 6. Seguimiento y cobranza</b>"]
    A6("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>AnalistaCarteraRiesgos / GestorCobranza</b><hr/>+ supervisarMonitoreoCarteraActiva(): MonitoreoCarteraActiva<br/>+ recibirProvisionesContables(): CalculoProvisionesContables</div>"):::actor
    E61("<div style='text-align:left'><i>«Entity / CU-6.1 (Automático)»</i><br/><b>MonitoreoCarteraActiva</b><hr/>- idMonitoreoCartera: UUID «PK»<br/>- ejecucionScoreDeComportamiento: Integer<br/>- emisionAlertasTempranasDeDeterioro: String(50)<hr/>+ ejecutarScoreDeComportamiento(): Integer<br/>+ emitirAlertasTempranasDeDeterioro(): String</div>"):::ent
    E62("<div style='text-align:left'><i>«Entity / CU-6.2»</i><br/><b>EjecucionGestionCobranza</b><hr/>- idEjecucionCobranza: UUID «PK»<br/>- gestionDeCobranzaPreventiva: Boolean<br/>- gestionDeCobranzaTemprana: Boolean<br/>- gestionDeCobranzaJudicial: Boolean<hr/>+ ejecutarGestionDeCobranzaPreventiva(): Boolean<br/>+ ejecutarGestionDeCobranzaTemprana(): Boolean</div>"):::ent
    E63("<div style='text-align:left'><i>«Entity / CU-6.3 (Automático)»</i><br/><b>CalculoProvisionesContables</b><hr/>- idCalculoProvisiones: UUID «PK»<br/>- estimacionParametrosPD_LGD_EAD: String(100)<br/>- calculoPerdidaEsperada_PDxLGDxEAD: Decimal(12,2)<hr/>+ estimarParametrosPD_LGD_EAD(): String<br/>+ calcularPerdidaEsperada_PDxLGDxEAD(): Decimal</div>"):::ent
  end
  subgraph L5["<b>DC-05: 5. Formalización y desembolso</b>"]
    A5("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>ClienteSolicitante / OficialOperaciones</b><hr/>+ gestionarAceptacionDelCliente(): GestionAceptacionCliente<br/>+ recibirFondosYTablaDeAmortizacion(): EjecucionDesembolsoCredito</div>"):::actor
    E51("<div style='text-align:left'><i>«Entity / CU-5.1»</i><br/><b>GestionAceptacionCliente</b><hr/>- idGestionAceptacion: UUID «PK»<br/>- firmaDeContratoYPagare: Boolean<br/>- constitucionFormalDeGarantias: Boolean<hr/>+ firmarContratoYPagare(): Boolean<br/>+ constituirFormalmenteGarantias(): Boolean</div>"):::ent
    E52("<div style='text-align:left'><i>«Entity / CU-5.2 (Automático)»</i><br/><b>EjecucionDesembolsoCredito</b><hr/>- idEjecucionDesembolso: UUID «PK»<br/>- acreditacionDeFondosEnCuenta: Boolean<br/>- generacionDeTablaDeAmortizacion: Boolean<hr/>+ acreditarFondosEnCuenta(): Boolean<br/>+ generarTablaDeAmortizacion(): Boolean</div>"):::ent
  end
  subgraph L4["<b>DC-04: 4. Decisión crediticia</b>"]
    A4("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>AnalistaCredito / ComiteCredito</b><hr/>+ recibirDictamenMatriz(): EvaluacionMatrizDecision<br/>+ derivarARevisionManualComite(): RevisionManualComite</div>"):::actor
    E41("<div style='text-align:left'><i>«Entity / CU-4.1 (Automático)»</i><br/><b>EvaluacionMatrizDecision</b><hr/>- idEvaluacionMatriz: UUID «PK»<br/>- cruceScoreVsMontoSolicitado: String(100)<br/>- contrastacionContraPoliticaRiesgo: Boolean<br/>- generacionDictamenAutomatico: String(40)<hr/>+ cruzarScoreVsMontoSolicitado(): String<br/>+ contrastarContraPoliticaDeRiesgo(): Boolean</div>"):::ent
    E42("<div style='text-align:left'><i>«Entity / CU-4.2»</i><br/><b>RevisionManualComite</b><hr/>- idRevisionManualComite: UUID «PK»<br/>- analisisCasosEnZonaGris: String(150)<br/>- evaluacionYFalloParaMontosAltos: String(150)<hr/>+ analizarCasosEnZonaGris(): String<br/>+ evaluarYEmitirFalloParaMontosAltos(): String</div>"):::ent
    E43("<div style='text-align:left'><i>«Entity / CU-4.3»</i><br/><b>DefinicionCondicionesCrediticias</b><hr/>- idDefinicionCondiciones: UUID «PK»<br/>- asignacionTasaInteresSegunRiesgo: Decimal(5,2)<br/>- definicionPlazoYCupoAprobado: String(100)<br/>- establecimientoGarantiasRequeridas: String(150)<hr/>+ asignarTasaDeInteresSegunRiesgo(): Decimal<br/>+ definirPlazoYCupoAprobado(): String</div>"):::ent
  end
  subgraph L3["<b>DC-03: 3. Evaluación y cálculo del score</b>"]
    A3("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>AnalistaRiesgoCrediticio</b><hr/>+ recibirCalificacionYScoreDelSistema(): SegmentacionRiesgoCrediticio</div>"):::actor
    E31("<div style='text-align:left'><i>«Entity / CU-3.1 (Automático)»</i><br/><b>FiltroPolitica</b><hr/>- idFiltroPolitica: UUID «PK»<br/>- validacionEdadYCapacidadMinima: Boolean<br/>- verificacionMoraVigente: Boolean<br/>- controlUmbralSobreendeudamiento: Boolean<hr/>+ validarEdadYCapacidadMinima(): Boolean<br/>+ verificarMoraVigente(): Boolean</div>"):::ent
    E32("<div style='text-align:left'><i>«Entity / CU-3.2 (Automático)»</i><br/><b>AnalisisCapacidadDePago</b><hr/>- idAnalisisCapacidadPago: UUID «PK»<br/>- calculoRatioCuotaIngreso: Decimal(5,4)<br/>- evaluacionNivelDeEndeudamiento: Decimal(5,4)<br/>- determinacionFlujoDeCajaDisponible: Decimal(12,2)<hr/>+ calcularRatioCuotaIngreso(): Decimal<br/>+ evaluarNivelDeEndeudamiento(): Decimal</div>"):::ent
    E33("<div style='text-align:left'><i>«Entity / CU-3.3 (Automático, XGBoost o GLM v15 y RAG TF-IDF)»</i><br/><b>AplicacionModeloScoring</b><hr/>- idAplicacionScoring: UUID «PK»<br/>- inferenciaAutomaticaLLMYRAG: String(100)<br/>- calculoProbabilidadDefaultPD: Decimal(6,5)<br/>- transformacionAPuntajeCrediticioScore: Integer<hr/>+ inferirAutomaticamenteConLLMYRAG(): String<br/>+ calcularProbabilidadDefaultPD(): Decimal</div>"):::ent
    E34("<div style='text-align:left'><i>«Entity / CU-3.4 (Automático)»</i><br/><b>SegmentacionRiesgoCrediticio</b><hr/>- idSegmentacionRiesgo: UUID «PK»<br/>- evaluacionPuntosDeCorteCutOffs: Integer<br/>- asignacionACategoriaDeRiesgoABCDE: String(5)<hr/>+ evaluarPuntosDeCorteCutOffs(): Integer<br/>+ asignarCategoriaDeRiesgoABCDE(): String</div>"):::ent
  end
  subgraph L2["<b>DC-02: 2. Recolección y consolidación de datos</b>"]
    A2("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>AnalistaCreditoDatos</b><hr/>+ solicitarRecoleccionDatosInternos(): RecoleccionDatosInternos<br/>+ solicitarConsultaDatosExternos(): ConsultaDatosExternos</div>"):::actor
    E21("<div style='text-align:left'><i>«Entity / CU-2.1»</i><br/><b>RecoleccionDatosInternos</b><hr/>- idRecoleccionInterna: UUID «PK»<br/>- consultaHistorialConLaEntidad: String(150)<br/>- evaluacionSaldosYAhorros: Decimal(12,2)<br/>- analisisComportamientoPagoInterno: String(100)<hr/>+ consultarHistorialConLaEntidad(): String<br/>+ evaluarSaldosYAhorros(): Decimal</div>"):::ent
    E22("<div style='text-align:left'><i>«Entity / CU-2.2»</i><br/><b>ConsultaDatosExternos</b><hr/>- idConsultaExterna: UUID «PK»<br/>- consultaABuroDeCredito: String(150)<br/>- consultaACentralDeRiesgosSBSEPS: String(150)<hr/>+ consultarBuroDeCredito(): String<br/>+ consultarCentralDeRiesgosSBSEPS(): String</div>"):::ent
    E23("<div style='text-align:left'><i>«Entity / CU-2.3 (Automático)»</i><br/><b>IntegracionYLimpiezaDatos</b><hr/>- idIntegracionLimpieza: UUID «PK»<br/>- idRecoleccionInterna: UUID «FK»<br/>- idConsultaExterna: UUID «FK»<br/>- depuracionRegistrosEInconsistencias: Boolean<hr/>+ depurarRegistrosEInconsistencias(): Boolean<br/>+ imputarValoresFaltantes(): Boolean</div>"):::ent
  end
  subgraph L1["<b>DC-01: 1. Solicitud y captación</b>"]
    A1("<div style='text-align:left'><i>«Actor Principal»</i><br/><b>ClienteSolicitante / AsesorNegocios</b><hr/>+ iniciarRecepcionDeSolicitud(): RecepcionDeSolicitud<br/>+ realizarRecoleccionDocumental(): RecoleccionDocumental</div>"):::actor
    E11("<div style='text-align:left'><i>«Entity / CU-1.1»</i><br/><b>RecepcionDeSolicitud</b><hr/>- idRecepcionSolicitud: UUID «PK»<br/>- registroDatosDelCliente: String(150)<br/>- definicionMontoYPlazo: String(100)<br/>- registroDestinoDelCredito: String(120)<hr/>+ registrarDatosDelCliente(): Void<br/>+ definirMontoYPlazo(): Void</div>"):::ent
    E12("<div style='text-align:left'><i>«Entity / CU-1.2»</i><br/><b>ValidacionDeIdentidadKYC</b><hr/>- idValidacionKYC: UUID «PK»<br/>- idRecepcionSolicitud: UUID «FK»<br/>- verificacionCedulaDeIdentidad: Boolean<br/>- validacionBiometricaDelSolicitante: Boolean<hr/>+ verificarCedulaDeIdentidad(): Boolean<br/>+ validarBiometriaDelSolicitante(): Boolean</div>"):::ent
    E13("<div style='text-align:left'><i>«Entity / CU-1.3»</i><br/><b>RecoleccionDocumental</b><hr/>- idRecoleccionDocumental: UUID «PK»<br/>- idRecepcionSolicitud: UUID «FK»<br/>- recoleccionIngresosYRolesDePago: String(255)<br/>- recepcionDeclaracionesTributarias: String(255)<hr/>+ recolectarIngresosYRolesDePago(): Boolean<br/>+ recibirDeclaracionesTributarias(): Boolean</div>"):::ent
  end
  R((" ")):::aux
  R ~~~ A1
  R ~~~ A2
  R ~~~ A3
  R ~~~ A4
  R ~~~ A5
  R ~~~ A6
  A6 ~~~ E61
  E61 -->|"1..1"| E62
  E62 -->|"1..1"| E63
  A5 ~~~ E51
  E51 -->|"1..1"| E52
  A4 ~~~ E41
  E41 -->|"1..1"| E42
  E42 -->|"1..1"| E43
  A3 ~~~ E31
  E31 -->|"1..1"| E32
  E32 -->|"1..1"| E33
  E33 -->|"1..1"| E34
  A2 ~~~ E21
  E21 -->|"1..1"| E22
  E22 -->|"1..1"| E23
  A1 ~~~ E11
  E11 -->|"1..1"| E12
  E12 -->|"1..1"| E13
  E21 ~~~ E13
  E13 ==>|"<b>1 .. 1..*</b>"| E21
  E31 ~~~ E23
  E23 ==>|"<b>1 .. 1..*</b>"| E31
  E41 ~~~ E34
  E34 ==>|"<b>1 .. 1..*</b>"| E41
  E51 ~~~ E43
  E43 ==>|"<b>1 .. 1..*</b>"| E51
  E61 ~~~ E52
  E52 ==>|"<b>1 .. 1..*</b>"| E61
  E21 ~~~ E32
  E41 ~~~ E52
  E52 ~~~ E62
  linkStyle 7,8,10,12,13,15,16,17,19,20,22,23 stroke:#b45309,stroke-width:1.5px
  style L1 fill:transparent,stroke:#475569
  style L2 fill:transparent,stroke:#475569
  style L3 fill:transparent,stroke:#475569
  style L4 fill:transparent,stroke:#475569
  style L5 fill:transparent,stroke:#475569
  style L6 fill:transparent,stroke:#475569
```

<sub>Figura original del SAD v7: [fig-6.0-dc-00.png](<V7/img/fig-6.0-dc-00.png>)</sub>

**Figura 6.1.** DC-01: 1. Solicitud y captación

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-01 / CU-01) — ETAPA 1. SOLICITUD Y CAPTACIÓN [PAQUETE: pkg_01_solicitud_captacion]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_01_solicitud_captacion<br/><b>Caso de Uso Origen:</b> CU-01 — 1. Solicitud y captación<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>RecepcionDeSolicitud</b> (CU-1.1 Recepción de solicitud)<br/>• <b>ValidacionDeIdentidadKYC</b> (CU-1.2 Validación de identidad (KYC))<br/>• <b>RecoleccionDocumental</b> (CU-1.3 Recolección documental)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>BDSolicitudes</b><br/>• <b>ServicioBiometricoRegCivil</b><br/>• <b>OficialCumplimientoPLAFT</b><br/>• <b>RepositorioExpedienteDigital</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class ClienteSolicitante {
      <<Actor Principal>>
      - idClienteSolicitante: UUID «PK»
      - datosDelCliente: String#40;150#41;
      + iniciarRecepcionDeSolicitud() RecepcionDeSolicitud
      + realizarRecoleccionDocumental() RecoleccionDocumental
    }
    class AsesorNegocios {
      <<Actor Principal>>
      - idAsesorNegocios: UUID «PK»
      - areaCaptacion: String#40;80#41;
      + ejecutarRecepcionDeSolicitud() RecepcionDeSolicitud
      + iniciarValidacionIdentidadKYC() ValidacionDeIdentidadKYC
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class RecepcionDeSolicitud {
      <<Entity / CU-1.1>>
      - idRecepcionSolicitud: UUID «PK»
      - registroDatosDelCliente: String#40;150#41;
      - definicionMontoYPlazo: String#40;100#41;
      - registroDestinoDelCredito: String#40;120#41;
      + registrarDatosDelCliente() Void
      + definirMontoYPlazo() Void
      + registrarDestinoDelCredito() Void
    }
    class ValidacionDeIdentidadKYC {
      <<Entity / CU-1.2>>
      - idValidacionKYC: UUID «PK»
      - idRecepcionSolicitud: UUID «FK»
      - verificacionCedulaDeIdentidad: Boolean
      - validacionBiometricaDelSolicitante: Boolean
      - consultaListasRestrictivasPLAFT: Boolean
      + verificarCedulaDeIdentidad() Boolean
      + validarBiometriaDelSolicitante() Boolean
      + consultarListasRestrictivasPLAFT() Boolean
    }
    class RecoleccionDocumental {
      <<Entity / CU-1.3>>
      - idRecoleccionDocumental: UUID «PK»
      - idRecepcionSolicitud: UUID «FK»
      - recoleccionIngresosYRolesDePago: String#40;255#41;
      - recepcionDeclaracionesTributarias: String#40;255#41;
      - registroRespaldosYGarantias: String#40;255#41;
      + recolectarIngresosYRolesDePago() Boolean
      + recibirDeclaracionesTributarias() Boolean
      + registrarRespaldosYGarantias() Boolean
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class BDSolicitudes {
      <<Actor Secundario / BD Solicitudes>>
      - idBDSolicitudes: UUID «PK»
      - estadoBDSolicitudes: Boolean = true
      + almacenarRecepcionDeSolicitud() Boolean
    }
    class ServicioBiometricoRegCivil {
      <<Actor Secundario / Servicio KYC>>
      - idServicioBiometricoRegCivil: UUID «PK»
      - estadoServicioRegCivil: Boolean = true
      + procesarVerificacionCedulaYBiometria() Boolean
    }
    class OficialCumplimientoPLAFT {
      <<Actor Secundario / Listas PLA-FT>>
      - idOficialCumplimientoPLAFT: UUID «PK»
      - listasRestrictivasPLAFT: Boolean = true
      + ejecutarConsultaListasRestrictivasPLAFT() Boolean
    }
    class RepositorioExpedienteDigital {
      <<Actor Secundario / Repositorio Digital>>
      - idRepositorioExpedienteDigital: UUID «PK»
      - estadoRepositorioDigital: Boolean = true
      + almacenarRecoleccionDocumental() Boolean
    }
  }
  RecepcionDeSolicitud <.. ClienteSolicitante : 1..* inicia ▸
  ClienteSolicitante ..> RecoleccionDocumental : 1..* realiza ▸
  RecepcionDeSolicitud <.. AsesorNegocios : 1..* registra ▸
  ValidacionDeIdentidadKYC <.. AsesorNegocios : 1..* gestiona ▸
  RecepcionDeSolicitud *--> ValidacionDeIdentidadKYC : 1 .. 1 habilita KYC ▸
  RecepcionDeSolicitud *--> RecoleccionDocumental : 1 .. 1 conforma ▸
  BDSolicitudes <.. RecepcionDeSolicitud : 1..1 ejecuta en ▸
  ServicioBiometricoRegCivil <.. ValidacionDeIdentidadKYC : 1..1 ejecuta en ▸
  ValidacionDeIdentidadKYC ..> OficialCumplimientoPLAFT : 1..1 ejecuta en ▸
  RecoleccionDocumental ..> RepositorioExpedienteDigital : 1..1 ejecuta en ▸
  style ClienteSolicitante fill:#dbeafe,stroke:#1d4ed8,color:#111
  style AsesorNegocios fill:#dbeafe,stroke:#1d4ed8,color:#111
  style RecepcionDeSolicitud fill:#fef3c7,stroke:#d97706,color:#111
  style ValidacionDeIdentidadKYC fill:#fef3c7,stroke:#d97706,color:#111
  style RecoleccionDocumental fill:#fef3c7,stroke:#d97706,color:#111
  style BDSolicitudes fill:#dcfce7,stroke:#15803d,color:#111
  style ServicioBiometricoRegCivil fill:#dcfce7,stroke:#15803d,color:#111
  style OficialCumplimientoPLAFT fill:#dcfce7,stroke:#15803d,color:#111
  style RepositorioExpedienteDigital fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.1-dc-01.png](<V7/img/fig-6.1-dc-01.png>)</sub>

**Figura 6.2.** DC-02: 2. Recolección y consolidación de datos

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-02 / CU-02) — ETAPA 2. RECOLECCIÓN Y CONSOLIDACIÓN DE DATOS [PAQUETE: pkg_02_recoleccion_consolidacion]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_02_recoleccion_consolidacion<br/><b>Caso de Uso Origen:</b> CU-02 — 2. Recolección y consolidación de datos<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>RecoleccionDatosInternos</b> (CU-2.1 Recolectar datos internos)<br/>• <b>ConsultaDatosExternos</b> (CU-2.2 Consultar datos externos)<br/>• <b>IntegracionYLimpiezaDatos</b> (CU-2.3 Integrar y limpiar datos)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>CoreBancarioDatosInternos</b><br/>• <b>BuroCentralRiesgosSBSEPS</b><br/>• <b>MotorIntegracionDatos</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class AnalistaCreditoDatos {
      <<Actor Principal>>
      - idAnalistaCreditoDatos: UUID «PK»
      - areaCreditoDatos: String#40;80#41;
      + solicitarRecoleccionDatosInternos() RecoleccionDatosInternos
      + solicitarConsultaDatosExternos() ConsultaDatosExternos
      + recibirDatosConsolidados() IntegracionYLimpiezaDatos
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class RecoleccionDatosInternos {
      <<Entity / CU-2.1>>
      - idRecoleccionInterna: UUID «PK»
      - consultaHistorialConLaEntidad: String#40;150#41;
      - evaluacionSaldosYAhorros: Decimal#40;12,2#41;
      - analisisComportamientoPagoInterno: String#40;100#41;
      + consultarHistorialConLaEntidad() String
      + evaluarSaldosYAhorros() Decimal
      + analizarComportamientoPagoInterno() String
    }
    class ConsultaDatosExternos {
      <<Entity / CU-2.2>>
      - idConsultaExterna: UUID «PK»
      - consultaABuroDeCredito: String#40;150#41;
      - consultaACentralDeRiesgosSBSEPS: String#40;150#41;
      + consultarBuroDeCredito() String
      + consultarCentralDeRiesgosSBSEPS() String
    }
    class IntegracionYLimpiezaDatos {
      <<Entity / CU-2.3 (Automático)>>
      - idIntegracionLimpieza: UUID «PK»
      - idRecoleccionInterna: UUID «FK»
      - idConsultaExterna: UUID «FK»
      - depuracionRegistrosEInconsistencias: Boolean
      - imputacionValoresFaltantes: Boolean
      - normalizacionYEstandarizacionVariables: Boolean
      + depurarRegistrosEInconsistencias() Boolean
      + imputarValoresFaltantes() Boolean
      + normalizarYEstandarizarVariables() Boolean
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class CoreBancarioDatosInternos {
      <<Actor Secundario / BD Datos Internos>>
      - idCoreBancarioDatosInternos: UUID «PK»
      - estadoBDDatosInternos: Boolean = true
      + procesarConsultaHistorialSaldosYComportamiento() RecoleccionDatosInternos
    }
    class BuroCentralRiesgosSBSEPS {
      <<Actor Secundario / Buró y SB-SEPS>>
      - idBuroCentralRiesgosSBSEPS: UUID «PK»
      - estadoBuroCentralRiesgos: Boolean = true
      + procesarConsultaBuroYCentralDeRiesgosSBSEPS() ConsultaDatosExternos
    }
    class MotorIntegracionDatos {
      <<Motor del Sistema / BD Consolidada>>
      - idMotorIntegracionDatos: UUID «PK»
      - estadoBDConsolidada: Boolean = true
      + ejecutarDepuracionImputacionYNormalizacion() IntegracionYLimpiezaDatos
    }
  }
  RecoleccionDatosInternos <.. AnalistaCreditoDatos : 1..* solicita ▸
  AnalistaCreditoDatos ..> ConsultaDatosExternos : 1..* solicita ▸
  AnalistaCreditoDatos ..> IntegracionYLimpiezaDatos : 1..* recibe resultado ◂
  RecoleccionDatosInternos o--> IntegracionYLimpiezaDatos : 1 .. 1 alimenta ▸
  ConsultaDatosExternos o--> IntegracionYLimpiezaDatos : 1 .. 1 integra automático ▸
  CoreBancarioDatosInternos <.. RecoleccionDatosInternos : 1..1 ejecuta en ▸
  ConsultaDatosExternos ..> BuroCentralRiesgosSBSEPS : 1..1 ejecuta en ▸
  IntegracionYLimpiezaDatos ..> MotorIntegracionDatos : 1..1 ejecuta en ▸
  style AnalistaCreditoDatos fill:#dbeafe,stroke:#1d4ed8,color:#111
  style RecoleccionDatosInternos fill:#fef3c7,stroke:#d97706,color:#111
  style ConsultaDatosExternos fill:#fef3c7,stroke:#d97706,color:#111
  style IntegracionYLimpiezaDatos fill:#fef3c7,stroke:#d97706,color:#111
  style CoreBancarioDatosInternos fill:#dcfce7,stroke:#15803d,color:#111
  style BuroCentralRiesgosSBSEPS fill:#dcfce7,stroke:#15803d,color:#111
  style MotorIntegracionDatos fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.2-dc-02.png](<V7/img/fig-6.2-dc-02.png>)</sub>

**Figura 6.3.** DC-03: 3. Evaluación y cálculo del score

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-03 / CU-03) — ETAPA 3. EVALUACIÓN Y CÁLCULO DEL SCORE [PAQUETE: pkg_03_evaluacion_calculo_score]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_03_evaluacion_calculo_score<br/><b>Caso de Uso Origen:</b> CU-03 — 3. Evaluación y cálculo del score<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>FiltroPolitica</b> (CU-3.1 Aplicar filtros de política)<br/>• <b>AnalisisCapacidadDePago</b> (CU-3.2 Analizar capacidad de pago)<br/>• <b>AplicacionModeloScoring</b> (CU-3.3 Aplicar modelo de scoring)<br/>• <b>SegmentacionRiesgoCrediticio</b> (CU-3.4 Segmentar riesgo crediticio)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>MotorReglasPoliticas</b><br/>• <b>MotorFinancieroCapacidad</b><br/>• <b>MotorScoringLLMRAG</b><br/>• <b>MotorSegmentacionRiesgo</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class AnalistaRiesgoCrediticio {
      <<Actor Principal>>
      - idAnalistaRiesgoCrediticio: UUID «PK»
      - areaRiesgoCrediticio: String#40;80#41;
      + recibirCalificacionYScoreDelSistema() SegmentacionRiesgoCrediticio
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class FiltroPolitica {
      <<Entity / CU-3.1 (Automático)>>
      - idFiltroPolitica: UUID «PK»
      - validacionEdadYCapacidadMinima: Boolean
      - verificacionMoraVigente: Boolean
      - controlUmbralSobreendeudamiento: Boolean
      + validarEdadYCapacidadMinima() Boolean
      + verificarMoraVigente() Boolean
      + controlarUmbralSobreendeudamiento() Boolean
    }
    class AnalisisCapacidadDePago {
      <<Entity / CU-3.2 (Automático)>>
      - idAnalisisCapacidadPago: UUID «PK»
      - calculoRatioCuotaIngreso: Decimal#40;5,4#41;
      - evaluacionNivelDeEndeudamiento: Decimal#40;5,4#41;
      - determinacionFlujoDeCajaDisponible: Decimal#40;12,2#41;
      + calcularRatioCuotaIngreso() Decimal
      + evaluarNivelDeEndeudamiento() Decimal
      + determinarFlujoCajaDisponible() Decimal
    }
    class AplicacionModeloScoring {
      <<Entity / CU-3.3 (Automático, XGBoost o GLM v15 y RAG TF-IDF)>>
      - idAplicacionScoring: UUID «PK»
      - inferenciaAutomaticaLLMYRAG: String#40;100#41;
      - calculoProbabilidadDefaultPD: Decimal#40;6,5#41;
      - transformacionAPuntajeCrediticioScore: Integer
      + inferirAutomaticamenteConLLMYRAG() String
      + calcularProbabilidadDefaultPD() Decimal
      + transformarAPuntajeCrediticioScore() Integer
    }
    class SegmentacionRiesgoCrediticio {
      <<Entity / CU-3.4 (Automático)>>
      - idSegmentacionRiesgo: UUID «PK»
      - evaluacionPuntosDeCorteCutOffs: Integer
      - asignacionACategoriaDeRiesgoABCDE: String#40;5#41;
      + evaluarPuntosDeCorteCutOffs() Integer
      + asignarCategoriaDeRiesgoABCDE() String
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class MotorReglasPoliticas {
      <<Motor del Sistema / BD Políticas>>
      - idMotorReglasPoliticas: UUID «PK»
      - estadoBDPoliticas: Boolean = true
      + ejecutarFiltrosDePolitica() FiltroPolitica
    }
    class MotorFinancieroCapacidad {
      <<Motor del Sistema / BD Capacidad>>
      - idMotorFinancieroCapacidad: UUID «PK»
      - estadoBDCapacidadPago: Boolean = true
      + calcularCapacidadDePagoAutomatica() AnalisisCapacidadDePago
    }
    class MotorScoringLLMRAG {
      <<Motor Automático / Modelo LLM y RAG>>
      - idMotorScoringLLMRAG: UUID «PK»
      - modeloLLMYRAGActivo: Boolean = true
      + ejecutarScoringAutomaticoLLMYRAG() AplicacionModeloScoring
    }
    class MotorSegmentacionRiesgo {
      <<Motor del Sistema / BD Riesgo>>
      - idMotorSegmentacionRiesgo: UUID «PK»
      - estadoBDCalificacionesRiesgo: Boolean = true
      + ejecutarSegmentacionYEntregarAlAnalista() SegmentacionRiesgoCrediticio
    }
  }
  FiltroPolitica --> AnalisisCapacidadDePago : 1 .. 0..1 encadena automático ▸
  AnalisisCapacidadDePago --> AplicacionModeloScoring : 1 .. 1 encadena automático ▸
  AplicacionModeloScoring *--> SegmentacionRiesgoCrediticio : 1 .. 1 segmenta automático ▸
  AnalistaRiesgoCrediticio ..> SegmentacionRiesgoCrediticio : 1..* recibe resultado calculado ◂
  MotorReglasPoliticas <.. FiltroPolitica : 1..1 ejecuta en ▸
  AnalisisCapacidadDePago ..> MotorFinancieroCapacidad : 1..1 ejecuta en ▸
  AplicacionModeloScoring ..> MotorScoringLLMRAG : 1..1 ejecuta en ▸
  SegmentacionRiesgoCrediticio ..> MotorSegmentacionRiesgo : 1..1 ejecuta en ▸
  style AnalistaRiesgoCrediticio fill:#dbeafe,stroke:#1d4ed8,color:#111
  style FiltroPolitica fill:#fef3c7,stroke:#d97706,color:#111
  style AnalisisCapacidadDePago fill:#fef3c7,stroke:#d97706,color:#111
  style AplicacionModeloScoring fill:#fef3c7,stroke:#d97706,color:#111
  style SegmentacionRiesgoCrediticio fill:#fef3c7,stroke:#d97706,color:#111
  style MotorReglasPoliticas fill:#dcfce7,stroke:#15803d,color:#111
  style MotorFinancieroCapacidad fill:#dcfce7,stroke:#15803d,color:#111
  style MotorScoringLLMRAG fill:#dcfce7,stroke:#15803d,color:#111
  style MotorSegmentacionRiesgo fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.3-dc-03.png](<V7/img/fig-6.3-dc-03.png>)</sub>

**Figura 6.4.** DC-04: 4. Decisión crediticia

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-04 / CU-04) — ETAPA 4. DECISIÓN CREDITICIA [PAQUETE: pkg_04_decision_crediticia]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_04_decision_crediticia<br/><b>Caso de Uso Origen:</b> CU-04 — 4. Decisión crediticia<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>EvaluacionMatrizDecision</b> (CU-4.1 Evaluar en matriz de decisión)<br/>• <b>RevisionManualComite</b> (CU-4.2 Realizar revisión manual / comité)<br/>• <b>DefinicionCondicionesCrediticias</b> (CU-4.3 Definir condiciones crediticias)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>MotorMatrizDecisionBDDictamenes</b><br/>• <b>BDResolucionesActasComite</b><br/>• <b>BDTarifarioCondiciones</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class AnalistaCredito {
      <<Actor Principal>>
      - idAnalistaCredito: UUID «PK»
      - areaCredito: String#40;80#41;
      + recibirDictamenMatriz() EvaluacionMatrizDecision
      + derivarARevisionManualComite() RevisionManualComite
      + definirCondicionesCrediticias() DefinicionCondicionesCrediticias
    }
    class ComiteCredito {
      <<Actor Principal>>
      - idComiteCredito: UUID «PK»
      - integrantesComiteJefeCredito: String#40;120#41;
      + realizarRevisionManualComite() RevisionManualComite
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class EvaluacionMatrizDecision {
      <<Entity / CU-4.1 (Automático)>>
      - idEvaluacionMatriz: UUID «PK»
      - cruceScoreVsMontoSolicitado: String#40;100#41;
      - contrastacionContraPoliticaRiesgo: Boolean
      - generacionDictamenAutomatico: String#40;40#41;
      + cruzarScoreVsMontoSolicitado() String
      + contrastarContraPoliticaDeRiesgo() Boolean
      + generarDictamenAutomatico() String
    }
    class RevisionManualComite {
      <<Entity / CU-4.2>>
      - idRevisionManualComite: UUID «PK»
      - analisisCasosEnZonaGris: String#40;150#41;
      - evaluacionYFalloParaMontosAltos: String#40;150#41;
      + analizarCasosEnZonaGris() String
      + evaluarYEmitirFalloParaMontosAltos() String
    }
    class DefinicionCondicionesCrediticias {
      <<Entity / CU-4.3>>
      - idDefinicionCondiciones: UUID «PK»
      - asignacionTasaInteresSegunRiesgo: Decimal#40;5,2#41;
      - definicionPlazoYCupoAprobado: String#40;100#41;
      - establecimientoGarantiasRequeridas: String#40;150#41;
      + asignarTasaDeInteresSegunRiesgo() Decimal
      + definirPlazoYCupoAprobado() String
      + establecerGarantiasRequeridas() String
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class MotorMatrizDecisionBDDictamenes {
      <<Motor del Sistema / BD Dictámenes>>
      - idMotorMatrizDecision: UUID «PK»
      - estadoBDDictamenes: Boolean = true
      + ejecutarEvaluacionEnMatrizAutomatica() EvaluacionMatrizDecision
    }
    class BDResolucionesActasComite {
      <<Actor Secundario / BD Comité>>
      - idBDResolucionesComite: UUID «PK»
      - estadoBDActasComite: Boolean = true
      + registrarRevisionManualComite() RevisionManualComite
    }
    class BDTarifarioCondiciones {
      <<Actor Secundario / BD Tarifario>>
      - idBDTarifarioCondiciones: UUID «PK»
      - estadoBDTarifario: Boolean = true
      + procesarDefinicionCondicionesCrediticias() DefinicionCondicionesCrediticias
    }
  }
  EvaluacionMatrizDecision --> RevisionManualComite : 1 .. 0..1 deriva a comité ▸
  ComiteCredito ..> DefinicionCondicionesCrediticias : 1..* aprueba ▸
  DefinicionCondicionesCrediticias ..> BDTarifarioCondiciones : 1..1 ejecuta en ▸
  MotorMatrizDecisionBDDictamenes <.. EvaluacionMatrizDecision : 1..1 ejecuta en ▸
  RevisionManualComite <.. ComiteCredito : 1..* delibera en ▸
  RevisionManualComite --> DefinicionCondicionesCrediticias : 0..1 .. 1 habilita ▸
  AnalistaCredito ..> RevisionManualComite : 1..* escala a comité ▸
  RevisionManualComite ..> BDResolucionesActasComite : 1..1 ejecuta en ▸
  AnalistaCredito ..> EvaluacionMatrizDecision : 1..* recibe dictamen ◂
  AnalistaCredito ..> DefinicionCondicionesCrediticias : 1..* define ▸
  EvaluacionMatrizDecision --> DefinicionCondicionesCrediticias : 1 .. 0..1 habilita ▸
  style AnalistaCredito fill:#dbeafe,stroke:#1d4ed8,color:#111
  style ComiteCredito fill:#dbeafe,stroke:#1d4ed8,color:#111
  style EvaluacionMatrizDecision fill:#fef3c7,stroke:#d97706,color:#111
  style RevisionManualComite fill:#fef3c7,stroke:#d97706,color:#111
  style DefinicionCondicionesCrediticias fill:#fef3c7,stroke:#d97706,color:#111
  style MotorMatrizDecisionBDDictamenes fill:#dcfce7,stroke:#15803d,color:#111
  style BDResolucionesActasComite fill:#dcfce7,stroke:#15803d,color:#111
  style BDTarifarioCondiciones fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.4-dc-04.png](<V7/img/fig-6.4-dc-04.png>)</sub>

**Figura 6.5.** DC-05: 5. Formalización y desembolso

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-05 / CU-05) — ETAPA 5. FORMALIZACIÓN Y DESEMBOLSO [PAQUETE: pkg_05_formalizacion_desembolso]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_05_formalizacion_desembolso<br/><b>Caso de Uso Origen:</b> CU-05 — 5. Formalización y desembolso<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>GestionAceptacionCliente</b> (CU-5.1 Gestionar aceptación del cliente)<br/>• <b>EjecucionDesembolsoCredito</b> (CU-5.2 Ejecutar desembolso del crédito)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>SistemaContratosBDGarantias</b><br/>• <b>CoreBancarioCuentasCartera</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class ClienteSolicitante {
      <<Actor Principal>>
      - idClienteSolicitante: UUID «PK»
      - datosClienteSolicitante: String#40;150#41;
      + gestionarAceptacionDelCliente() GestionAceptacionCliente
      + recibirFondosYTablaDeAmortizacion() EjecucionDesembolsoCredito
    }
    class OficialOperaciones {
      <<Actor Principal>>
      - idOficialOperaciones: UUID «PK»
      - areaOperacionesTesoreria: String#40;80#41;
      + registrarAceptacionDelCliente() GestionAceptacionCliente
      + autorizarDesembolsoDelCredito() EjecucionDesembolsoCredito
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class GestionAceptacionCliente {
      <<Entity / CU-5.1>>
      - idGestionAceptacion: UUID «PK»
      - firmaDeContratoYPagare: Boolean
      - constitucionFormalDeGarantias: Boolean
      + firmarContratoYPagare() Boolean
      + constituirFormalmenteGarantias() Boolean
    }
    class EjecucionDesembolsoCredito {
      <<Entity / CU-5.2 (Automático)>>
      - idEjecucionDesembolso: UUID «PK»
      - acreditacionDeFondosEnCuenta: Boolean
      - generacionDeTablaDeAmortizacion: Boolean
      + acreditarFondosEnCuenta() Boolean
      + generarTablaDeAmortizacion() Boolean
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class SistemaContratosBDGarantias {
      <<Actor Secundario / BD Garantías>>
      - idSistemaContratosGarantias: UUID «PK»
      - estadoBDGarantiasLegales: Boolean = true
      + registrarFirmaYConstitucionGarantias() GestionAceptacionCliente
    }
    class CoreBancarioCuentasCartera {
      <<Motor del Sistema / Core Bancario>>
      - idCoreBancarioCuentasCartera: UUID «PK»
      - estadoBDCuentasCartera: Boolean = true
      + ejecutarAcreditacionYTablaDeAmortizacion() EjecucionDesembolsoCredito
    }
  }
  SistemaContratosBDGarantias <.. GestionAceptacionCliente : 1..1 ejecuta en ▸
  OficialOperaciones ..> EjecucionDesembolsoCredito : 1..* autoriza ▸
  ClienteSolicitante ..> GestionAceptacionCliente : 1..1 participa en ▸
  EjecucionDesembolsoCredito ..> CoreBancarioCuentasCartera : 1..1 ejecuta en ▸
  GestionAceptacionCliente *--> EjecucionDesembolsoCredito : 1 .. 1 habilita desembolso ▸
  GestionAceptacionCliente <.. OficialOperaciones : 1..* registra ▸
  ClienteSolicitante ..> EjecucionDesembolsoCredito : 1..1 recibe desembolso ◂
  style ClienteSolicitante fill:#dbeafe,stroke:#1d4ed8,color:#111
  style OficialOperaciones fill:#dbeafe,stroke:#1d4ed8,color:#111
  style GestionAceptacionCliente fill:#fef3c7,stroke:#d97706,color:#111
  style EjecucionDesembolsoCredito fill:#fef3c7,stroke:#d97706,color:#111
  style SistemaContratosBDGarantias fill:#dcfce7,stroke:#15803d,color:#111
  style CoreBancarioCuentasCartera fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.5-dc-05.png](<V7/img/fig-6.5-dc-05.png>)</sub>

**Figura 6.6.** DC-06: 6. Seguimiento y cobranza

```mermaid
---
title: "DIAGRAMA DE CLASES / MODELO DE DOMINIO (DC-06 / CU-06) — ETAPA 6. SEGUIMIENTO Y COBRANZA [PAQUETE: pkg_06_seguimiento_cobranza]"
config:
  layout: dagre
  look: classic
---
classDiagram
direction TB
  note "<b>Paquete UML:</b> pkg_06_seguimiento_cobranza<br/><b>Caso de Uso Origen:</b> CU-06 — 6. Seguimiento y cobranza<br/><br/><b>Clases de Entidad (Casos de Uso Base):</b><br/>• <b>MonitoreoCarteraActiva</b> (CU-6.1 Monitorear cartera activa)<br/>• <b>EjecucionGestionCobranza</b> (CU-6.2 Ejecutar gestión de cobranza)<br/>• <b>CalculoProvisionesContables</b> (CU-6.3 Calcular provisiones contables)<br/><br/><b>Motores y Bases de Datos Conectados:</b><br/>• <b>BDMonitoreoCarteraAlertas</b><br/>• <b>SistemaCobranzaClienteDeudor</b><br/>• <b>SistemaContableBDProvisiones</b>"
  namespace 1_ACTORES_PRINCIPALES_DEL_CASO_DE_USO_Actor_Principal {
    class AnalistaCarteraRiesgos {
      <<Actor Principal>>
      - idAnalistaCarteraRiesgos: UUID «PK»
      - areaCarteraYRiesgos: String#40;80#41;
      + supervisarMonitoreoCarteraActiva() MonitoreoCarteraActiva
      + recibirProvisionesContables() CalculoProvisionesContables
    }
    class GestorCobranza {
      <<Actor Principal>>
      - idGestorCobranza: UUID «PK»
      - areaCobranza: String#40;80#41;
      + ejecutarGestionDeCobranza() EjecucionGestionCobranza
    }
  }
  namespace 2_ENTIDADES_DE_DOMINIO_CASOS_DE_USO_BASE_Entity {
    class MonitoreoCarteraActiva {
      <<Entity / CU-6.1 (Automático)>>
      - idMonitoreoCartera: UUID «PK»
      - ejecucionScoreDeComportamiento: Integer
      - emisionAlertasTempranasDeDeterioro: String#40;50#41;
      + ejecutarScoreDeComportamiento() Integer
      + emitirAlertasTempranasDeDeterioro() String
    }
    class EjecucionGestionCobranza {
      <<Entity / CU-6.2>>
      - idEjecucionCobranza: UUID «PK»
      - gestionDeCobranzaPreventiva: Boolean
      - gestionDeCobranzaTemprana: Boolean
      - gestionDeCobranzaJudicial: Boolean
      + ejecutarGestionDeCobranzaPreventiva() Boolean
      + ejecutarGestionDeCobranzaTemprana() Boolean
      + ejecutarGestionDeCobranzaJudicial() Boolean
    }
    class CalculoProvisionesContables {
      <<Entity / CU-6.3 (Automático)>>
      - idCalculoProvisiones: UUID «PK»
      - estimacionParametrosPD_LGD_EAD: String#40;100#41;
      - calculoPerdidaEsperada_PDxLGDxEAD: Decimal#40;12,2#41;
      + estimarParametrosPD_LGD_EAD() String
      + calcularPerdidaEsperada_PDxLGDxEAD() Decimal
    }
  }
  namespace 3_MOTORES_DEL_SISTEMA_Y_BASES_DE_DATOS_Actor_Secundario {
    class BDMonitoreoCarteraAlertas {
      <<Motor del Sistema / BD Monitoreo>>
      - idBDMonitoreoCarteraAlertas: UUID «PK»
      - estadoMotorAlertas: Boolean = true
      + ejecutarMonitoreoAutomaticoCartera() MonitoreoCarteraActiva
    }
    class SistemaCobranzaClienteDeudor {
      <<Actor Secundario / Sistema Cobranza>>
      - idSistemaCobranzaClienteDeudor: UUID «PK»
      - estadoSistemaCobranza: Boolean = true
      + procesarEjecucionGestionCobranza() EjecucionGestionCobranza
    }
    class SistemaContableBDProvisiones {
      <<Motor del Sistema / BD Provisiones>>
      - idSistemaContableBDProvisiones: UUID «PK»
      - estadoBDProvisiones: Boolean = true
      + calcularProvisionesAutomaticamente() CalculoProvisionesContables
    }
  }
  MonitoreoCarteraActiva <.. AnalistaCarteraRiesgos : 1..* recibe alertas ◂
  AnalistaCarteraRiesgos ..> CalculoProvisionesContables : 1..* recibe provisiones ◂
  EjecucionGestionCobranza <.. GestorCobranza : 1..* ejecuta ▸
  MonitoreoCarteraActiva --> EjecucionGestionCobranza : 1 .. 0..* activa cobranza ▸
  MonitoreoCarteraActiva --> CalculoProvisionesContables : 1 .. 1 alimenta provisión ▸
  BDMonitoreoCarteraAlertas <.. MonitoreoCarteraActiva : 1..1 ejecuta en ▸
  EjecucionGestionCobranza ..> SistemaCobranzaClienteDeudor : 1..1 ejecuta en ▸
  CalculoProvisionesContables ..> SistemaContableBDProvisiones : 1..1 ejecuta en ▸
  style AnalistaCarteraRiesgos fill:#dbeafe,stroke:#1d4ed8,color:#111
  style GestorCobranza fill:#dbeafe,stroke:#1d4ed8,color:#111
  style MonitoreoCarteraActiva fill:#fef3c7,stroke:#d97706,color:#111
  style EjecucionGestionCobranza fill:#fef3c7,stroke:#d97706,color:#111
  style CalculoProvisionesContables fill:#fef3c7,stroke:#d97706,color:#111
  style BDMonitoreoCarteraAlertas fill:#dcfce7,stroke:#15803d,color:#111
  style SistemaCobranzaClienteDeudor fill:#dcfce7,stroke:#15803d,color:#111
  style SistemaContableBDProvisiones fill:#dcfce7,stroke:#15803d,color:#111
```

<sub>Figura original del SAD v7: [fig-6.6-dc-06.png](<V7/img/fig-6.6-dc-06.png>)</sub>

### 6.3. Diccionario de Clases
Modelo de dominio estandarizado en **5 columnas uniformes (`Entidad`, `Atributos`, `Operación`, `Tipo de relación`, `Entidad relacionada`)** para las **6 etapas del flujo de valor crediticio (`CU-01` a `CU-06`)**, reflejando en `DC-03` el cálculo automático de scoring con **LLM y RAG**.

#### Etapa 1: Solicitud y Captación (`DC-01` / `CU-01`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **ClienteSolicitante**<br>`«Actor Principal»` | `- idClienteSolicitante: UUID «PK»`<br>`- datosDelCliente: String(150)` | `+ iniciarRecepcionDeSolicitud(): RecepcionDeSolicitud`<br>`+ realizarRecoleccionDocumental(): RecoleccionDocumental` | • Asociación (`1 .. 1..* inicia ▸`)<br>• Asociación (`1 .. 1..* realiza ▸`) | • `RecepcionDeSolicitud`<br>• `RecoleccionDocumental` |
| **AsesorNegocios**<br>`«Actor Principal»` | `- idAsesorNegocios: UUID «PK»`<br>`- areaCaptacion: String(80)` | `+ ejecutarRecepcionDeSolicitud(): RecepcionDeSolicitud`<br>`+ iniciarValidacionIdentidadKYC(): ValidacionDeIdentidadKYC` | • Asociación (`1 .. 1..* registra ▸`)<br>• Asociación (`1 .. 1..* gestiona ▸`) | • `RecepcionDeSolicitud`<br>• `ValidacionDeIdentidadKYC` |
| **RecepcionDeSolicitud**<br>`«Entity / CU-1.1»` | `- idRecepcionSolicitud: UUID «PK»`<br>`- registroDatosDelCliente: String(150)`<br>`- definicionMontoYPlazo: String(100)`<br>`- registroDestinoDelCredito: String(120)` | `+ registrarDatosDelCliente(): Void`<br>`+ definirMontoYPlazo(): Void`<br>`+ registrarDestinoDelCredito(): Void` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Composición (`1 .. 1 habilita KYC ▸`)<br>• Composición (`1 .. 1 conforma ▸`) | • `BDSolicitudes`<br>• `ValidacionDeIdentidadKYC`<br>• `RecoleccionDocumental` |
| **ValidacionDeIdentidadKYC**<br>`«Entity / CU-1.2»` | `- idValidacionKYC: UUID «PK»`<br>`- idRecepcionSolicitud: UUID «FK»`<br>`- verificacionCedulaDeIdentidad: Boolean`<br>`- validacionBiometricaDelSolicitante: Boolean`<br>`- consultaListasRestrictivasPLAFT: Boolean` | `+ verificarCedulaDeIdentidad(): Boolean`<br>`+ validarBiometriaDelSolicitante(): Boolean`<br>`+ consultarListasRestrictivasPLAFT(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 1 ejecuta en ▸`) | • `ServicioBiometricoRegCivil`<br>• `OficialCumplimientoPLAFT` |
| **RecoleccionDocumental**<br>`«Entity / CU-1.3»` | `- idRecoleccionDocumental: UUID «PK»`<br>`- idRecepcionSolicitud: UUID «FK»`<br>`- recoleccionIngresosYRolesDePago: String(255)`<br>`- recepcionDeclaracionesTributarias: String(255)`<br>`- registroRespaldosYGarantias: String(255)` | `+ recolectarIngresosYRolesDePago(): Boolean`<br>`+ recibirDeclaracionesTributarias(): Boolean`<br>`+ registrarRespaldosYGarantias(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`) | • `RepositorioExpedienteDigital` |
| **BDSolicitudes**<br>`«Actor Secundario / BD Solicitudes»` | `- idBDSolicitudes: UUID «PK»`<br>`- estadoBDSolicitudes: Boolean = true` | `+ almacenarRecepcionDeSolicitud(): Boolean` | • Asociación entrante (`1 .. 1..* custodia`) | • `RecepcionDeSolicitud` |
| **ServicioBiometricoRegCivil**<br>`«Actor Secundario / Servicio KYC»` | `- idServicioBiometricoRegCivil: UUID «PK»`<br>`- estadoServicioRegCivil: Boolean = true` | `+ procesarVerificacionCedulaYBiometria(): Boolean` | • Asociación entrante (`1 .. 1..* valida`) | • `ValidacionDeIdentidadKYC` |
| **OficialCumplimientoPLAFT**<br>`«Actor Secundario / Listas PLA-FT»` | `- idOficialCumplimientoPLAFT: UUID «PK»`<br>`- listasRestrictivasPLAFT: Boolean = true` | `+ ejecutarConsultaListasRestrictivasPLAFT(): Boolean` | • Asociación entrante (`1 .. 1..* controla`) | • `ValidacionDeIdentidadKYC` |
| **RepositorioExpedienteDigital**<br>`«Actor Secundario / Repositorio Digital»` | `- idRepositorioExpedienteDigital: UUID «PK»`<br>`- estadoRepositorioDigital: Boolean = true` | `+ almacenarRecoleccionDocumental(): Boolean` | • Asociación entrante (`1 .. 1..* almacena`) | • `RecoleccionDocumental` |

#### Etapa 2: Recolección y Consolidación de Datos (`DC-02` / `CU-02`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **AnalistaCreditoDatos**<br>`«Actor Principal»` | `- idAnalistaCreditoDatos: UUID «PK»`<br>`- areaCreditoDatos: String(80)` | `+ solicitarRecoleccionDatosInternos(): RecoleccionDatosInternos`<br>`+ solicitarConsultaDatosExternos(): ConsultaDatosExternos`<br>`+ recibirDatosConsolidados(): IntegracionYLimpiezaDatos` | • Asociación (`1 .. 1..* solicita ▸`)<br>• Asociación (`1 .. 1..* solicita ▸`)<br>• Asociación (`1 .. 1..* recibe resultado ◂`) | • `RecoleccionDatosInternos`<br>• `ConsultaDatosExternos`<br>• `IntegracionYLimpiezaDatos` |
| **RecoleccionDatosInternos**<br>`«Entity / CU-2.1»` | `- idRecoleccionInterna: UUID «PK»`<br>`- consultaHistorialConLaEntidad: String(150)`<br>`- evaluacionSaldosYAhorros: Decimal(12,2)`<br>`- analisisComportamientoPagoInterno: String(100)` | `+ consultarHistorialConLaEntidad(): String`<br>`+ evaluarSaldosYAhorros(): Decimal`<br>`+ analizarComportamientoPagoInterno(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Agregación (`1 .. 1 alimenta ▸`) | • `CoreBancarioDatosInternos`<br>• `IntegracionYLimpiezaDatos` |
| **ConsultaDatosExternos**<br>`«Entity / CU-2.2»` | `- idConsultaExterna: UUID «PK»`<br>`- consultaABuroDeCredito: String(150)`<br>`- consultaACentralDeRiesgosSBSEPS: String(150)` | `+ consultarBuroDeCredito(): String`<br>`+ consultarCentralDeRiesgosSBSEPS(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Agregación (`1 .. 1 integra automático ▸`) | • `BuroCentralRiesgosSBSEPS`<br>• `IntegracionYLimpiezaDatos` |
| **IntegracionYLimpiezaDatos**<br>`«Entity / CU-2.3 (Automático)»` | `- idIntegracionLimpieza: UUID «PK»`<br>`- idRecoleccionInterna: UUID «FK»`<br>`- idConsultaExterna: UUID «FK»`<br>`- depuracionRegistrosEInconsistencias: Boolean`<br>`- imputacionValoresFaltantes: Boolean`<br>`- normalizacionYEstandarizacionVariables: Boolean` | `+ depurarRegistrosEInconsistencias(): Boolean`<br>`+ imputarValoresFaltantes(): Boolean`<br>`+ normalizarYEstandarizarVariables(): Boolean` | • Agregación entrante (`1 .. 1 integra`)<br>• Asociación (`1 .. 1 ejecuta en ▸`) | • `RecoleccionDatosInternos` / `ConsultaDatosExternos`<br>• `MotorIntegracionDatos` |
| **CoreBancarioDatosInternos**<br>`«Actor Secundario / BD Datos Internos»` | `- idCoreBancarioDatosInternos: UUID «PK»`<br>`- estadoBDDatosInternos: Boolean = true` | `+ procesarConsultaHistorialSaldosYComportamiento(): RecoleccionDatosInternos` | • Asociación entrante (`1 .. 1..* provee`) | • `RecoleccionDatosInternos` |
| **BuroCentralRiesgosSBSEPS**<br>`«Actor Secundario / Buró y SB-SEPS»` | `- idBuroCentralRiesgosSBSEPS: UUID «PK»`<br>`- estadoBuroCentralRiesgos: Boolean = true` | `+ procesarConsultaBuroYCentralDeRiesgosSBSEPS(): ConsultaDatosExternos` | • Asociación entrante (`1 .. 1..* provee`) | • `ConsultaDatosExternos` |
| **MotorIntegracionDatos**<br>`«Motor del Sistema / BD Consolidada»` | `- idMotorIntegracionDatos: UUID «PK»`<br>`- estadoBDConsolidada: Boolean = true` | `+ ejecutarDepuracionImputacionYNormalizacion(): IntegracionYLimpiezaDatos` | • Asociación entrante (`1 .. 1..* consolida`) | • `IntegracionYLimpiezaDatos` |

#### Etapa 3: Evaluación y Cálculo del Score (`DC-03` / `CU-03`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **AnalistaRiesgoCrediticio**<br>`«Actor Principal»` | `- idAnalistaRiesgoCrediticio: UUID «PK»`<br>`- areaRiesgoCrediticio: String(80)` | `+ recibirCalificacionYScoreDelSistema(): SegmentacionRiesgoCrediticio` | • Asociación (`1 .. 1..* recibe resultado calculado ◂`) | • `SegmentacionRiesgoCrediticio` |
| **FiltroPolitica**<br>`«Entity / CU-3.1 (Automático)»` | `- idFiltroPolitica: UUID «PK»`<br>`- validacionEdadYCapacidadMinima: Boolean`<br>`- verificacionMoraVigente: Boolean`<br>`- controlUmbralSobreendeudamiento: Boolean` | `+ validarEdadYCapacidadMinima(): Boolean`<br>`+ verificarMoraVigente(): Boolean`<br>`+ controlarUmbralSobreendeudamiento(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 0..1 encadena automático ▸`) | • `MotorReglasPoliticas`<br>• `AnalisisCapacidadDePago` |
| **AnalisisCapacidadDePago**<br>`«Entity / CU-3.2 (Automático)»` | `- idAnalisisCapacidadPago: UUID «PK»`<br>`- calculoRatioCuotaIngreso: Decimal(5,4)`<br>`- evaluacionNivelDeEndeudamiento: Decimal(5,4)`<br>`- determinacionFlujoDeCajaDisponible: Decimal(12,2)` | `+ calcularRatioCuotaIngreso(): Decimal`<br>`+ evaluarNivelDeEndeudamiento(): Decimal`<br>`+ determinarFlujoCajaDisponible(): Decimal` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 1 encadena automático ▸`) | • `MotorFinancieroCapacidad`<br>• `AplicacionModeloScoring` |
| **AplicacionModeloScoring**<br>`«Entity / CU-3.3 (Automático, XGBoost o GLM v15 y RAG TF-IDF)»` | `- idAplicacionScoring: UUID «PK»`<br>`- inferenciaAutomaticaLLMYRAG: String(100)`<br>`- calculoProbabilidadDefaultPD: Decimal(6,5)`<br>`- transformacionAPuntajeCrediticioScore: Integer` | `+ inferirAutomaticamenteConLLMYRAG(): String`<br>`+ calcularProbabilidadDefaultPD(): Decimal`<br>`+ transformarAPuntajeCrediticioScore(): Integer` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Composición (`1 .. 1 segmenta automático ▸`) | • `MotorScoringLLMRAG`<br>• `SegmentacionRiesgoCrediticio` |
| **SegmentacionRiesgoCrediticio**<br>`«Entity / CU-3.4 (Automático)»` | `- idSegmentacionRiesgo: UUID «PK»`<br>`- evaluacionPuntosDeCorteCutOffs: Integer`<br>`- asignacionACategoriaDeRiesgoABCDE: String(5)` | `+ evaluarPuntosDeCorteCutOffs(): Integer`<br>`+ asignarCategoriaDeRiesgoABCDE(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 1..* entrega resultado a ▸`) | • `MotorSegmentacionRiesgo`<br>• `AnalistaRiesgoCrediticio` |
| **MotorReglasPoliticas**<br>`«Motor del Sistema / BD Políticas»` | `- idMotorReglasPoliticas: UUID «PK»`<br>`- estadoBDPoliticas: Boolean = true` | `+ ejecutarFiltrosDePolitica(): FiltroPolitica` | • Asociación entrante (`1 .. 1..* evalúa`) | • `FiltroPolitica` |
| **MotorFinancieroCapacidad**<br>`«Motor del Sistema / BD Capacidad»` | `- idMotorFinancieroCapacidad: UUID «PK»`<br>`- estadoBDCapacidadPago: Boolean = true` | `+ calcularCapacidadDePagoAutomatica(): AnalisisCapacidadDePago` | • Asociación entrante (`1 .. 1..* calcula`) | • `AnalisisCapacidadDePago` |
| **MotorScoringLLMRAG**<br>`«Motor Automático / Modelo LLM y RAG»` | `- idMotorScoringLLMRAG: UUID «PK»`<br>`- modeloLLMYRAGActivo: Boolean = true` | `+ ejecutarScoringAutomaticoLLMYRAG(): AplicacionModeloScoring` | • Asociación entrante (`1 .. 1..* calcula`) | • `AplicacionModeloScoring` |
| **MotorSegmentacionRiesgo**<br>`«Motor del Sistema / BD Riesgo»` | `- idMotorSegmentacionRiesgo: UUID «PK»`<br>`- estadoBDCalificacionesRiesgo: Boolean = true` | `+ ejecutarSegmentacionYEntregarAlAnalista(): SegmentacionRiesgoCrediticio` | • Asociación entrante (`1 .. 1..* clasifica`) | • `SegmentacionRiesgoCrediticio` |

#### Etapa 4: Decisión Crediticia (`DC-04` / `CU-04`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **AnalistaCredito**<br>`«Actor Principal»` | `- idAnalistaCredito: UUID «PK»`<br>`- areaCredito: String(80)` | `+ recibirDictamenMatriz(): EvaluacionMatrizDecision`<br>`+ derivarARevisionManualComite(): RevisionManualComite`<br>`+ definirCondicionesCrediticias(): DefinicionCondicionesCrediticias` | • Asociación (`1 .. 1..* recibe dictamen ◂`)<br>• Asociación (`1 .. 1..* escala a comité ▸`)<br>• Asociación (`1 .. 1..* define ▸`) | • `EvaluacionMatrizDecision`<br>• `RevisionManualComite`<br>• `DefinicionCondicionesCrediticias` |
| **ComiteCredito**<br>`«Actor Principal»` | `- idComiteCredito: UUID «PK»`<br>`- integrantesComiteJefeCredito: String(120)` | `+ realizarRevisionManualComite(): RevisionManualComite` | • Asociación (`1 .. 1..* delibera en ▸`)<br>• Asociación (`1 .. 1..* aprueba ▸`) | • `RevisionManualComite`<br>• `DefinicionCondicionesCrediticias` |
| **EvaluacionMatrizDecision**<br>`«Entity / CU-4.1 (Automático)»` | `- idEvaluacionMatriz: UUID «PK»`<br>`- cruceScoreVsMontoSolicitado: String(100)`<br>`- contrastacionContraPoliticaRiesgo: Boolean`<br>`- generacionDictamenAutomatico: String(40)` | `+ cruzarScoreVsMontoSolicitado(): String`<br>`+ contrastarContraPoliticaDeRiesgo(): Boolean`<br>`+ generarDictamenAutomatico(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 0..1 deriva a comité ▸`)<br>• Asociación (`1 .. 0..1 habilita ▸`) | • `MotorMatrizDecisionBDDictamenes`<br>• `RevisionManualComite`<br>• `DefinicionCondicionesCrediticias` |
| **RevisionManualComite**<br>`«Entity / CU-4.2»` | `- idRevisionManualComite: UUID «PK»`<br>`- analisisCasosEnZonaGris: String(150)`<br>`- evaluacionYFalloParaMontosAltos: String(150)` | `+ analizarCasosEnZonaGris(): String`<br>`+ evaluarYEmitirFalloParaMontosAltos(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`0..1 .. 1 habilita ▸`) | • `BDResolucionesActasComite`<br>• `DefinicionCondicionesCrediticias` |
| **DefinicionCondicionesCrediticias**<br>`«Entity / CU-4.3»` | `- idDefinicionCondiciones: UUID «PK»`<br>`- asignacionTasaInteresSegunRiesgo: Decimal(5,2)`<br>`- definicionPlazoYCupoAprobado: String(100)`<br>`- establecimientoGarantiasRequeridas: String(150)` | `+ asignarTasaDeInteresSegunRiesgo(): Decimal`<br>`+ definirPlazoYCupoAprobado(): String`<br>`+ establecerGarantiasRequeridas(): String` | • Asociación (`1 .. 1 ejecuta en ▸`) | • `BDTarifarioCondiciones` |

#### Etapa 5: Formalización y Desembolso (`DC-05` / `CU-05`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **ClienteSolicitante**<br>`«Actor Principal»` | `- idClienteSolicitante: UUID «PK»`<br>`- datosClienteSolicitante: String(150)` | `+ gestionarAceptacionDelCliente(): GestionAceptacionCliente`<br>`+ recibirFondosYTablaDeAmortizacion(): EjecucionDesembolsoCredito` | • Asociación (`1 .. 1 participa en ▸`)<br>• Asociación (`1 .. 1 recibe desembolso ◂`) | • `GestionAceptacionCliente`<br>• `EjecucionDesembolsoCredito` |
| **OficialOperaciones**<br>`«Actor Principal»` | `- idOficialOperaciones: UUID «PK»`<br>`- areaOperacionesTesoreria: String(80)` | `+ registrarAceptacionDelCliente(): GestionAceptacionCliente`<br>`+ autorizarDesembolsoDelCredito(): EjecucionDesembolsoCredito` | • Asociación (`1 .. 1..* registra ▸`)<br>• Asociación (`1 .. 1..* autoriza ▸`) | • `GestionAceptacionCliente`<br>• `EjecucionDesembolsoCredito` |
| **GestionAceptacionCliente**<br>`«Entity / CU-5.1»` | `- idGestionAceptacion: UUID «PK»`<br>`- firmaDeContratoYPagare: Boolean`<br>`- constitucionFormalDeGarantias: Boolean` | `+ firmarContratoYPagare(): Boolean`<br>`+ constituirFormalmenteGarantias(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Composición (`1 .. 1 habilita desembolso ▸`) | • `SistemaContratosBDGarantias`<br>• `EjecucionDesembolsoCredito` |
| **EjecucionDesembolsoCredito**<br>`«Entity / CU-5.2 (Automático)»` | `- idEjecucionDesembolso: UUID «PK»`<br>`- acreditacionDeFondosEnCuenta: Boolean`<br>`- generacionDeTablaDeAmortizacion: Boolean` | `+ acreditarFondosEnCuenta(): Boolean`<br>`+ generarTablaDeAmortizacion(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`) | • `CoreBancarioCuentasCartera` |

#### Etapa 6: Seguimiento y Cobranza (`DC-06` / `CU-06`)

| Entidad | Atributos | Operación | Tipo de relación | Entidad relacionada |
| :--- | :--- | :--- | :--- | :--- |
| **AnalistaCarteraRiesgos**<br>`«Actor Principal»` | `- idAnalistaCarteraRiesgos: UUID «PK»`<br>`- areaCarteraYRiesgos: String(80)` | `+ supervisarMonitoreoCarteraActiva(): MonitoreoCarteraActiva`<br>`+ recibirProvisionesContables(): CalculoProvisionesContables` | • Asociación (`1 .. 1..* recibe alertas ◂`)<br>• Asociación (`1 .. 1..* recibe provisiones ◂`) | • `MonitoreoCarteraActiva`<br>• `CalculoProvisionesContables` |
| **GestorCobranza**<br>`«Actor Principal»` | `- idGestorCobranza: UUID «PK»`<br>`- areaCobranza: String(80)` | `+ ejecutarGestionDeCobranza(): EjecucionGestionCobranza` | • Asociación (`1 .. 1..* ejecuta ▸`) | • `EjecucionGestionCobranza` |
| **MonitoreoCarteraActiva**<br>`«Entity / CU-6.1 (Automático)»` | `- idMonitoreoCartera: UUID «PK»`<br>`- ejecucionScoreDeComportamiento: Integer`<br>`- emisionAlertasTempranasDeDeterioro: String(50)` | `+ ejecutarScoreDeComportamiento(): Integer`<br>`+ emitirAlertasTempranasDeDeterioro(): String` | • Asociación (`1 .. 1 ejecuta en ▸`)<br>• Asociación (`1 .. 0..* activa cobranza ▸`)<br>• Asociación (`1 .. 1 alimenta provisión ▸`) | • `BDMonitoreoCarteraAlertas`<br>• `EjecucionGestionCobranza`<br>• `CalculoProvisionesContables` |
| **EjecucionGestionCobranza**<br>`«Entity / CU-6.2»` | `- idEjecucionCobranza: UUID «PK»`<br>`- gestionDeCobranzaPreventiva: Boolean`<br>`- gestionDeCobranzaTemprana: Boolean`<br>`- gestionDeCobranzaJudicial: Boolean` | `+ ejecutarGestionDeCobranzaPreventiva(): Boolean`<br>`+ ejecutarGestionDeCobranzaTemprana(): Boolean`<br>`+ ejecutarGestionDeCobranzaJudicial(): Boolean` | • Asociación (`1 .. 1 ejecuta en ▸`) | • `SistemaCobranzaClienteDeudor` |
| **CalculoProvisionesContables**<br>`«Entity / CU-6.3 (Automático)»` | `- idCalculoProvisiones: UUID «PK»`<br>`- estimacionParametrosPD_LGD_EAD: String(100)`<br>`- calculoPerdidaEsperada_PDxLGDxEAD: Decimal(12,2)` | `+ estimarParametrosPD_LGD_EAD(): String`<br>`+ calcularPerdidaEsperada_PDxLGDxEAD(): Decimal` | • Asociación (`1 .. 1 ejecuta en ▸`) | • `SistemaContableBDProvisiones` |

---

## 7. VISTA DE PROCESOS

> **Nota de adecuación.** Los diagramas SD-00 a SD-06 se conservan como en el Word (1.4.0). Sus participantes corresponden así a los del prototipo: `InterfazCaptacion`, `InterfazAnalista`, `InterfazOperaciones` e `InterfazCartera` (Next.js / Flutter / Streamlit en el Word) → **Web Trx (Angular)** y **App del socio (React PWA)**; `CoreAPI (FastAPI)` → **`core-api` (Groovy / Spring Boot)**; `FeatureStore (Redis)` → **`tb_feature_vector_local` en Oracle** (Redis sigue opcional); `MotorScoring LLMRAG` → **`scoring-ml`** (Python: PD con XGBoost y explicación RAG) invocado desde **`MotorScoring.groovy`**. Los endpoints son los de los diagramas; la sección 7.4 los lista con sus roles.

### 7.1. Visión General
La Vista de Procesos aborda el comportamiento dinámico en tiempo de ejecución, la concurrencia y la sincronización de tareas asíncronas durante el ciclo de vida del otorgamiento de crédito. Se modela con **siete diagramas de secuencia UML**: un diagrama de vista general (`SD-00`) y un diagrama por cada etapa del flujo de valor crediticio (`SD-01` a `SD-06`). Cada diagrama se traza a los casos de uso `CU-01` a `CU-06` (Vista de Casos de Uso), a los paquetes de clases `DC-01` a `DC-06` (Vista Lógica) y a las capacidades de negocio `F1.1` a `F6.3`.

Los participantes respetan el patrón Borde-Control-Entidad (BCE) de la Vista Lógica: «actor» principal (socio, asesor y personal de crédito), «actor» secundario / sistema externo (Registro Civil, listas PLA/FT, buró de crédito, central de riesgos SB/SEPS, Core Bancario, sistemas de contratos, cobranza y contabilidad), «boundary» (interfaces Next.js, Flutter y Streamlit), «control» (CoreAPI en FastAPI, GuardrailLOPDP y motores de reglas, financiero, de scoring LLM + RAG, de matriz de decisión y de segmentación), «entity» (clases de dominio de los diagramas DC) y «database» (PostgreSQL, Feature Store en Redis y repositorios de cada etapa). Toda interacción de una interfaz con el dominio pasa por la CoreAPI mediante la API REST `/api/v1`; ninguna interfaz invoca directamente a una entidad o a un sistema externo.

La notación distingue mensajes síncronos (flecha de punta llena), mensajes asíncronos (flecha abierta) y retornos (línea discontinua), y utiliza los fragmentos combinados `alt` (alternativa), `opt` (opcional, asociado a las relaciones «extend» de los casos de uso), `par` (paralelo), `loop` (repetición) y `break` (interrupción del flujo). Los principios de ejecución que se repiten en todos los diagramas son:
* **Consentimiento LOPDP previo**: el GuardrailLOPDP registra el consentimiento y cifra los datos antes de registrar la solicitud (SD-01) y vuelve a verificarlo antes de consultar el buró (SD-02); sin consentimiento la CoreAPI responde `403` y el flujo se detiene.
* **Encadenamiento por eventos**: cada etapa entrega un resultado que habilita la siguiente; en particular, el evento «DatosConsolidados» de SD-02 dispara automáticamente SD-03, sin que el analista inicie ni calcule el modelo.
* **Pasos automáticos**: integración y limpieza de datos (CU-2.3), toda la evaluación y cálculo del score (CU-3.1 a CU-3.4), la evaluación en matriz de decisión (CU-4.1), el monitoreo de cartera (CU-6.1) y el cálculo de provisiones (CU-6.3) se ejecutan sin intervención humana; las personas intervienen en captación, comité, definición de condiciones, formalización y cobranza.
* **Concurrencia**: las consultas al buró de crédito y a la central de riesgos SB/SEPS se ejecutan en paralelo (SD-02), y el monitoreo de cartera se ejecuta en un ciclo programado por el scheduler de la CoreAPI (SD-06).
* **Trazabilidad y auditoría**: la solicitud, el expediente, el dictamen, las actas de comité, las alertas y las provisiones quedan persistidos en sus repositorios, con log de auditoría en PostgreSQL.

### 7.2. Procesos y Flujos Clave (Diagramas de Secuencia)
La Tabla 7.1 resume qué cubre cada diagrama, con qué elementos de las demás vistas se relaciona y cómo se encadena con el siguiente. A continuación se describe cada diagrama y se presenta su figura.

**Tabla 7.1.** Trazabilidad de los diagramas de secuencia

| **Diagrama** | **Etapa y casos de uso** | **Paquete de clases y capacidades** | **Inicio → resultado / siguiente flujo** |
| :--- | :--- | :--- | :--- |
| SD-00 | Vista general del flujo · Etapas 1 a 6 (CU-01 a CU-06) | DC-00 · Vista de Procesos 7.2 | Solicitud del socio con consentimiento → dictamen, desembolso, alertas, provisiones y cobranza (43 mensajes). |
| SD-01 | Solicitud y captación (CU-1.1, CU-1.2, CU-1.3) | DC-01 `pkg_01_solicitud_captacion` · F1.1, F1.2, F1.3 | ClienteSolicitante solicita el crédito → expediente completo; habilita SD-02. |
| SD-02 | Recolección y consolidación de datos (CU-2.1, CU-2.2, CU-2.3) | DC-02 `pkg_02_recoleccion_consolidacion` · F2.1, F2.2, F2.3 | AnalistaCreditoDatos solicita la recolección → datos consolidados; el evento «DatosConsolidados» dispara SD-03. |
| SD-03 | Evaluación y cálculo del score, automático (CU-3.1 a CU-3.4) | DC-03 `pkg_03_evaluacion_calculo_score` · F3.1, F3.2, F3.3 | Evento «DatosConsolidados» → PD, Score (0–1000), categoría A–E y explicación; habilita SD-04. |
| SD-04 | Decisión crediticia (CU-4.1, CU-4.2, CU-4.3) | DC-04 `pkg_04_decision_crediticia` · F4.1, F4.2, F4.3 | `recibirResultadoScoring(score, categoría)` → dictamen final y condiciones aprobadas; habilita SD-05. |
| SD-05 | Formalización y desembolso (CU-5.1, CU-5.2) | DC-05 `pkg_05_formalizacion_desembolso` · F5.1, F5.2 | OficialOperaciones presenta condiciones y contrato → crédito activo en cartera; habilita SD-06. |
| SD-06 | Seguimiento y cobranza (CU-6.1, CU-6.2, CU-6.3) | DC-06 `pkg_06_seguimiento_cobranza` · F6.1, F6.2, F6.3 | Scheduler de cierre diario → score de comportamiento, alertas, gestión de cobranza y provisiones contables. |

#### SD-00: Vista General del Ciclo de Vida del Otorgamiento de Crédito
Resume de extremo a extremo el flujo de valor con diez participantes: Socio / Asesor de Negocios, Personal de crédito (analistas, comité, oficial y gestor), la Interfaz (Next.js, Flutter, Streamlit), la CoreAPI (FastAPI), el GuardrailLOPDP, los servicios externos (Registro Civil, PLA/FT, buró y SB/SEPS), el Core Bancario, el Feature Store (Redis), el MotorScoringLLMRAG y PostgreSQL. La CoreAPI orquesta todos los mensajes y cada etapa referencia su diagrama detallado (`ref SD-01` a `SD-06`).
* **Etapa 1 (mensajes 1–8)**: el socio ingresa sus datos y el consentimiento; la interfaz invoca `POST /api/v1/solicitudes`; la CoreAPI verifica consentimiento y cifrado con el GuardrailLOPDP, valida identidad (KYC) y listas PLA/FT, registra la solicitud y el expediente digital en PostgreSQL y responde `201 Created` con el `idSolicitud`.
* **Etapa 2 (9–14)**: la CoreAPI consulta historial, saldos y pagos en el Core Bancario y el buró y la central de riesgos SB/SEPS; integra, depura, imputa y normaliza los datos y publica las variables alternativas en el Feature Store.
* **Etapa 3 (15–21)**: aplica filtros knock-out y capacidad de pago, obtiene el feature vector (histórico socioeconómico), el MotorScoringLLMRAG devuelve la PD, el Score (0–1000) y la explicación (RAG), y se segmenta el riesgo A–E con los cut-offs oficiales.
* **Etapa 4 (22–29)**: la matriz de decisión genera el dictamen, que se registra con log de auditoría; la interfaz recibe el JSON con score, dictamen y explicabilidad. En el fragmento `opt [dictamen = Verificación o monto alto]` el comité registra su fallo (`POST /api/v1/decisiones/{id}/comite`); luego se definen tasa, plazo, cupo y garantías (`PUT /api/v1/decisiones/{id}/condiciones`).
* **Etapa 5 (30–36)**: el socio firma contrato y pagaré, el personal autoriza el desembolso (`POST /api/v1/desembolsos`) y el Core Bancario acredita los fondos y entrega el comprobante y el cronograma.
* **Etapa 6 (37–43)**: en un `loop` periódico (cierre diario / mensual) se lee la cartera activa, se calculan el score de comportamiento, las alertas tempranas y las provisiones (PD × LGD × EAD), se registran en PostgreSQL y se notifican para la gestión de cobranza.

**Figura 7.0.** SD-00: Vista general — ciclo de vida del otorgamiento de crédito

```mermaid
sequenceDiagram
    autonumber
    actor SOC as Socio / Asesor<br/>de Negocios
    actor PER as Personal de crédito<br/>(Analistas · Comité ·<br/>Oficial · Gestor)
    participant UI as «boundary»<br/>Interfaz<br/>(Next.js · Flutter · Streamlit)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant LOPDP as «control»<br/>:GuardrailLOPDP
    actor EXT as «sistema externo»<br/>Servicios externos<br/>(Registro Civil · PLA/FT ·<br/>Buró · SB/SEPS)
    actor CORE as «sistema externo»<br/>Core Bancario<br/>(datos · cuentas · cartera)
    participant FS as «database»<br/>Feature Store (Redis)<br/>Variables alternativas
    participant ML as «control»<br/>MotorScoringLLMRAG<br/>(análisis y explicación)
    participant DB as «database»<br/>PostgreSQL<br/>Entidades · Auditoría

    Note over SOC,DB: Etapa 1 · Solicitud y captación ▸ ref SD-01 (CU-01)
    SOC->>UI: ingresa datos del solicitante + consentimiento
    UI->>API: POST /api/v1/solicitudes
    API->>LOPDP: verificar consentimiento y cifrado LOPDP
    LOPDP-->>API: consentimiento válido
    API->>EXT: validar identidad (KYC) y listas PLA/FT
    EXT-->>API: identidad verificada
    API->>DB: registrar solicitud y expediente digital
    API-->>UI: 201 Created · idSolicitud

    Note over SOC,DB: Etapa 2 · Recolección y consolidación de datos ▸ ref SD-02 (CU-02)
    API->>CORE: consultar historial, saldos y pagos internos
    CORE-->>API: datos internos
    API->>EXT: consultar buró y central de riesgos SB/SEPS
    EXT-->>API: antecedentes externos
    API->>API: integrar, depurar, imputar y normalizar
    API->>FS: publicar variables alternativas

    Note over SOC,DB: Etapa 3 · Evaluación y cálculo del score (automático) ▸ ref SD-03 (CU-03)
    API->>API: filtros knock-out y capacidad de pago (motores de reglas y financiero)
    API->>FS: obtener feature vector
    FS-->>API: feature vector (histórico socioeconómico)
    API->>API: aplicar modelo de scoring (CU-3.3)
    API->>ML: ejecutar scoring automático (LLM + RAG)
    ML-->>API: PD · Score 0–1000 · explicación (RAG)
    Note right of ML: CU-3.3 — el Motor de Scoring LLM + RAG ejecuta la inferencia,<br/>calcula la PD y la transforma a Score (0–1000).<br/>Ratios (CU-3.2) y cut-offs (CU-3.4) los aplican sus motores.
    API->>API: segmentar riesgo A–E (cut-offs oficiales)

    Note over SOC,DB: Etapa 4 · Decisión crediticia ▸ ref SD-04 (CU-04)
    API->>API: matriz de decisión → dictamen
    API->>DB: registrar dictamen y log de auditoría
    API-->>UI: JSON: score + dictamen + explicabilidad
    UI-->>PER: muestra resultado
    opt dictamen = Verificación o monto alto
        PER->>UI: fallo del comité de crédito
        UI->>API: POST /api/v1/decisiones/{id}/comite
    end
    PER->>UI: definir tasa, plazo, cupo y garantías
    UI->>API: PUT /api/v1/decisiones/{id}/condiciones

    Note over SOC,DB: Etapa 5 · Formalización y desembolso ▸ ref SD-05 (CU-05)
    SOC->>UI: firma contrato y pagaré
    PER->>UI: autoriza desembolso
    UI->>API: POST /api/v1/desembolsos
    API->>CORE: acreditar fondos + tabla de amortización
    CORE-->>API: comprobante · cronograma
    API-->>UI: desembolso confirmado
    UI-)SOC: fondos + tabla de amortización

    Note over SOC,DB: Etapa 6 · Seguimiento y cobranza ▸ ref SD-06 (CU-06)
    loop periódico: cierre diario / mensual
        API->>CORE: leer cartera activa
        CORE-->>API: saldos y moras
        API->>API: score de comportamiento + alertas tempranas
        API->>API: provisiones (PD × LGD × EAD)
        API->>DB: registrar alertas y provisiones
        API-)UI: notificar alertas y provisiones
        UI-)PER: gestión de cobranza
    end
```

<sub>Figura original del SAD v7: [fig-7.0-sd-00.png](<V7/img/fig-7.0-sd-00.png>)</sub>

#### SD-01: Solicitud y Captación (CU-01)
Participan ClienteSolicitante, AsesorNegocios, InterfazCaptacion (Next.js / Flutter), CoreAPI, GuardrailLOPDP, RecepcionDeSolicitud, BDSolicitudes, ValidacionDeIdentidadKYC, ServicioBiometricoRegCivil, OficialCumplimientoPLAFT, RecoleccionDocumental y RepositorioExpedienteDigital.
* **CU-1.1 Recepción de solicitud (F1.1)**: el cliente invoca `solicitarCredito(monto, plazo, destino)`; el asesor ejecuta la recepción y la interfaz envía `POST /api/v1/solicitudes`. El GuardrailLOPDP registra el consentimiento (`idCliente`, `finalidad`) y cifra los datos. Fragmento `alt`: con consentimiento, RecepcionDeSolicitud registra los datos del cliente, define monto y plazo, registra el destino, almacena en BDSolicitudes y devuelve el `idRecepcionSolicitud` (`201 Created`, habilita KYC); sin consentimiento LOPDP la respuesta es `403 · consentimiento requerido`.
* **CU-1.2 Validación de identidad KYC (F1.2)**: `POST /api/v1/solicitudes/{id}/kyc`. ValidacionDeIdentidadKYC verifica cédula y biometría con el ServicioBiometricoRegCivil y consulta listas restrictivas PLA/FT con el OficialCumplimientoPLAFT. Fragmento `alt`: identidad válida y sin coincidencias → `200 OK`, habilita la recolección documental; identidad no válida o coincidencia en listas → `422`, solicitud bloqueada y derivada a Cumplimiento.
* **CU-1.3 Recolección documental (F1.3)**: el cliente carga sus archivos (`POST /api/v1/solicitudes/{id}/documentos`); RecoleccionDocumental recolecta ingresos y roles de pago, recibe declaraciones tributarias y, en el fragmento `opt «extend» [existen respaldos o garantías]`, registra respaldos y garantías; almacena en el RepositorioExpedienteDigital y responde `201 Created`. El expediente completo habilita SD-02.

**Figura 7.1.** SD-01: Etapa 1 — Solicitud y captación

```mermaid
sequenceDiagram
    autonumber
    actor CLI as ClienteSolicitante
    actor ASE as AsesorNegocios
    participant UI as «boundary»<br/>:InterfazCaptacion<br/>(Next.js / Flutter)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant LOPDP as «control»<br/>:GuardrailLOPDP
    participant REC as «entity»<br/>:RecepcionDeSolicitud
    participant BDS as «database»<br/>BDSolicitudes
    participant KYC as «entity»<br/>:ValidacionDe<br/>IdentidadKYC
    actor BIO as «sistema externo»<br/>ServicioBiometrico<br/>RegCivil
    actor PLA as «actor secundario»<br/>OficialCumplimiento<br/>PLAFT
    participant DOC as «entity»<br/>:RecoleccionDocumental
    participant RED as «database»<br/>RepositorioExpediente<br/>Digital

    Note over CLI,RED: CU-1.1 Recepción de solicitud · F1.1 Recepción y registro de solicitud
    CLI->>ASE: solicitarCredito(monto, plazo, destino)
    ASE->>UI: ejecutarRecepcionDeSolicitud()
    UI->>API: POST /api/v1/solicitudes
    API->>LOPDP: registrarConsentimiento(idCliente, finalidad)
    LOPDP-->>API: consentimiento válido · datos cifrados
    alt consentimiento otorgado
        API->>REC: registrarDatosDelCliente()
        REC->>REC: definirMontoYPlazo()
        REC->>REC: registrarDestinoDelCredito()
        REC->>BDS: almacenarRecepcionDeSolicitud()
        BDS-->>REC: true
        REC-->>API: idRecepcionSolicitud
        API-->>UI: 201 Created · habilita KYC
    else sin consentimiento LOPDP
        API-->>UI: 403 · consentimiento requerido
    end

    Note over CLI,RED: CU-1.2 Validación de identidad (KYC) · F1.2 Validación de identidad y cumplimiento
    ASE->>UI: iniciarValidacionIdentidadKYC()
    UI->>API: POST /api/v1/solicitudes/{id}/kyc
    API->>KYC: verificarCedulaDeIdentidad()
    KYC->>BIO: procesarVerificacionCedulaYBiometria()
    BIO-->>KYC: cédula y biometría verificadas
    KYC->>KYC: validarBiometriaDelSolicitante()
    KYC->>KYC: consultarListasRestrictivasPLAFT()
    KYC->>PLA: ejecutarConsultaListasRestrictivasPLAFT()
    PLA-->>KYC: resultado PLA/FT
    KYC-->>API: resultadoKYC
    alt identidad válida y sin coincidencias PLA/FT
        API-->>UI: 200 OK · habilita recolección documental
    else identidad no válida o coincidencia en listas
        API-->>UI: 422 · solicitud bloqueada / derivada a Cumplimiento
    end

    Note over CLI,RED: CU-1.3 Recolección documental · F1.3 Digitalización y carga documental
    CLI->>UI: realizarRecoleccionDocumental(archivos)
    UI->>API: POST /api/v1/solicitudes/{id}/documentos
    API->>DOC: recolectarIngresosYRolesDePago()
    DOC->>DOC: recibirDeclaracionesTributarias()
    opt «extend» existen respaldos o garantías
        DOC->>DOC: registrarRespaldosYGarantias()
    end
    DOC->>RED: almacenarRecoleccionDocumental()
    RED-->>DOC: true
    DOC-->>API: expediente completo
    API-->>UI: 201 Created
    UI-->>CLI: solicitud registrada
    Note over API: Expediente completo → habilita SD-02 (CU-02)
```

<sub>Figura original del SAD v7: [fig-7.1-sd-01.png](<V7/img/fig-7.1-sd-01.png>)</sub>

#### SD-02: Recolección y Consolidación de Datos (CU-02)
Participan AnalistaCreditoDatos, InterfazAnalista (Streamlit / Next.js), CoreAPI, GuardrailLOPDP, RecoleccionDatosInternos, CoreBancarioDatosInternos, ConsultaDatosExternos, BuroCentralRiesgosSBSEPS, IntegracionYLimpiezaDatos y MotorIntegracionDatos.
* **CU-2.1 Recolectar datos internos (F2.1)**: `POST /api/v1/solicitudes/{id}/datos-internos`. RecoleccionDatosInternos consulta el historial con la entidad en el Core Bancario (historial, saldos, pagos), evalúa saldos y ahorros, analiza el comportamiento de pago interno y devuelve el `idRecoleccionInterna`.
* **CU-2.2 Consultar datos externos (F2.2)**: `POST /api/v1/solicitudes/{id}/datos-externos`. El GuardrailLOPDP verifica el consentimiento para la consulta al buró; ConsultaDatosExternos ejecuta en un fragmento `par` la consulta al buró de crédito y a la central de riesgos SB/SEPS, recibe el reporte de buró y la calificación SB/SEPS y devuelve el `idConsultaExterna`.
* **CU-2.3 Integrar y limpiar datos (F2.3, automático)**: `integrar(idRecoleccionInterna, idConsultaExterna)` depura registros e inconsistencias, imputa valores faltantes (`opt «extend» [existen valores faltantes]`) y normaliza y estandariza las variables; el MotorIntegracionDatos persiste los datos consolidados y se devuelve el `idIntegracionLimpieza`. El evento «DatosConsolidados» dispara SD-03 automáticamente.

**Figura 7.2.** SD-02: Etapa 2 — Recolección y consolidación de datos

```mermaid
sequenceDiagram
    autonumber
    actor ACD as AnalistaCreditoDatos
    participant UI as «boundary»<br/>:InterfazAnalista<br/>(Streamlit / Next.js)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant LOPDP as «control»<br/>:GuardrailLOPDP
    participant RDI as «entity»<br/>:RecoleccionDatos<br/>Internos
    actor CBI as «sistema externo»<br/>CoreBancario<br/>DatosInternos
    participant CDE as «entity»<br/>:ConsultaDatos<br/>Externos
    actor BURO as «sistema externo»<br/>BuroCentralRiesgos<br/>SBSEPS
    participant ILD as «entity»<br/>:IntegracionY<br/>LimpiezaDatos
    participant MID as «control»<br/>MotorIntegracion<br/>Datos

    Note over ACD,MID: CU-2.1 Recolectar datos internos · F2.1 Extracción de datos internos
    ACD->>UI: solicitarRecoleccionDatosInternos(idSolicitud)
    UI->>API: POST /api/v1/solicitudes/{id}/datos-internos
    API->>RDI: consultarHistorialConLaEntidad()
    RDI->>CBI: procesarConsultaHistorialSaldosYComportamiento()
    CBI-->>RDI: historial · saldos · pagos
    RDI->>RDI: evaluarSaldosYAhorros()
    RDI->>RDI: analizarComportamientoPagoInterno()
    RDI-->>API: idRecoleccionInterna
    API-->>UI: datos internos recolectados

    Note over ACD,MID: CU-2.2 Consultar datos externos · F2.2 Consulta a fuentes externas
    ACD->>UI: solicitarConsultaDatosExternos(idSolicitud)
    UI->>API: POST /api/v1/solicitudes/{id}/datos-externos
    API->>LOPDP: verificarConsentimiento(idCliente, 'consulta buró')
    LOPDP-->>API: consentimiento válido
    API->>CDE: consultarDatosExternos()
    par buró de crédito
        CDE->>CDE: consultarBuroDeCredito()
        CDE->>BURO: procesarConsultaBuroYCentralDeRiesgosSBSEPS(buró)
        BURO-->>CDE: reporte de buró
    and central de riesgos SB/SEPS
        CDE->>CDE: consultarCentralDeRiesgosSBSEPS()
        CDE->>BURO: procesarConsultaBuroYCentralDeRiesgosSBSEPS(SB/SEPS)
        BURO-->>CDE: calificación SB/SEPS
    end
    CDE-->>API: idConsultaExterna

    Note over ACD,MID: CU-2.3 Integrar y limpiar datos (automático) · F2.3 Integración, limpieza y normalización
    API->>ILD: integrar(idRecoleccionInterna, idConsultaExterna)
    ILD->>ILD: depurarRegistrosEInconsistencias()
    opt «extend» existen valores faltantes
        ILD->>ILD: imputarValoresFaltantes()
    end
    ILD->>ILD: normalizarYEstandarizarVariables()
    ILD->>MID: ejecutarDepuracionImputacionYNormalizacion()
    MID-->>ILD: datos consolidados persistidos
    ILD-->>API: idIntegracionLimpieza
    API-->>UI: datos consolidados
    UI-->>ACD: recibirDatosConsolidados()
    Note over API: Evento «DatosConsolidados» → dispara SD-03 (CU-03) automáticamente
```

<sub>Figura original del SAD v7: [fig-7.2-sd-02.png](<V7/img/fig-7.2-sd-02.png>)</sub>

#### SD-03: Evaluación y Cálculo del Score (CU-03)
Flujo completamente automático. Participan AnalistaRiesgoCrediticio, InterfazAnalista, CoreAPI, FiltroPolitica, MotorReglasPoliticas, AnalisisCapacidadDePago, MotorFinancieroCapacidad, AplicacionModeloScoring, Feature Store (Redis), MotorScoringLLMRAG, SegmentacionRiesgoCrediticio y MotorSegmentacionRiesgo. La CoreAPI inicia con `iniciarEvaluacionAutomatica(idSolicitud)` al recibir el evento «DatosConsolidados»; el analista no inicia ni calcula el modelo.
* **CU-3.1 Aplicar filtros de política knock-out (F3.1)**: FiltroPolitica valida edad y capacidad mínima con las reglas y umbrales vigentes del MotorReglasPoliticas, verifica mora vigente y controla el umbral de sobreendeudamiento. Fragmento `break [no supera filtros knock-out]`: dictamen Rechazado (filtro de política), notificación de rechazo al analista y fin de la evaluación.
* **CU-3.2 Analizar capacidad de pago (F3.2)**: AnalisisCapacidadDePago calcula el ratio cuota/ingreso, obtiene del MotorFinancieroCapacidad ingresos, cuotas y obligaciones, evalúa el nivel de endeudamiento, determina el flujo de caja disponible y devuelve los indicadores financieros.
* **CU-3.3 Aplicar modelo de scoring**: AplicacionModeloScoring obtiene el feature vector de variables alternativas del Feature Store, infiere con LLM y RAG, calcula la probabilidad de default (PD) y la transforma a Score (0–1000) mediante `ejecutarScoringAutomaticoLLMYRAG(indicadores, featureVector)` en el MotorScoringLLMRAG. La explicación con referencia a la política (RAG) acompaña al Score.
* **CU-3.4 Segmentar riesgo crediticio (F3.3)**: SegmentacionRiesgoCrediticio evalúa los puntos de corte (cut-offs) sobre el score, asigna la categoría de riesgo A–E y el MotorSegmentacionRiesgo persiste la calificación. El analista recibe el JSON con score, categoría y explicabilidad, que habilita SD-04.

**Figura 7.3.** SD-03: Etapa 3 — Evaluación y cálculo del score (automático)

```mermaid
sequenceDiagram
    autonumber
    actor ARC as AnalistaRiesgo<br/>Crediticio
    participant UI as «boundary»<br/>:InterfazAnalista<br/>(Streamlit / Next.js)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant FP as «entity»<br/>:FiltroPolitica
    participant MRP as «control»<br/>MotorReglas<br/>Politicas
    participant ACP as «entity»<br/>:AnalisisCapacidad<br/>DePago
    participant MFC as «control»<br/>MotorFinanciero<br/>Capacidad
    participant AMS as «entity»<br/>:AplicacionModelo<br/>Scoring
    participant FS as «database»<br/>FeatureStore (Redis)<br/>Variables alternativas
    participant MSL as «control»<br/>MotorScoring<br/>LLMRAG
    participant SRC as «entity»<br/>:SegmentacionRiesgo<br/>Crediticio
    participant MSR as «control»<br/>MotorSegmentacion<br/>Riesgo

    API->>API: iniciarEvaluacionAutomatica(idSolicitud)
    Note right of API: Disparado por el evento «DatosConsolidados» de SD-02.<br/>El analista no inicia ni calcula el modelo.

    Note over ARC,MSR: CU-3.1 Aplicar filtros de política (knock-out) · F3.1 Motor de reglas y filtros knock-out
    API->>FP: validarEdadYCapacidadMinima()
    FP->>MRP: ejecutarFiltrosDePolitica()
    MRP-->>FP: reglas y umbrales vigentes
    FP->>FP: verificarMoraVigente()
    FP->>FP: controlarUmbralSobreendeudamiento()
    FP-->>API: resultadoKnockOut
    break no supera filtros knock-out
        API-->>UI: dictamen: Rechazado (filtro de política)
        UI-->>ARC: notificación de rechazo
    end

    Note over ARC,MSR: CU-3.2 Analizar capacidad de pago · F3.2 Cálculo de indicadores financieros
    API->>ACP: calcularRatioCuotaIngreso()
    ACP->>MFC: calcularCapacidadDePagoAutomatica()
    MFC-->>ACP: ingresos · cuotas · obligaciones
    ACP->>ACP: evaluarNivelDeEndeudamiento()
    ACP->>ACP: determinarFlujoCajaDisponible()
    ACP-->>API: indicadores financieros

    Note over ARC,MSR: CU-3.3 Aplicar modelo de scoring · variables alternativas + buró tradicional · explicación con LLM y RAG
    API->>AMS: aplicarModeloDeScoring(indicadores)
    AMS->>FS: obtenerFeatureVector(idSolicitud)
    FS-->>AMS: feature vector (variables alternativas)
    Note right of AMS: CU-3.3 — el Motor de Scoring LLM + RAG ejecuta la inferencia,<br/>calcula la PD y la transforma a Score (0–1000) con feature vector + buró.
    AMS->>AMS: inferirAutomaticamenteConLLMYRAG()
    AMS->>AMS: calcularProbabilidadDefaultPD() · transformarAPuntajeCrediticioScore()
    AMS->>MSL: ejecutarScoringAutomaticoLLMYRAG(indicadores, featureVector)
    MSL-->>AMS: inferencia LLM + RAG · PD · Score (0–1000)
    Note right of MSL: La explicación con referencia a la política (RAG) acompaña al Score.<br/>Los cut-offs y la categoría A–E se aplican en CU-3.4.
    AMS-->>API: PD · Score (0–1000) · explicación

    Note over ARC,MSR: CU-3.4 Segmentar riesgo crediticio · F3.3 Clasificación y rating de riesgo
    API->>SRC: evaluarPuntosDeCorteCutOffs(score)
    SRC->>SRC: asignarCategoriaDeRiesgoABCDE()
    SRC->>MSR: ejecutarSegmentacionYEntregarAlAnalista()
    MSR-->>SRC: calificación persistida
    SRC-->>API: categoría (A–E) + score
    API-->>UI: JSON: score + categoría + explicabilidad
    UI-->>ARC: recibirCalificacionYScoreDelSistema()
    Note over API: Score y categoría → habilitan SD-04 (CU-04)
```

<sub>Figura original del SAD v7: [fig-7.3-sd-03.png](<V7/img/fig-7.3-sd-03.png>)</sub>

#### SD-04: Decisión Crediticia (CU-04)
Participan AnalistaCredito, ComiteCredito, InterfazAnalista, CoreAPI, EvaluacionMatrizDecision, MotorMatrizDecisionBDDictamenes, RevisionManualComite, BDResolucionesActasComite, DefinicionCondicionesCrediticias y BDTarifarioCondiciones. Inicia cuando la CoreAPI recibe `recibirResultadoScoring(score, categoría)`.
* **CU-4.1 Evaluar en matriz de decisión (F4.1, automático)**: EvaluacionMatrizDecision cruza el score con el monto solicitado, obtiene la matriz y la política de riesgo, contrasta contra la política y genera el dictamen automático (Aprobado / Rechazado / Verificación), que llega al analista con su explicabilidad.
* **CU-4.2 Revisión manual / comité (F4.2)**: fragmento `opt «extend» [dictamen = Verificación (zona gris) o monto alto]`. El analista deriva el caso (`POST /api/v1/decisiones/{id}/comite`), el comité lo recibe y emite su fallo (`PUT /api/v1/decisiones/{id}/comite/fallo`); RevisionManualComite analiza el caso, registra el acta en BDResolucionesActasComite y la CoreAPI ejecuta `actualizarDictamenFinal(fallo)`. **Regla**: el dictamen final es el fallo del comité si hubo revisión y, si no, el de la matriz; «Verificación» nunca llega a CU-4.3 sin fallo del comité.
* **CU-4.3 Definir condiciones crediticias (F4.3)**: fragmento `alt`. Si el dictamen final es Aprobado, `PUT /api/v1/decisiones/{id}/condiciones`: DefinicionCondicionesCrediticias asigna la tasa de interés según la categoría de riesgo con el tarifario vigente, define plazo y cupo aprobado y establece las garantías requeridas. Si es Rechazado, se notifica el rechazo al solicitante. Las condiciones aprobadas habilitan SD-05.

**Figura 7.4.** SD-04: Etapa 4 — Decisión crediticia

```mermaid
sequenceDiagram
    autonumber
    actor AC as AnalistaCredito
    actor CC as ComiteCredito
    participant UI as «boundary»<br/>:InterfazAnalista<br/>(Streamlit / Next.js)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant EMD as «entity»<br/>:EvaluacionMatriz<br/>Decision
    participant MMD as «control»<br/>MotorMatrizDecision<br/>BDDictamenes
    participant RMC as «entity»<br/>:RevisionManual<br/>Comite
    participant BRA as «database»<br/>BDResoluciones<br/>ActasComite
    participant DCC as «entity»<br/>:DefinicionCondiciones<br/>Crediticias
    participant BTC as «database»<br/>BDTarifario<br/>Condiciones

    API->>API: recibirResultadoScoring(score, categoría)

    Note over AC,BTC: CU-4.1 Evaluar en matriz de decisión (automático) · F4.1 Evaluación en matriz de decisión
    API->>EMD: cruzarScoreVsMontoSolicitado()
    EMD->>MMD: ejecutarEvaluacionEnMatrizAutomatica()
    MMD-->>EMD: matriz y política de riesgo
    EMD->>EMD: contrastarContraPoliticaDeRiesgo()
    EMD->>EMD: generarDictamenAutomatico()
    EMD-->>API: dictamen (Aprobado / Rechazado / Verificación)
    API-->>UI: dictamen + explicabilidad
    UI-->>AC: recibirDictamenMatriz()

    Note over AC,BTC: CU-4.2 Realizar revisión manual / comité · F4.2 Gestión de comité de crédito
    opt «extend» dictamen = Verificación (zona gris) o monto alto
        AC->>UI: derivarARevisionManualComite()
        UI->>API: POST /api/v1/decisiones/{id}/comite
        API-)UI: notificar caso al comité
        UI-)CC: caso asignado
        CC->>UI: realizarRevisionManualComite()
        UI->>API: PUT /api/v1/decisiones/{id}/comite/fallo
        API->>RMC: analizarCasosEnZonaGris()
        RMC->>RMC: evaluarYEmitirFalloParaMontosAltos()
        RMC->>BRA: registrarRevisionManualComite()
        BRA-->>RMC: acta registrada
        RMC-->>API: fallo del comité (Aprobado / Rechazado)
        API->>API: actualizarDictamenFinal(fallo)
        API-->>UI: fallo del comité
        UI-->>AC: fallo confirmado
    end
    Note over API: Dictamen final = fallo del comité si hubo revisión o, si no, el dictamen de la matriz.<br/>«Verificación» nunca llega a CU-4.3 sin fallo del comité.

    Note over AC,BTC: CU-4.3 Definir condiciones crediticias · F4.3 Estructuración de condiciones comerciales
    alt dictamen final = Aprobado (matriz o comité)
        AC->>UI: definirCondicionesCrediticias()
        UI->>API: PUT /api/v1/decisiones/{id}/condiciones
        API->>DCC: asignarTasaDeInteresSegunRiesgo(categoría)
        DCC->>BTC: procesarDefinicionCondicionesCrediticias()
        BTC-->>DCC: tarifario vigente
        DCC->>DCC: definirPlazoYCupoAprobado()
        DCC->>DCC: establecerGarantiasRequeridas()
        DCC-->>API: tasa · plazo · cupo · garantías
        API-->>UI: condiciones confirmadas
        UI-->>AC: condiciones crediticias
    else dictamen final = Rechazado (matriz o comité)
        API-->>UI: notificar rechazo al solicitante
        UI-->>AC: rechazo registrado
    end
    Note over API: Condiciones aprobadas → habilitan SD-05 (CU-05)
```

<sub>Figura original del SAD v7: [fig-7.4-sd-04.png](<V7/img/fig-7.4-sd-04.png>)</sub>

#### SD-05: Formalización y Desembolso (CU-05)
Participan ClienteSolicitante, OficialOperaciones, InterfazOperaciones (Next.js / Flutter), CoreAPI, GestionAceptacionCliente, SistemaContratosBDGarantias, EjecucionDesembolsoCredito y CoreBancarioCuentasCartera. El oficial presenta al cliente las condiciones, el contrato y el pagaré, y el flujo se divide en un fragmento `alt` según la respuesta del cliente.
* **CU-5.1 Gestionar aceptación del cliente (F5.1), [cliente acepta]**: `POST /api/v1/formalizaciones`; GestionAceptacionCliente firma contrato y pagaré, constituye formalmente las garantías y las registra en el SistemaContratosBDGarantias; la aceptación registrada habilita el desembolso.
* **CU-5.2 Ejecutar desembolso del crédito (F5.2)**: el oficial autoriza el desembolso (`POST /api/v1/desembolsos`); EjecucionDesembolsoCredito acredita los fondos en la cuenta mediante el Core Bancario, recibe el comprobante, genera la tabla de amortización y responde `201 Created`; el cliente recibe los fondos y la tabla. El crédito activo en cartera habilita SD-06.
* **[cliente rechaza]**: `rechazarCondiciones()` → `PATCH /api/v1/solicitudes/{id}` con estado Desistida; la solicitud se cierra y termina el proceso.

**Figura 7.5.** SD-05: Etapa 5 — Formalización y desembolso

```mermaid
sequenceDiagram
    autonumber
    actor CLI as ClienteSolicitante
    actor OO as OficialOperaciones
    participant UI as «boundary»<br/>:InterfazOperaciones<br/>(Next.js / Flutter)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI)
    participant GAC as «entity»<br/>:GestionAceptacion<br/>Cliente
    actor SCG as «sistema externo»<br/>SistemaContratos<br/>BDGarantias
    participant EDC as «entity»<br/>:EjecucionDesembolso<br/>Credito
    actor CBC as «sistema externo»<br/>CoreBancario<br/>CuentasCartera

    Note over CLI,CBC: CU-5.1 Gestionar aceptación del cliente · F5.1 Instrumentación y formalización legal
    OO->>UI: presentarCondicionesYContrato(idSolicitud)
    UI-)CLI: contrato, pagaré y condiciones
    alt cliente acepta
        CLI->>UI: gestionarAceptacionDelCliente()
        UI->>API: POST /api/v1/formalizaciones
        API->>GAC: firmarContratoYPagare()
        GAC->>GAC: constituirFormalmenteGarantias()
        GAC->>SCG: registrarFirmaYConstitucionGarantias()
        SCG-->>GAC: contrato y garantías registrados
        GAC-->>API: aceptación registrada
        API-->>UI: habilita desembolso
        UI-->>OO: registrarAceptacionDelCliente()
        Note over CLI,CBC: CU-5.2 Ejecutar desembolso del crédito · F5.2 Liquidación y activación del crédito
        OO->>UI: autorizarDesembolsoDelCredito()
        UI->>API: POST /api/v1/desembolsos
        API->>EDC: acreditarFondosEnCuenta()
        EDC->>CBC: ejecutarAcreditacionYTablaDeAmortizacion()
        CBC-->>EDC: comprobante de acreditación
        EDC->>EDC: generarTablaDeAmortizacion()
        EDC-->>API: desembolso + tabla de amortización
        API-->>UI: 201 Created
        UI-)CLI: recibirFondosYTablaDeAmortizacion()
        Note over API: Crédito activo en cartera → habilita SD-06 (CU-06)
    else cliente rechaza
        CLI->>UI: rechazarCondiciones()
        UI->>API: PATCH /api/v1/solicitudes/{id} (Desistida)
        API-->>UI: solicitud desistida · fin del proceso
        UI-->>OO: solicitud cerrada
    end
```

<sub>Figura original del SAD v7: [fig-7.5-sd-05.png](<V7/img/fig-7.5-sd-05.png>)</sub>

#### SD-06: Seguimiento y Cobranza (CU-06)
Participan AnalistaCarteraRiesgos, GestorCobranza, InterfazCartera (Streamlit / Next.js), CoreAPI (FastAPI con scheduler), MonitoreoCarteraActiva, BDMonitoreoCarteraAlertas, EjecucionGestionCobranza, SistemaCobranzaClienteDeudor, CalculoProvisionesContables y SistemaContableBDProvisiones.
* **CU-6.1 Monitorear cartera activa (F6.1, automático)**: el scheduler ejecuta `dispararMonitoreoProgramado()` y, en un fragmento `loop [por cada crédito activo · cierre diario]`, calcula el score de comportamiento (`idCredito`), obtiene el comportamiento de pago, emite alertas tempranas de deterioro y las publica para la supervisión del analista de cartera.
* **CU-6.2 Ejecutar gestión de cobranza (F6.2)**: fragmento `opt [existen alertas de deterioro]`. El analista asigna los casos (`POST /api/v1/cobranzas`) y el gestor ejecuta la gestión (`PUT /api/v1/cobranzas/{id}`): cobranza preventiva y temprana y, en el `opt «extend» [la mora persiste sobre el umbral]`, cobranza judicial; el SistemaCobranzaClienteDeudor actualiza el estado de la cartera.
* **CU-6.3 Calcular provisiones contables (F6.3, automático)**: CalculoProvisionesContables estima los parámetros PD, LGD y EAD, calcula la pérdida esperada (PD × LGD × EAD), registra las provisiones en el SistemaContableBDProvisiones y la CoreAPI publica el reporte de provisiones al analista.

**Figura 7.6.** SD-06: Etapa 6 — Seguimiento y cobranza

```mermaid
sequenceDiagram
    autonumber
    actor ACR as AnalistaCartera<br/>Riesgos
    actor GC as GestorCobranza
    participant UI as «boundary»<br/>:InterfazCartera<br/>(Streamlit / Next.js)
    participant API as «control»<br/>:CoreAPI<br/>(FastAPI · scheduler)
    participant MCA as «entity»<br/>:MonitoreoCartera<br/>Activa
    participant BMA as «control»<br/>BDMonitoreoCartera<br/>Alertas (motor)
    participant EGC as «entity»<br/>:EjecucionGestion<br/>Cobranza
    actor SCD as «actor secundario»<br/>SistemaCobranza<br/>ClienteDeudor
    participant CPC as «entity»<br/>:CalculoProvisiones<br/>Contables
    actor SCP as «sistema externo»<br/>SistemaContable<br/>BDProvisiones

    Note over ACR,SCP: CU-6.1 Monitorear cartera activa (automático) · F6.1 Seguimiento comportamental de cartera
    API->>API: dispararMonitoreoProgramado()
    loop por cada crédito activo · cierre diario
        API->>MCA: ejecutarScoreDeComportamiento(idCredito)
        MCA->>BMA: ejecutarMonitoreoAutomaticoCartera()
        BMA-->>MCA: comportamiento de pago
        MCA->>MCA: emitirAlertasTempranasDeDeterioro()
        MCA-->>API: alertas de deterioro
    end
    API-)UI: publicar alertas
    UI-->>ACR: supervisarMonitoreoCarteraActiva()

    Note over ACR,SCP: CU-6.2 Ejecutar gestión de cobranza · F6.2 Estrategia de cobranza escalonada
    opt existen alertas de deterioro
        ACR->>UI: asignarCasosACobranza(alertas)
        UI->>API: POST /api/v1/cobranzas
        API-)UI: notificar casos asignados
        UI-)GC: casos asignados
        GC->>UI: ejecutarGestionDeCobranza()
        UI->>API: PUT /api/v1/cobranzas/{id}
        API->>EGC: ejecutarGestionDeCobranzaPreventiva()
        EGC->>EGC: ejecutarGestionDeCobranzaTemprana()
        opt «extend» la mora persiste sobre el umbral
            EGC->>EGC: ejecutarGestionDeCobranzaJudicial()
        end
        EGC->>SCD: procesarEjecucionGestionCobranza()
        SCD-->>EGC: estado actualizado de cartera
        EGC-->>API: resultado de cobranza
        API-->>UI: gestión registrada
        UI-->>GC: resultado de la gestión
    end

    Note over ACR,SCP: CU-6.3 Calcular provisiones contables (automático) · F6.3 Motor de cálculo de provisiones
    API->>CPC: estimarParametrosPD_LGD_EAD()
    CPC->>CPC: calcularPerdidaEsperada_PDxLGDxEAD()
    CPC->>SCP: calcularProvisionesAutomaticamente()
    SCP-->>CPC: provisiones registradas
    CPC-->>API: pérdida esperada
    API-)UI: publicar reporte de provisiones
    UI-->>ACR: recibirProvisionesContables()
```

<sub>Figura original del SAD v7: [fig-7.6-sd-06.png](<V7/img/fig-7.6-sd-06.png>)</sub>

### 7.3. Concurrencia, Sincronización y Control del Flujo
Los diagramas expresan la concurrencia y las decisiones en tiempo de ejecución mediante fragmentos combinados y eventos. La Tabla 7.2 reúne todos los puntos de control del flujo, con su condición de guarda y el efecto en la ejecución.

**Tabla 7.2.** Fragmentos combinados y eventos que controlan el flujo en tiempo de ejecución

| **Diagrama** | **Fragmento / mecanismo** | **Condición (guarda)** | **Comportamiento en ejecución** |
| :--- | :--- | :--- | :--- |
| SD-01 | `alt` | [consentimiento otorgado] / [sin consentimiento LOPDP] | Registra la solicitud (201 Created, habilita KYC) o responde 403 · consentimiento requerido. |
| SD-01 | `alt` | [identidad válida y sin coincidencias PLA/FT] / [identidad no válida o coincidencia en listas] | 200 OK y habilita la recolección documental, o 422 con la solicitud bloqueada y derivada a Cumplimiento. |
| SD-01 | `opt «extend»` | [existen respaldos o garantías] | Ejecuta `registrarRespaldosYGarantias()`. |
| SD-02 | `par` | [buró de crédito] ∥ [central de riesgos SB/SEPS] | Ambas consultas externas corren en paralelo; ConsultaDatosExternos espera las dos respuestas antes de devolver el `idConsultaExterna`. |
| SD-02 | `opt «extend»` | [existen valores faltantes] | Ejecuta `imputarValoresFaltantes()` antes de normalizar. |
| SD-02 → SD-03 | Evento «DatosConsolidados» | Datos consolidados persistidos | Dispara `iniciarEvaluacionAutomatica(idSolicitud)` sin intervención del analista. |
| SD-03 | `break` | [no supera filtros knock-out] | Dictamen Rechazado (filtro de política) y notificación; no se calcula capacidad de pago ni score. |
| SD-04 | `opt «extend»` | [dictamen = Verificación (zona gris) o monto alto] | Revisión manual por el comité; el fallo reemplaza al dictamen de la matriz. |
| SD-04 | `alt` | [dictamen final = Aprobado] / [dictamen final = Rechazado] | Define tasa, plazo, cupo y garantías, o notifica el rechazo al solicitante. |
| SD-05 | `alt` | [cliente acepta] / [cliente rechaza] | Formalización y desembolso, o solicitud Desistida y fin del proceso. |
| SD-06 | `loop` (scheduler) | [por cada crédito activo · cierre diario] | Score de comportamiento y alertas tempranas por crédito. |
| SD-06 | `opt` / `opt «extend»` | [existen alertas de deterioro] / [la mora persiste sobre el umbral] | Cobranza preventiva y temprana; escala a cobranza judicial si la mora persiste. |
| SD-00 | `opt` y `loop` | [dictamen = Verificación o monto alto] · [periódico: cierre diario / mensual] | Resumen de los fragmentos de comité (SD-04) y de monitoreo periódico (SD-06). |

### 7.4. Interfaces de la core-api Invocadas en los Flujos
La Web Trx (Angular) y la App del socio (React PWA) solo se comunican con `core-api`. La Tabla 7.3 lista los endpoints que implementa el prototipo en el orden del flujo de valor. Los de los diagramas SD-01 a SD-06 son los mismos que define el Word. Todos cuelgan de `/api/v1`, y el contrato completo está en `dev/pjl-credito/docs/openapi-v1.yaml`. Los roles se verifican en cada endpoint con `@PreAuthorize`, y `/api/v1/movil/**` exige el rol `SOCIO` y filtra por el socio del token.

**Tabla 7.3.** Endpoints REST de `core-api` (Groovy / Spring Boot) y su equivalente en el SAD

| **Método y recurso** | **CU / SD** | **Roles** | **Equivalente en el SAD** | **Propósito** |
| :--- | :--- | :--- | :--- | :--- |
| `POST /solicitudes` | CU-1.1 · SD-01 | ASESOR, ANALISTA, ADMIN | Igual | Registra la solicitud en agencia (formulario de 10 secciones) → 201 Created. |
| `POST /movil/solicitudes` | CU-1.1 · SD-01 | SOCIO | `POST /api/v1/solicitudes` | Solicitud desde la app, con la firma de la autorización LOPDP. |
| `POST /solicitudes/{id}/kyc` · `POST /movil/solicitudes/{id}/kyc` | CU-1.2 · SD-01 | ASESOR, ANALISTA, ADMIN · SOCIO | Igual | Cédula, nombres y fecha de nacimiento contra el Registro Civil, sin biometría (v7), y listas UAFE/OFAC/ONU → `tb_validacion_kyc`. |
| `POST /solicitudes/{id}/documentos` · `POST /movil/solicitudes/{id}/documentos` | CU-1.3 · SD-01 | ASESOR, ANALISTA, ADMIN · SOCIO | Igual | Carga al expediente digital de la nube privada, con hash SHA-256 → `tb_documento`. |
| `POST /solicitudes/{id}/datos-internos` | CU-2.1 · SD-02 | ANALISTA, ADMIN | Igual | Historial del socio en el core → `tb_datos_internos`; deja la solicitud en 2.2. |
| `POST /solicitudes/{id}/datos-externos` | CU-2.2, CU-2.3, CU-03 y CU-4.1 · SD-02, SD-03, SD-04 | ANALISTA, ADMIN | Igual (el SAD no expone endpoints para SD-03 ni para CU-4.1) | Buró y SB/SEPS con consentimiento, vector consolidado (`tb_feature_vector_local`), filtros, capacidad, modelo, segmentación y matriz → `tb_consulta_externa`, `tb_evaluacion`, `tb_decision`. |
| `POST /movil/solicitudes/{id}/envio` | CU-02, CU-03 y CU-4.1 | SOCIO | Sin endpoint en el SAD | El socio envía la solicitud: ejecuta los dos pasos anteriores en secuencia. |
| `POST /decisiones/{id}/comite` | CU-4.2 · SD-04 | ANALISTA, RIESGO, ADMIN | Igual | El analista deriva al comité un caso `SUJETO_VERIFICACION` (zona gris) o aprobado por un monto alto. |
| `PUT /decisiones/{id}/comite/fallo` | CU-4.2 · SD-04 | COMITE, ADMIN | Igual | Fallo del comité, con acta y votos → `tb_decision`. |
| `PUT /decisiones/{id}/condiciones` | CU-4.3 · SD-04 | ANALISTA, RIESGO, COMITE, ADMIN | Igual | Define tasa, plazo, cupo y garantía → `tb_condicion_credito`; la oferta pasa a 5.1. |
| `POST /movil/solicitudes/{id}/aceptacion` | CU-5.2 · SD-05 | SOCIO | Sin endpoint en el SAD (en SD-05 el socio firma en agencia) | El socio acepta la oferta desde la app. |
| `POST /formalizaciones` | CU-5.1 · CU-5.2 · SD-05 [cliente acepta] | OPERACIONES, ADMIN | Igual | La primera vez valida el expediente (CU-5.1: aprobación, ficha del socio en el core, declaraciones PEPS; 409 si hay inconsistencias). Registra la aceptación, el contrato, el pagaré y las garantías (CU-5.2) y habilita el desembolso. |
| `PATCH /solicitudes/{id}` · `PATCH /movil/solicitudes/{id}` | SD-05 [cliente rechaza] | ASESOR, ANALISTA, OPERACIONES, ADMIN · SOCIO | Igual | Marca la solicitud como `DESISTIDA` (cuerpo `{"estado":"DESISTIDA"}`); no se admite con el contrato firmado. |
| `POST /desembolsos` | CU-5.3 · SD-05 | OPERACIONES, ADMIN | Igual | Acredita en el core y genera la tabla de amortización con `PKG_CREDITO.DESEMBOLSAR` → 201 Created. |
| `GET /cartera` · `GET /cartera/{id}` · `POST /cartera/monitoreo` | CU-6.1 · SD-06 | Personal · CARTERA, RIESGO, ADMIN | Sin endpoint en el SAD (lo dispara el scheduler) | Cartera activa (`LST_CARTERA_ACTIVA`) y actualización de mora, categoría y alertas con `PKG_CREDITO.ACTUALIZAR_CARTERA`. El scheduler `Programador` lo ejecuta a diario a las 02:00. |
| `GET /alertas` · `POST /alertas/{id}/atencion` | CU-6.1 · CU-6.2 | Personal · COBRANZA, CARTERA, RIESGO, ADMIN | Sin endpoint en el SAD | Alertas tempranas y su atención → `tb_alerta_cartera`. |
| `POST /cobranzas` | CU-6.2 · SD-06 | CARTERA, ADMIN | Igual | Cartera asigna el caso a un gestor, con la alerta que lo origina → `tb_gestion_cobranza` (`ASIGNADA`). |
| `PUT /cobranzas/{id}` | CU-6.2 · SD-06 | COBRANZA, CARTERA, ADMIN | Igual | El gestor registra la acción y el resultado (`EJECUTADA`); una demanda pasa el crédito a judicial. |
| `GET /cobranzas/gestores` · `GET /cobranzas/visitas` | CU-6.2 | Personal | Sin endpoint en el SAD | Gestores activos y deudores con más de 90 días para visitar (`LST_MORA_4M`). |
| `POST /cartera/{id}/pagos` · `POST /movil/creditos/{id}/pagos` | CU-06 | OPERACIONES, CARTERA, COBRANZA, ADMIN · SOCIO | Sin endpoint en el SAD | Pago en ventanilla o desde la app (débito en el core) con `PKG_CREDITO.REGISTRAR_PAGO`. |
| `GET /provisiones` · `POST /provisiones/calculo` | CU-6.3 · SD-06 | Personal · CARTERA, RIESGO, ADMIN | Sin endpoint en el SAD (lo dispara el scheduler) | Pérdida esperada PD × LGD × EAD con `PKG_CREDITO.CALCULAR_PROVISIONES`; el scheduler la calcula a diario a las 02:30. |
| `GET /movil/consentimientos` · `POST /movil/consentimientos` · `POST /movil/consentimientos/{id}/revocacion` | LOPDP (GuardrailLOPDP) | SOCIO | Sin endpoint en el SAD | Consulta, firma y revocación de la autorización LOPDP. |

**Endpoints de soporte** (sin correspondencia en los diagramas de secuencia): `/auth/**` (ingreso, sesión y recuperación de clave), `/info/**` (productos, agencias, avisos y simulador, leídos de la nube privada), `GET /panel`, `GET /catalogos/etapas`, `GET /catalogos/productos`, `GET /core/socios/{cedula}`, `GET /solicitudes` (bandeja), `GET /solicitudes/{id}` (expediente), `GET /solicitudes/{id}/documentos/{idDocumento}/archivo`, y en la app `GET /movil/inicio`, `GET /movil/solicitudes`, `GET /movil/solicitudes/{id}` y `GET /movil/creditos/{id}`. Con el perfil `simulador`, `/sim/**` reemplaza al core bancario, a los servicios externos y a la nube privada.


---

## 8. VISTA DE IMPLEMENTACIÓN

> **Nota de adecuación.** Las secciones 8.1 a 8.5 describen la estructura objetivo del System-Monorepo (Word 1.2.0). La sección 8.6 indica dónde está cada capa en el repositorio y qué componente de plataforma existe hoy.

### 8.1. Visión General y Organización en System-Monorepo Estratificado
Para garantizar cohesión funcional, gobernabilidad técnica y despliegues seguros sin acoplamiento indebido con el núcleo bancario, el software se organiza mediante una estrategia de **System-Monorepo estratificado en 7 capas**: (1) Presentación, (2) Negocio, (3) Plataforma, (4) Infraestructura, (5) Datos, (6) Compartidos y (7) DevOps. Esta estructura articula los canales móviles (React Native) y web (Angular), el backend corporativo (Groovy), el consumo de APIs del Core Bancario (App Core) alojado en la Nube Privada de la cooperativa, el acceso desacoplado a la Base de Datos Oracle de Listas y la gestión centralizada de Web Services (WS) sobre la Nube Privada IaaS bajo el patrón **Enterprise Application Integration (EAI)**. Dado que la cooperativa opera exclusivamente con persistencia relacional (Oracle) y no maneja una base de datos no relacional (NoSQL), el componente de caché en memoria (Redis) se contempla estrictamente como un **módulo opcional de evolución**.

### 8.2. Análisis de las 7 Capas del System-Monorepo: Componentes, Artefactos Físicos y Responsabilidades
Cada capa del System-Monorepo agrupa componentes con responsabilidades arquitectónicas específicas y produce artefactos físicos independientes que se ensamblan y despliegan de forma controlada dentro de la Nube Privada IaaS de la cooperativa:

| **Capa del System-Monorepo** | **Componentes Lógicos y Tecnológicos** | **Artefactos Físicos Generados** | **Responsabilidad Arquitectónica** |
| :--- | :--- | :--- | :--- |
| **1. Presentación**<br>(`/apps`) | • App Móvil Socios (React Native)<br>• Portal Web SPA (Angular)<br>• Guards RBAC e Interceptores JWT | • Paquetes nativos `.apk` (Android) y `.ipa` (iOS)<br>• Bundle estático SPA Angular (`dist/`: HTML, JS, CSS)<br>• Módulos lazy-loaded por etapa (CU-01..CU-06) | Capturar solicitudes, presentar resultados de score/dictamen, gestionar bandeja de comité y cobranza, y consumir exclusivamente WS estandarizados en HTTPS/JSON sin contener lógica transaccional crítica. |
| **2. Negocio**<br>(`/services`) | • Backend Principal en Groovy (Controladores REST, Servicios, DTOs)<br>• Motor ML Scoring & RAG (Python: XGBoost/Scikit-Learn)<br>• Orquestador BPMN (6 Etapas) | • Artefactos ejecutables `.jar` / `.war` (JVM Groovy)<br>• Imágenes OCI/Docker del motor ML Scoring<br>• Definiciones `.bpmn` de flujos de aprobación y cobranza | Implementar las reglas crediticias, filtros knock-out, capacidad de pago, validación de DTOs, cálculo de PD/Score (0–1000) con explicabilidad RAG, y orquestar las 6 etapas del flujo de valor. |
| **3. Plataforma**<br>(`/platform`) | • Reverse Proxy / Balanceador (WAF)<br>• Identity Server (SSO, SAML2/OAuth2/JWT + LDAP/AD en Nube Privada)<br>• API Manager (WS IaaS) y Guardrail LOPDP<br>• ESB (App Core, Buró AVAL, Reg. Civil, PLA/FT) y Message Queue | • Políticas XML/YAML de API Manager y WAF<br>• Configuraciones de Realms/Roles SSO e Integración LDAP<br>• Flujos de mediación ESB y tópicos/colas de mensajería | Proveer seguridad transversal (autenticación, RBAC, cifrado y consentimiento LOPDP), gobierno de Web Services (WS), mediación de protocolos hacia las APIs del Core Bancario (App Core) y desacoplamiento asíncrono. |
| **4. Infraestructura**<br>(`/infra`) | • Nube Privada IaaS (Nodos, Subredes y Servicios Cooperativa)<br>• Orquestación de Contenedores<br>• Agentes de Monitoreo (Monitoring System) y Log Storage | • Manifiestos Dockerfiles, Docker Compose / Kubernetes YAML<br>• Plantillas IaC (Terraform/Ansible para Nube Privada IaaS)<br>• Configuraciones de agentes APM y recolectores de logs | Aprovisionar, aislar y escalar horizontalmente los entornos de ejecución de los WS en la Nube Privada IaaS, asegurando alta disponibilidad, segmentación de red privada y trazabilidad operativa. |
| **5. Datos**<br>(`/database`) | • Base de Datos Oracle de Listas (Persistencia Relacional Principal)<br>• Cache Server Redis [Opcional — sin BD NoSQL actual en PJL]<br>• Repositorio BI / Reporting y Auditoría LOPDP | • Scripts DDL/DML `.sql` de Listas Oracle (`LST_SOCIOS`, `LST_CARTERA_ACTIVA`, `LST_MORA_4M`)<br>• Modelos de reportes diarios y previsiones (PD×LGD×EAD)<br>• Esquemas opcionales de caché Redis | Garantizar persistencia relacional íntegra y acceso desacoplado de Web y Móvil a Oracle mediante Listas SQL controladas (protegiendo el Core Bancario) y cumplimiento auditable de la LOPDP. Redis queda opcional sin imponer dependencia NoSQL. |
| **6. Compartidos**<br>(`/shared`) | • Contratos OpenAPI / WS<br>• DTOs Transversales y Entidades de Seguridad<br>• Utilidades de Cifrado, Validación y Manejo de Errores | • Biblioteca JVM `shared-core-security.jar` (Groovy/Java)<br>• Paquete NPM interno `@pjl/shared-contracts` (TypeScript para Angular y React Native)<br>• Especificaciones `openapi-v1.yaml` | Evitar duplicación de código y divergencia de contratos entre Presentación, Negocio y Plataforma, centralizando DTOs, entidades de seguridad (Usuario, Rol, ConsentimientoLOPDP) y códigos de error. |
| **7. DevOps**<br>(`/.github` & `/devops`) | • Pipelines CI/CD DevSecOps<br>• Análisis Estático (SonarQube) y Pruebas Automatizadas<br>• Registro de Artefactos y Despliegue en Nube Privada IaaS | • Workflows YAML (`.github/workflows/ci-cd.yml`)<br>• Reportes de calidad/seguridad (SAST/DAST, cobertura)<br>• Scripts de release y rollback automatizado a IaaS | Automatizar compilación, pruebas unitarias/integración, verificación de reglas de seguridad/LOPDP y promoción controlada de artefactos físicos hacia los entornos de QA y producción en la Nube Privada IaaS. |

### 8.3. Diagrama de Componentes de Desarrollo e Interpretación (Arquitectura EAI)
El siguiente diagrama representa la interacción estática y de integración entre los componentes del System-Monorepo bajo el patrón Enterprise Application Integration (EAI), ubicando tanto los servicios base de la cooperativa (LDAP/AD, Core Bancario App Core y Fuentes Externas) como la gestión de Web Services (WS) dentro de la Nube Privada IaaS, conectando la persistencia principal a la Base de Datos Oracle de Listas y delimitando con borde punteado el componente opcional de caché (Redis):

**Figura 8.1** — Diagrama de Componentes de Desarrollo bajo Arquitectura EAI y System-Monorepo (Nube Privada IaaS Cooperativa PJL, Oracle DB de Listas y Cache Redis Opcional).

```mermaid
---
title: "VISTA DE IMPLEMENTACIÓN (MODELO 4+1 & EAI) — COOPERATIVA PADRE JULIÁN LORENTE (NUBE PRIVADA IaaS)"
config:
  layout: dagre
  look: classic
  flowchart:
    curve: linear
    nodeSpacing: 30
    rankSpacing: 45
    padding: 12
    wrappingWidth: 600
---
flowchart TB
  %% Colores como en la figura original: rojo = firewall/perímetro, ámbar = seguridad y autenticación,
  %% verde = servicios (presentación y negocio), azul = almacenamiento (Oracle de Listas), punteado = opcional (NoSQL).
  classDef fw fill:#fef2f2,stroke:#dc2626,color:#111
  classDef sec fill:#fefce8,stroke:#d97706,color:#111
  classDef svc fill:#f0fdf4,stroke:#15803d,color:#111
  classDef data fill:#eff6ff,stroke:#0369a1,color:#111
  classDef opt fill:#f8fafc,stroke:#0369a1,stroke-dasharray:5 4,color:#111
  classDef ext fill:#ffffff,stroke:#475569,color:#111
  UW["<b>Usuarios Web</b><br/>(Socios / Analistas — Angular)"]:::ext
  AM["<b>App Móvil Socios</b><br/>(React Native)"]:::ext
  PE["<b>Partners &amp; Servicios Externos</b><br/>(Buró AVAL · Reg. Civil · SB/SEPS)"]:::ext
  subgraph NPC["<i>Nube Privada / Cooperativa</i>"]
    direction TB
    LDAP["<b>LDAP / Active Directory</b><br/>Directorio de Usuarios y Roles<br/>(Nube Privada)"]:::ext
    CORE["<b>Core Bancario (App Core)</b><br/>APIs REST / WS Propietarios<br/>Cuentas · Cartera · Créditos"]:::ext
    FEX["<b>Fuentes Externas &amp;<br/>Sistemas Legados</b><br/>AVAL · SB/SEPS · Reg. Civil"]:::data
  end
  subgraph IAAS["<i>Nube Privada IaaS — Gestión de Web Services (WS) y Contenedores</i>"]
    direction TB
    RP["<b>Reverse Proxy / Balanceador de Carga</b><br/>(Firewall Perimetral TLS / WAF)"]:::fw
    IDS["<b>Identity Server (Seguridad)</b><br/>SSO · SAML2 / OAuth2 / JWT<br/>Políticas RBAC &amp; LOPDP"]:::sec
    SPA["<b>Front-end / Single Page App (Capa de Presentación)</b><br/>Web SPA: Angular · App Móvil: React Native<br/>Vistas · Módulos · Interceptores · DTOs Cliente"]:::svc
    APIM["<b>API Manager (WS en Nube Privada IaaS)</b><br/>Autenticación · Autorización · Caching · Rate Limit · Guardrail LOPDP"]:::sec
    subgraph NEG["Capa de Negocio y Orquestación (Servicios / Microservicios)"]
      direction TB
      ESB["<b>ESB / Integración</b><br/>Adaptadores App Core<br/>Buró AVAL · PLA/FT"]:::svc
      BE["<b>Backend Groovy &amp; Microservicio Scoring IA</b><br/>Groovy (Controladores · Servicios · DTOs · Seguridad)<br/>+ Motor ML Scoring Python (XGBoost / Explicabilidad RAG)"]:::svc
      BPS["<b>Business Process Server</b><br/>Orquestación 6 Etapas<br/>(CU-01 a CU-06 · Cobranza)"]:::svc
      MQ["<b>Message Queue</b><br/>Mensajería Asíncrona — Eventos «DatosConsolidados»,<br/>Notificaciones Cobranza, Protección de Carga"]:::data
    end
    DS["<b>Data Stores — Base de Datos Oracle (Listas)</b><br/>Base de Datos relacional de Listas para Web y Móvil<br/>(Socios · Solicitudes · Cartera · Auditoría LOPDP)"]:::data
    CACHE["<b>Cache Server (Redis — Opcional)</b><br/>Componente opcional<br/>(Sin BD NoSQL en PJL)<br/>Caché / Baja Latencia"]:::opt
    BI["<b>BI / Reporting</b><br/>Reportes Diarios de Cartera<br/>Previsiones PD × LGD × EAD<br/>Panel Analistas"]:::data
  end
  subgraph OPS["<i>Operación y Auditoría</i>"]
    direction TB
    MON["<b>Monitoring System</b><br/>Agentes APM<br/>Métricas WS IaaS<br/>Salud de Servicios"]:::ext
    LOG["<b>Log Storage<br/>Audit &amp; Analytics</b><br/>Logs Centralizados<br/>Trazabilidad Dictamen<br/>Auditoría LOPDP"]:::data
  end
  UW --> RP
  AM --> RP
  PE <--> RP
  RP --> IDS
  RP --> SPA
  IDS <-->|SSO / JWT| SPA
  LDAP <--> IDS
  APIM --> IDS
  SPA <--> APIM
  RP <-->|RESTful / WS| APIM
  CORE <-->|REST APIs| APIM
  CORE <-->|App Core| ESB
  APIM <--> ESB
  APIM <--> BE
  APIM <--> BPS
  ESB <--> MQ
  BE <--> MQ
  BPS <--> MQ
  MQ <-->|Listas SQL| DS
  MQ -.->|Opcional| CACHE
  MQ <--> BI
  FEX <-->|ETL / Listas| DS
  IAAS -->|Agentes| MON
  IAAS -->|Logs| LOG
  linkStyle 0,1,2,3,4 stroke:#dc2626,stroke-width:1.5px
  linkStyle 5,6,7,9 stroke:#d97706,stroke-width:1.5px
  linkStyle 8,12,13,14 stroke:#15803d,stroke-width:1.5px
  linkStyle 10,11 stroke:#475569,stroke-width:1.5px
  linkStyle 15,16,17,18,19,20,21 stroke:#0369a1,stroke-width:1.5px
  linkStyle 22,23 stroke:#475569,stroke-width:1.5px
  style NPC fill:#f8fafc,stroke:#1d4ed8,stroke-dasharray:6 4
  style IAAS fill:#eff6ff,stroke:#1d4ed8
  style NEG fill:transparent,stroke:#64748b,stroke-dasharray:6 4
  style OPS fill:#f8fafc,stroke:#64748b,stroke-dasharray:6 4
```

<sub>Figura original del SAD v7: [fig-8.1-componentes-eai.png](<V7/img/fig-8.1-componentes-eai.png>)</sub>

**Interpretación del Flujo de Interacción en el Diagrama de Componentes**
1. **Perímetro, Seguridad y Acceso de Clientes (Rojo y Amarillo)**: Toda solicitud proveniente de Usuarios Web (Angular), App Móvil (React Native) o socios externos (Buró AVAL, Registro Civil, SB/SEPS) atraviesa el Reverse Proxy / Balanceador. Las sesiones humanas se autentican vía SSO/JWT en el Identity Server (respaldado por el directorio LDAP/AD en la Nube Privada de la cooperativa) y cada llamada a Web Services (WS) es validada, autorizada y auditada en el API Manager.
2. **Procesamiento de Negocio, Integración App Core y Desacoplamiento (Verde y Azul)**: Desde el API Manager, el tráfico ingresa a la capa de servicios donde el Backend Groovy ejecuta controladores, validaciones de DTOs y lógica crediticia; el ESB media hacia las APIs del Core Bancario (App Core) en la Nube Privada de la cooperativa y hacia servicios externos; el Business Process Server coordina las 6 etapas; el microservicio Python calcula el score y la explicación RAG; y el Message Queue absorbe picos de carga mediante eventos asíncronos (notificaciones de cobranza y disparo automático de evaluación).
3. **Persistencia Relacional en Oracle de Listas, Caché Opcional y Observabilidad (Azul y Zona Derecha)**: Los servicios Web y Móvil consultan la Base de Datos Oracle de Listas (alimentada mediante flujos ETL y el Core) y nutren el módulo de BI/Reporting (previsiones PD×LGD×EAD). El Cache Server (Redis) aparece explicitado con línea discontinua como componente opcional, dado que la cooperativa no gestiona actualmente bases de datos NoSQL. En paralelo, agentes APM reportan métricas al Monitoring System y los eventos críticos se registran en Log Storage para auditoría LOPDP.

### 8.4. Principales Componentes de la Arquitectura EAI y sus Funciones
En correspondencia con el modelo de referencia Enterprise Application Integration (EAI) y el stack real de la Cooperativa Padre Julián Lorente, la siguiente tabla resume los componentes principales y su función específica:

| **Componente Principal** | **Capa del Monorepo** | **Función en la Arquitectura de la Cooperativa (PJL)** |
| :--- | :--- | :--- |
| **Reverse Proxy / Balancer** | 4. Infraestructura / 3. Plataforma (Firewall) | Actúa como firewall perimetral primario que restringe el acceso desde Internet e intranet hacia la subred privada IaaS donde reside el middleware. Provee balanceo de carga entre instancias de Web Services (WS) y componentes legados no contenerizados. |
| **Identity Server** | 3. Plataforma (Seguridad) | Implementa el inicio de sesión único (SSO / SAML2 / OAuth2 / JWT). Gestiona políticas de acceso, integra el directorio de usuarios (LDAP / Active Directory en la Nube Privada de la cooperativa) y aplica control de acceso basado en roles (RBAC). |
| **Front-end / Single Page App (Angular & React Native)** | 1. Presentación | Ofrece las interfaces desacopladas para la cooperativa: Portal Web SPA en Angular (gestión interna, comité y cobranza) y App Móvil en React Native (socios). Consumen únicamente APIs/WS estandarizados en HTTPS/JSON. |
| **API Manager (WS en Nube Privada IaaS)** | 3. Plataforma (Seguridad / Gobierno WS) | Autentica y autoriza cada solicitud de API desde cualquier cliente o dispositivo. Centraliza el registro de auditoría (LOPDP), el ciclo de vida, documentación y mocking de los Web Services (WS), caché de nivel API y estandarización de protocolos a HTTPS/JSON. |
| **Services / Microservices (Backend Groovy + ML Scoring)** | 2. Negocio | Alojados en contenedores aislados sobre la Nube Privada IaaS con escalamiento horizontal independiente. Incluye el Backend en Groovy (controladores, servicios, DTOs y entidades de seguridad) y el motor Python de scoring XGBoost y explicabilidad RAG. |
| **ESB & Conectores App Core** | 3. Plataforma / 2. Negocio | Bus de servicios empresariales que integra y transforma protocolos entre los microservicios de la nube IaaS, las APIs del Core Bancario (App Core en Nube Privada) y servicios externos (Buró AVAL, Registro Civil, listas PLA/FT y SB/SEPS). |
| **Business Process Server (BPMN)** | 2. Negocio (Orquestación) | Orquesta de extremo a extremo las 6 etapas del flujo de valor crediticio (Solicitud, Consolidación, Score, Decisión/Comité, Formalización/Desembolso y Seguimiento/Cobranza), coordinando pasos automáticos y tareas humanas. |
| **Message Queue** | 3. Plataforma (Mensajería) | Provee transporte asíncrono con entrega garantizada de mensajes (eventos «DatosConsolidados», notificaciones de cobranza y sinergia con el proyecto Chatbot PJL), protegiendo al Core Bancario y a los servicios externos frente a sobrecargas. |
| **Data Stores (Base de Datos Oracle de Listas)** | 5. Datos (Persistencia Relacional) | Persistencia corporativa principal sobre Base de Datos Oracle de Listas conectada a Web (Angular) y Móvil (React Native), aislando las tablas transaccionales del Core Bancario y soportando flujos ETL. |
| **Cache Server (Redis — Opcional)** | 5. Datos (Opcional / Sin NoSQL) | Componente opcional propuesto para aceleración de lecturas frecuentes o Feature Store en memoria. No es obligatorio para el despliegue inicial, ya que la cooperativa no opera actualmente una base de datos no relacional (NoSQL) y resuelve las consultas sobre Oracle de Listas. |
| **BI / Reporting, Monitoring & Log Storage** | 5. Datos / 4. Infraestructura | Genera reportes diarios de cartera y previsiones (PD × LGD × EAD), supervisa la salud de los WS en la Nube Privada IaaS mediante agentes (Monitoring System) y preserva trazabilidad auditable y consentimientos LOPDP (Log Storage). |

### 8.5. Relación de la Vista de Implementación con las Demás Vistas del Modelo 4+1 (Trazabilidad)
Dentro del modelo 4+1 de Kruchten, la Vista de Implementación (Desarrollo) materializa en módulos, paquetes y artefactos físicos las decisiones definidas en las vistas de Escenarios, Lógica y Procesos, y entrega los componentes desplegables que consume la Vista Física sobre la Nube Privada de la cooperativa:

| **Vista del Modelo 4+1** | **Elementos y Decisiones que Aporta** | **Materialización en la Vista de Implementación (System-Monorepo)** |
| :--- | :--- | :--- |
| **Vista de Escenarios (+1)**<br>Casos de Uso (CU-01 a CU-06) y Mapa de Capacidades | Define las 6 etapas del flujo de valor crediticio (Solicitud, Consolidación, Score AVAL/ML, Decisión, Formalización y Seguimiento/Cobranza con notificaciones y renovaciones). | Cada caso de uso se implementa como un módulo funcional dedicado en `/apps/web` (Angular), pantallas en `/apps/mobile` (React Native) y servicios/controladores en `/services/backend-groovy`, orquestados en `/services/orchestration-bpmn`. |
| **Vista Lógica**<br>Diagrama de Clases (DC-01..06) y Robustez (DR/ECB-01..06) | Establece los objetos Borde («boundary»), Control («control»), Entidad («entity»), Interfaces («interface») y Adaptadores del dominio crediticio. | Los «boundary» se materializan en `/apps` (Angular/React) y `/platform/api-manager-ws`; los «control» en controladores/servicios de `/services/backend-groovy` y `/services/ml-scoring-engine`; las «entity» en `/shared/common-dtos-utils` y `/database/oracle-listas`; y los adaptadores en `/platform/esb-integrations`. |
| **Vista de Procesos**<br>Diagramas de Secuencia (SD-00 a SD-06) | Describe la interacción temporal, llamadas REST/WS (POST/PUT/PATCH), validaciones LOPDP, consultas paralelas (`par`), cortes knock-out (`break`) y cierres periódicos (`loop`). | Las llamadas síncronas se implementan mediante endpoints REST en `/services/backend-groovy` gobernados por `/platform/api-manager-ws`; las validaciones de privacidad en Guardrail LOPDP (`/platform` y `/shared/security-entities`); y los eventos asíncronos/cierres diarios en `/platform/message-queue` y schedulers del backend. |
| **Vista Física (Despliegue)**<br>Topología en Nube Privada IaaS | Determina los nodos virtuales y segmentos de red dentro de la Nube Privada de la cooperativa donde se ejecutan App Core, LDAP/AD, Base de Datos Oracle de Listas y los Web Services (WS). | Los artefactos físicos construidos en `/devops` (`.jar` Groovy, contenedores ML, bundles SPA Angular, `.apk`/`.ipa` React Native, manifiestos `/infra/containers` y scripts `/database/oracle-listas`) se despliegan en los segmentos de la Nube Privada IaaS (manteniendo Redis como opción no obligatoria). |


### 8.6. Correspondencia con el Prototipo UAT (`dev/pjl-credito`)
El prototipo no usa las carpetas `/apps`, `/services`, `/platform`, `/infra`, `/database` y `/shared`. Las rutas son relativas a `dev/pjl-credito/`, salvo las de DevOps, que están en la raíz del repositorio.

**Tabla 8.6.** Capa del System-Monorepo → ruta real

| **Capa (Word)** | **Ruta real** | **Estado** |
| :--- | :--- | :--- |
| 1. Presentación (`/apps`) | `web-trx` (Web Trx, Angular) · `app-socio` (App del socio, React PWA) | Implementado (sin app nativa) |
| 2. Negocio (`/services`) | `core-api`: `frontera/` (REST), `control/` (servicios, `MotorScoring` y `MotorNanocredito`), `entidad/` (repositorios), `integracion/` (clientes del core, externos, nube privada y `ScoringMlCliente`), `simulador/`, `config/` · `scoring-ml`: Motor ML Scoring & RAG (Python, XGBoost, scikit-learn, FastAPI) | Implementado |
| 3. Plataforma (`/platform`) | No existe. Lo que hay: `nginx.conf` de cada app y la seguridad de `core-api` (`config/SeguridadConfig.groovy`) | Objetivo |
| 4. Infraestructura (`/infra`) | `deployments/docker-compose/`, `deployments/configs/`, el `Dockerfile` de cada pieza, `Makefile` y `mise.toml` | Implementado, parcial |
| 5. Datos (`/database`) | `database/01_esquema.sql` a `05_datos_prueba.sql` y `database/migraciones/` | Implementado |
| 6. Compartidos (`/shared`) | `shared/contracts`: `@pjl/shared-contracts`, generado por `scripts/generar_contratos.py` junto con `docs/openapi-v1.yaml` · `shared/core-security`: `shared-core-security.jar` | Implementado |
| 7. DevOps (`/.github` y `/devops`) | `.github/` y `devops/` en la raíz del repositorio; pruebas en `tests/` y scripts en `scripts/` | Implementado |

**Tabla 8.7.** Componentes de la arquitectura EAI (sección 8.4) en el prototipo

| **Componente (Word)** | **Estado** | **Quién cumple hoy su función** |
| :--- | :--- | :--- |
| Reverse Proxy / Balancer con WAF | Implementado, parcial | nginx de cada app (`:8081`, `:8082`): sirve la SPA, hace proxy de `/api` y añade CSP, `X-Frame-Options`, `nosniff` y `Referrer-Policy`. Sin WAF ni balanceo. |
| Identity Server (SSO, LDAP/AD) | Objetivo | `core-api` emite y valida JWT RS256 (`AutenticacionServicio`, `SeguridadConfig`); las cuentas están en `tb_usuario`. Otro servicio puede validar los tokens solo con la clave pública. |
| API Manager y Guardrail LOPDP | Objetivo (API Manager) · Implementado (LOPDP) | `core-api`: roles por endpoint, CORS restringido y errores uniformes (`ManejoErrores`). El consentimiento LOPDP lo exigen `core-api` y la FK de Oracle. |
| ESB y conectores App Core | Objetivo | Clientes REST directos en `integracion/` (`CoreBancarioCliente`, `ServiciosExternosCliente`, `NubePrivadaCliente`), con timeouts de 3 s y 8 s y errores traducidos. |
| Message Queue | Objetivo | Llamadas síncronas. El evento «DatosConsolidados» se reemplaza por la llamada `POST …/datos-externos`, que consolida el vector y encadena SD-03 y CU-4.1. |
| Business Process Server (BPMN) | Objetivo | `PKG_CREDITO.AVANZAR_ETAPA` registra cada transición en `tb_historial_solicitud`; el scheduler `Programador` de `core-api` ejecuta a diario el monitoreo (02:00) y las provisiones (02:30) de SD-06. |
| Services (Backend Groovy + ML Scoring) | Implementado | `core-api` (Groovy) con `MotorScoring.groovy` (KISS GLM v15) y `MotorNanocredito.groovy`; `scoring-ml` (Python, FastAPI, XGBoost y scikit-learn) con `POST /v1/pd` y `POST /v1/explicacion` (RAG). Respaldo: si `scoring-ml` no responde en 3 s, el GLM v15. |
| Data Stores (Oracle de Listas) | Implementado | Oracle, esquema `SCORE_PJL`; las «Listas SQL controladas» son las vistas `V_*` y `LST_*` (sección 10). |
| Cache Server (Redis) | Objetivo, opcional | No se usa. `/info/**` guarda en memoria lo que lee de la nube privada. |
| BI / Reporting, Monitoring y Log Storage | Implementado, parcial | Vistas `V_KPI_ETAPAS`, `V_INDICADORES` y `V_PROVISIONES_RESUMEN` para el panel; `/actuator/health`; bitácora en `tb_auditoria`. APM y Log Storage: Objetivo. |
| Contratos OpenAPI y bibliotecas compartidas | Implementado, parcial | `docs/openapi-v1.yaml` y los tipos de `@pjl/shared-contracts` que usan las dos apps; `ContratoOpenApiTest` los compara con los controladores. La biblioteca `shared-core-security.jar` (`shared/core-security`) la usa `core-api`. |

---


## 9. VISTA DE DESPLIEGUE

> **Nota de adecuación.** Las secciones 9.1 a 9.3 son la **topología objetivo** del Word (1.5.0). La sección 9.4 describe la **topología del prototipo UAT**, que corre hoy con Docker Compose.

### 9.1. Visión General
La Vista de Despliegue (Física) describe la distribución de los artefactos de software definidos en la Vista de Implementación (Sección 8) sobre los nodos físicos, entornos virtualizados y contenedores de la Nube Privada IaaS de la Cooperativa de Ahorro y Crédito Padre Julián Lorente Ltda. Esta topología consolida el stack tecnológico oficialmente adaptado con la cooperativa, priorizando el aislamiento de red, el cumplimiento de la Ley Orgánica de Protección de Datos Personales (LOPDP) y la protección operativa del Core Bancario.

* **Segmentación de red en tres zonas**: Subred DMZ (NGINX Reverse Proxy/WAF, API Manager y servicio de identidad), Subred Privada de Aplicación (contenedores Docker para el backend Groovy/JVM, Motor de Scoring ML, Orquestador BPMN, ESB y Message Queue) y Subred Privada de Datos (Oracle Database y sistemas existentes de la cooperativa).
* **Despliegue contenerizado e Infraestructura como Código**: Los servicios de negocio y plataforma se empaquetan como imágenes OCI/Docker orquestadas mediante Docker Compose / Kubernetes sobre máquinas virtuales de la Nube Privada IaaS, aprovisionadas con Terraform y Ansible.
* **Persistencia relacional Oracle sin NoSQL obligatorio**: Toda la operación transaccional, auditoría LOPDP y analítica diaria se centraliza en la Base de Datos Oracle de Listas (tablas LST_SOCIOS, LST_CARTERA_ACTIVA, LST_MORA_4M y paquete PL/SQL PKG_CREDITO), evitando consultas directas sobre el Core Bancario. El nodo Cache Server (Redis) se representa con borde punteado como evolución opcional, dado que la cooperativa no maneja bases de datos NoSQL actualmente.
* **Integración externa segura**: Las consultas hacia el Buró AVAL, Central de Riesgos (SB/SEPS), Registro Civil / Biometría y Listas UAFE / PLA-FT se canalizan exclusivamente a través del ESB mediante túneles VPN cifrados con TLS 1.3.

### 9.2. Diagrama de Despliegue Físico (Nodos y Nube Privada IaaS)
La Figura 9.1 ilustra el diagrama UML de despliegue físico del sistema, detallando los dispositivos cliente, los nodos de ejecución en la Nube Privada IaaS, los artefactos desplegados en cada nodo, los sistemas heredados de la cooperativa (Core Bancario App Core y LDAP/Active Directory), la capa de observabilidad y los enlaces seguros hacia servicios externos.

![Figura 9.1 — Despliegue físico sobre la Nube Privada IaaS](<V7/img/fig-9.1-despliegue-fisico.png>)

**Figura 9.1.** Diagrama UML de Despliegue Físico del Sistema de Evaluación y Scoring Crediticio sobre la Nube Privada IaaS de la Cooperativa Padre Julián Lorente Ltda.

**Tabla 9.1.** Catálogo de Nodos Físicos/Virtuales, Entornos de Ejecución y Artefactos Desplegados.

| **Zona / Red** | **Nodo / Entorno de Ejecución** | **Artefactos Desplegados** | **Responsabilidad Principal** |
| :--- | :--- | :--- | :--- |
| Clientes (Intranet / Internet) | Estaciones de Trabajo y Dispositivos Móviles | dist/ Angular SPA (HTML5/TS/CSS); app-socios.apk / .ipa / React PWA | Interfaz operativa (CU-01 a CU-06) para personal interno y autoservicio para socios sin lógica crítica local. |
| Subred DMZ (Nube Privada IaaS) | Nodo Perimetral NGINX Reverse Proxy / WAF | nginx.conf, certificados TLS 1.3, reglas OWASP WAF, estáticos Angular | Terminación TLS 1.3, balanceo de carga, protección perimetral y entrega del portal SPA. |
| Subred DMZ (Nube Privada IaaS) | API Manager (WS) + Identity Server (Docker) | gateway-policies.yaml, emisor JWT/SAML2/OAuth2 | Autenticación SSO federada con LDAP/AD, RBAC, rate-limiting y validación obligatoria de consentimiento LOPDP. |
| Subred Privada Aplicación (Docker) | Backend Principal (Groovy / Spring Boot JVM) | credit-scoring-core.jar (.war), controladores REST, servicios BCE | Reglas crediticias, filtros knock-out, capacidad de pago, cálculo de provisiones y orquestación de Buró AVAL. |
| Subred Privada Aplicación (Docker) | Motor Scoring ML & Orquestador BPMN (OCI) | scoring-engine:oci, workflow-credito.bpmn (6 etapas) | Scoring predictivo explicable (integrado con Score Buró AVAL) y control de estados de la cadena de valor. |
| Subred Privada Aplicación (Docker) | ESB / Integración & Message Queue (EAI) | esb-mediador:oci, message-broker:oci | Mediación hacia Core Bancario y servicios externos (AVAL, SB/SEPS, Reg. Civil, UAFE); eventos «DatosConsolidados». |
| Subred Privada de Datos | Servidor Oracle Database (BD de Listas) | Esquema SCORE_PJL, PKG_CREDITO (PL/SQL), tablas LST_* y vistas V_* | Persistencia relacional principal, auditoría LOPDP y cálculo PD×LGD×EAD aislando al Core Bancario. |
| Subred Privada de Datos | Core Bancario (App Core) & LDAP/AD | APIs Core Bancario, Directorio Activo corporativo | Registro oficial de socios/desembolsos (vía ESB) y directorio maestro de usuarios internos (LDAPS). |
| Subred Privada de Datos (Opcional) | Cache Server — Redis (Evolución Futura) | redis-cache:oci (deshabilitado en v1.5) | Componente opcional reservado para caché de alta demanda; la cooperativa no opera bases NoSQL actualmente. |
| Observabilidad y Analítica | Monitoring APM, Log Storage & Motor BI | Agentes APM, repositorio inmutable de logs LOPDP, vistas BI | Telemetría de nodos JVM/Oracle, trazabilidad normativa de decisiones y reportes ejecutivos de cartera. |

### 9.3. Topologías de Despliegue por Canal (Web y Móvil)
Ambos canales de atención —Portal Web interno en Angular y App Móvil para socios en React Native / PWA— convergen sobre la misma arquitectura física de cuatro niveles en la Nube Privada IaaS. Esto garantiza coherencia en las reglas de negocio, reutilización de los servicios Groovy/JVM y aislamiento estricto de la Base de Datos Oracle y el Core Bancario (Figura 9.2).

![Figura 9.2 — Topologías de cuatro niveles por canal](<V7/img/fig-9.2-topologias-canal.png>)

**Figura 9.2.** Topologías Físicas de Cuatro Niveles para el Canal Web (Angular SPA) y Canal Móvil (React Native / PWA) sobre la infraestructura de la Cooperativa.

**Tabla 9.2.** Matriz de Comunicación, Protocolos, Puertos y Controles de Seguridad entre Nodos.

| **Origen** | **Destino** | **Protocolo / Puerto** | **Control de Seguridad y Cumplimiento** |
| :--- | :--- | :--- | :--- |
| Portal Web (Angular) / App Móvil (RN/PWA) | NGINX Reverse Proxy / WAF (DMZ) | HTTPS / TLS 1.3 (443) | Cifrado extremo a extremo, reglas OWASP WAF y Certificate Pinning en canal móvil. |
| NGINX / WAF (DMZ) | API Manager (WS) + Guardrail LOPDP | HTTP/2 interno (8443) | Validación de firma JWT, throttling por usuario/dispositivo y verificación de consentimiento LOPDP. |
| Identity Server (DMZ) | LDAP / Active Directory Cooperativa | LDAPS / TLS (636) | Federación de credenciales corporativas y asignación de roles RBAC sin exposición a Internet. |
| API Manager (DMZ) | Backend Groovy (JVM) & Scoring/BPMN | REST / JSON interno (8080/8443) | Segmentación por firewall de subred; propagación de contexto de usuario y trazabilidad de sesión. |
| Backend Groovy (JVM) | Oracle Database (BD de Listas) | JDBC sobre SSL/TLS (1521/2484) | Credenciales rotadas en bóveda segura, mínimo privilegio sobre PKG_CREDITO y vistas V_*. |
| ESB / Integración | Core Bancario (App Core) | REST / SOAP interno (Red Privada) | Aislamiento total del Core frente a Web/Móvil; reintentos controlados mediante Message Queue. |
| ESB / Integración | Buró AVAL, SB/SEPS, Reg. Civil, UAFE | VPN Site-to-Site / HTTPS TLS 1.3 | Autenticación mutua (mTLS / API Key), auditoría inmutable en Log Storage por cada consulta externa. |
| Motor BI / Reporting | Oracle Database (BD de Listas) | JDBC Solo Lectura (1521/2484) | Acceso exclusivo a vistas analíticas V_* y reportes diarios de cartera, mora y provisiones. |


### 9.4. Topología del Prototipo UAT
El prototipo corre en un solo host con Docker Compose (`deployments/docker-compose/`). No hay subredes, DMZ ni servicios de plataforma: `core-api` concentra la autenticación, la autorización, las integraciones y la verificación LOPDP. En desarrollo, el core bancario, los servicios externos y la nube privada son simuladores de `core-api` (`/sim/**`, perfil `simulador`).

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
    S[scoring-ml :8000 · Python · XGBoost + RAG]
  end
  subgraph Datos
    O[(Oracle Free :1521 · SCORE_PJL\ntablas, vistas V_* y LST_*, PKG_CREDITO)]
  end
  subgraph Sistemas de la cooperativa
    C[Core bancario · API]
    P[Nube privada · información y expediente]
  end
  X[Servicios externos · buró, SB/SEPS, Registro Civil, listas]
  M[Mailpit :8025 · correo de desarrollo]
  B1 --> N1 --> A
  B2 --> N2 --> A
  A -- JDBC --> O
  A -- REST interno --> S
  A -- REST --> C
  A -- REST --> P
  A -- REST con LOPDP --> X
  A -- SMTP --> M
```

**Figura 9.3.** Topología del prototipo UAT (Docker Compose).

**Tabla 9.3.** Nodo objetivo (Tabla 9.1) → prototipo

| **Nodo objetivo** | **Prototipo UAT** |
| :--- | :--- |
| Estaciones de trabajo y dispositivos móviles | Navegador con la Web Trx; teléfono con la PWA instalable. Sin `.apk` ni `.ipa`. |
| NGINX Reverse Proxy / WAF | Un contenedor nginx por app (`web` en `:8081`, `movil` en `:8082`), sin WAF. TLS: delante de nginx en producción. |
| API Manager + Identity Server | Dentro de `core-api` (JWT RS256, roles por endpoint). |
| Backend Principal (Groovy / Spring Boot JVM) | Contenedor `core-api` en `:8080`. |
| Motor Scoring ML & Orquestador BPMN | Contenedor `scoring-ml` (interno, `:8000`) con el modelo montado desde `scoring-ml/modelos`; metodología en `core-api` (`MotorScoring.groovy`); el flujo en Oracle (`PKG_CREDITO.AVANZAR_ETAPA`). |
| ESB / Message Queue | Clientes REST de `core-api` (`integracion/`). |
| Servidor Oracle Database | Contenedor Oracle Free 23 (`gvenzl/oracle-free`) en `:1521`, esquema `SCORE_PJL`. |
| Core Bancario & LDAP/AD | Simulador del core en `core-api`; sin LDAP/AD. |
| Cache Server (Redis) | No se despliega. |
| Monitoring APM, Log Storage & BI | `/actuator/health`, `tb_auditoria` y las vistas del panel; Mailpit (`:8025`) recibe los correos en desarrollo. |

---

## 10. VISTA DE DATOS

### 10.1. Visión General
El sistema persiste toda su información en una base relacional Oracle (esquema `SCORE_PJL`), sin bases NoSQL ni vectoriales, bajo la norma ISO/IEC 25012 de Calidad de Datos. Las lecturas del proceso salen de 12 vistas: las 9 `V_*` y las listas `LST_SOCIOS`, `LST_CARTERA_ACTIVA` y `LST_MORA_4M` de la sección 9. Son las «Listas SQL controladas» del SAD, que desacoplan a la Web y la App de las tablas. Las operaciones de dinero y las transiciones de etapa pasan por el paquete PL/SQL `PKG_CREDITO`. El core bancario no se consulta desde Oracle: `core-api` lo lee por API y guarda lo necesario en `tb_datos_internos`.

> **Adecuación (Anexo A, fila A-04).** El Word (1.0.0) describía tres motores de persistencia con cinco tablas e identificadores `UUID`, y la sección 9 (1.5.0) un esquema `SCORE_PJL` con las listas `LST_SOCIOS`, `LST_CARTERA_ACTIVA` y `LST_MORA_4M`. Esta sección se generó desde `dev/pjl-credito/database/01_esquema.sql` y `04_vistas.sql`. El esquema `SCORE_PJL`, las listas `LST_*` y `tb_feature_vector_local` (el vector consolidado de CU-2.3) siguen el Word. Equivalencias: `tb_dictamen_scoring` → `tb_evaluacion` + `tb_decision`; `UUID` → `NUMBER` con identidad.

### 10.2. Modelo de Datos
El modelo gira en torno a `tb_solicitud_credito`: la solicitud pertenece a un `tb_socio`, se ampara en un `tb_consentimiento_lopdp` y avanza por las subetapas de `tb_subetapa`. Cada etapa del Value Stream deja sus propias tablas, y el desembolso crea un `tb_credito` con su tabla de amortización (`tb_cuota`), pagos, alertas, gestiones de cobranza y provisiones. `tb_auditoria` no tiene claves foráneas.

**Figura 10.1.** Modelo entidad-relación: socios, solicitud y evaluación (CU-01 a CU-05)

```mermaid
erDiagram
  direction LR
  TB_ETAPA ||--o{ TB_SUBETAPA : "id_etapa"
  TB_SOCIO ||--o{ TB_USUARIO : "id_socio"
  TB_USUARIO ||--o{ TB_RECUPERACION_CLAVE : "id_usuario"
  TB_SOCIO ||--o{ TB_CONSENTIMIENTO_LOPDP : "id_socio"
  TB_SOCIO ||--o{ TB_SOLICITUD_CREDITO : "id_socio"
  TB_PRODUCTO_CREDITO ||--o{ TB_SOLICITUD_CREDITO : "id_producto"
  TB_CONSENTIMIENTO_LOPDP ||--o{ TB_SOLICITUD_CREDITO : "id_consentimiento"
  TB_ETAPA ||--o{ TB_SOLICITUD_CREDITO : "id_etapa"
  TB_SUBETAPA ||--o{ TB_SOLICITUD_CREDITO : "id_subetapa"
  TB_SOLICITUD_CREDITO ||--o{ TB_ACTIVIDAD_ECONOMICA : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_CONYUGE : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_REFERENCIA : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_BIEN : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_SITUACION_FINANCIERA : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_VALIDACION_KYC : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_DOCUMENTO : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_DATOS_INTERNOS : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_CONSULTA_EXTERNA : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_FEATURE_VECTOR_LOCAL : "id_solicitud"
  TB_CONSENTIMIENTO_LOPDP ||--o{ TB_CONSULTA_EXTERNA : "id_consentimiento"
  TB_SOLICITUD_CREDITO ||--o| TB_EVALUACION : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_DECISION : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o| TB_CONDICION_CREDITO : "id_solicitud"
  TB_SOLICITUD_CREDITO ||--o{ TB_HISTORIAL_SOLICITUD : "id_solicitud"
  TB_SUBETAPA ||--o{ TB_HISTORIAL_SOLICITUD : "id_subetapa"
```

**Figura 10.2.** Modelo entidad-relación: crédito y cartera (CU-05 y CU-06)

```mermaid
erDiagram
  direction LR
  TB_SOLICITUD_CREDITO ||--o| TB_CREDITO : "id_solicitud"
  TB_SOCIO ||--o{ TB_CREDITO : "id_socio"
  TB_PRODUCTO_CREDITO ||--o{ TB_CREDITO : "id_producto"
  TB_CREDITO ||--o{ TB_CUOTA : "id_credito"
  TB_CREDITO ||--o{ TB_PAGO : "id_credito"
  TB_CREDITO ||--o{ TB_ALERTA_CARTERA : "id_credito"
  TB_CREDITO ||--o{ TB_GESTION_COBRANZA : "id_credito"
  TB_ALERTA_CARTERA ||--o{ TB_GESTION_COBRANZA : "id_alerta"
  TB_CREDITO ||--o{ TB_PROVISION : "id_credito"
```

Las figuras omiten las claves foráneas que solo registran qué usuario hizo cada acción; todas apuntan a `tb_usuario`: `tb_solicitud_credito.id_asesor`, `tb_validacion_kyc.id_usuario`, `tb_decision.id_usuario`, `tb_condicion_credito.definido_por`, `tb_gestion_cobranza.id_usuario` (gestor) y `tb_gestion_cobranza.id_asignado_por`.

### 10.3. Diccionarios de Datos
El esquema tiene 29 tablas. Para cada una se indican la etapa o el caso de uso que la llena y, desplegando su nombre, sus columnas con tipo, nulabilidad, claves y restricciones, tal como están en `01_esquema.sql`.

**Tabla 10.1.** Tablas del esquema `SCORE_PJL`

| **Tabla** | **Etapa / CU** | **Contenido** |
| :--- | :--- | :--- |
| `tb_etapa` | Catálogo | Las 6 etapas del Value Stream (CU-01 a CU-06). |
| `tb_subetapa` | Catálogo | Subetapas 1.1 a 6.3 con sus capacidades; marca las automáticas. |
| `tb_producto_credito` | Catálogo | Tarifario: segmento, montos, plazo máximo y tasas de cada producto. |
| `tb_socio` | Socios | Socio de la cooperativa: datos personales, domicilio y agencia. |
| `tb_usuario` | Seguridad | Cuentas del personal y de los socios, con su rol y el hash de la clave. |
| `tb_recuperacion_clave` | Seguridad | Tokens para recuperar la clave: solo su SHA-256, de un uso y con vencimiento. |
| `tb_consentimiento_lopdp` | LOPDP | Autorización de consulta a la central de riesgos y de uso de datos personales; revocable. |
| `tb_solicitud_credito` | CU-1.1 | Solicitud de crédito y su posición en el Value Stream (etapa, subetapa, estado y dictamen). |
| `tb_actividad_economica` | CU-1.1 | Hasta dos actividades económicas del solicitante. |
| `tb_conyuge` | CU-1.1 | Datos del cónyuge del solicitante. |
| `tb_referencia` | CU-1.1 | Referencias bancarias, comerciales y personales. |
| `tb_bien` | CU-1.1 / CU-1.3 | Bienes declarados, con su valor comercial (respaldo de garantías). |
| `tb_situacion_financiera` | CU-1.1 | Activos, pasivos, ingresos y egresos mensuales; totales y disponible como columnas virtuales. |
| `tb_validacion_kyc` | CU-1.2 | Resultado del KYC: cédula, nombres y fecha de nacimiento contra el Registro Civil (sin biometría) y listas UAFE/OFAC/ONU. |
| `tb_documento` | CU-1.3 | Documentos del expediente digital (URI en la nube privada y hash SHA-256). |
| `tb_datos_internos` | CU-2.1 | Historial del socio en la cooperativa, leído del core bancario. |
| `tb_consulta_externa` | CU-2.2 | Consulta al buró y a la central de riesgos SB/SEPS; exige consentimiento LOPDP (FK). |
| `tb_feature_vector_local` | CU-2.3 | Vector de variables consolidado e imputado que entra al modelo (versión `vars-pjl-v2`: incluye perfil laboral, garantía, ingresos formales y de negocio, cargas y segmento). |
| `tb_evaluacion` | CU-2.3 · CU-03 | Integración de datos, filtros de política, capacidad de pago, PD, score, categoría, factores del modelo y detalle de la metodología (5 C's, pricing RAROC, veredicto y explicación RAG). |
| `tb_decision` | CU-4.1 · CU-4.2 | Dictámenes de la matriz automática, del analista y del comité (con acta y votos). |
| `tb_condicion_credito` | CU-4.3 · CU-05 | Condiciones aprobadas y su aceptación, contrato, pagaré y garantías. |
| `tb_credito` | CU-5.3 · CU-06 | Operación de crédito desembolsada: saldo, días de mora, categoría y estado. |
| `tb_cuota` | CU-5.3 · CU-06 | Tabla de amortización (cuota francesa) y lo pagado de cada cuota. |
| `tb_pago` | CU-06 | Pagos recibidos y cómo se aplicaron a capital, interés y mora. |
| `tb_alerta_cartera` | CU-6.1 | Alertas tempranas de deterioro de la cartera. |
| `tb_gestion_cobranza` | CU-6.2 | Casos de cobranza: Cartera los asigna a un gestor (ASIGNADA) y el gestor registra la acción (EJECUTADA). |
| `tb_provision` | CU-6.3 | Provisiones por período: pérdida esperada = PD × LGD × EAD (columna virtual). |
| `tb_historial_solicitud` | Trazabilidad | Cada transición de subetapa; alimenta la línea de tiempo del personal y del socio. |
| `tb_auditoria` | Trazabilidad | Bitácora de acciones: login, KYC, motor, comité, desembolso, pagos y consentimientos. |

<details>
<summary><code>tb_etapa</code> · Catálogo · 4 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_etapa` | NUMBER(1) | No | PK | — |
| `nombre` | VARCHAR2(60) | No | — | — |
| `descripcion` | VARCHAR2(300) | Sí | — | — |
| `caso_uso` | VARCHAR2(10) | No | — | — |

</details>

<details>
<summary><code>tb_subetapa</code> · Catálogo · 6 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_subetapa` | VARCHAR2(4) | No | PK | — |
| `id_etapa` | NUMBER(1) | No | FK → `tb_etapa` | — |
| `nombre` | VARCHAR2(80) | No | — | — |
| `capacidades` | VARCHAR2(400) | Sí | — | — |
| `automatica` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `orden` | NUMBER(2) | No | — | — |

</details>

<details>
<summary><code>tb_producto_credito</code> · Catálogo · 19 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_producto` | NUMBER(6) | No | PK | — |
| `codigo` | VARCHAR2(6) | No | — | — |
| `segmento` | VARCHAR2(20) | No | — | Valores: MICROCREDITO, CONSUMO |
| `subsegmento` | VARCHAR2(60) | No | — | — |
| `nombre` | VARCHAR2(80) | No | — | — |
| `rango_ventas` | VARCHAR2(120) | Sí | — | — |
| `monto_minimo` | NUMBER(12,2) | No | — | — |
| `monto_maximo` | NUMBER(12,2) | No | — | — |
| `plazo_maximo_meses` | NUMBER(3) | No | — | — |
| `tasa_sin_ahorro` | NUMBER(5,2) | Sí | — | — |
| `tasa_con_ahorro` | NUMBER(5,2) | Sí | — | — |
| `porcentaje_ahorro` | NUMBER(5,2) | Sí | — | — |
| `tasa_ahorro` | NUMBER(5,2) | Sí | — | — |
| `porcentaje_aportacion` | NUMBER(5,2) | Sí | — | — |
| `tasa_con_aportacion` | NUMBER(5,2) | Sí | — | — |
| `tasa_referencial` | NUMBER(5,2) | Sí | — | Virtual: `COALESCE(tasa_sin_ahorro, tasa_con_ahorro)` |
| `requiere_ahorro` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `descripcion` | VARCHAR2(300) | Sí | — | — |
| `activo` | CHAR(1) | No | — | Por defecto `'S'`; Valores: S, N |

Restricciones de tabla: `CONSTRAINT ck_producto_montos CHECK (monto_maximo >= monto_minimo)` · `CONSTRAINT ck_producto_tasa CHECK (tasa_sin_ahorro IS NOT NULL OR tasa_con_ahorro IS NOT NULL)`

</details>

<details>
<summary><code>tb_socio</code> · Socios · 32 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_socio` | NUMBER(10) | No | PK | Identidad |
| `numero_socio` | VARCHAR2(12) | No | UK | — |
| `cedula` | VARCHAR2(13) | No | UK | — |
| `pasaporte` | VARCHAR2(20) | Sí | — | — |
| `apellido_paterno` | VARCHAR2(40) | No | — | — |
| `apellido_materno` | VARCHAR2(40) | Sí | — | — |
| `nombres` | VARCHAR2(60) | No | — | — |
| `fecha_nacimiento` | DATE | No | — | — |
| `sexo` | CHAR(1) | Sí | — | Valores: F, M |
| `estado_civil` | VARCHAR2(15) | Sí | — | Valores: SOLTERO, CASADO, DIVORCIADO, VIUDO, UNION_LIBRE |
| `nacionalidad` | VARCHAR2(30) | No | — | Por defecto `'ECUATORIANA'` |
| `cargas_familiares` | NUMBER(2) | No | — | Por defecto `0` |
| `separacion_bienes` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `instruccion` | VARCHAR2(15) | Sí | — | Valores: PRIMARIA, SECUNDARIA, TECNICO, UNIVERSITARIO, CUARTO_NIVEL, NINGUNA |
| `profesion` | VARCHAR2(80) | Sí | — | — |
| `tipo_vivienda` | VARCHAR2(15) | Sí | — | Valores: PROPIA, ARRENDADA, FAMILIAR, HIPOTECADA, PRESTADA |
| `tiempo_residencia_meses` | NUMBER(4) | Sí | — | — |
| `calle_principal` | VARCHAR2(80) | Sí | — | — |
| `calle_transversal` | VARCHAR2(80) | Sí | — | — |
| `numero_casa` | VARCHAR2(10) | Sí | — | — |
| `referencia_ubicacion` | VARCHAR2(200) | Sí | — | — |
| `provincia` | VARCHAR2(40) | Sí | — | — |
| `canton` | VARCHAR2(40) | Sí | — | — |
| `parroquia` | VARCHAR2(40) | Sí | — | — |
| `barrio` | VARCHAR2(60) | Sí | — | — |
| `telefono` | VARCHAR2(15) | Sí | — | — |
| `celular` | VARCHAR2(15) | Sí | — | — |
| `correo` | VARCHAR2(120) | Sí | — | — |
| `agencia` | VARCHAR2(60) | No | — | — |
| `fecha_ingreso` | DATE | No | — | — |
| `estado` | VARCHAR2(10) | No | — | Por defecto `'ACTIVO'`; Valores: ACTIVO, INACTIVO, BLOQUEADO |
| `creado_en` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT ck_socio_correo CHECK (correo IS NULL OR correo LIKE '%_@_%._%')`

</details>

<details>
<summary><code>tb_usuario</code> · Seguridad · 10 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_usuario` | NUMBER(8) | No | PK | Identidad |
| `usuario` | VARCHAR2(40) | No | UK | — |
| `nombre_completo` | VARCHAR2(120) | No | — | — |
| `rol` | VARCHAR2(15) | No | — | Valores: SOCIO, ASESOR, ANALISTA, RIESGO, COMITE, OPERACIONES, CARTERA, COBRANZA, ADMIN |
| `agencia` | VARCHAR2(60) | Sí | — | — |
| `correo` | VARCHAR2(120) | Sí | — | personal: recibe el enlace para recuperar la clave |
| `id_socio` | NUMBER(10) | Sí | FK → `tb_socio` | — |
| `clave_hash` | VARCHAR2(200) | No | — | — |
| `activo` | CHAR(1) | No | — | Por defecto `'S'`; Valores: S, N |
| `ultimo_acceso` | TIMESTAMP | Sí | — | — |

Restricciones de tabla: `CONSTRAINT ck_usuario_socio CHECK ((rol = 'SOCIO' AND id_socio IS NOT NULL) OR (rol <> 'SOCIO'))` · `CONSTRAINT ck_usuario_correo CHECK (correo IS NULL OR correo LIKE '%_@_%._%')`

</details>

<details>
<summary><code>tb_recuperacion_clave</code> · Seguridad · 7 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_recuperacion` | NUMBER(12) | No | PK | Identidad |
| `id_usuario` | NUMBER(8) | No | FK → `tb_usuario` | — |
| `hash_token` | CHAR(64) | No | UK | — |
| `expira` | TIMESTAMP | No | — | — |
| `usado` | TIMESTAMP | Sí | — | — |
| `ip_origen` | VARCHAR2(45) | Sí | — | — |
| `fecha_solicitud` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

<details>
<summary><code>tb_consentimiento_lopdp</code> · LOPDP · 16 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_consentimiento` | NUMBER(10) | No | PK | Identidad |
| `id_socio` | NUMBER(10) | No | FK → `tb_socio` | — |
| `tipo` | VARCHAR2(30) | No | — | Por defecto `'CENTRAL_RIESGOS_Y_DATOS'`; Valores: CENTRAL_RIESGOS_Y_DATOS |
| `nombres` | VARCHAR2(150) | No | — | — |
| `cedula` | VARCHAR2(13) | No | — | — |
| `celular` | VARCHAR2(15) | Sí | — | — |
| `correo` | VARCHAR2(120) | Sí | — | — |
| `actividad_economica` | VARCHAR2(120) | Sí | — | — |
| `canal` | VARCHAR2(10) | No | — | Valores: AGENCIA, MOVIL, WEB |
| `version_texto` | VARCHAR2(10) | No | — | Por defecto `'2026.1'` |
| `firma_hash` | VARCHAR2(64) | No | — | — |
| `ip_origen` | VARCHAR2(45) | Sí | — | — |
| `fecha_otorgamiento` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `vigente_hasta` | DATE | No | — | — |
| `revocado` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `fecha_revocacion` | TIMESTAMP | Sí | — | — |

</details>

<details>
<summary><code>tb_solicitud_credito</code> · CU-1.1 · 27 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_solicitud` | NUMBER(10) | No | PK | Identidad |
| `id_socio` | NUMBER(10) | No | FK → `tb_socio` | — |
| `id_producto` | NUMBER(6) | No | FK → `tb_producto_credito` | — |
| `id_consentimiento` | NUMBER(10) | Sí | FK → `tb_consentimiento_lopdp` | — |
| `tipo_credito` | VARCHAR2(15) | No | — | Valores: CONSUMO, MICROCREDITO, VIVIENDA, COMERCIAL |
| `tipo_pago` | VARCHAR2(10) | No | — | Por defecto `'FIJO'`; Valores: FIJO, VARIABLE |
| `calidad` | VARCHAR2(10) | No | — | Por defecto `'DEUDOR'`; Valores: DEUDOR, GARANTE |
| `destino` | VARCHAR2(250) | No | — | — |
| `monto_solicitado` | NUMBER(12,2) | No | — | Check: `monto_solicitado > 0` |
| `plazo_meses` | NUMBER(3) | No | — | Check: `plazo_meses BETWEEN 1 AND 240` |
| `canal` | VARCHAR2(10) | No | — | Valores: AGENCIA, MOVIL, WEB |
| `agencia` | VARCHAR2(60) | No | — | — |
| `id_asesor` | NUMBER(8) | Sí | FK → `tb_usuario` | — |
| `id_etapa` | NUMBER(1) | No | FK → `tb_etapa` | Por defecto `1` |
| `id_subetapa` | VARCHAR2(4) | No | FK → `tb_subetapa` | Por defecto `'1.1'` |
| `estado` | VARCHAR2(15) | No | — | Por defecto `'EN_PROCESO'`; Valores: EN_PROCESO, EN_COMITE, APROBADA, RECHAZADA, DESEMBOLSADA, DESISTIDA, ANULADA |
| `dictamen` | VARCHAR2(20) | Sí | — | Valores: APROBADO, RECHAZADO, SUJETO_VERIFICACION |
| `es_pep` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `declara_licitud` | CHAR(1) | No | — | Por defecto `'S'`; Valores: S, N |
| `croquis_casa_lat` | NUMBER(9,6) | Sí | — | — |
| `croquis_casa_lng` | NUMBER(9,6) | Sí | — | — |
| `croquis_negocio_lat` | NUMBER(9,6) | Sí | — | — |
| `croquis_negocio_lng` | NUMBER(9,6) | Sí | — | — |
| `observaciones` | VARCHAR2(1000) | Sí | — | — |
| `fecha_solicitud` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `fecha_etapa` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `fecha_cierre` | TIMESTAMP | Sí | — | — |

</details>

<details>
<summary><code>tb_actividad_economica</code> · CU-1.1 · 26 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_actividad` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `orden` | NUMBER(1) | No | — | Valores: 1, 2 |
| `condicion` | VARCHAR2(25) | No | — | Valores: EMPLEADO_PUBLICO, EMPLEADO_PRIVADO, NEGOCIO_PROPIO, HONORARIOS, COMERCIANTE, JUBILADO, QUEHACERES_DOMESTICOS, OTROS |
| `empresa` | VARCHAR2(120) | Sí | — | — |
| `actividad_empresa` | VARCHAR2(120) | Sí | — | — |
| `sector` | VARCHAR2(15) | Sí | — | Valores: SERVICIO, PRODUCCION, COMERCIO, AGRICULTURA, OTROS |
| `cargo` | VARCHAR2(80) | Sí | — | — |
| `tipo_contratacion` | VARCHAR2(15) | Sí | — | Valores: CONTRATO, NOMBRAMIENTO |
| `tipo_ingresos` | VARCHAR2(10) | Sí | — | Valores: FIJO, VARIABLE |
| `afiliacion` | VARCHAR2(10) | Sí | — | Valores: IESS, ISSFA, ISSPOL, NINGUNO |
| `tiempo_trabajo_meses` | NUMBER(4) | Sí | — | — |
| `numero_trabajadores` | NUMBER(4) | Sí | — | — |
| `horas_trabajo` | NUMBER(2) | Sí | — | — |
| `tiempo_mercado_meses` | NUMBER(4) | Sí | — | — |
| `local_propio` | CHAR(1) | Sí | — | Valores: S, N |
| `productos` | VARCHAR2(300) | Sí | — | — |
| `direccion` | VARCHAR2(250) | Sí | — | — |
| `referencia_ubicacion` | VARCHAR2(200) | Sí | — | — |
| `provincia` | VARCHAR2(40) | Sí | — | — |
| `canton` | VARCHAR2(40) | Sí | — | — |
| `parroquia` | VARCHAR2(40) | Sí | — | — |
| `barrio` | VARCHAR2(60) | Sí | — | — |
| `telefono` | VARCHAR2(15) | Sí | — | — |
| `correo` | VARCHAR2(120) | Sí | — | — |
| `ventas_anuales` | NUMBER(14,2) | Sí | — | — |

Restricciones de tabla: `CONSTRAINT uk_actividad UNIQUE (id_solicitud, orden)`

</details>

<details>
<summary><code>tb_conyuge</code> · CU-1.1 · 17 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_conyuge` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `cedula` | VARCHAR2(13) | Sí | — | — |
| `apellidos` | VARCHAR2(80) | No | — | — |
| `nombres` | VARCHAR2(60) | No | — | — |
| `fecha_nacimiento` | DATE | Sí | — | — |
| `nacionalidad` | VARCHAR2(30) | Sí | — | — |
| `instruccion` | VARCHAR2(15) | Sí | — | — |
| `profesion` | VARCHAR2(80) | Sí | — | — |
| `condicion_laboral` | VARCHAR2(25) | Sí | — | — |
| `actividad` | VARCHAR2(150) | Sí | — | — |
| `empresa` | VARCHAR2(120) | Sí | — | — |
| `cargo` | VARCHAR2(80) | Sí | — | — |
| `tiempo_trabajo_meses` | NUMBER(4) | Sí | — | — |
| `telefono_trabajo` | VARCHAR2(15) | Sí | — | — |
| `celular` | VARCHAR2(15) | Sí | — | — |
| `correo` | VARCHAR2(120) | Sí | — | — |

Restricciones de tabla: `CONSTRAINT uk_conyuge_solicitud UNIQUE (id_solicitud)`

</details>

<details>
<summary><code>tb_referencia</code> · CU-1.1 · 11 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_referencia` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `tipo` | VARCHAR2(20) | No | — | Valores: CUENTA_BANCARIA, TARJETA_CREDITO, COMERCIAL, PERSONAL |
| `nombre` | VARCHAR2(150) | No | — | — |
| `tipo_cuenta` | VARCHAR2(10) | Sí | — | Valores: CORRIENTE, AHORROS |
| `numero_cuenta` | VARCHAR2(30) | Sí | — | — |
| `direccion` | VARCHAR2(250) | Sí | — | — |
| `telefono` | VARCHAR2(15) | Sí | — | — |
| `empresa_trabajo` | VARCHAR2(120) | Sí | — | — |
| `telefono_empresa` | VARCHAR2(15) | Sí | — | — |
| `parentesco` | VARCHAR2(40) | Sí | — | — |

</details>

<details>
<summary><code>tb_bien</code> · CU-1.1 / CU-1.3 · 7 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_bien` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `tipo` | VARCHAR2(15) | No | — | Valores: CASA, DEPARTAMENTO, LOTE, LOCAL, VEHICULO, OTRO |
| `descripcion` | VARCHAR2(250) | No | — | — |
| `valor_comercial` | NUMBER(12,2) | No | — | Check: `valor_comercial >= 0` |
| `hipotecado` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `institucion` | VARCHAR2(120) | Sí | — | — |

</details>

<details>
<summary><code>tb_situacion_financiera</code> · CU-1.1 · 39 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_solicitud` | NUMBER(10) | No | PK, FK → `tb_solicitud_credito` | Borrado en cascada |
| `efectivo` | NUMBER(12,2) | No | — | Por defecto `0` |
| `bancos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `mobiliario` | NUMBER(12,2) | No | — | Por defecto `0` |
| `vehiculos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `bienes_inmuebles` | NUMBER(12,2) | No | — | Por defecto `0` |
| `cuentas_por_cobrar` | NUMBER(12,2) | No | — | Por defecto `0` |
| `otros_activos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `cuentas_por_pagar` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deudas_sfn_microcredito` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deudas_sfn_consumo` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deudas_sfn_comercial` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deudas_sfn_vivienda` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deudas_sector_comercial` | NUMBER(12,2) | No | — | Por defecto `0` |
| `otros_pasivos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `sueldo` | NUMBER(12,2) | No | — | Por defecto `0` |
| `sueldo_conyuge` | NUMBER(12,2) | No | — | Por defecto `0` |
| `arriendos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `pension_jubilacion` | NUMBER(12,2) | No | — | Por defecto `0` |
| `comisiones` | NUMBER(12,2) | No | — | Por defecto `0` |
| `remesas_intereses` | NUMBER(12,2) | No | — | Por defecto `0` |
| `ingreso_ventas` | NUMBER(12,2) | No | — | Por defecto `0` |
| `ingreso_ventas_conyuge` | NUMBER(12,2) | No | — | Por defecto `0` |
| `otros_ingresos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `alimentacion` | NUMBER(12,2) | No | — | Por defecto `0` |
| `arriendo` | NUMBER(12,2) | No | — | Por defecto `0` |
| `servicios_basicos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `gastos_financieros` | NUMBER(12,2) | No | — | Por defecto `0` |
| `transporte` | NUMBER(12,2) | No | — | Por defecto `0` |
| `educacion` | NUMBER(12,2) | No | — | Por defecto `0` |
| `salud` | NUMBER(12,2) | No | — | Por defecto `0` |
| `vestimenta` | NUMBER(12,2) | No | — | Por defecto `0` |
| `otros_egresos` | NUMBER(12,2) | No | — | Por defecto `0` |
| `total_activos` | NUMBER(14,2) | Sí | — | Virtual: `efectivo + bancos + mobiliario + vehiculos + bienes_inmuebles + cuentas_por_cobrar + otros…` |
| `total_pasivos` | NUMBER(14,2) | Sí | — | Virtual: `cuentas_por_pagar + deudas_sfn_microcredito + deudas_sfn_consumo + deudas_sfn_comercial + …` |
| `patrimonio` | NUMBER(14,2) | Sí | — | Virtual: `(efectivo + bancos + mobiliario + vehiculos + bienes_inmuebles + cuentas_por_cobrar + otro…` |
| `total_ingresos` | NUMBER(14,2) | Sí | — | Virtual: `sueldo + sueldo_conyuge + arriendos + pension_jubilacion + comisiones + remesas_intereses …` |
| `total_egresos` | NUMBER(14,2) | Sí | — | Virtual: `alimentacion + arriendo + servicios_basicos + gastos_financieros + transporte + educacion …` |
| `disponible` | NUMBER(14,2) | Sí | — | Virtual: `(sueldo + sueldo_conyuge + arriendos + pension_jubilacion + comisiones + remesas_intereses…` |

</details>

<details>
<summary><code>tb_validacion_kyc</code> · CU-1.2 · 13 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_kyc` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `cedula_verificada` | CHAR(1) | No | — | Valores: S, N |
| `nombre_registro_civil` | VARCHAR2(150) | Sí | — | — |
| `fecha_nacimiento_rc` | DATE | Sí | — | — |
| `datos_validados` | CHAR(1) | No | — | Valores: S, N |
| `lista_uafe` | VARCHAR2(16) | No | — | Valores: SATISFACTORIO, NO_SATISFACTORIO |
| `lista_ofac` | VARCHAR2(16) | No | — | Valores: SATISFACTORIO, NO_SATISFACTORIO |
| `lista_onu` | VARCHAR2(16) | No | — | Valores: SATISFACTORIO, NO_SATISFACTORIO |
| `resultado` | VARCHAR2(10) | No | — | Valores: APROBADO, OBSERVADO, RECHAZADO |
| `observaciones` | VARCHAR2(500) | Sí | — | — |
| `id_usuario` | NUMBER(8) | Sí | FK → `tb_usuario` | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT uk_kyc_solicitud UNIQUE (id_solicitud)`

</details>

<details>
<summary><code>tb_documento</code> · CU-1.3 · 11 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_documento` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `tipo` | VARCHAR2(20) | No | — | Valores: CEDULA, ROL_PAGOS, DECLARACION_SRI, RUC_RISE, PLANILLA_SERVICIO, RESPALDO_GARANTIA, CONTRATO, PAGARE, OTRO |
| `nombre_archivo` | VARCHAR2(200) | No | — | — |
| `tipo_mime` | VARCHAR2(80) | No | — | — |
| `tamano_bytes` | NUMBER(12) | No | — | — |
| `uri_expediente` | VARCHAR2(400) | No | — | — |
| `hash_sha256` | VARCHAR2(64) | No | — | — |
| `estado` | VARCHAR2(10) | No | — | Por defecto `'RECIBIDO'`; Valores: RECIBIDO, VALIDADO, RECHAZADO |
| `cargado_por` | VARCHAR2(40) | No | — | — |
| `fecha_carga` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

<details>
<summary><code>tb_datos_internos</code> · CU-2.1 · 11 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_solicitud` | NUMBER(10) | No | PK, FK → `tb_solicitud_credito` | Borrado en cascada |
| `antiguedad_meses` | NUMBER(4) | No | — | — |
| `saldo_ahorros` | NUMBER(12,2) | No | — | Por defecto `0` |
| `saldo_certificados` | NUMBER(12,2) | No | — | Por defecto `0` |
| `saldo_plazo_fijo` | NUMBER(12,2) | No | — | Por defecto `0` |
| `creditos_anteriores` | NUMBER(3) | No | — | Por defecto `0` |
| `creditos_cancelados` | NUMBER(3) | No | — | Por defecto `0` |
| `max_dias_mora_historico` | NUMBER(4) | No | — | Por defecto `0` |
| `promedio_dias_mora` | NUMBER(6,2) | No | — | Por defecto `0` |
| `comportamiento` | VARCHAR2(15) | No | — | Valores: EXCELENTE, BUENO, REGULAR, DEFICIENTE, SIN_HISTORIAL |
| `fecha_consulta` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

<details>
<summary><code>tb_consulta_externa</code> · CU-2.2 · 13 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_consulta` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `id_consentimiento` | NUMBER(10) | No | FK → `tb_consentimiento_lopdp` | — |
| `fuente` | VARCHAR2(25) | No | — | Valores: BURO_CREDITO, CENTRAL_RIESGOS_SEPS |
| `score_buro` | NUMBER(4) | Sí | — | — |
| `operaciones_activas` | NUMBER(3) | No | — | Por defecto `0` |
| `deuda_total` | NUMBER(12,2) | No | — | Por defecto `0` |
| `deuda_vencida` | NUMBER(12,2) | No | — | Por defecto `0` |
| `cuota_mensual_sfn` | NUMBER(12,2) | No | — | Por defecto `0` |
| `peor_calificacion` | VARCHAR2(2) | Sí | — | — |
| `max_dias_mora_24m` | NUMBER(4) | No | — | Por defecto `0` |
| `en_demanda_judicial` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `fecha_consulta` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT uk_cext UNIQUE (id_solicitud, fuente)`

</details>

<details>
<summary><code>tb_feature_vector_local</code> · CU-2.3 · 6 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_vector` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `version_variables` | VARCHAR2(20) | No | — | — |
| `variables` | CLOB | No | — | Check: `variables IS JSON` |
| `valores_imputados` | NUMBER(2) | No | — | Por defecto `0` |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT uk_vector_solicitud UNIQUE (id_solicitud)`

</details>

<details>
<summary><code>tb_evaluacion</code> · CU-2.3 · CU-03 · 25 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_evaluacion` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `calidad_datos_pct` | NUMBER(5,2) | Sí | — | — |
| `valores_imputados` | NUMBER(3) | No | — | Por defecto `0` |
| `inconsistencias_depuradas` | NUMBER(3) | No | — | Por defecto `0` |
| `filtro_edad` | CHAR(1) | No | — | Valores: S, N |
| `filtro_capacidad_minima` | CHAR(1) | No | — | Valores: S, N |
| `filtro_mora_vigente` | CHAR(1) | No | — | Valores: S, N |
| `filtro_sobreendeudamiento` | CHAR(1) | No | — | Valores: S, N |
| `filtro_listas` | CHAR(1) | No | — | Valores: S, N |
| `supera_filtros` | CHAR(1) | No | — | Valores: S, N |
| `ingreso_mensual` | NUMBER(12,2) | No | — | — |
| `gasto_mensual` | NUMBER(12,2) | No | — | — |
| `cuota_propuesta` | NUMBER(12,2) | No | — | — |
| `cuotas_sfn` | NUMBER(12,2) | No | — | Por defecto `0` |
| `ratio_cuota_ingreso` | NUMBER(6,4) | No | — | — |
| `nivel_endeudamiento` | NUMBER(6,4) | No | — | — |
| `flujo_disponible` | NUMBER(12,2) | No | — | — |
| `probabilidad_default` | NUMBER(7,5) | No | — | Check: `probabilidad_default BETWEEN 0 AND 1` |
| `score` | NUMBER(4) | No | — | Check: `score BETWEEN 0 AND 1000` |
| `modelo` | VARCHAR2(40) | No | — | — |
| `categoria_riesgo` | CHAR(1) | No | — | Valores: A, B, C, D, E |
| `punto_corte` | NUMBER(4) | No | — | — |
| `factores` | CLOB | Sí | — | Check: `factores IS JSON` |
| `detalle` | CLOB | Sí | — | Check: `detalle IS JSON`. Metodología KISS GLM v15 / nanocrédito v2: capacidad, 5 C's, PD interna, del buró y maestra, pricing RAROC, veredicto y explicación RAG |
| `fecha_evaluacion` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT uk_eval_solicitud UNIQUE (id_solicitud)`

</details>

<details>
<summary><code>tb_decision</code> · CU-4.1 · CU-4.2 · 12 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_decision` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `instancia` | VARCHAR2(20) | No | — | Valores: MATRIZ_AUTOMATICA, ANALISTA, COMITE |
| `dictamen` | VARCHAR2(20) | No | — | Valores: APROBADO, RECHAZADO, SUJETO_VERIFICACION |
| `cruce_score_monto` | VARCHAR2(120) | Sí | — | — |
| `cumple_politica` | CHAR(1) | No | — | Valores: S, N |
| `motivo` | VARCHAR2(600) | No | — | — |
| `acta` | VARCHAR2(30) | Sí | — | — |
| `votos_favor` | NUMBER(2) | Sí | — | — |
| `votos_contra` | NUMBER(2) | Sí | — | — |
| `id_usuario` | NUMBER(8) | Sí | FK → `tb_usuario` | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

<details>
<summary><code>tb_condicion_credito</code> · CU-4.3 · CU-05 · 16 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_solicitud` | NUMBER(10) | No | PK, FK → `tb_solicitud_credito` | Borrado en cascada |
| `monto_aprobado` | NUMBER(12,2) | No | — | Check: `monto_aprobado > 0` |
| `plazo_meses` | NUMBER(3) | No | — | — |
| `tasa_nominal` | NUMBER(5,2) | No | — | — |
| `tasa_efectiva` | NUMBER(5,2) | No | — | — |
| `cuota_mensual` | NUMBER(12,2) | No | — | — |
| `tipo_garantia` | VARCHAR2(20) | No | — | Valores: SOBRE_FIRMAS, GARANTE_PERSONAL, HIPOTECARIA, PRENDARIA, AHORRO_ENCAJE |
| `detalle_garantia` | VARCHAR2(250) | Sí | — | — |
| `encaje_ahorro_pct` | NUMBER(5,2) | No | — | Por defecto `0` |
| `definido_por` | NUMBER(8) | Sí | FK → `tb_usuario` | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `aceptada_socio` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `fecha_aceptacion` | TIMESTAMP | Sí | — | — |
| `contrato_firmado` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `pagare_firmado` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |
| `garantias_constituidas` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |

</details>

<details>
<summary><code>tb_credito</code> · CU-5.3 · CU-06 · 16 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_credito` | NUMBER(10) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | — |
| `id_socio` | NUMBER(10) | No | FK → `tb_socio` | — |
| `id_producto` | NUMBER(6) | No | FK → `tb_producto_credito` | — |
| `monto` | NUMBER(12,2) | No | — | — |
| `plazo_meses` | NUMBER(3) | No | — | — |
| `tasa_nominal` | NUMBER(5,2) | No | — | — |
| `cuota_mensual` | NUMBER(12,2) | No | — | — |
| `cuenta_acreditacion` | VARCHAR2(20) | No | — | — |
| `fecha_desembolso` | DATE | No | — | — |
| `fecha_vencimiento` | DATE | No | — | — |
| `saldo_capital` | NUMBER(12,2) | No | — | Check: `saldo_capital >= 0` |
| `dias_mora` | NUMBER(5) | No | — | Por defecto `0` |
| `categoria_riesgo` | CHAR(1) | No | — | Por defecto `'A'`; Valores: A, B, C, D, E |
| `score_comportamiento` | NUMBER(4) | Sí | — | — |
| `estado` | VARCHAR2(10) | No | — | Por defecto `'VIGENTE'`; Valores: VIGENTE, VENCIDO, JUDICIAL, CANCELADO |

Restricciones de tabla: `CONSTRAINT uk_credito_solicitud UNIQUE (id_solicitud)`

</details>

<details>
<summary><code>tb_cuota</code> · CU-5.3 · CU-06 · 13 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_cuota` | NUMBER(12) | No | PK | Identidad |
| `id_credito` | NUMBER(10) | No | FK → `tb_credito` | Borrado en cascada |
| `numero` | NUMBER(3) | No | — | — |
| `fecha_vencimiento` | DATE | No | — | — |
| `capital` | NUMBER(12,2) | No | — | — |
| `interes` | NUMBER(12,2) | No | — | — |
| `valor_cuota` | NUMBER(12,2) | No | — | — |
| `saldo_capital` | NUMBER(12,2) | No | — | — |
| `capital_pagado` | NUMBER(12,2) | No | — | Por defecto `0` |
| `interes_pagado` | NUMBER(12,2) | No | — | Por defecto `0` |
| `mora_pagada` | NUMBER(12,2) | No | — | Por defecto `0` |
| `estado` | VARCHAR2(10) | No | — | Por defecto `'PENDIENTE'`; Valores: PENDIENTE, PARCIAL, PAGADA, VENCIDA |
| `fecha_pago` | DATE | Sí | — | — |

Restricciones de tabla: `CONSTRAINT uk_cuota UNIQUE (id_credito, numero)`

</details>

<details>
<summary><code>tb_pago</code> · CU-06 · 10 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_pago` | NUMBER(12) | No | PK | Identidad |
| `id_credito` | NUMBER(10) | No | FK → `tb_credito` | — |
| `fecha_pago` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `monto` | NUMBER(12,2) | No | — | Check: `monto > 0` |
| `canal` | VARCHAR2(20) | No | — | Valores: VENTANILLA, MOVIL, WEB, DEBITO_AUTOMATICO |
| `referencia` | VARCHAR2(40) | Sí | — | — |
| `aplicado_capital` | NUMBER(12,2) | No | — | Por defecto `0` |
| `aplicado_interes` | NUMBER(12,2) | No | — | Por defecto `0` |
| `aplicado_mora` | NUMBER(12,2) | No | — | Por defecto `0` |
| `registrado_por` | VARCHAR2(40) | No | — | — |

</details>

<details>
<summary><code>tb_alerta_cartera</code> · CU-6.1 · 7 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_alerta` | NUMBER(10) | No | PK | Identidad |
| `id_credito` | NUMBER(10) | No | FK → `tb_credito` | Borrado en cascada |
| `tipo` | VARCHAR2(20) | No | — | Valores: MORA_TEMPRANA, MORA_ALTA, DETERIORO_SCORE, VENCIMIENTO_PROXIMO |
| `severidad` | VARCHAR2(5) | No | — | Valores: BAJA, MEDIA, ALTA |
| `descripcion` | VARCHAR2(300) | No | — | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |
| `atendida` | CHAR(1) | No | — | Por defecto `'N'`; Valores: S, N |

</details>

<details>
<summary><code>tb_gestion_cobranza</code> · CU-6.2 · 14 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_gestion` | NUMBER(10) | No | PK | Identidad |
| `id_credito` | NUMBER(10) | No | FK → `tb_credito` | Borrado en cascada |
| `id_alerta` | NUMBER(10) | Sí | FK → `tb_alerta_cartera` | — |
| `estado` | VARCHAR2(10) | No | — | Por defecto `'EJECUTADA'`; Valores: ASIGNADA, EJECUTADA |
| `fase` | VARCHAR2(10) | No | — | Valores: PREVENTIVA, TEMPRANA, JUDICIAL |
| `accion` | VARCHAR2(15) | Sí | — | Valores: LLAMADA, MENSAJE, VISITA, NOTIFICACION, ACUERDO_PAGO, DEMANDA |
| `resultado` | VARCHAR2(15) | Sí | — | Valores: CONTACTADO, NO_CONTACTADO, PROMESA_PAGO, PAGO_REALIZADO, RENUENTE |
| `fecha_compromiso` | DATE | Sí | — | — |
| `monto_compromiso` | NUMBER(12,2) | Sí | — | — |
| `observacion` | VARCHAR2(500) | Sí | — | — |
| `id_usuario` | NUMBER(8) | No | FK → `tb_usuario` | — |
| `id_asignado_por` | NUMBER(8) | Sí | FK → `tb_usuario` | — |
| `fecha_asignacion` | TIMESTAMP | Sí | — | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT ck_gestion_ejecutada CHECK (estado = 'ASIGNADA' OR (accion IS NOT NULL AND resultado IS NOT NULL))`

</details>

<details>
<summary><code>tb_provision</code> · CU-6.3 · 9 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_provision` | NUMBER(12) | No | PK | Identidad |
| `periodo` | CHAR(7) | No | — | — |
| `id_credito` | NUMBER(10) | No | FK → `tb_credito` | Borrado en cascada |
| `categoria` | CHAR(1) | No | — | — |
| `pd` | NUMBER(7,5) | No | — | — |
| `lgd` | NUMBER(5,4) | No | — | — |
| `ead` | NUMBER(12,2) | No | — | — |
| `perdida_esperada` | NUMBER(12,2) | Sí | — | Virtual: `ROUND(pd * lgd * ead, 2)` |
| `fecha_calculo` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

Restricciones de tabla: `CONSTRAINT uk_provision UNIQUE (periodo, id_credito)`

</details>

<details>
<summary><code>tb_historial_solicitud</code> · Trazabilidad · 8 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_historial` | NUMBER(12) | No | PK | Identidad |
| `id_solicitud` | NUMBER(10) | No | FK → `tb_solicitud_credito` | Borrado en cascada |
| `id_subetapa` | VARCHAR2(4) | No | FK → `tb_subetapa` | — |
| `evento` | VARCHAR2(120) | No | — | — |
| `detalle` | VARCHAR2(600) | Sí | — | — |
| `visible_socio` | CHAR(1) | No | — | Por defecto `'S'`; Valores: S, N |
| `actor` | VARCHAR2(80) | No | — | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

<details>
<summary><code>tb_auditoria</code> · Trazabilidad · 8 columnas</summary>

| **Campo** | **Tipo de dato** | **Null** | **Clave** | **Restricciones y notas** |
| :--- | :--- | :--- | :--- | :--- |
| `id_auditoria` | NUMBER(14) | No | PK | Identidad |
| `usuario` | VARCHAR2(40) | No | — | — |
| `accion` | VARCHAR2(60) | No | — | — |
| `entidad` | VARCHAR2(40) | No | — | — |
| `id_entidad` | VARCHAR2(40) | Sí | — | — |
| `detalle` | VARCHAR2(1000) | Sí | — | — |
| `ip_origen` | VARCHAR2(45) | Sí | — | — |
| `fecha` | TIMESTAMP | No | — | Por defecto `LOCALTIMESTAMP` |

</details>

### 10.4. Vistas (Listas SQL Controladas)

**Tabla 10.2.** Vistas y listas de `04_vistas.sql`

| **Vista** | **Uso** |
| :--- | :--- |
| `V_BANDEJA_SOLICITUDES` | Bandeja de solicitudes de todas las etapas (Web Trx). |
| `V_EXPEDIENTE_SOLICITUD` | Una fila con la cabecera del expediente y las etapas 1 a 4. |
| `V_LINEA_TIEMPO` | Línea de tiempo del Value Stream de cada solicitud. |
| `V_KPI_ETAPAS` | Conteos por etapa para el panel. |
| `V_INDICADORES` | Indicadores globales del panel (una fila). |
| `V_CARTERA` | Cartera activa (CU-06). |
| `V_TABLA_AMORTIZACION` | Tabla de amortización de cada crédito. |
| `V_PROVISIONES_RESUMEN` | Provisiones del período por categoría (CU-6.3). |
| `V_TARIFARIO` | Tarifario vigente. |
| `LST_SOCIOS` | Ficha mínima del socio, consentimiento LOPDP vigente y créditos activos (sección 9). |
| `LST_CARTERA_ACTIVA` | Cartera no cancelada con su asesor; la lee `GET /cartera` (CU-6.1). |
| `LST_MORA_4M` | Deudores con más de 90 días de mora y su dirección, para las visitas de cobranza (CU-6.2, `GET /cobranzas/visitas`). |

### 10.5. Paquete `PKG_CREDITO`

**Tabla 10.3.** Transacciones del ciclo de crédito en PL/SQL (`03_pkg_credito.sql`)

| **Rutina** | **Uso** |
| :--- | :--- |
| `AVANZAR_ETAPA` | Mueve la solicitud de subetapa y la registra en `tb_historial_solicitud`. |
| `DESEMBOLSAR` · `GENERAR_TABLA_AMORTIZACION` | Crea el crédito y su tabla de amortización (CU-5.3). |
| `REGISTRAR_PAGO` · `TOTAL_ADEUDADO` | Aplica un pago a mora, interés y capital (CU-06). |
| `ACTUALIZAR_CARTERA` | Recalcula días de mora, categoría y alertas (CU-6.1). |
| `CALCULAR_PROVISIONES` | Calcula PD × LGD × EAD del período (CU-6.3). |
| `CUOTA_FRANCESA` · `CATEGORIA_POR_MORA` | Funciones de cálculo. |

Los errores de negocio del paquete (`ORA-20xxx`) llegan a las apps como HTTP 409 o 422.

---

## 11. CALIDAD

### 11.1. Visión General
El producto de software se evalúa formalmente bajo el estándar ISO/IEC 25010 (SQuaRE) e incorpora los principios de diseño de aplicaciones nativas en nube recomendados por la Cloud Native Computing Foundation (CNCF).

### 11.2. Atributos de Calidad y Principios CNCF
* **Inmutabilidad de Contenedores**: Cada servicio (`core-api`, Web Trx y App del socio) se empaqueta en una imagen Docker inmutable que no modifica su estado interno en ejecución; el release la publica después de escanearla con Trivy.
* **Desacoplamiento y Resiliencia**: La caída de la Web Trx o de la App del socio no afecta la operación de `core-api` ni el acceso a la base de datos. Las integraciones con el core y los servicios externos tienen timeouts cortos (3 s de conexión, 8 s de lectura), y sus fallas llegan como errores claros.
* **Explicabilidad y Transparencia**: Cada evaluación guarda en `tb_evaluacion.factores` (JSON) el aporte de cada variable al riesgo (contribuciones SHAP del XGBoost o aportes del GLM v15) y en `tb_evaluacion.detalle` las 5 C's, las PD interna, del buró y maestra, el pricing RAROC, el veredicto y la explicación en lenguaje natural con los pasajes de política que la respaldan (RAG de `scoring-ml`). La Web Trx los muestra en la pestaña *Evaluación*, eliminando el sesgo de "caja negra".

---

## 12. SEGURIDAD

### 12.1. Visión General
La arquitectura aplica principios de Seguridad por Diseño (Security by Design). En el prototipo, la autenticación usa JWT sin estado firmado con **RSA (RS256)** y los roles se verifican en cada endpoint. Las claves se guardan con PBKDF2 o BCrypt, cada documento y cada firma LOPDP llevan su hash SHA-256, y el consentimiento LOPDP es precondición de la consulta al buró, también en la base. **Objetivo:** TLS 1.3 de extremo a extremo (hoy se pone delante de nginx al pasar a producción), cifrado AES-256 en reposo, JWT emitido por el Identity Server (SSO) y verificación LOPDP en el pipeline CI/CD (Anexo A, filas A-06 y A-16).

### 12.2. Seguridad de Aplicaciones Web OWASP (OWASP Top 10 Web 2021)
| **Riesgo OWASP Web** | **Descripción del Riesgo** | **Medida de Mitigación en la Arquitectura** |
| :--- | :--- | :--- |
| A01: Broken Access Control | Accesos no autorizados a datos de otros socios. | Roles por endpoint con `@PreAuthorize`; en `/movil/**` todo se filtra por el socio del token y un recurso ajeno responde 404. |
| A02: Cryptographic Failures | Exposición de datos sensibles en tránsito o reposo. | JWT RS256 con clave RSA de 2048 bits o más; claves con PBKDF2 o BCrypt; hash SHA-256 de documentos, firmas LOPDP y tokens de recuperación; cédulas enmascaradas en la app del socio. **Objetivo:** TLS 1.3 interno y AES-256 en columnas sensibles de Oracle. |
| A03: Injection | Inyección de código SQL. | SQL con parámetros nombrados; los filtros dinámicos se arman solo con fragmentos fijos. |
| A04: Insecure Design | Consulta al buró sin autorización del socio. | El consentimiento LOPDP es precondición del buró en `core-api` y en Oracle (FK obligatoria `tb_consulta_externa.id_consentimiento`); el socio puede revocarlo. |
| A05: Security Misconfiguration | Configuraciones por defecto inseguras. | CSP, `X-Frame-Options`, `nosniff` y `Referrer-Policy` en nginx; CORS cerrado; `/sim/**` solo con el perfil `simulador`. Análisis automatizado en GitHub Actions: SonarQube, CodeQL, CodeNarc y Trivy. |
| A07: Identification and Authentication Failures | Abuso de la recuperación de clave. | Tokens de recuperación de un uso y con vencimiento; solo se guarda su SHA-256 (`tb_recuperacion_clave`). |
| A09: Security Logging and Monitoring Failures | Acciones sin trazabilidad. | `tb_auditoria` registra login, KYC, motor, comité, desembolso, pagos y consentimientos; `tb_historial_solicitud` registra cada transición. |

### 12.3. Seguridad de Aplicaciones Móviles OWASP (OWASP Mobile Top 10 2024)
El canal móvil del prototipo es una PWA, no una app nativa: los controles que dependen del sistema operativo quedan como **Objetivo** hasta que exista la app React Native.

| **Riesgo OWASP Mobile** | **Descripción del Riesgo** | **Medida de Mitigación en la Arquitectura** |
| :--- | :--- | :--- |
| M01: Improper Credential Usage | Almacenamiento inseguro de tokens de sesión. | La sesión vive solo en la pestaña (`sessionStorage`) y se borra al cerrarla. **Objetivo:** iOS Keychain y Android Keystore en la app nativa. |
| M02: Insecure Communication | Intercepción de tráfico de red móvil. | La app solo habla con su propio origen (`connect-src 'self'`) a través de nginx; TLS 1.3 delante de nginx en producción. **Objetivo:** Certificate Pinning en la app nativa. |
| M04: Insecure Authentication | Autenticación débil en dispositivos cliente. | Cédula y clave contra `core-api`, JWT con el rol `SOCIO`. **Objetivo:** biometría nativa (FaceID/Huella), pendiente de integrar con un proveedor. |

---

## 13. INFORMACIÓN DE CONTACTO
Para soporte técnico, consultas sobre la arquitectura o auditorías de cumplimiento, comunicarse con:
* **Equipo de Desarrollo**: Antera Labs (UTPL / Proyecto Ascendere)
* **Líder Técnico & Arquitecto Principal**: Andrés (`ascardenas5@utpl.edu.ec`)
* **Docente Responsable del Reto**: Armando Augusto Cabrera Silva (UTPL)
* **Empresa Cliente**: Cooperativa de Ahorro y Crédito Padre Julián Lorente (Loja, Ecuador)

---

## Anexo A. Adecuaciones respecto al SAD Word
Este anexo registra cada diferencia entre el Word v7 (1.5.0) y este documento, para llevarlas al Word v8 y que ambos vuelvan a coincidir. Criterios aplicados, en orden:

1. La sección más reciente del Word gana sobre la más antigua: §9 (1.5.0) > §7 (1.4.0) > §4 (1.3.0) > §8 (1.2.0) > §6 (1.1.0) > §3, §10, §11 y §12 (1.0.0).
2. Lo implementado en `dev/pjl-credito` gana sobre lo que el Word no actualizó. El stack Angular · React · Groovy · Oracle lo confirmó la cooperativa (15/11/2026) y la §9 del Word ya lo adopta.
3. Lo que el Word define y el prototipo no tiene se conserva como **Objetivo**.

| **#** | **Sección** | **Dice el Word v7** | **Dice DAS.md 1.6.0** | **Motivo** | **¿Al Word v8?** |
| :--- | :--- | :--- | :--- | :--- | :--- |
| A-01 | §3 Objetivos (columna «Mecanismo») | Redis Feature Store, FastAPI asíncrono, Guardrail Agents, protocolo MCP y Terraform. | Motor en la capa control de `core-api`, lecturas desde vistas `V_*`, consentimiento exigido por FK, modelo versionado, imágenes Docker del release. Las metas (ASR) no cambian. | §3 es de 1.0.0 y contradice §2, §8 y §9 (Groovy/JVM, Oracle, Redis opcional). | Sí |
| A-02 | §4 CU-02/CU-03 y §2, §8 (origen del score) | §4: el score viene del Buró AVAL, sin modelo propio. §2 y §8: motor de ML en Python (XGBoost) con RAG. | Score híbrido con la metodología KISS GLM v15.0 de la cooperativa: PD maestra = 60 % PD interna (XGBoost de `scoring-ml` entrenado con la cartera histórica, o GLM v15) + 40 % PD del buró; score 0–1000, 5 C's y pricing RAROC. Nota en §4. | Decisión D1. Coincide con el código (`MotorScoring.groovy`). | Sí |
| A-03 | §7.4 Interfaces | «CoreAPI (FastAPI)»; interfaces Next.js, Flutter y Streamlit; endpoints `/kyc`, `/datos-internos`, `/datos-externos`, `/decisiones/{id}/comite`, `/comite/fallo`, `/formalizaciones`, `/desembolsos`, `/cobranzas`. | `core-api` (Groovy/Spring Boot), Web Trx (Angular) y App del socio (React PWA). Los endpoints de SD-01 a SD-06 son los del Word (Tabla 7.3) y el contrato está en `openapi-v1.yaml`; la tabla marca también los que el Word no tiene. | §9 (1.5.0) y el código. | Sí |
| A-04 | §10 Datos | PostgreSQL, Redis y Qdrant; 5 tablas con `UUID` (`tb_feature_vector_local`, `tb_dictamen_scoring`). §9: esquema `SCORE_PJL` con `LST_SOCIOS`, `LST_CARTERA_ACTIVA` y `LST_MORA_4M`. | Oracle, esquema `SCORE_PJL`: 29 tablas (incluida `tb_feature_vector_local`), 9 vistas `V_*`, las listas `LST_SOCIOS`, `LST_CARTERA_ACTIVA` y `LST_MORA_4M`, y `PKG_CREDITO`, generados desde `01_esquema.sql` y `04_vistas.sql`. `tb_dictamen_scoring` → `tb_evaluacion` + `tb_decision`; `UUID` → `NUMBER` con identidad. | §9 (1.5.0) y el código. | Sí |
| A-05 | §11 Calidad | Dashboard Streamlit; explicabilidad con la Malla Agéntica RAG. | Web Trx y App del socio; explicabilidad con el aporte de cada variable (`tb_evaluacion.factores`) y la explicación RAG de `scoring-ml` con las políticas que la respaldan (`tb_evaluacion.detalle`). Recuperación TF-IDF y redacción por plantilla, sin LLM externo (los datos del socio no salen de la cooperativa). | §9 (1.5.0) y el código. | Sí |
| A-06 | §12 Seguridad | AES-256 en PostgreSQL, ORM SQLAlchemy, inyección de prompts, SSL Pinning en Flutter, Keychain/Keystore y biometría nativa. | Controles reales (JWT RS256, PBKDF2/BCrypt, SQL con parámetros nombrados, CSP en nginx, SHA-256, `tb_auditoria`, FK de consentimiento). AES-256, pinning, Keychain/Keystore y biometría: Objetivo. | El prototipo es Oracle + PWA, sin ORM ni LLM. | Sí |
| A-07 | Revisores | Anthony: «Malla Agéntica MCP». Martín: «DBA & Feature Store». Josué: «Next.js, Flutter, Streamlit». | Anthony: «core-api Groovy». Martín: «DBA Oracle». Josué: «Angular, React PWA». | El stack que se usa. Pendiente de confirmar con Anthony, Martín, Josué y Andrés. | Sí |
| A-08 | §1.1 (errata) | «cumple strictly con» | «cumple estrictamente con» | Errata. | Sí |
| A-09 | §13 (errata) | `ascardenas5@utol.edu.ec` | `ascardenas5@utpl.edu.ec` | Errata en el dominio de la UTPL. Pendiente de confirmar. | Sí |
| A-10 | §9.2 (errata) | La Figura 9.1 está insertada a mitad de una palabra del párrafo («l[imagen]os nodos»). | El párrafo va completo y la figura después. | Errata de maquetación. | Sí |
| A-11 | §4 CU-03 frente a `tb_subetapa` | Subcasos 3.1 Filtros · 3.2 Capacidad · 3.3 Segmentar riesgo (AVAL). | Se conservan los CU del Word. `ARQUITECTURA.md` documenta la correspondencia: CU-3.3 = subetapas 3.3 (Modelo) + 3.4 (Segmentación). | Decisión D4: solo documentar; cambiar el catálogo sería un cambio de código con migración. | No (ver A-19) |
| A-12 | §4 CU-05 frente a `tb_subetapa` | 5.1 Validar expediente · 5.2 Instrumentar y firmar · 5.3 Desembolsar y legalizar. | `tb_subetapa` tiene los tres subcasos de la §4: 5.1 Validar expediente (la primera llamada a `POST /formalizaciones` verifica la aprobación, la ficha del socio en el core y las declaraciones PEPS; con inconsistencias responde 409), 5.2 Instrumentar y firmar (`POST /formalizaciones` con contrato, pagaré y garantías) y 5.3 Desembolsar y legalizar (`POST /desembolsos`). Los dos subcasos de §6 y §7 (F5.1 aceptación, F5.2 desembolso) se cubren con los mismos endpoints. Migración `2026-12-10_cu05_tres_subcasos.sql`. | La §4 v7 es la especificación más detallada del CU-05. | Sí: alinear §6 y §7 a tres subcasos |
| A-13 | §8.2 y §8.5 (estructura del monorepo) | `/apps`, `/services`, `/platform`, `/infra`, `/database`, `/shared`, `/.github` y `/devops`. | Tabla 8.6 con la ruta real de cada capa; `/platform` y `/shared` quedan como Objetivo. | El código. | Sí, como tabla de correspondencia |
| A-14 | §2 y §8.4 (plataforma) | Identity Server SSO + LDAP/AD, API Manager, ESB, Message Queue, Orquestador BPMN, `openapi-v1.yaml`, `@pjl/shared-contracts`. | Tabla 8.7: cada componente con su estado y quién cumple hoy su función (JWT RS256 de `core-api`, clientes REST de `integracion/`, `PKG_CREDITO.AVANZAR_ETAPA` y el scheduler `Programador`). `openapi-v1.yaml` y `@pjl/shared-contracts` ya existen en `shared/contracts`. | El código. | Sí |
| A-15 | §9 Despliegue | Nube Privada IaaS con 3 subredes, Docker Compose/Kubernetes, Terraform/Ansible, `.apk`/`.ipa`. | §9.1–9.3 como topología objetivo, sin cambios; §9.4 nueva con la topología del prototipo UAT (Docker Compose, Oracle Free, Mailpit, `core-api` :8080, `scoring-ml` :8000, Web :8081, Móvil :8082). | El código. | Sí, la §9.4 |
| A-16 | §12.1 (firma del JWT) | JWT con firma RSA. | JWT RS256 implementado en `core-api` (`PJL_JWT_CLAVE_PRIVADA` y `PJL_JWT_CLAVE_PUBLICA`). Que lo emita el Identity Server (SSO) sigue como Objetivo. | Decisión D2, ya cumplida en el código. | No: coincide con el Word |
| A-17 | §4 Actores frente a roles | AsesorNegocios, AnalistaCreditoDatos, AnalistaRiesgoCrediticio, ComiteCreditoJefeCredito, OficialOperaciones, JefeAgencia, AnalistaCarteraRiesgos, GestorCobranza. | Sin cambios en el DAS. `PRODUCT.md` y el README del proyecto usan los nombres del SAD con el rol y el usuario demo al lado. JefeAgencia no tiene rol: Objetivo. | El código (`tb_usuario.rol`). | No |
| A-18 | Figuras | 24 figuras incrustadas en el Word. | PNG en `docs/V7/img/`; Mermaid donde ya existía (CU, DC, SD, componentes) con enlace a la figura original; PNG para la Figura 4.0 (ArchiMate) y las 9.1 y 9.2 (despliegue). | Formato Markdown. | No |
| A-19 | §4 frente a §6 y §7 (contradicción interna) | §4 (1.3.0): CU-03 con 3 subcasos y score del buró. §6 (1.1.0) y §7 (1.4.0): 4 subcasos (3.1 a 3.4) con `AplicacionModeloScoring`. | Nota en §4: por el criterio 1, §7 gana a §4; coincide con el prototipo y con D1. El texto de §4 no cambia. | Contradicción del propio Word. | Sí: alinear §4 a 4 subcasos o §6/§7 a 3 |
| A-20 | §4 frente a Fig. 4.0, Fig. 4.1, §6, §7, §9 (KYC) | El v7 cambió la §4: el KYC valida datos contra el `ServicioRegistroCivil`, sin biometría. Las figuras 4.0 y 4.1, el DC-01 (§6), el SD-01 (§7) y la §9 (texto, Tabla 9.1 y Figura 9.1) siguen con biometría (`ServicioBiometricoRegCivil`). | Se copia cada sección como está en el Word. El prototipo ya sigue la §4 v7: valida cédula, nombres y fecha de nacimiento contra el Registro Civil, sin biometría (`tb_validacion_kyc.datos_validados`; «Verificar mis datos» en la app). | Cambio del v7 aplicado solo en la §4. | Sí: completar el cambio en figuras, §6, §7 y §9 |
| A-21 | §6 Vista lógica | Claves `UUID`; `AplicacionModeloScoring «Automático LLM y RAG»`. | Estereotipo corregido a «Automático, XGBoost o GLM v15 y RAG TF-IDF»; lo demás, sin cambios, con una nota: en el prototipo las claves son `NUMBER` con identidad; el modelo es el KISS GLM v15 con la PD del XGBoost de `scoring-ml`. | §6 es de 1.1.0. | Sí |
| A-22 | §7.1–7.3 Vista de procesos | Participantes `Interfaz…` (Next.js / Flutter / Streamlit), `CoreAPI (FastAPI)`, `FeatureStore (Redis)` y `MotorScoring LLMRAG`. | Sin cambios en los diagramas, con una nota que indica a qué pieza del prototipo corresponde cada participante. | §7 es de 1.4.0 y §9 (1.5.0) cambió el stack. | Sí |
| A-23 | §2 Representación arquitectónica | Las 7 capas, sin estado. | Texto del Word más una tabla con el estado de cada capa (Implementado / Objetivo). | Regla de Objetivo frente a Implementado. | Sí |
| A-24 | Metadatos | Versión 1.5.0. | Versión 1.6.0, con su fila en el Resumen de Cambios. | Decisión D3: el contenido ya no es idéntico al Word. | Sí, al publicar el v8 |
