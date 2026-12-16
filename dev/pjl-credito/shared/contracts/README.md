# @pjl/shared-contracts

Capa «6. Compartidos» del SAD v7 (§2 y §8.2): el contrato de los Web Services de `core-api` y sus tipos TypeScript.

| Archivo | Contenido |
| :- | :- |
| `openapi-v1.yaml` | Contrato OpenAPI 3.1: 58 operaciones bajo `/api/v1`, con roles, diagrama SD y errores `application/problem+json`. |
| `src/index.ts` | Tipos de los cuerpos (`Fallo`, `Condiciones`, `Asignacion`…), `Rol`, `EstadoSolicitud`, `Dictamen` y la lista `OPERACIONES`. |

Los dos se generan con `python3 scripts/generar_contratos.py`, que además copia `src/index.ts` a `web-trx/src/app/nucleo/contratos.ts` y a `app-socio/src/contratos.ts`. La copia hace falta porque la imagen Docker de cada app solo ve su carpeta. No edites estos archivos a mano.

Dos controles evitan que el contrato se desfase del código:

- `scripts/run-tests.sh api` ejecuta el generador con `--verificar` y falla si algún archivo generado cambió.
- La prueba `ContratoOpenApiTest` de `core-api` compara el YAML con los endpoints `/api/v1` de los controladores.


## Contratos [Objetivo] de la app nativa

`src/movil-nativa.ts` (`@pjl/shared-contracts/movil-nativa`) define, solo como tipos, lo que una app React Native
debe cumplir: almacén seguro (Android Keystore / iOS Keychain), Certificate Pinning (SPKI SHA-256, TLS 1.3) y
controles del dispositivo. El esqueleto `app-nativa/` los implementa y los prueba (tipos, almacén seguro, fijación SPKI contra un servidor TLS 1.3 local), pero no se compila para Android/iOS en este repositorio.
