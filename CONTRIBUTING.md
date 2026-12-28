# Cómo contribuir

Flujo de ramas, versiones, CI y releases del repositorio. GitHub lo aplica con rulesets y con los checks `pr-policy` y `ci-ok`. Este documento explica qué piden y cómo cumplirlos. Lo de cada producto (cómo levantarlo, dónde va cada cosa) está en su propia guía, p. ej. [`dev/pjl-credito/CONTRIBUTION.md`](dev/pjl-credito/CONTRIBUTION.md). El detalle técnico del pipeline está en [`devops/README.md`](devops/README.md).

## Flujo en una imagen

```
feat/login-oauth ──PR (squash)──► rol/frontend ──PR (merge commit)──► staging ──(cuando se quiera publicar)──► PR de promoción (merge commit) ──► main ─► v1.1.0
                                       ▲                                 │
                                       └── PR de actualización (merge) ◄─┘
hotfix/57-crash (desde main) ──PR (merge commit)──► main ─► v1.1.1 ─► PR de sincronización main → staging (merge commit)
```

| Rama | Papel | Cómo llega el código | Aprobación |
|---|---|---|---|
| `main` | Producción y **rama por defecto** | PR de promoción o de hotfix, con **merge commit** | 1 |
| `staging` | Integración del trabajo de todos los roles | PR desde `rol/<rol>`, de Dependabot o de sincronización desde `main`, con **merge commit** | 1 |
| `rol/<rol>` | Trabajo consolidado de cada rol. Es permanente | PR desde `<tipo>/<descripcion>`, con **squash** | Ninguna: cada uno responde por su rama |
| `<tipo>/<descripcion>` | Un cambio. Se borra al fusionarse | Commits y push normales | — |

Nadie hace push directo a `main`, `staging` ni `rol/*`.

> `main` es la rama por defecto: al abrir un PR, cambia la base a la rama de tu rol. El check `pr-policy` lo rechaza si no.

### Ramas de rol

| Rama | Responsable | Área principal | Revisa hacia staging |
|---|---|---|---|
| `rol/arquitecto` | Andrés Cárdenas | SAD y vistas (`docs/`), arquitectura y ADR del producto, `k8s/`, `iac/`, `deployments/` | Seguridad |
| `rol/seguridad` | Alberto Herrera | `.github/`, `devops/`, cumplimiento, CodeNarc y SpotBugs, `nginx/` (WAF), evidencias de SonarQube | Arquitecto |
| `rol/frontend` | Josue Pardo | `web-trx/`, `app-socio/`, `app-nativa/`, `shared/` | Seguridad o UX/UI |
| `rol/backend` | Anthony Romero | `core-api/`, `scoring-ml/`, `tests/`, OpenAPI | Seguridad o Base de datos |
| `rol/ux-ui` | Ronald Calderón | `assets/`, `DESIGN.md`, `PRODUCT.md` | Seguridad o Front-End |
| `rol/base-datos` | Martin Ruiz | `database/`, datos de prueba, linaje de datos | Seguridad o Back-End |

- El área orienta, no bloquea. Un cambio que toca varias áreas va a la rama del rol que lo lidera, o se separa en un PR por rol.
- GitHub exige una aprobación de otro integrante, pero no comprueba su rol: pide la revisión a quien indica la tabla.
- El **Arquitecto** coordina el orden de las integraciones y cuida la coherencia del conjunto.
- Cada rol documenta su aporte en `docs/roles/<rol>/`: ver [`docs/roles/README.md`](docs/roles/README.md).

## 1. Crea la rama desde la de tu rol

Primero trae a tu rama de rol lo que haya nuevo en staging (§ 2, «Actualiza tu rama de rol»). Después:

```bash
git fetch origin
git switch --no-track -c feat/login-oauth origin/rol/frontend
```

Formato: `<tipo>/<descripcion-en-kebab>`, en minúsculas, con números y guiones, sin subcarpetas.

| Tipo | Para qué | Ejemplo |
|---|---|---|
| `feat` | Funcionalidad nueva | `feat/login-oauth` |
| `fix` | Corrección | `fix/timeout-api` |
| `docs` | Documentación | `docs/vista-despliegue` |
| `style` | Formato, sin cambio de lógica | `style/prettier-web` |
| `refactor` | Reestructurar sin cambiar el comportamiento | `refactor/repositorio-socios` |
| `perf` | Rendimiento | `perf/cache-respuestas` |
| `test` | Pruebas | `test/motor-scoring` |
| `build` | Build y dependencias | `build/actualizar-angular` |
| `ci` | Pipeline | `ci/cache-gradle` |
| `chore` | Mantenimiento | `chore/limpiar-assets` |
| `revert` | Revertir un cambio con `git revert` | `revert/login-oauth` |

- **Issues: opcionales.** El equipo no gestiona tareas en GitHub. Si una tarea tiene issue, puedes poner su número en la rama (`feat/42-login-oauth`): el check valida que exista y agrega `Closes #42`, que lo cierra cuando el cambio llega a `main`.
- GitHub rechaza crear ramas con otro prefijo (ruleset `nombres-de-rama`). El botón «Revert» de un PR crea ramas `revert-…` que el ruleset bloquea: usa `git revert` en una rama `revert/…`.
- ¿Te equivocaste de nombre? GitHub → Branches → Rename. El PR se mantiene.

## 2. Del cambio a staging

### Abre el PR hacia la rama de tu rol

- **Base:** `rol/<rol>`.
- **Título:** un Conventional Commit con el **mismo tipo de la rama**, por ejemplo `feat(web): login con OAuth`. El scope es opcional (`web`, `movil`, `core-api`, `docs`, `ci`…).
- **Check `pr-policy`:** valida rama y título. **No comenta en el PR**: si falla, el motivo está en el check (pestaña *Checks* → `pr-policy` → resumen y anotaciones).
- **Etiquetas automáticas** según las carpetas: `area:ui`, `area:servicios`, `area:datos`, `area:infra`, `area:devsecops` y **`docs`** cuando cambian los documentos (`docs/`, `dev/*/docs/`).
- **Para fusionar:** `pr-policy` y `ci-ok` en verde y conversaciones resueltas. No necesitas aprobación.
- **Método:** **Squash and merge**. El commit lleva el título del PR, que es lo que leen las notas de versión.

### Integra tu rol en staging

Cuando lo de tu rama esté listo para el resto del equipo:

1. Actualiza tu rama de rol (abajo).
2. Abre el PR con base `staging` y compare `rol/<rol>`. El check fija el título.
3. Pide la revisión a Seguridad o a la contraparte de tu rol, según la tabla.
4. **Para fusionar:** `pr-policy`, `ci-ok` y `SonarQube Quality Gate` en verde, sin alertas nuevas graves de SAST (ver § 4), 1 aprobación de otro integrante y conversaciones resueltas.
5. Fusiona con **Create a merge commit**, el único método permitido en staging. Con squash, Git no reconocería lo ya integrado y repetiría los conflictos en la siguiente integración.

La rama `rol/<rol>` no se borra al fusionar.

### Actualiza tu rama de rol

Hazlo antes de empezar un cambio y antes de integrar:

1. Abre el PR con base `rol/<rol>` y compare `staging`. El check fija el título.
2. Con los checks en verde, fusiona con **Create a merge commit**. En las ramas de rol GitHub también ofrece squash: aquí no lo uses.

Si hay conflictos, resuélvelos en una rama `chore/actualiza-<rol>`. Ese nombre queda reservado para esto, porque sus PRs no salen en las notas de versión:

```bash
git fetch origin
git switch --no-track -c chore/actualiza-frontend origin/rol/frontend
git merge origin/staging   # resuelve los conflictos y haz el commit
git push -u origin chore/actualiza-frontend
```

Abre el PR hacia `rol/frontend` y fusiónalo también con **Create a merge commit**.

## 3. CI por proyecto (`ci-cd.yml`)

Corre en los PRs hacia `rol/*`, `staging` y `main`. Verifica solo lo que cambió de cada producto (`dev/<producto>/`, organizado según la Tabla 8.1b del SAD v2.1.0: `web-trx/`, `app-socio/`, `core-api/`, `scoring-ml/`, `database/`, `k8s/`, `nginx/`, `tests/`). Las versiones de JDK y Node salen del `mise.toml` del producto, las mismas que usa `make prepare`.

| Qué | Qué corre |
|---|---|
| Apps (`web-trx/`, `app-socio/`) | `npm ci` y los scripts que existan: `format:check` (Prettier), `lint`, `typecheck` y `test:coverage` (o `test`) |
| Servicio Groovy (`core-api/`) | `./gradlew test jacocoTestReport codenarcMain codenarcTest spotbugsMain`: pruebas, CodeNarc (**bloquea la prioridad 1**) y FindSecBugs (**bloquea cualquier hallazgo**) |
| Servicio Python (`scoring-ml/`) | `pytest` |
| Producto | `scripts/run-tests.sh contrato` (versiones de `mise.toml` = `.config/herramientas.json`), tokens idénticos a `assets/tokens.css`, Compose de desarrollo y del release válidos |
| Seguridad / LOPDP | Ningún archivo versionado es un secreto, una llave o un volcado de base de datos; dependencias nuevas sin vulnerabilidades altas |
| Pipeline (`.github/`, `devops/`) | Pruebas de `devops/scripts`, actionlint y shellcheck |

- **Cobertura:** cada app y core-api publican la suya en el resumen del run y como artefacto `cobertura-<proyecto>`. Informa, no exige un mínimo.
- **No se compila para producción en los PRs:** el build se genera solo en `main`, como parte del release (§ 6).
- Antes del PR, en el producto: `make test` y, en cada app, `npm run format:check`. Con `make hooks`, el pre-commit revisa el formato de lo que commiteas.
- Commitea el `package-lock.json`: sin él el job falla, porque la instalación no sería reproducible.
- Para forzar todos los proyectos: Actions → CI/CD → Run workflow → «todos».

## 4. Análisis de seguridad y calidad

| Workflow | Cuándo | Qué revisa |
|---|---|---|
| `sast.yml` | PRs y push a `staging` y `main`, y los lunes | **CodeQL** (Angular, React, Python, workflows) y, para Groovy, **CodeNarc** y **SpotBugs + FindSecBugs**. Todo queda en la pestaña *Security* |
| `sonarqube.yml` | PRs hacia `staging` y push a `staging` | **SonarQube Cloud**: Quality Gate (check `SonarQube Quality Gate`), seguridad y cobertura |
| `sonar-reporte.yml` | Los lunes | Reporte de SonarQube Cloud: PDF en el run y resumen en un issue `reporte:sonar` |

- CodeQL y SonarQube Cloud no corren en los PRs hacia `rol/*`: sus hallazgos aparecen al integrar en `staging`. Corrígelos con otro PR a la rama de tu rol; el PR de integración se actualiza solo.
- Un PR hacia `staging` o `main` no se puede fusionar si introduce alertas de CodeQL de severidad alta o crítica, o errores de CodeNarc (prioridad 1).
- Un hallazgo de FindSecBugs en core-api bloquea el PR, también hacia `rol/*` (check `ci-ok`). Corrígelo; si es un falso positivo, exclúyelo en `core-api/config/spotbugs/spotbugs-exclude.xml`, acotado a su método y patrón y con el motivo.
- Un PR hacia `staging` no se puede fusionar si no pasa el Quality Gate de SonarQube Cloud.
- SonarQube Cloud gratuito analiza una sola rama: `staging`, donde se integra el trabajo. El «código nuevo» es lo que entró desde el último release. `main` no pasa por Sonar: la promoción ya lo pasó en `staging` y un hotfix entra con la sincronización `main → staging`.

## 5. Promoción (staging → main)

Cuando lo acumulado en staging esté listo para publicarse, quien lidere la promoción:

1. Abre el PR con base `main` y compare `staging`.
2. El check fija el título `chore(release): v1.X.0` y deja en su resumen la **vista previa de las notas**, con los documentos que cambiaron.
3. Revisa, aprueba y espera los checks en verde. SonarQube Cloud no corre aquí: lo acumulado ya pasó su Quality Gate en `staging`.
4. Fusiona con **Create a merge commit**. Es el único método permitido en main.
5. `ci-cd.yml` publica `v1.X.0` y genera sus artefactos.

- **Major** (p. ej. la entrega final 2.0.0): pon la etiqueta `version:mayor` al PR de promoción antes de fusionar.
- No uses «Update branch» en el PR de promoción.

## 6. Release y artefactos

Cada `vX.Y.Z` es un GitHub Release con sus notas y, adjuntos, los artefactos físicos de esa versión (no hay deploy: se descargan del release):

| Artefacto | Contenido |
|---|---|
| `<producto>-<app>-vX.Y.Z.zip` | Bundle estático de cada app, el mismo que sirve nginx |
| `<producto>-<servicio>-vX.Y.Z.jar` | Jar ejecutable de cada servicio |
| `<producto>-database-vX.Y.Z.zip` | DDL, paquetes, vistas y migraciones Oracle, **sin** datos de prueba |
| `<producto>-deployments-vX.Y.Z.zip` | Compose del release (usa las imágenes publicadas; sin secretos por defecto) y `.env.example` |
| `imagenes.txt` | Imágenes en GHCR con su digest: `ghcr.io/antera-labs/<producto>-<proyecto>:vX.Y.Z` (también etiquetadas con el SHA del commit), escaneadas con Trivy antes de publicarse |
| `SHA256SUMS.txt` | Hash de cada archivo. Todos llevan firma de procedencia de GitHub (`gh attestation verify`) |

## 7. Hotfix (urgencias en producción)

1. Crea una rama desde main: `git switch -c hotfix/crash-al-cargar origin/main`.
2. Abre el PR hacia `main` con título `fix(...): ...` y fusiónalo con merge commit.
3. Se publica `v1.X.1`.
4. **Sincroniza:** abre el PR `main → staging` (el resumen del run trae el enlace) y fusiónalo con **Create a merge commit**. La siguiente promoción queda bloqueada hasta hacerlo. Cada rol recibe el hotfix al actualizar su rama (§ 2).

## 8. Rollback a una versión anterior

Actions → **Rollback** → Run workflow (desde `main`), con la versión (`v1.1.0`) y el motivo:

1. Valida que la versión exista y la marca como **Latest** (la versión vigente), dejando el motivo en sus notas. Si no tenía artefactos, los reconstruye desde su tag.
2. Opcional, «revertir código»: crea la rama `hotfix/rollback-v1-1-0` con el código de esa versión (sin tocar `.github/`, `devops/` ni `docs/`) y te deja el enlace para abrir el PR. Al fusionarlo se publica un patch con ese código. Después, la sincronización lleva el revert a staging: lo revertido vuelve con un revert del revert o con la corrección.

La próxima promoción o hotfix publica una versión nueva, que vuelve a ser la vigente.

## 9. Versionado

| Evento | Incremento | Ejemplo |
|---|---|---|
| Promoción | minor | 1.1.0 → 1.2.0 |
| Hotfix | patch | 1.2.0 → 1.2.1 |
| Promoción con etiqueta `version:mayor` | major | 1.9.0 → 2.0.0 |

- Los tags `v*` los crea solo el workflow, y nadie puede moverlos ni borrarlos (ruleset `tags-de-version`). La versión oficial es el tag: no subas versiones a mano en `package.json` ni en `build.gradle`.
- Las notas llevan la fecha en la zona `TZ_EQUIPO` (por defecto `America/Guayaquil`).

## 10. Notas de versión

Se generan a partir de los títulos de los PRs, una línea por PR de cambios, más la lista de documentos que cambiaron. Las integraciones y actualizaciones de los roles no se listan:

```markdown
### Agregado o cambiado
- Simulador de cuota en la app del socio (#8)

### Corregido
- Colapsar espacios internos en la cédula (#3)

### Mantenimiento
- Actualizar Angular (#4)

### Documentación
- Agregado: docs/V6/SAD_Padre_Julian_Lorente_v6.docx
- Modificado: docs/DAS.md

Promoción #11 · 17/11/2026 · Ver cambios
```

| Sección | Qué lista |
|---|---|
| Agregado o cambiado | PRs `feat`, `perf`, `refactor` |
| Corregido | PRs `fix` |
| Revertido | PRs `revert` |
| Mantenimiento | PRs `docs`, `style`, `test`, `build`, `ci`, `chore` y Dependabot |
| Documentación | Archivos de `docs/` y `dev/*/docs/` agregados, modificados, renombrados o eliminados |

Antes de promover: Actions → CI/CD → último run en `staging` → job `release` → resumen con lo que saldría en la próxima versión.

## 11. Configuración inicial (admins, una vez)

1. Fusiona el PR que trae este pipeline a `main`: mientras no exista `staging`, el check lo acepta como **arranque**.
2. Ejecuta `gh auth login` y luego `devops/setup-repo.sh Antera-Labs/guidelines`: crea `staging`, las seis ramas `rol/*`, etiquetas, variables, rulesets y la línea base `v1.0.0`, y ajusta la seguridad del repo.
3. Configura SonarQube Cloud: ver [`devops/README.md`](devops/README.md) § Puesta en marcha.
4. Comprueba: Settings → Rules muestra 5 rulesets, Releases muestra `v1.0.0` y la rama por defecto sigue siendo `main`.
