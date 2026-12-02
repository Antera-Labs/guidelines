# Rol de Seguridad en PJL Crédito (LorenteScore)

> **Responsable del Rol**: Alberto Nicolás Herrera Salinas — Oficial de Seguridad y DevSecOps (**Antera Labs**)  
> **Proyecto**: Sistema de Scoring de Crédito Predictivo (`PJL Crédito · LorenteScore`)  
> **Cliente**: Cooperativa de Ahorro y Crédito "Padre Julián Lorente" Ltda. (COAC PJL)  
> **Rama Git**: `docs/rol-seguridad` · **Estándares**: ISO/IEC/IEEE 42010:2022 (4+1 Vistas) · OWASP Top 10 Web y Mobile · LOPDP

---

## 1. ¿Qué hace el rol de Seguridad en este proyecto?

El sistema trata datos personales y financieros de los socios (cédula, ingresos, historial en el Buró AVAL y en la central de riesgos, documentos del expediente), protegidos por la **LOPDP**. El rol de Seguridad **no se limita a revisar al final**: se encarga de que los datos solo se usen con autorización, de que cada acción quede registrada y de que ningún cambio llegue a producción sin pasar por revisiones automáticas.

Lo hace en dos frentes: construyendo la **capa 7 (DevOps) del monorepo**, que verifica la seguridad en cada cambio, y siguiendo los **controles de seguridad del producto** a través de las vistas del modelo 4+1.

### 1.1. Alcance en el pipeline (capa 7 · `.github/` y `devops/`)

| Área técnica | Rutas reales en el repositorio | Qué controla |
| :--- | :--- | :--- |
| **Pipeline CI/CD** | `.github/workflows/ci-cd.yml`<br>`devops/scripts/detect-projects.sh` | Detecta qué parte cambió (web, móvil, core-api o base de datos) y corre sus pruebas. El check requerido `ci-ok` impide unir un cambio si algo falla. |
| **Análisis de seguridad del código (SAST)** | `.github/workflows/sast.yml`<br>`.github/codeql/codeql-config.yml` | CodeQL (consultas `security-extended`) para Angular, React, Python y los workflows; CodeNarc y SpotBugs + FindSecBugs para el backend en Groovy. Los resultados quedan en la pestaña *Security*. |
| **Calidad del código** | `.github/workflows/sonarqube.yml` | SonarQube Cloud con Quality Gate, seguridad y cobertura; comenta en los PRs. |
| **Reglas de seguridad y LOPDP** | `devops/scripts/archivos-sensibles.sh`<br>`dev/pjl-credito/.husky/pre-commit`<br>`.github/dependabot.yml` | Nadie puede subir un `.env`, una llave, un keystore ni una copia de la base (datos personales). Las librerías nuevas con vulnerabilidades graves se bloquean y hay secret scanning con protección de push. |
| **Versiones y artefactos** | `.github/workflows/release.yml`<br>`.github/workflows/build.yml` | El build de producción solo ocurre al publicar una versión. Las imágenes se revisan con Trivy antes de subir a GHCR y cada archivo sale con su huella (`SHA256SUMS`) y firma de procedencia. |
| **Vuelta atrás (rollback)** | `.github/workflows/rollback.yml`<br>`devops/scripts/rollback.js` | Reactiva una versión anterior de forma controlada y, si se pide, revierte el código por un hotfix. |
| **Gobierno del repositorio** | `.github/rulesets/`<br>`.github/workflows/pr-policy.yml` | Nadie sube directo a `main` o `staging`; cada cambio necesita aprobación de otro integrante, checks en verde y cero alertas nuevas graves de CodeQL. Los tags de versión no se pueden mover ni borrar. |

### 1.2. Controles de seguridad del producto (`dev/pjl-credito/`)

Construidos por el equipo y revisados desde el rol de Seguridad:

| Control | Dónde vive | Para qué sirve |
| :--- | :--- | :--- |
| **Autenticación** | `core-api` · `config/SeguridadConfig.groovy`, `control/RecuperacionClave.groovy` | Sesión con JWT de duración limitada. La recuperación de clave usa un enlace de un solo uso que vence en 30 minutos y responde igual exista o no la cuenta. |
| **Autorización por rol** | `core-api` · `frontera/Controladores.groovy`, `frontera/MovilController.groovy` | 8 roles del personal más el socio, revisados en cada operación (`@PreAuthorize`). En la app, el socio solo ve sus propios datos. |
| **Consentimiento LOPDP** | `core-api` · `control/Servicios.groovy`<br>Oracle · `tb_consentimiento_lopdp` | El buró solo se consulta con un consentimiento vigente; la base lo exige con una llave foránea obligatoria en `tb_consulta_externa`. El socio puede revocarlo desde la app. |
| **Auditoría** | Oracle · `tb_auditoria` | Registra ingresos e intentos fallidos, evaluaciones, comité, desembolsos, pagos y consentimientos, con usuario e IP. |
| **Integridad del expediente** | `core-api` · `control/SolicitudServicio.groovy` | Solo admite ciertos tipos y formatos de documento y guarda una huella SHA-256 de cada archivo. |
| **Cabeceras de seguridad web** | `src/UIs/web/nginx.conf`, `src/UIs/movil/nginx.conf` | CSP, `X-Frame-Options`, `nosniff` y `Referrer-Policy` para reducir ataques desde el navegador. |

### 1.3. Alcance en documentación

| Artefacto documental | Ubicación | Aporte del rol de Seguridad |
| :--- | :--- | :--- |
| **Vista de Casos de Uso** | `docs/DAS.md` (sección 4) y SAD en Word | Especificación y diagramas de CU-01 a CU-06, con los puntos de control de consentimiento, identidad y permisos. |
| **Vista de Procesos** | `docs/DAS.md` (sección 7, versión 1.4.0) | Diagramas de secuencia SD-00 a SD-06 con su trazabilidad y los endpoints de cada flujo. |
| **Versionado de documentos** | `docs/V1` a `docs/V5`, `docs/ULTIMAS_VERSIONES.md` | Orden de los entregables por versión e índice de la versión vigente de cada artefacto. |
| **Guías del pipeline** | `CONTRIBUTING.md`, `devops/README.md` | Cómo trabajar con ramas, qué revisiones son obligatorias, cómo se publica una versión y qué falta. |
| **Informe por rol** | `docs/roles/seguridad/INFORME_VIEWPOINT_SEGURIDAD.md` | Contribución individual según la plantilla del curso: vistas 4+1, evidencias y relación con el DAS. |

> **Observación para exponer:** la sección 12 (Seguridad) del DAS todavía describe el borrador inicial: firma RSA, cifrado AES-256 de columnas, SQLAlchemy y una app Flutter con Keychain y SSL pinning. Lo construido usa JWT HS256, Oracle con SQL parametrizado en Groovy y una PWA en React. Alinear esa sección con lo implementado es uno de los arreglos pendientes del rol.

---

## 2. Cómo se conecta el rol de Seguridad con los otros 5 roles del equipo

```mermaid
flowchart LR
  SEG["Seguridad Lead\nAlberto Herrera\n(LOPDP · DevSecOps · OWASP)"]

  ARQ["Arquitecto de Software\nAndrés Cárdenas\n(SAD 4+1 · ArchiMate · EAI)"]
  FE["Frontend Lead\nJosue Pardo\n(Angular · React PWA)"]
  BE["Backend Lead\nAnthony Romero\n(Groovy · core-api)"]
  BD["Base de Datos Lead\nMartin Ruiz\n(Oracle · PKG_CREDITO)"]
  UX["UX/UI Lead\nRonald Calderón\n(Terrazas del escudo · WCAG 2.2 AA)"]

  SEG <-->|"Capa 7 DevOps, sección 12 / Vistas 4+1"| ARQ
  SEG <-->|"CodeQL, CSP, sesión / Apps y nginx"| FE
  SEG <-->|"SAST, JWT/RBAC, auditoría / Servicios"| BE
  SEG <-->|"Consentimiento, sin volcados, base sin datos de prueba / Esquema"| BD
  SEG <-->|"Flujo LOPDP, enmascaramiento / Pantallas de acceso"| UX
```

### 2.1. Matriz de conexión rol por rol

| Rol del equipo | Integrante | Qué le entrega Seguridad | Qué recibe Seguridad | Evidencia en el repositorio |
| :--- | :--- | :--- | :--- | :--- |
| **1. Arquitecto de Software** | Andrés Sebastián Cárdenas Armijos | • Capa 7 (DevOps) de la Vista de Implementación construida y trazada contra la sección 8.2 del DAS.<br>• Trazabilidad de los controles de seguridad por las vistas 4+1.<br>• Diferencias entre la sección 12 del DAS y lo construido. | • Organización del monorepo en 7 capas y la arquitectura EAI.<br>• Atributos de calidad y metas de seguridad (ASR) del DAS. | `docs/DAS.md` (secciones 3, 8 y 12), `devops/README.md` |
| **2. Base de Datos** | Martin Emanuel Ruiz Sánchez | • Bloqueo de volcados y respaldos de base en el repositorio (LOPDP).<br>• Paquete de base de cada versión sin datos de prueba.<br>• Revisión de las tablas de consentimiento y auditoría. | • Esquema Oracle con el consentimiento como llave foránea obligatoria de las consultas externas.<br>• Tabla de auditoría y migraciones. | `dev/pjl-credito/src/Database/oracle/`, `devops/scripts/archivos-sensibles.sh`, `devops/scripts/empaquetar.sh` |
| **3. Frontend** | Josue Xavier Pardo Chamba | • Análisis CodeQL de Angular y React y revisiones de formato, lint, tipos y pruebas en cada PR.<br>• Revisión de las cabeceras de seguridad (CSP) y del manejo de la sesión. | • Apps web y móvil, su configuración de nginx y el manejo del token en el cliente. | `src/UIs/web`, `src/UIs/movil`, `nginx.conf`, `.github/workflows/ci-cd.yml` |
| **4. Backend** | Anthony Joel Romero Yaguana | • Análisis CodeNarc y SpotBugs + FindSecBugs del core-api en cada cambio.<br>• Revisión de autenticación, permisos y recuperación de clave, con los arreglos priorizados para el próximo PR. | • core-api con JWT, roles por endpoint, consentimiento y auditoría.<br>• Diagramas de secuencia con las respuestas de seguridad (403, 422). | `dev/pjl-credito/src/Services/core-api/`, `.github/workflows/sast.yml` |
| **5. UX/UI** | Ronald Alexander Calderón Carpio | • Requisitos de privacidad para las pantallas: consentimiento claro y revocable, cédula enmascarada, mensajes neutros en la recuperación de clave. | • Flujo de consentimiento LOPDP, pantallas de acceso y recuperación, y borradores que se borran al cerrar sesión.<br>• Paridad de tokens verificada por el hook pre-commit. | `src/UIs/web/src/app/paginas/recuperar.ts`, `restablecer.ts`, `nucleo/borradores.ts`, `.husky/pre-commit` |

---

## 3. Trazabilidad de seguridad en el Value Stream (CU-01 a CU-06)

| Etapa | Caso de Uso | Control de seguridad | Dónde se verifica |
| :--- | :--- | :--- | :--- |
| **1. Solicitud y captación** | CU-01 | Consentimiento LOPDP firmado (versión del texto, IP y canal); validación de identidad y listas de control; documentos con huella SHA-256. | SD-01 · 403 sin consentimiento, 422 ante coincidencias en listas |
| **2. Recolección y consolidación** | CU-02 | El buró y la central de riesgos solo se consultan con consentimiento vigente, ambos ligados a la misma autorización. | SD-02 · llave foránea obligatoria en `tb_consulta_externa` |
| **3. Evaluación y score** | CU-03 | Evaluación automática auditada; solo asesor, analista y riesgo pueden ejecutarla. | `@PreAuthorize` y `tb_auditoria` |
| **4. Decisión crediticia** | CU-04 | Solo el comité resuelve los casos dudosos; la solicitud se bloquea mientras se procesa. | SD-04 · rol COMITE y `SELECT … FOR UPDATE` |
| **5. Formalización y desembolso** | CU-05 | Solo operaciones formaliza y desembolsa; queda en la auditoría. | SD-05 · rol OPERACIONES |
| **6. Seguimiento y cobranza** | CU-06 | En la app, el socio solo ve y paga sus propios créditos; cada pago queda auditado. | Filtro por `idSocio` del token |

---

## 4. Estructura sugerida para la exposición del rol de Seguridad

1. **Propósito del rol (1 min):** por qué un sistema de crédito con datos del buró necesita seguridad desde el diseño: LOPDP, auditoría y control de quién hace qué.
2. **Capa 7 de la Vista de Implementación (3 min):** recorrer el pipeline (Sección 1.1): CI/CD, análisis de seguridad, bloqueo de secretos, versiones firmadas y rollback. Mostrar la pestaña *Security* y un comentario de SonarQube en un PR.
3. **Controles del producto (2 min):** autenticación, roles, consentimiento LOPDP y auditoría (Sección 1.2), con la trazabilidad por el Value Stream (Sección 3).
4. **Conexión con los otros 5 roles (2 min):** diagrama y matriz de la Sección 2.
5. **Aportes al DAS y cierre (2 min):** Vista de Casos de Uso, Vista de Procesos y versionado de documentos. Cerrar con lo pendiente: alinear la sección 12 del DAS y los arreglos de seguridad del próximo PR.
