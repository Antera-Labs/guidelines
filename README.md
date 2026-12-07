# Antera Labs

> **Simplificando la tecnología, escalando tu visión.**

---

## 📑 Tabla de Contenidos

1. [Misión y Visión](#misión-y-visión)
2. [Integrantes del Equipo](#integrantes-del-equipo)
3. [Nuestro Equipo](#nuestro-equipo)
4. [Proyecto Destacado: Sistema de Scoring de Crédito Predictivo](#proyecto-destacado-sistema-de-scoring-de-crédito-predictivo)
5. [Cadena de Valor y Capacidades del Negocio](#cadena-de-valor-y-capacidades-del-negocio)
6. [Stack Tecnológico Cloud-Native](#stack-tecnológico-cloud-native)
7. [Documentación Arquitectónica (SAD)](#documentación-arquitectónica-sad)
8. [Pilares Tecnológicos y Gobernanza LOPDP](#pilares-tecnológicos-y-gobernanza-lopdp)

---

## Misión y Visión

### Misión
Desarrollamos soluciones de software seguras, eficientes y escalables orientadas a modernizar las operaciones de nuestros clientes. A través de tecnologías actuales y metodologías ágiles, entregamos valor continuo adaptándonos a las necesidades reales de cada negocio.

### Visión
Consolidarnos como un socio tecnológico de referencia en la región, impulsando la transformación digital y aportando herramientas de alta calidad que maximicen la competitividad de las organizaciones.

---

## Integrantes del Equipo

Conoce a los expertos que conforman nuestro equipo de trabajo en **Antera Labs**:

| Fotografía | Integrante | Rol Especializado |
| :---: | :--- | :--- | 
| <img width="125" alt="Ronald Calderón" src="https://github.com/user-attachments/assets/ca89a030-c4eb-41c9-af3b-41f3cb3c4262" /> | **Ronald Alexander Calderón Carpio** | UX/UI |
| <img width="125" alt="Josue Pardo" src="https://github.com/user-attachments/assets/bbab4996-9e49-489a-892c-0006b8c70f98" /> | **Josue Xavier Pardo Chamba** | FrontEnd | 
| <img width="125" alt="Anthony Romero" src="https://github.com/user-attachments/assets/141eb62d-350e-4879-abf9-5f56909f5b23" /> | **Anthony Joel Romero Yaguana** | BackEnd | 
| <img width="125" alt="Alberto Herrera" src="https://github.com/user-attachments/assets/879381eb-7828-4cbe-bec1-3c4519e29e86" /> | **Alberto Nicolás Herrera Salinas** | Seguridad |
| <img width="125" alt="Martin Ruiz" src="https://github.com/user-attachments/assets/ad4f85cd-0904-46c7-a015-f6871d33d921" /> | **Martin Emanuel Ruiz Sánchez** | Base de Datos | 
| <img width="125" alt="Andrés Cárdenas" src="https://github.com/user-attachments/assets/8f589d43-850b-4412-91e1-bb15ae3af94a" /> | **Andrés Sebastián Cárdenas Armijos** | Arquitecto de Software | 

---

## Nuestro Equipo

Somos un grupo multidisciplinario de profesionales enfocados en entregar soluciones innovadoras y de alta calidad técnica.

<img src="https://github.com/user-attachments/assets/11378136-bb1d-4ebc-9448-a86cc3105635" width="600" />

---

## Proyecto Destacado: Sistema de Scoring de Crédito Predictivo

* **Cliente / Partner**: Cooperativa de Ahorro y Crédito Padre Julián Lorente
* **Docente Responsable**: Armando Augusto Cabrera Silva (UTPL - Reto Empresarial Nro. 1 Ascendere)
* **Objetivo del Reto**: Reducir en un **40%** el tiempo de respuesta en la colocación de créditos de consumo y microcréditos para comerciantes del sur del Ecuador, combinando información de buró tradicional con variables alternativas locales (comportamiento transaccional y socioeconómico regional) bajo estricto cumplimiento de la **Ley Orgánica de Protección de Datos Personales (LOPDP)**.

---

## Cadena de Valor y Capacidades del Negocio

Aplicando la **Metodología de Ulrich (Nivel 3)**, la solución se estructura en **6 Capacidades Operativas**, alineadas con las seis fases del proceso crediticio:

1. **Gestión de Identidad, Consentimiento y Gobierno LOPDP**: Captura y trazabilidad del consentimiento firmado del socio, validación de identidad y autorización para consultas crediticias, garantizando el tratamiento adecuado y la protección de los datos personales.

2. **Ingesta e Integración de Datos Híbridos**: Agregación y consolidación de información del buró bancario tradicional, registros internos de la cooperativa y variables socioeconómicas alternativas regionales.

3. **Pre-filtro y Validación de Elegibilidad Normativa**: Verificación automática de requisitos mínimos, políticas institucionales, estado del socio, capacidad de pago y condiciones de elegibilidad crediticia.

4. **Evaluación de Riesgo y Scoring Predictivo**: Análisis de indicadores financieros y comportamiento crediticio mediante modelos de Machine Learning (XGBoost / Scikit-Learn), incorporando variables tradicionales y alternativas para determinar la segmentación de riesgo del socio.

5. **Motor de Decisiones y Dictamen Automático**: Integración de resultados predictivos y políticas institucionales para emitir un veredicto (*Aprobado, Rechazado o Sujeto a Verificación*), junto con la recomendación de monto, tasa y plazo.

6. **Explicabilidad Agéntica del Dictamen, RAG y Asistencia UAT**: Asistencia al analista mediante agentes de inteligencia artificial, recuperación aumentada por generación (RAG) y justificación de resultados en lenguaje natural. Incorpora una interfaz interactiva en Streamlit para las pruebas de aceptación de usuario (UAT).
---
## Stack Tecnológico

### Lo que está construido (`dev/credito-app`)

La implementación cubre las seis etapas del flujo crediticio (CU-01 a CU-06) con el patrón **Borde-Control-Entidad (BCE)** del SAD. Las decisiones que la separan de la arquitectura objetivo están registradas como ADR en [`dev/credito-app/docs/adr`](dev/credito-app/docs/adr/README.md).

| Capa | Tecnología | Dónde |
| :--- | :--- | :--- |
| **Presentación del personal** | Web Trx en Angular (TypeScript), módulos *lazy-loaded* por pantalla, guards por rol y el JWT en cada llamada; servida por nginx | `src/UIs/web` |
| **Presentación del socio** | App del socio como **PWA** en React + Vite, instalable y con service worker; servida por nginx ([ADR-002](dev/credito-app/docs/adr/ADR-002-pwa-en-lugar-de-react-native.md)) | `src/UIs/movil` |
| **Negocio** | `core-api`: un solo servicio Groovy / Spring Boot en capas BCE, con JWT y roles por endpoint ([ADR-001](dev/credito-app/docs/adr/ADR-001-monolito-en-capas.md)) | `src/Services/core-api` |
| **Scoring** | Filtros *knock-out*, capacidad de pago y regresión logística explicable por variable, con coeficientes **ilustrativos** a recalibrar ([ADR-003](dev/credito-app/docs/adr/ADR-003-logit-con-coeficientes-ilustrativos.md)) | `control/MotorScoring.groovy` |
| **Datos** | Oracle: tablas, vistas `V_*` y el paquete `PKG_CREDITO` para desembolsos, pagos, cartera y provisiones ([ADR-004](dev/credito-app/docs/adr/ADR-004-logica-transaccional-en-pkg-credito.md)) | `src/Database/oracle` |
| **Integraciones** | REST síncrono hacia el core bancario, la nube privada y los servicios externos (buró, SB/SEPS, Registro Civil, listas), con idempotencia y conciliación ([ADR-006](dev/credito-app/docs/adr/ADR-006-integraciones-sincronas.md)). En desarrollo, simuladores dentro de core-api (perfil `simulador`) | `integracion/`, `simulador/` |
| **LOPDP y seguridad** | Consentimiento firmado y vigente como precondición del buró (también por FK), auditoría en `tb_auditoria`, PBKDF2/BCrypt, límite de intentos, CSP y cabeceras en nginx, secretos solo por variable de entorno | core-api, Oracle, nginx |
| **Despliegue** | Docker Compose: nginx + core-api + Oracle, un Compose de desarrollo y otro de release ([ADR-005](dev/credito-app/docs/adr/ADR-005-sin-redis-esb-ni-kubernetes.md)) | `deployments/docker-compose` |
| **DevOps** | `ci-cd.yml` detecta los proyectos afectados y corre formato, lint, typecheck, pruebas, CodeNarc, contrato de herramientas y validación de Compose; release con tag y artefactos, SAST y SonarQube | `.github/workflows`, `devops/` |

El detalle (despliegue, endpoints por etapa, motor y matriz de roles) está en [`dev/credito-app/docs/ARQUITECTURA.md`](dev/credito-app/docs/ARQUITECTURA.md).

### Hoja de ruta (arquitectura objetivo del SAD)

El SAD describe un **System-Monorepo de 7 capas** sobre la Nube Privada IaaS de la cooperativa. Lo siguiente forma parte de esa visión y **aún no está implementado**:

- **Analítica:** modelo de ML (XGBoost / Scikit-Learn) entrenado con la cartera histórica, explicabilidad con RAG y asistencia agéntica al analista; Streamlit para UAT.
- **Canal móvil nativo:** React Native (`.apk` / `.ipa`) si la institución exige presencia en tiendas o biometría del dispositivo.
- **Plataforma:** Identity Server (SSO con SAML2 / OAuth2 e integración LDAP/AD), API Manager, WAF, ESB y Message Queue, Guardrail LOPDP con cifrado de datos personales en reposo.
- **Orquestación:** motor BPMN para las etapas y la cobranza.
- **Infraestructura:** Kubernetes, IaC con Terraform / Ansible, APM y almacenamiento centralizado de logs.
- **Datos:** caché Redis opcional, repositorio BI / reporting.
- **Compartidos:** contratos OpenAPI (`openapi-v1.yaml`) como fuente única de las interfaces y una biblioteca de DTOs y seguridad común a las apps.

Cada elemento que pase a construirse debe llegar con su ADR.

---


## Documentación Arquitectónica (SAD)

El proyecto cuenta con un **Documento de Arquitectura de Software (SAD)** estructurado según la norma **ISO/IEC/IEEE 42010:2022** y el **Modelo de 4+1 Vistas de Kruchten**:

📄 **[Consultar el Documento SAD Completo en Markdown](docs/DAS.md)**

* **Vista de Casos de Uso**: Definición de actores y requerimientos significativos (ASRs).
* **Vista Lógica**: Separación en objetos Borde, Control y Entidad (Patrón BCE).
* **Vista de Procesos**: Flujo dinámico end-to-end de evaluación y scoring.
* **Vista de Implementación**: Estructura modular del monorepo en GitHub.
* **Vista de Despliegue**: Topología física de contenedores Docker para Web y Móvil.
* **Vista de Datos**: Modelo Entidad-Relación y diccionarios de datos detallados.

---

## Pilares Tecnológicos y Gobernanza LOPDP 

* **Seguridad & LOPDP**: Consentimiento firmado y vigente antes de consultar el buró, auditoría de accesos al expediente, roles por endpoint y secretos fuera del código. TLS en tránsito lo pone el despliegue de la institución; el cifrado de datos personales en reposo y los guardianes de prompts están en la hoja de ruta.
* **Eficiencia**: El motor de scoring es local a core-api y no depende de servicios remotos; el tiempo de respuesta lo marcan las consultas al core y al buró (con timeouts de 3 s de conexión y 8 s de lectura).
* **Escalabilidad**: Contenedores Docker sin estado de sesión (JWT); core-api puede replicarse detrás de nginx porque los contadores compartidos viven en Oracle.
* **Compromiso**: Inclusión financiera real para microempresarios y pequeños comerciantes del sur del Ecuador. 

---

*© 2026 Antera Labs — UTPL / Retos Empresariales Ascendere*
