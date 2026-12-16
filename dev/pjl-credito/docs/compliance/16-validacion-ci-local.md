# 16 · Validación local de la CI

Fecha: 2026-12-15. Los pasos de los workflows se repitieron en esta máquina con las mismas herramientas. **No es una corrida de GitHub Actions**: no se hizo push.

> **Corrección.** La versión anterior de este informe daba 10 de 10 etapas por buenas. No era cierto: el script ocultaba las fallas intermedias y la etapa `producto` terminó en OK con una falla del validador del API Manager. Se corrigieron los dos y se repitió todo ([28 §2](28-auditoria-independiente-final.md)).

Comando, desde `dev/pjl-credito`:

```bash
bash tests/ci/reproducir_ci_local.sh             # todo, en orden
bash tests/ci/reproducir_ci_local.sh secretos ui # solo algunas etapas
```

Evidencia: [ci-local](evidencias/ci-local-2026-12-15-final.log), sobre el código final.

## Resultado por etapa

| Etapa | Equivale a | Qué ejecuta | Resultado |
|---|---|---|---|
| detect | `ci-cd.yml` detect | Detección de proyectos | OK |
| pipeline | `ci-cd.yml` pipeline | Pruebas de los scripts de CI, actionlint, shellcheck | OK |
| seguridad | `ci-cd.yml` seguridad | Archivos sensibles | OK |
| secretos | — | gitleaks | OK, 0 hallazgos |
| producto | `ci-cd.yml` producto | Pruebas de los generadores (27/27), contratos OpenAPI (61 operaciones), Compose, kubeconform, BPMN, diagramas del SAD, API Manager (61 rutas), reglas de Prometheus, Terraform, Ansible | OK |
| ui | `ci-cd.yml` ui | Prettier, tipos y pruebas de `web-trx` (49/49), `app-socio` (29/29) y `app-nativa` (12/12) | OK |
| servicio | `ci-cd.yml` servicio | JUnit 84/84, CodeNarc sin infracciones de prioridad 1 | OK |
| python | `ci-cd.yml` python | pytest 27/27 | OK |
| sast | `sast.yml` | SpotBugs y Semgrep sin errores | OK, **sin CodeQL** |
| imagenes | `build.yml` | Trivy en 5 imágenes: 0 CRITICAL y 0 HIGH con corrección, sin exclusiones | OK |

El job `integracion` se reprodujo con la pila de Docker: ver [07 §22](07-informe-pruebas.md).

**Fallas encontradas y corregidas.** Con el script corregido falló la etapa `ui`, por el formato de `expediente.html`. Antes había fallado shellcheck en `migraciones_test.sh`. Se corrigieron los dos archivos y se repitieron las etapas. No se añadió ninguna exclusión.

**SpotBugs solo informa.** En `build.gradle` no detiene la compilación (`ignoreFailures`). Las 2 notas `SERVLET_HEADER` se revisaron y no son explotables.

## DAST

`bash tests/dast/ejecutar_zap.sh <red> <url-interna> <url-externa> <informe.json>` corre OWASP ZAP sobre el contrato OpenAPI, con sesión ADMIN y solo contra una pila desechable.

Resultado: 112 reglas superadas, **0 alertas altas o medias**, 4 tipos de riesgo bajo y ningún error 5xx en unas 6.300 peticiones ([dast](evidencias/dast-2026-12-15-final.log)). El SAD pide DAST en la capa DevOps, así que se añadió al final del job `integracion` de `ci-cd.yml`. Pasa actionlint; **en GitHub no ha corrido**, porque exige push.

## Workflows

| Workflow | Última ejecución en GitHub |
|---|---|
| `ci-cd.yml` | Correcta en `703ec18` |
| `sast.yml` | Correcta en `703ec18`; CodeQL con 0 resultados |
| `pr-policy.yml` | Correcta en `703ec18` |
| `build.yml` (lo llama `ci-cd.yml`) | En `main` (`d92b7d9`), Trivy detuvo la publicación de `pjl-credito-web` |
| `sonarqube.yml` | **Falla en `main`**: no pasa el Quality Gate de SonarQube Cloud |
| `release.yml`, `rollback.yml` | Sin ejecuciones propias registradas |

El SAD habla de 6 flujos y solo nombra `ci-cd.yml`; hay 7. `dev/pjl-credito/.github/workflows/build-test.yml` está anidado y GitHub no lo ejecuta.

Los cuatro rulesets están activos en GitHub, y las reglas de `main` y `staging` coinciden con las del repositorio ([github-controles](evidencias/github-controles-2026-12-15.log)).

## Lo que esta validación no cubre

- **CodeQL sobre los cambios locales.** Su licencia no permite usar la CLI fuera de GitHub con un repositorio sin licencia de código abierto. DSO-01 sigue sin verificar.
- **El job `integracion` en un runner.** DSO-05 sigue sin verificar.
- **Las publicaciones reales** de imágenes y versiones.

- **El Quality Gate de SonarQube Cloud.** Su último resultado es de `main`, anterior a estos cambios, y es negativo.

Todo esto se cierra al hacer push y ejecutar los workflows.
