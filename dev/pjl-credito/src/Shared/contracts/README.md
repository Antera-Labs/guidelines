# @pjl/shared-contracts

Capa «6. Compartidos» del SAD v7 (§2 y §8.2): el contrato de los Web Services de `core-api` y sus tipos TypeScript.

| Archivo | Contenido |
| :- | :- |
| `openapi-v1.yaml` | Contrato OpenAPI 3.1: 54 operaciones bajo `/api/v1`, con roles, diagrama SD y errores `application/problem+json`. |
| `src/index.ts` | Tipos de los cuerpos (`Fallo`, `Condiciones`, `Asignacion`…), `Rol`, `EstadoSolicitud`, `Dictamen` y la lista `OPERACIONES`. |

Los dos se generan con `python3 scripts/generar_contratos.py`, que además copia `src/index.ts` a `src/UIs/web/src/app/nucleo/contratos.ts` y a `src/UIs/movil/src/contratos.ts`. La copia hace falta porque la imagen Docker de cada app solo ve su carpeta. No edites estos archivos a mano.

Dos controles evitan que el contrato se desfase del código:

- `scripts/run-tests.sh api` ejecuta el generador con `--verificar` y falla si algún archivo generado cambió.
- La prueba `ContratoOpenApiTest` de `core-api` compara el YAML con los endpoints `/api/v1` de los controladores.
