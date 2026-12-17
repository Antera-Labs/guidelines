# Plan: SonarQube Cloud en `staging`, con versiones y reporte semanal

Rama: `ci/sonarcloud-staging-versionado` (sale de `staging` y vuelve a `staging` por PR).
Camino elegido: **plan Free**, con `staging` como rama principal en SonarQube Cloud.

## Objetivo

1. SonarQube Cloud revisa la calidad en **`staging`**, la rama donde se integra el trabajo.
2. El **«código nuevo»** de Sonar sigue las versiones del release (`vX.Y.Z`), no los 30 días por defecto.
3. Cada **release** enlaza a su análisis en Sonar.
4. Cada semana sale un **reporte en PDF** con los issues nuevos, generado con la Web API de Sonar.

## Lo que hay hoy

- `.github/workflows/sonarqube.yml` analiza solo `push` a `main` y los PRs hacia `main`, con Quality Gate bloqueante.
- No envía `sonar.projectVersion`, así que Sonar no conoce las versiones.
- `release.yml` publica `vX.Y.Z` en `main`: una promoción `staging → main` sube minor y un hotfix sube patch. En `staging` solo resume la versión que saldría, `siguiente(ultima, 'minor')`.
- Plan Free. El repo `Antera-Labs/guidelines` es público.

## Límites del plan Free

Según las [docs de SonarQube Cloud](https://docs.sonarsource.com/sonarqube-cloud/standards/about-new-code):

- Solo se analiza **la rama principal** y los **PRs que van hacia ella**.
- La rama principal **se puede renombrar** en SonarQube Cloud (*Branches*), sin cambiar nada en GitHub.
- La definición de código nuevo es una sola para el proyecto. Opciones: *Previous version*, *Number of days* (máx. 90), *Specific version* y *Specific date*. *Previous version* usa `sonar.projectVersion`.
- No hay Quality Gate ni perfiles de reglas personalizados.

## Decisión

**En SonarQube Cloud, `staging` es la rama principal.** En GitHub, `main` sigue como rama por defecto.

| Evento | ¿Pasa por Sonar? |
|---|---|
| PR hacia `staging` (todo el trabajo del equipo) | Sí, con Quality Gate bloqueante |
| Push a `staging` (al fusionar) | Sí: análisis de la rama, con versión |
| Promoción `staging → main` | No: ese código ya pasó el Quality Gate en `staging` |
| Hotfix `hotfix/* → main` | No, hasta la sincronización `main → staging`, que sí se analiza |

En `main` quedan CodeQL (`sast.yml`), CodeNarc, SpotBugs y los checks del CI.

## Versionamiento en Sonar

- Definición de código nuevo del proyecto: **Previous version**.
- En cada push a `staging` se envía `sonar.projectVersion` con **la próxima versión**, la misma que muestra el resumen de `release.js`. Ejemplo: tras `v2.0.1`, se envía `2.1.0`.
- Mientras no salga una promoción, la versión no cambia. Así, el código nuevo es todo lo que entró a `staging` desde el último release.
- Cuando sale la promoción (`v2.1.0`), el siguiente push a `staging` envía `2.2.0` y el código nuevo vuelve a cero solo.
- Un hotfix (`v2.1.1`) no cambia la próxima minor (`2.2.0`), así que no reinicia el código nuevo. Es lo correcto: el trabajo pendiente de `staging` sigue sin publicarse.
- En PRs no se envía versión: Sonar compara contra `staging`.

## Cambios por archivo

### 1. `devops/scripts/version.js`, `release.js` y `version-sonar.js` (nuevo)

- Extraer de `resumenStaging` el cálculo de la próxima versión a una función `proximaVersion(tags)` en `version.js`, para que el resumen y Sonar no diverjan.
- `version-sonar.js`: `versionSonar({ github, context, core })` lista los tags (`listarTags`) y devuelve `version` = `proximaVersion`. Si no hay tag base, avisa y no envía versión.
- Pruebas en `version.test.js` y `version-sonar.test.js`, con el estilo de `release.test.js`.

### 2. `.github/workflows/sonarqube.yml`

- `on:`
  - `pull_request` hacia `[staging]`.
  - `workflow_call` (lo llama `ci-cd.yml` en el push a `staging`).
  - `workflow_dispatch`.
  - Se quitan el `push` y el PR hacia `main`.
- Paso **Versión** (solo fuera de PR): `actions/github-script` con `versionSonar`.
- Args nuevos del scanner:
  - `-Dsonar.projectVersion=<versión>` en el análisis de rama.
  - `-Dsonar.links.ci`, `-Dsonar.links.scm` y `-Dsonar.links.issue`, hacia el repo.
- No se pasa `sonar.branch.name`: `staging` es la rama principal.
- Resumen del job: versión enviada y enlace al dashboard (`https://sonarcloud.io/summary/new_code?id=<clave>`).
- Cabecera: explicar el camino Free y por qué `main` no se analiza.

### 3. `.github/workflows/ci-cd.yml`

Job nuevo `sonar`, en push a `staging`, en paralelo con `release` (no depende de él, porque en `staging` no se publica nada):

```yaml
sonar:
  needs: ci-ok
  if: github.event_name == 'push' && github.ref == 'refs/heads/staging' && needs.ci-ok.result == 'success'
  uses: ./.github/workflows/sonarqube.yml
  secrets: inherit
  permissions:
    contents: read
```

### 4. Notas del release (`release.js` / `release-notes.js`)

- `renderizarNotas` recibe un `calidadUrl` opcional y agrega al pie `[Calidad en SonarQube Cloud](...)`.
- `publicar` lo arma con `vars.SONAR_ORGANIZATION` y `vars.SONAR_PROJECT_KEY` (mismos valores por defecto que el workflow). Apunta a la actividad del proyecto con los eventos de versión (`project/activity?id=<clave>&category=VERSION`): la versión publicada es la que llevó `staging` antes de la promoción. Solo `SONAR_PROJECT_KEY` es necesaria.
- Ajustar `release-notes.test.js` y `release.test.js`.

### 5. `.github/rulesets/staging.json`

Agregar el check `SonarQube Quality Gate` (nombre del job de `sonarqube.yml`) como obligatorio en los PRs hacia `staging`. Antes, dejar pasar unos PRs para confirmar que el Quality Gate no falla por la línea base.

### 6. `devops/README.md` y `CONTRIBUTING.md`

- Tabla de workflows: `sonarqube.yml` corre en los PRs hacia `staging` y en el push a `staging`. Agregar `sonar-reporte.yml`.
- **Decisiones:** reemplazar «SonarQube Cloud gratuito solo analiza la rama principal…» por la decisión de este plan.
- **Puesta en marcha** en SonarQube Cloud:
  1. *Branches* → renombrar la rama principal de `main` a `staging`.
  2. *Administration → New Code* → **Previous version**.
- Tabla de cumplimiento del SAD: el análisis estático cubre la rama de integración y hay reporte periódico.

## Reporte semanal en PDF

**Sí es posible.** La Web API de SonarQube Cloud es pública para proyectos públicos, y con `SONAR_TOKEN` funciona igual. `api/issues/search` acepta `createdAfter`.

### Workflow `.github/workflows/sonar-reporte.yml` (nuevo)

- `on: schedule` → `cron: '0 13 * * 1'` (lunes 08:00 en Guayaquil), más `workflow_dispatch` con una entrada `dias` (por defecto 7) para generarlo a mano.
- Permisos: `contents: read` e `issues: write`.
- Sin `SONAR_TOKEN`: se omite con aviso, igual que `sonarqube.yml`.

### Script `devops/scripts/sonar-reporte.js` (nuevo) y su prueba

Node, sin dependencias, con `fetch` y `Authorization: Bearer $SONAR_TOKEN`:

| Dato | Endpoint |
|---|---|
| Issues nuevos de la semana | `api/issues/search?componentKeys=<clave>&createdAfter=<fecha>&ps=500&p=N` (paginado; tope de la API: 10 000) |
| Conteos por severidad, tipo y regla | El mismo, con `facets=impactSeverities,impactSoftwareQualities,rules,directories` |
| Estado del Quality Gate | `api/qualitygates/project_status?projectKey=<clave>` |
| Métricas actuales | `api/measures/component?component=<clave>&metricKeys=bugs,vulnerabilities,code_smells,security_hotspots,coverage,duplicated_lines_density,ncloc` |
| Tendencia de la semana | `api/measures/search_history?component=<clave>&metrics=...&from=<fecha>` |
| Versión analizada | `api/project_analyses/search?project=<clave>&category=VERSION` |

El script arma un **HTML** con:

1. Encabezado: proyecto, rango de fechas, versión en curso y estado del Quality Gate.
2. Resumen: issues nuevos por severidad y calidad (seguridad, confiabilidad, mantenibilidad), y la variación de las métricas en la semana.
3. Top de reglas y carpetas con más issues nuevos.
4. Tabla de issues nuevos: severidad, regla, archivo:línea (enlace a Sonar) y autor (`author` del issue).

La lógica que agrupa y renderiza recibe JSON y devuelve HTML, así que `sonar-reporte.test.js` la prueba sin red.

### De HTML a PDF

Se usa el Chrome que ya trae `ubuntu-24.04`, sin dependencias nuevas:

```bash
google-chrome --headless=new --no-pdf-header-footer \
  --print-to-pdf="sonar-semana-$(date +%F).pdf" reporte.html
```

### Entrega: issue semanal y artefacto

Decidido: **issue + artefacto**. Sin correo, así que no hacen falta secretos de SMTP ni actions de terceros.

1. **Artefacto del run:** `sonar-reporte-AAAA-MM-DD`, con el PDF y el HTML (`actions/upload-artifact`, `retention-days: 90`).
2. **Issue semanal:** el workflow crea un issue con `actions/github-script` (permiso `issues: write`):
   - Título: `Reporte Sonar · semana DD/MM–DD/MM/AAAA`.
   - Cuerpo en Markdown: estado del Quality Gate, versión en curso, issues nuevos por severidad, variación de métricas, top 5 de reglas, y enlaces al run (para descargar el PDF) y al dashboard de Sonar.
   - Etiqueta `reporte:sonar`, que se agrega a las etiquetas fijas de `setup-repo.sh`.
   - **Cierra el issue de la semana anterior** con un comentario que enlaza al nuevo, así solo queda abierto el último.
   - **Idempotente:** si ya existe un issue con el mismo título (reintento o `workflow_dispatch`), comenta en ese con el nuevo run en vez de duplicarlo.
3. **`GITHUB_STEP_SUMMARY`:** el mismo resumen en Markdown.

El PDF no se adjunta al issue porque la API de GitHub no permite subir archivos a issues. El issue enlaza al run, donde está el artefacto; en un repo público, descargarlo requiere sesión iniciada en GitHub.

El Markdown del issue y el HTML del PDF salen de los mismos datos agrupados (`sonar-reporte.js`), con una función para cada formato. Las dos se prueban sin red.

### 7. Nombres claros en el pipeline

Los jobs de `ci-cd.yml` llevan su etapa y lo que hacen: `1 · Detectar proyectos afectados`, `2 · App <nombre>: formato, lint, tipos y pruebas`, `2 · Servicio …`, `2 · Producto …`, `2 · Pipeline …`, `2 · Seguridad y LOPDP …`, `4 · Release` y `4 · SonarQube Cloud (staging)`. Los de `release.yml` también tienen nombre. `ci-ok` y `pr-policy` no cambian: son contextos de checks obligatorios.

## Pruebas y verificación

1. `node --test devops/scripts/*.test.js`: version, version-sonar, release, release-notes y sonar-reporte (HTML y Markdown).
2. `actionlint` sobre los workflows modificados.
3. Renombrar la rama en Sonar y abrir el PR de esta rama hacia `staging`: tiene que aparecer el análisis del PR.
4. Tras fusionar: el push a `staging` crea un análisis con versión `2.1.0` (si la última es `v2.0.1`).
5. Correr `sonar-reporte.yml` a mano con `dias: 30`: revisar el PDF del artefacto y el issue. Correrlo otra vez: debe comentar en el mismo issue, no crear otro.
6. En la próxima promoción: las notas del Release enlazan a Sonar.

## Riesgos

- **Quality Gate en rojo al empezar:** el primer análisis con versión trae todo como código nuevo. Mitigación: fijar una vez *Specific version* por la Web API (`api/new_code_periods/set`) y luego volver a *Previous version*. También se puede esperar a la siguiente promoción.
- **Hotfix sin Sonar** hasta que se sincroniza `main → staging`. Se acepta: el hotfix es pequeño y pasa por CodeQL y el CI.
- **Historial de `main` en Sonar:** al renombrar la rama principal, su historial queda como historial de `staging`.
- **Tope de 10 000 issues** en `api/issues/search`. En una semana no se alcanza; si pasa, el reporte lo indica.
- **Cron de GitHub:** puede retrasarse unos minutos, y se desactiva tras 60 días sin actividad en un repo público.

## Fuera de alcance

- Analizar `main` en Sonar (requiere el plan OSS o uno de pago).
- Groovy (core-api): Sonar no lo analiza; siguen CodeNarc y SpotBugs.
- Quality Gate o perfiles personalizados (no existen en Free).
