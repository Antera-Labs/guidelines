# shared-core-security

Biblioteca JVM `shared-core-security.jar` de la capa «Compartidos» del SAD v2.1.0 (§8.2, Tabla 8.1b). Reúne lo de seguridad que debe ser igual en cualquier servicio JVM de la plataforma, sin depender de Spring:

| Clase | Qué hace |
|---|---|
| `Rol` | Roles RBAC (claim `rol` del JWT y `tb_usuario.rol`); `Rol.PERSONAL` |
| `Cedula` | Validación módulo 10 de cédula/RUC, enmascarado LOPDP y comparación de nombres con el Registro Civil |
| `ClavesRsa` | Carga del par RSA del JWT RS256 (PEM, Base64 o archivo) con mínimo de 2048 bits |
| `CodigoError` | Códigos de error de seguridad y cumplimiento (`SIN_CONSENTIMIENTO_LOPDP`, `BLOQUEADA_PLA_FT`…) |

core-api la usa como build compuesta (`includeBuild('../shared/core-security')` en `core-api/settings.gradle`); en la imagen Docker llega como contexto de build con nombre `shared-core-security` (`core-api/.build-contexts`). Sus pruebas están en `tests/core-api` junto con las del servicio.
