# DevOps · capa 7 del System-Monorepo

Pipelines CI/CD DevSecOps del repositorio (SAD § 8.2, capa 7: `/.github` y `/devops`). El flujo para quien contribuye está en [`CONTRIBUTING.md`](../CONTRIBUTING.md). Este documento explica cómo está armado, por qué y qué falta.

## Qué hay

| Ruta | Contenido |
|---|---|
| `.github/workflows/` | Los 8 workflows (abajo) |
| `.github/rulesets/` | Protección de `main`, `staging`, las ramas `rol/*` y los tags `v*`, y nombres de rama permitidos |
| `.github/labeler.yml` | Etiquetas por carpeta, incluida `docs` |
| `.github/codeql/codeql-config.yml` | Consultas `security-extended` y rutas ignoradas |
| `devops/scripts/` | Lógica del pipeline, con pruebas: `node --test "devops/scripts/**/*.test.js"` |
| `devops/setup-repo.sh` | Configuración del repo en GitHub (idempotente) |

## Workflows

```mermaid
flowchart LR
  PRR["PR a rol/*"] --> POL
  PRR --> CI
  PR[PR a staging o main] --> POL[pr-policy.yml<br/>check pr-policy]
  PR --> CI[ci-cd.yml<br/>check ci-ok]
  PR --> SAST[sast.yml<br/>CodeQL · CodeNarc · SpotBugs]
  PRS[PR a staging] --> SQ[sonarqube.yml<br/>check SonarQube Quality Gate]
  PUSH[push a staging o main] --> CI
  CI -->|ci-ok verde| REL[release.yml<br/>tag vX.Y.Z + notas]
  CI -->|ci-ok verde, staging| SQ
  CRON[lunes] --> REP[sonar-reporte.yml<br/>PDF + issue semanal]
  REL --> BUILD[build.yml<br/>artefactos e imágenes]
  RB[rollback.yml<br/>manual] --> BUILD
```

| Workflow | Cuándo | Qué hace |
|---|---|---|
| `pr-policy.yml` | PR a `rol/*`/`staging`/`main` | Rama, título, issue opcional y vista previa de la promoción. Sin comentarios en el PR |
| `ci-cd.yml` | PR a `rol/*`/`staging`/`main` y push a `staging`/`main` | CI por proyecto afectado, con cobertura y FindSecBugs bloqueante. En `main`, encadena el release; en `staging`, el análisis de Sonar |
| `sast.yml` | PR y push a `staging`/`main`, y semanal | CodeQL; para Groovy, CodeNarc y SpotBugs + FindSecBugs (SARIF a *Security*) |
| `sonarqube.yml` | PR a `staging`, y push a `staging` desde `ci-cd.yml` | SonarQube Cloud con cobertura, Quality Gate y la próxima versión como `sonar.projectVersion` |
| `sonar-reporte.yml` | Lunes 08:00 (Guayaquil) y manual | Reporte de SonarQube Cloud con la Web API: issues nuevos, Quality Gate y métricas. PDF como artefacto e issue `reporte:sonar` |
| `release.yml` | Desde `ci-cd.yml` | Tag, GitHub Release con notas y sección Documentación |
| `build.yml` | Desde `release.yml` o `rollback.yml` | El único build de producción: archivos, imágenes, SHA256SUMS, procedencia |
| `rollback.yml` | Manual | Reactiva una versión anterior; revert de código opcional |

`GITHUB_TOKEN` no dispara otros workflows, por eso release y build se encadenan con `uses:` y `needs:`, no con eventos.

Los jobs de `ci-cd.yml` llevan en el nombre su etapa: **1** detectar proyectos, **2** verificar en paralelo (apps, servicios, productos, pipeline, seguridad), **3** `ci-ok` y **4** release y SonarQube Cloud. `ci-ok`, `pr-policy` y `SonarQube Quality Gate` son contextos de checks obligatorios en los rulesets: renombrarlos exige actualizar `.github/rulesets/` y correr `setup-repo.sh`.

## Cumplimiento del SAD (§ 8.2, capa 7)

| Pide el SAD | Cómo se cumple | Estado |
|---|---|---|
| Workflows YAML (`.github/workflows/ci-cd.yml`) | `ci-cd.yml` como pipeline principal, más los workflows especializados | Hecho |
| Compilación | Solo en el release (`build.yml`), por decisión del equipo: los PRs no generan builds | Hecho |
| Pruebas unitarias/integración | `npm test` (Vitest), `./gradlew test` y `pytest` (servicios Python) en cada PR | Hecho (unitarias). Integración: pendiente del equipo |
| Análisis estático (SonarQube) | `sonarqube.yml` (SonarQube Cloud gratuito) sobre `staging`, la rama de integración; reporte semanal en `sonar-reporte.yml` | Hecho, falta el token (§ Puesta en marcha) |
| Reportes de calidad/seguridad (SAST) | CodeQL, CodeNarc y SpotBugs + FindSecBugs en *Security*; Sonar | Hecho |
| Reportes de cobertura | Apps: `test:coverage` (lcov), también en SonarQube Cloud. core-api: JaCoCo. `ci-cd.yml` los publica en el resumen del run y como artefacto `cobertura-<proyecto>` | Hecho |
| Reportes DAST | Requiere un entorno desplegado | Pendiente: no hay QA desplegado |
| Verificación de reglas de seguridad/LOPDP | Archivos sensibles (secretos, llaves, volcados), dependency review, secret scanning con push protection, Compose del release sin secretos por defecto | Hecho |
| Registro de artefactos | GitHub Releases (archivos) y GHCR (imágenes), con firma de procedencia | Hecho |
| Scripts de release y rollback | `devops/scripts/release.js`, `rollback.js`, `rollback-codigo.sh` | Hecho |
| Promoción controlada hacia QA y producción en la IaaS | Promoción `staging → main` con aprobación y checks; los artefactos quedan listos para la IaaS | Deploy pendiente (fuera de alcance) |

## Análisis por lenguaje

| Código | SAST | Calidad | Cobertura |
|---|---|---|---|
| Angular / React (`web-trx/`, `app-socio/`) | CodeQL | SonarQube Cloud | Vitest → lcov |
| Groovy (`core-api`) | SpotBugs + FindSecBugs (bloquea) | CodeNarc (bloquea prioridad 1) | JaCoCo (fuera de Sonar, que no analiza Groovy) |
| Python (`scripts/`, `scoring-ml`) | CodeQL | SonarQube Cloud; `pytest` en el job `python` | — |
| Workflows de Actions | CodeQL | actionlint | — |
| Dockerfiles / Compose | Trivy (imágenes, en el release) | SonarQube Cloud | — |
| PL/SQL (Oracle) | — | — (solo planes de pago) | — |

## Decisiones

- **`main` es la rama por defecto** y el trabajo entra por la rama de cada rol (`rol/<rol>`), que se integra en `staging`.
- **Los roles se integran con merge commit.** Las ramas `rol/*` son permanentes: con squash, Git no reconocería lo ya integrado y repetiría los conflictos. Además, el commit de cada PR conserva su SHA y las notas de versión lo encuentran. El ruleset de `staging` solo permite ese método, también para Dependabot.
- **Las ramas de rol no piden aprobación.** Cada integrante responde por la suya; la revisión está en el PR hacia `staging`. CodeQL y SonarQube Cloud tampoco corren ahí: el plan Free de Sonar solo analiza `staging` y los PRs hacia ella.
- **La lista de roles vive en `devops/scripts/rules.js`** (`ROLES`). Al cambiarla, actualiza `ramas-de-rol.json` y `nombres-de-rama.json` (una prueba falla si no coinciden) y corre `setup-repo.sh`.
- **SonarQube Cloud analiza `staging`.** El plan Free analiza una sola rama y los PRs hacia ella. En Sonar, la rama principal se renombró a `staging`, donde se integra el trabajo. `main` no se analiza: la promoción ya pasó el Quality Gate en `staging`, y un hotfix entra a Sonar con la sincronización `main → staging`.
- **«Código nuevo» por versión.** Definición *Previous version*. Cada análisis de `staging` envía la próxima versión (`version-sonar.js`, la misma del resumen de staging): el código nuevo es lo acumulado desde el último release y vuelve a cero con cada promoción. Las notas de cada release enlazan a las versiones en Sonar.
- **Reporte semanal sin correo.** El PDF queda como artefacto (90 días) y el resumen en un issue `reporte:sonar`; cada issue nuevo cierra el anterior. No publica el autor de los issues (correo del commit): el repo es público.
- **Advertencias de SonarQube Cloud que se aceptan:**
  - *Gradle project without prior build output*: el scanner ve `build.gradle` y prepara el análisis de Java, pero el repo no tiene código Java (core-api es Groovy, que Sonar no analiza). No afecta los resultados.
  - *Data Dictionary is not configured for the PLSQL analyzer*: cuatro reglas de PL/SQL (S3641, S3921, S3651, S3618) necesitan conectarse a un Oracle con el esquema durante el análisis (`sonar.plsql.jdbc.*`). El job de Sonar no levanta Oracle; el esquema lo valida el job de integración. El resto de las reglas de PL/SQL sí corre.
  - *Cannot parse tsconfig*: los `tsconfig*.json` de Angular llevan comentarios; Sonar los lee como JSON estricto y los salta. TypeScript los usa igual.
- **Alcance del análisis solo con `sonar.exclusions`.** SonarQube Cloud analiza todo el proyecto y ya no acepta `sonar.sources`, `sonar.tests` ni `sonar.test.inclusions`. La lista está en `SONAR_EXCLUSIONES` (`sonarqube.yml`) e incluye imágenes, binarios, Office y logs, que antes daban errores de codificación.
- **El SQL no cuenta para la cobertura.** El Quality Gate de Sonar pide 80 % en código nuevo y el CI no genera cobertura de SQL, así que cada migración sumaba líneas al 0 %. `SONAR_SIN_COBERTURA` (`sonarqube.yml`) excluye `**/database/**/*.sql` solo de esa métrica; el resto del análisis sigue igual. El job de integración valida el esquema; las migraciones se prueban a mano con `tests/database/migraciones_test.sh`.
- **Dependencias de Python con lock y hashes.** El CI instala con `pip install --require-hashes --only-binary :all:` desde archivos `.lock`: versiones resueltas fijas, incluidas las transitivas, y solo wheels, sin ejecutar `setup.py` de terceros (reglas de Sonar `githubactions:S8541` y `S8544`). Ver § Dependencias de Python.
- **Sin bot que comente:** `pr-policy` deja el resultado en su check. Sí ajusta títulos, el `Closes #N` del issue opcional y las etiquetas.
- **El build solo en el release.** Contrapartida: un error que solo aparece al compilar (p. ej. una plantilla de Angular) se detecta en `main` después de fusionar la promoción, no antes. Si pasa, el release sale sin artefactos. Si fue un fallo pasajero, basta con *Re-run failed jobs*; si es del código, se corrige con un hotfix, que publica la versión siguiente con sus artefactos.
- **Las herramientas del producto mandan.** Las versiones de JDK y Node salen de `mise.toml` (`jdx/mise-action`), y el CI corre `scripts/run-tests.sh contrato`, el mismo chequeo con que arranca `make test`.
- **CodeNarc bloquea desde el inicio solo la prioridad 1**, con un conjunto de reglas elegido a mano (basic, exceptions, imports, unnecessary). Línea base de core-api: 0 / 4 / 9 (prioridad 1 / 2 / 3).
- **SpotBugs + FindSecBugs bloquea con cualquier hallazgo**, dentro de `ci-cd.yml` porque el check obligatorio es `ci-ok`; `sast.yml` lleva el detalle a *Security*. Analiza solo la categoría `SECURITY`, con confianza baja, y excluye la plomería que genera Groovy. Línea base: 0 hallazgos, con los falsos positivos revisados en `spotbugs-exclude.xml`. El aviso `MISSING CLASS` del log y de `main.sarif` no bloquea: Groovy 5 deja en el bytecode referencias a closures anidadas con otro número (p. ej. `_closure18` por `_closure17`); las clases reales están en `build/classes`, que es lo que se analiza.
- **Sumideros de SQL propios** (`core-api/config/spotbugs/sumideros-sql.txt`): FindSecBugs no conoce `NamedParameterJdbcTemplate`, así que se declaran sus métodos y los de `Bd`. El hallazgo sale en quien arma el SQL. `SumiderosSqlTest` falla si una firma cambia y la lista no; `FiltrosSqlTest` sostiene las exclusiones de las consultas con filtros.
- **La cobertura informa, no bloquea:** no hay un mínimo acordado. Sí falla el job si el reporte no se genera.
- **Dependabot agrupa minor y patch** de npm y Gradle en un PR semanal; las major van aparte. GitHub lee `dependabot.yml` de `main`: rige desde la promoción.
- **Imágenes inmutables:** `vX.Y.Z` y el SHA del commit, nunca `latest`. Si la etiqueta ya existe en GHCR, se reutiliza en vez de subir otra. Trivy bloquea la publicación con vulnerabilidades críticas o altas que tengan corrección; el criterio es fijo (sin variable que lo rebaje, sin exclusiones ni `.trivyignore`).
- **Jobs de release sin cachés:** un job que publica no restaura nada que un PR haya podido escribir.

## Dependencias de Python

Cada `requirements*.txt` del producto es la entrada (lo que se pide, con `==`). Al lado va su `.lock`, generado con [uv](https://docs.astral.sh/uv/) para Linux x86_64 y Python 3.12 (la versión del `Dockerfile` de scoring-ml), con hashes:

| Lock (en `dev/pjl-credito/`) | Entrada | Lo usa |
|---|---|---|
| `scoring-ml/requirements.lock` | `scoring-ml/requirements.txt` | `scoring-ml/Dockerfile`, imagen que se despliega |
| `scoring-ml/requirements-dev.lock` | `scoring-ml/requirements-dev.txt` | `ci-cd.yml`, job de servicios Python |
| `tests/scripts/requirements.lock` | `tests/scripts/requirements.txt` | `ci-cd.yml`, pruebas de los generadores |
| `iac/ansible/requirements.lock` | `iac/ansible/requirements.txt` | `ci-cd.yml`, sintaxis de Ansible y `ansible-lint` |
| `tests/cobertura-python.lock` | `requirements-dev.txt` y `tests/scripts/requirements.txt` juntas | `sonarqube.yml`, cobertura de Python (un solo entorno) |

**Al cambiar un `requirements*.txt`, regenera su lock** (`scoring-ml/requirements.txt` alimenta tres: el de la imagen, el de desarrollo y el combinado). El comando exacto está en la cabecera de cada `.lock`; desde `dev/pjl-credito`:

```bash
uv pip compile --generate-hashes --python-version 3.12 --python-platform x86_64-unknown-linux-gnu --only-binary :all: scoring-ml/requirements-dev.txt -o scoring-ml/requirements-dev.lock
```

`pip` no detecta un lock desactualizado, porque solo lee el `.lock`. Lo detecta `scripts/run-tests.sh contrato`, que corre en el CI: compara cada `.txt` con su lock, y el lock de la imagen con el de desarrollo. Las dependencias transitivas quedan fijas y Dependabot solo cubre `iac/ansible/requirements.txt`: para recibir los demás parches, regenera los locks con `--upgrade`. Los scripts locales (`run-tests.sh`) siguen instalando desde los `.txt`.

**PR de Dependabot para Ansible.** Solo cambia el `.txt`, así que el contrato falla hasta regenerar `iac/ansible/requirements.lock` en esa rama. Si sube `ansible`, pon en `iac/ansible/requirements.yml` las versiones de `ansible.posix` y `ansible.utils` que trae el paquete (`ansible-galaxy collection list`): con otra versión, el CI vuelve a depender de galaxy.ansible.com.

## Hallazgos al montar el pipeline

1. **SpotBugs se caía en silencio.** El plugin `io.spring.dependency-management` aplica el BOM de Spring Boot también a las configuraciones de las herramientas, y bajaba `commons-lang3` de 3.21.0 a 3.17.0 (`NoClassDefFoundError`). Como el build usa `ignoreFailures`, salía en verde y sin hallazgos. Corregido en `build.gradle`: las herramientas resuelven las versiones que piden.
2. **FindSecBugs no ve las llamadas de Groovy dinámico**, porque pasan por `CallSite`. Resuelto en `entidad/` (la capa SQL) con `@CompileStatic` y los sumideros propios. **Límite vigente:** los servicios de `control/` siguen siendo dinámicos, así que un SQL mal armado ahí no se detecta. Incluye la clase `EvaluacionServicio`: el `@CompileStatic` de `EvaluacionServicio.groovy` es solo del evento `DatosConsolidados`, declarado en el mismo archivo. Hoy hay dos `UPDATE` con columnas dinámicas (en `EvaluacionServicio` y en `SolicitudServicio.actualizarSocio`): revisados, sus columnas son constantes del código.
3. **`application.yml` trae secretos de desarrollo por defecto** (`PJL_JWT_SECRET`, `PJL_DB_PASSWORD`). Si el jar arranca sin esas variables, usa los valores de desarrollo. El Compose del release las exige (`${VAR:?}`). Recomendación: un perfil de producción sin valores por defecto.
4. **`dev/pjl-credito/.github/workflows/build-test.yml` no corre en este repo:** GitHub solo lee `.github/` de la raíz. Sirve si `pjl-credito` pasa a su propio repo. Aquí lo reemplaza `ci-cd.yml`.
5. **Prettier y las plantillas embebidas de Angular:** a veces hace falta correr `npm run format` dos veces para que quede estable.

## Puesta en marcha

1. **Arranque:** fusiona en `main` el PR que trae el pipeline. Mientras no exista `staging`, `pr-policy` lo acepta como arranque.
2. **Repo:** `devops/setup-repo.sh Antera-Labs/guidelines` (admin, con `gh auth login`).
3. **SonarQube Cloud** (plan Free; el repo es público):
   1. Entra a sonarcloud.io con GitHub, importa la organización `Antera-Labs` y el repo `guidelines`. Queda la organización `antera-labs` y la clave `Antera-Labs_guidelines`, los valores por defecto del workflow; si son otros, ajusta las variables `SONAR_ORGANIZATION` y `SONAR_PROJECT_KEY`.
      - SonarQube Cloud propone configurar Gradle (plugin `org.sonarqube` y `./gradlew build sonar`) porque encuentra `build.gradle`. **No lo sigas:** ese plugin analiza solo core-api, que es Groovy y Sonar no lo analiza, y reemplazaría el análisis del monorepo que hace `sonarqube.yml`.
   2. En el proyecto: *Administration → Analysis Method* → **apagar Automatic Analysis**.
   3. *Branches*: **renombrar la rama principal de `main` a `staging`** (plan Free: es la única rama que se analiza).
   4. *Administration → New Code*: **Previous version**. El primer análisis con versión marca todo como código nuevo; para evitar un Quality Gate en rojo, fija una vez *Specific version* con `api/new_code_periods/set` o espera a la siguiente promoción.
   5. Genera un token (*My Account → Security*) y guárdalo: `gh secret set SONAR_TOKEN --repo Antera-Labs/guidelines`. Lo usan el análisis y el reporte semanal.
   6. Vuelve a correr `devops/setup-repo.sh`: aplica el check `SonarQube Quality Gate` en el ruleset de `staging` y crea la etiqueta `reporte:sonar`.
4. **GHCR:** tras el primer release, revisa en *Packages* que las imágenes sean públicas. Deberían heredar la visibilidad del repo; si no, cámbiala en la configuración de cada paquete, o el Compose del release no podrá descargarlas sin credenciales.

## Pendientes

| Pendiente | Qué falta |
|---|---|
| Deploy a la Nube Privada IaaS | Job `desplegar` en `release.yml` y `rollback.yml` (ya hay un lugar marcado), con environment `produccion` y aprobación |
| DAST | Un entorno de QA desplegado contra el que escanear |
| React Native | Hoy `app-socio` es React + Vite (PWA). Con el proyecto Android nativo, el release genera el `.apk` firmado; el `.ipa` requiere macOS y certificados de Apple |
| FindSecBugs en `control/` | `@CompileStatic` en los servicios que arman SQL, para que también los analice |
