# Trabajo en Crédito App

Desde esta carpeta, usa `make prepare` para preparar herramientas, `make up` para el entorno de desarrollo, `make datos` para regenerar las semillas y `make test` para verificar los clientes y la API. Comprueba los flujos con Oracle y WireMock mediante `make test-integracion`.

Los cambios de esquema llevan migración en `src/Database/migraciones`. Las interfaces comparten los tokens de diseño de `assets/tokens.css`. El histórico académico V1–V5 está indexado por artefacto en [Últimas versiones](../../docs/ULTIMAS_VERSIONES.md).

Usa ramas `<tipo>/<descripcion>` y PRs hacia `staging` con título Conventional Commit. El proyecto requiere una aprobación y los checks `pr-policy` y `ci-ok`. Consulta [CONTRIBUTION.md](CONTRIBUTION.md) para el flujo local y [CONTRIBUTING.md](../../CONTRIBUTING.md) para las reglas compartidas.
