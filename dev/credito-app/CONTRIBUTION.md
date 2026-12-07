# Cómo contribuir · Sistema de Crédito

Esta guía cubre el desarrollo de Crédito App. Las reglas compartidas de ramas, revisiones y fusión están en la [guía del monorepo](../../CONTRIBUTING.md).

## Antes de empezar

1. Herramientas: JDK 21, Node 22 y Python 3 (fijados en `mise.toml`). Con mise: `make prepare`. Sin nada instalado, Docker basta: `make test` y `make up` usan las imágenes de `.config/herramientas.json`.
2. Otra opción es abrir el proyecto en el Dev Container (`.devcontainer/`): trae las herramientas, Oracle y el buzón de correo.
3. Opcional: `make hooks` activa los hooks de `.husky/` (revisiones en cada commit, incluido el formato de las apps, y pruebas antes de cada push).

## Dónde va cada cosa

| Cambio | Ubicación |
|---|---|
| API, motor de scoring, integraciones | `src/Services/core-api` (patrón Borde-Control-Entidad) |
| Pruebas de core-api | `tests/Services/core-api/UnitTests` |
| Pantallas del personal / del socio | `src/UIs/web` / `src/UIs/movil` |
| Tablas, vistas, `PKG_CREDITO` | `src/Database/oracle`; para bases ya creadas, un script nuevo en `src/Database/migraciones` |
| Despliegue (Compose, carga de Oracle) | `deployments/` |
| Colores, tipografía, espacios | `assets/tokens.css` y, después, la copia idéntica en cada app |
| Peticiones HTTP de prueba | `_httpclients/core-api` |

## Reglas del proyecto

- **No editar `05_datos_prueba.sql` ni los JSON del simulador a mano**: se regeneran con `make datos` desde una sola semilla.
- **Solo se versiona `.env.example`**. Los secretos van en `deployments/docker-compose/.env`, que Git ignora.
- **Los tokens se cambian en `assets/tokens.css`** y se copian a `src/UIs/web/src/styles/` y `src/UIs/movil/src/estilos/`. El hook `pre-commit` avisa si no coinciden.
- **Formato de las apps con Prettier**: `npm run format` dentro de `src/UIs/web` o `src/UIs/movil`. El CI corre `npm run format:check` y el hook `pre-commit` revisa los archivos que commiteas (solo avisa, no los reescribe). En las plantillas embebidas de Angular, si `format:check` sigue marcando archivos, corre `format` una vez más.
- **Versiones de herramientas**: si cambias una (Dockerfile, wrapper de Gradle, `packageManager`), actualiza también `mise.toml` y `.config/herramientas.json`. `scripts/run-tests.sh` se detiene si hay desfase.
- **Las lecturas salen de vistas `V_*` y el dinero pasa por `PKG_CREDITO`** (ver `docs/ARQUITECTURA.md`).

## Antes de subir cambios

```bash
make test
```

Corre las pruebas de core-api y compila las dos apps para producción. Si tocaste el despliegue, levanta todo con `make up` y revisa el recorrido de la sección «Recorrido sugerido» del README.

Los mensajes de commit van en español y dicen qué cambia (por ejemplo, «Agrega el simulador de cuota a la app del socio»).

## Subir cambios a staging

El flujo completo está en el [CONTRIBUTING.md del repositorio](../../CONTRIBUTING.md). En resumen:

1. Crea la rama desde `staging` con el formato `<tipo>/<descripcion-en-kebab>` (`feat/`, `fix/`, `docs/`, `refactor/`, `chore/`…). GitHub rechaza ramas con otro nombre.
2. Abre el PR con base `staging`. El título es un Conventional Commit con el mismo tipo de la rama, por ejemplo `feat(credito-app): simulador de cuota en la app del socio`.
3. Para fusionar hacen falta los checks `pr-policy` y `ci-ok` en verde y una aprobación de otro integrante. Se fusiona con *Squash and merge*: el título del PR queda como commit en `staging`.

`staging` y `main` no aceptan `push` directo.
