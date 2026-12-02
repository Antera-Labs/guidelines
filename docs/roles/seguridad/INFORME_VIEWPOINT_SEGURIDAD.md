# Informe Individual por Rol – Seguridad

**Modelo 4+1 de Kruchten – Primer Bimestre**  
**Asignatura**: Arquitectura de Software (DSOF_4069) | Proyecto Ascendere – Retos Empresariales  
**Caso de Estudio**: Sistema de Scoring de Crédito Predictivo (`PJL Crédito · LorenteScore`)  
**Cliente**: Cooperativa de Ahorro y Crédito "Padre Julián Lorente" Ltda.

---

## 1. Datos generales

| Campo | Detalle |
| :--- | :--- |
| **Nombre del estudiante** | Herrera Salinas Alberto Nicolás |
| **Paralelo** | A |
| **Nombre del equipo / Proyecto** | Antera Labs / Sistema de Scoring de Crédito Predictivo (LorenteScore) |
| **Rol desempeñado** | Seguridad (Oficial de Seguridad y DevSecOps -LOPDP) |
| **Fecha de entrega** | 28/11/2026 |

---

## 2. Descripción del rol

LorenteScore maneja datos muy sensibles de los socios (cédula, ingresos, historial en el Buró AVAL y en la central de riesgos, documentos del expediente), protegidos por la **Ley Orgánica de Protección de Datos Personales (LOPDP)**. Mi rol en el equipo fue asegurar que esa información solo se use con autorización, que cada acción quede registrada y que ningún cambio llegue a producción sin revisiones automáticas. En el primer bimestre mis responsabilidades fueron:

- **Construir la capa 7 (DevOps) del monorepo:** el pipeline de integración y entrega continua (CI/CD) con análisis de seguridad, publicación de versiones y vuelta atrás controlada.
- **Gobernar el repositorio:** reglas de ramas, revisiones obligatorias y bloqueo de secretos y datos personales.
- **Revisar la seguridad del sistema:** contrastar los controles que construyó el equipo con lo que promete el DAS y dejar los arreglos para el próximo PR.
- **Aportar a la documentación de arquitectura:** Vista de Casos de Uso, Vista de Procesos y el versionado de los documentos.

---

## 3. Contribución individual

Mi aporte se concentra en la **Vista de Implementación** (la capa 7 del monorepo) y en seguir los controles de seguridad a través de las demás vistas del modelo 4+1. Lo organizo según las orientaciones del rol de Seguridad.

### 3.1. Autenticación, autorización y protección de datos

Revisé e inventarié los mecanismos de seguridad que construyó el equipo en el `core-api` y en las apps, y los relacioné con la arquitectura:

- **Autenticación:** inicio de sesión con token JWT de duración limitada; la recuperación de clave usa un enlace de un solo uso que vence a los 30 minutos y no revela si la cuenta existe.
- **Autorización:** 8 roles del personal más el socio. Cada operación revisa el rol (por ejemplo, solo operaciones desembolsa y solo el comité resuelve los casos dudosos) y en la app el socio solo ve sus propios créditos.
- **Protección de datos (LOPDP):** el buró solo se consulta con un consentimiento vigente, y la base de datos lo exige; cada documento guarda una huella SHA-256 y una bitácora de auditoría registra quién hizo qué y desde dónde.
- **Protección en el repositorio:** el pipeline impide subir contraseñas, llaves o copias de la base; el paquete de base de cada versión sale sin datos de prueba y el despliegue de las versiones no arranca sin claves reales.

Como el sistema sigue en desarrollo, lo que hay que corregir quedó priorizado para un próximo PR.

### 3.2. Componentes de seguridad en la organización del sistema

La Vista de Implementación del DAS (secciones 8.1 y 8.2) organiza el software en un monorepo de 7 capas. La **capa 7, DevOps**, tiene la tarea de automatizar las pruebas, verificar las reglas de seguridad y LOPDP y entregar cada versión de forma controlada. Esa capa es la que construí, con estos componentes (detalle en el Anexo A):

- **Pipeline CI/CD** (`.github/workflows/ci-cd.yml`): detecta qué parte cambió y corre sus pruebas; si algo falla, el cambio no se une.
- **Análisis de seguridad del código** (`sast.yml` y `sonarqube.yml`): CodeQL, CodeNarc, SpotBugs + FindSecBugs y SonarQube Cloud, con resultados en la pestaña Security y en los PRs.
- **Reglas de seguridad y LOPDP:** bloqueo de archivos sensibles y de librerías con vulnerabilidades graves, y secret scanning con protección de push.
- **Versiones y vuelta atrás** (`release.yml`, `build.yml` y `rollback.yml`): imágenes revisadas con Trivy antes de publicarse, artefactos con huella y firma de procedencia, y regreso controlado a una versión anterior.
- **Gobierno del repositorio** (`.github/rulesets/` y `pr-policy.yml`): nadie sube directo a `main` o `staging` y cada cambio necesita aprobación y revisiones en verde.

El pipeline también protege a las demás capas: analiza la Presentación (`src/UIs`) y el Negocio (`src/Services/core-api`), valida la Infraestructura (`deployments/docker-compose`) y empaqueta los Datos (`src/Database`) sin información de prueba. Las capas de Plataforma (firewall, servidor de identidad) y Compartidos (librería de seguridad) están descritas en el DAS, pero aún no existen en el repositorio.

### 3.3. Trazabilidad de los controles a través de las vistas

| Vista 4+1 | Control de seguridad | Dónde se materializa |
| :--- | :--- | :--- |
| **+1 Escenarios** | Consentimiento LOPDP antes de consultar el buró (CU-01, CU-02); permisos por rol en las seis etapas (CU-01 a CU-06). | Casos de uso del DAS (sección 4) |
| **Lógica** | Entidades de seguridad: usuario, rol, consentimiento LOPDP y auditoría. | Modelo de clases y tablas `tb_consentimiento_lopdp` y `tb_auditoria` |
| **Procesos** | SD-01 responde 403 sin consentimiento; SD-02 liga las consultas al buró y a la central de riesgos a la misma autorización; SD-04 y SD-05 restringen comité y desembolso por rol. | Diagramas de secuencia (sección 7) y endpoints del `core-api` |
| **Implementación** | Análisis de seguridad, bloqueo de secretos y de librerías vulnerables, revisión obligatoria de cambios. | Capa 7: `.github/` y `devops/` |
| **Despliegue** | Imágenes inmutables y firmadas; el despliegue no arranca sin claves reales. El despliegue en la nube de la cooperativa aún no está implementado. | Releases, GHCR y `docker-compose.release.yaml` |

### 3.4. Aportes a otras vistas y a la documentación

- **Vista de Casos de Uso (sección 4 del DAS):** especificación y diagramas de los casos de uso CU-01 a CU-06, donde se marcan los puntos de control como el consentimiento y la validación de identidad.
- **Vista de Procesos (DAS versión 1.4.0):** diagramas de secuencia SD-00 a SD-06 con su trazabilidad a casos de uso y clases, y los endpoints que usa cada flujo.
- **Documentación del repositorio:** versionado de `docs/V1` a `docs/V5` con el índice `ULTIMAS_VERSIONES.md`, correcciones al `DAS.md` y las guías `CONTRIBUTING.md` y `devops/README.md`.

---

## 4. Evidencias de la contribución

Repositorio del equipo: <https://github.com/Antera-Labs/guidelines>

- **Pipeline (capa 7):** [`.github/workflows/`](../../../.github/workflows/) (`ci-cd.yml`, `sast.yml`, `sonarqube.yml`, `release.yml`, `build.yml`, `rollback.yml`, `pr-policy.yml`), [`.github/rulesets/`](../../../.github/rulesets/), [`.github/codeql/`](../../../.github/codeql/) y [`devops/scripts/`](../../../devops/scripts/) con sus pruebas.
- **Resultados del análisis:** pestaña *Security* del repositorio (CodeQL, CodeNarc, SpotBugs) y los comentarios de SonarQube Cloud en los PRs.
- **Reglas de seguridad y LOPDP:** [`devops/scripts/archivos-sensibles.sh`](../../../devops/scripts/archivos-sensibles.sh), el hook [`dev/pjl-credito/.husky/pre-commit`](../../../dev/pjl-credito/.husky/pre-commit) y [`docker-compose.release.yaml`](../../../dev/pjl-credito/deployments/docker-compose/docker-compose.release.yaml).
- **Documentación:** [`CONTRIBUTING.md`](../../../CONTRIBUTING.md), [`devops/README.md`](../../../devops/README.md), [`docs/ULTIMAS_VERSIONES.md`](../../ULTIMAS_VERSIONES.md) y las carpetas `docs/V1` a `docs/V5` (commits “Versionamiento de docs” y “Documentacion”).
- **DAS:** sección 4 (Vista de Casos de Uso), sección 7 (Vista de Procesos) y la entrada 1.4.0 del registro de cambios de [`docs/DAS.md`](../../DAS.md).

---

## 5. Relación con el Documento de Arquitectura de Software (DAS)

- **Sección 4 - Vista de Casos de Uso:** la elaboré; define los escenarios donde aparecen los controles de consentimiento, identidad y permisos.
- **Sección 7 - Vista de Procesos (versión 1.4.0):** la elaboré; los diagramas de secuencia muestran dónde se valida la seguridad en cada flujo.
- **Sección 8.2 - capa 7 DevOps:** el pipeline cumple lo que el DAS pide para esta capa (Anexo B).
- **Sección 8.5 - trazabilidad entre vistas:** la tabla 3.3 de este informe sigue los controles de seguridad por cada vista.
- **Sección 12 - Seguridad:** se nutre de la revisión de seguridad; su actualización para reflejar lo construido queda para el próximo PR.

---

## 6. Reflexión breve

Comparar el código real con el DAS me mostró que lo documentado y lo construido se separan rápido cuando cambia la tecnología (el DAS hablaba de FastAPI, PostgreSQL y Flutter; el sistema usa Groovy, Oracle y una PWA). Un control de seguridad solo cuenta si se puede comprobar en el código o en el pipeline.

También aprendí que el rol de Seguridad no es solo instalar herramientas, sino decidir dónde va cada control, cuál bloquea y cuál solo avisa, y cómo un hallazgo se convierte en una tarea. Este trabajo le da a la arquitectura una base verificable: cada cambio pasa por las mismas revisiones y cada versión se puede rastrear hasta su origen.

---

## 7. Anexos

### Anexo A. Componentes de la capa 7 y su función de seguridad

| Componente | Dónde está en el repositorio | Qué hace y por qué importa |
| :--- | :--- | :--- |
| **Pipeline CI/CD** | `.github/workflows/ci-cd.yml` | Detecta qué parte del sistema cambió (web, móvil, core-api o base de datos) y corre sus pruebas y revisiones. Si algo falla, el cambio no se puede unir. |
| **Análisis de seguridad (SAST)** | `.github/workflows/sast.yml` y la configuración de CodeQL | CodeQL para Angular, React y Python; CodeNarc y SpotBugs + FindSecBugs para el backend en Groovy. Los resultados quedan en la pestaña Security. |
| **Calidad del código** | `.github/workflows/sonarqube.yml` | SonarQube Cloud mide calidad, seguridad y cobertura de pruebas y comenta en los PRs. |
| **Reglas de seguridad y LOPDP** | `devops/scripts/archivos-sensibles.sh`, revisión de dependencias y hook pre-commit | Impide subir contraseñas, llaves o copias de la base (datos personales) y bloquea librerías nuevas con vulnerabilidades graves. |
| **Versiones y artefactos** | `.github/workflows/release.yml` y `build.yml` | Arma cada versión con sus notas; revisa las imágenes con Trivy antes de publicarlas y firma cada archivo para probar de dónde salió. |
| **Vuelta atrás (rollback)** | `.github/workflows/rollback.yml` | Permite volver a una versión anterior de forma controlada. |
| **Gobierno del repositorio** | `.github/rulesets/`, `pr-policy.yml` y `CONTRIBUTING.md` | Nadie sube directo a `main` o `staging`; cada cambio necesita aprobación y revisiones en verde, y las versiones publicadas no se pueden borrar. |
| **Pruebas del propio pipeline** | `devops/scripts/*.test.js` | El pipeline también tiene pruebas, para que un control no deje de funcionar sin que nadie lo note. |

### Anexo B. Cumplimiento de lo que pide el DAS para la capa 7

| Lo que pide el DAS (sección 8.2) | Cómo quedó implementado | Estado |
| :--- | :--- | :---: |
| Pipeline definido como workflows YAML | `ci-cd.yml` como pipeline principal y 6 workflows especializados | Hecho |
| Análisis estático con SonarQube | `sonarqube.yml` con SonarQube Cloud | Hecho |
| Reportes de seguridad SAST | CodeQL, CodeNarc y SpotBugs + FindSecBugs en la pestaña Security | Hecho |
| Pruebas de seguridad en ejecución (DAST) | Necesitan un entorno de pruebas desplegado, que todavía no existe | Pendiente |
| Verificación de reglas de seguridad y LOPDP | Bloqueo de archivos sensibles y de librerías vulnerables; despliegue sin contraseñas por defecto | Hecho |
| Pruebas y cobertura | Pruebas automáticas en cada cambio; cobertura de la web en SonarQube | Parcial |
| Registro de artefactos | GitHub Releases e imágenes en GHCR, firmadas | Hecho |
| Scripts de release y rollback | `release.js`, `rollback.js` y `rollback-codigo.sh` | Hecho |
| Promoción a QA y producción en la nube de la cooperativa | Promoción de `staging` a `main` con aprobación. El despliegue en la nube todavía no está implementado: el pipeline marca dónde irá y publica los artefactos listos para instalar | Pendiente |
