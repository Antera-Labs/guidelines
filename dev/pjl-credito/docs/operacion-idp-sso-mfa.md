# Operación del ingreso institucional con SSO y MFA (`SEC-10`)

> **Estado:** preparación técnica `[Objetivo]`, desactivada por defecto. **SEC-10 no está cumplido ni verificado** hasta recibir los datos del IdP institucional, completar la configuración real y ejecutar las pruebas con el proveedor de la cooperativa.

`core-api` ya valida tokens externos del IdP mediante `DecodificadorJwt` y `SeguridadConfig.jwtDecoder` (firma por JWKS sobre HTTPS, emisor exacto, traducción de grupos a roles del personal, rechazo de roles ambiguos y de `SOCIO`, y exigencia de segundo factor en `amr`). Los despliegues (`docker-compose.yml`, `deployments/release/docker-compose.release.yaml` y `k8s/configmap.yaml`) pasan las cinco variables `PJL_IDP_*` al contenedor con valores seguros y desactivados por defecto.

## 1. Entregables de la cooperativa (`T-308`)

Antes de activar el IdP real, la cooperativa debe entregar:

- **URL del JWKS** (`https://...`) accesible desde `core-api`, y certificado raíz/CA si usa una autoridad interna.
- **Emisor exacto** (`iss`) que incluirá el IdP en los tokens JWT.
- **Nombre del claim** que transporta el rol o los grupos (por ejemplo `rol`, `groups` u otro definido por el IdP).
- **Tabla de equivalencias grupo → rol** para los roles del personal definidos en `shared/core-security` (`ASESOR`, `ANALISTA`, `RIESGO`, `COMITE`, `OPERACIONES`, `JEFE_AGENCIA`, `CARTERA`, `COBRANZA`, `CUMPLIMIENTO`, `ADMIN`). No se debe asignar `SOCIO`.
- **Confirmación del segundo factor en `amr`** (`mfa`, `otp` o `hwk`) y política MFA aplicada al personal.
- **Cuentas de prueba** (al menos un usuario con MFA, uno sin MFA y uno con rol/grupo no autorizado o ambiguo) para ejecutar `T-311`.
- **IP o CIDR del IdP** si se ubica en una red privada (necesario para la `NetworkPolicy` en Kubernetes).

## 2. Configuración de variables (`T-309`)

Las cinco variables no son secretos y se pasan desde `docker-compose.yml`, `deployments/release/docker-compose.release.yaml` (documentadas en `deployments/release/release.env.example`) y `k8s/configmap.yaml` (`core-api-config`):

| Variable | Defecto | Descripción |
|---|---|---|
| `PJL_IDP_JWK_SET_URI` | `""` (vacía) | URI HTTPS del JWKS del IdP. Si está vacía, solo se aceptan los tokens propios de `core-api`. |
| `PJL_IDP_EMISOR` | `""` (vacía) | Valor exacto del claim `iss`. Obligatoria cuando `PJL_IDP_JWK_SET_URI` tiene valor. |
| `PJL_IDP_CLAIM_ROL` | `rol` | Claim del JWT donde viene el rol o la lista de grupos. |
| `PJL_IDP_EXIGIR_MFA` | `true` | Exige que el claim `amr` incluya `mfa`, `otp` o `hwk`. Mantener en `true` en producción. |
| `PJL_IDP_MAPA_GRUPOS` | `""` (vacía) | Equivalencias `grupo=ROL;grupo=ROL`. Los DN de LDAP llevan comas e `=`: el último `=` separa el rol. |

Reglas de validación de `PJL_IDP_MAPA_GRUPOS` (`DecodificadorJwt.mapaDe`). Solo se aplican si `PJL_IDP_JWK_SET_URI` tiene valor; sin él, el mapa no se lee:

- Texto vacío, nulo o segmentos en blanco (por ejemplo un `;` final) se aceptan.
- Un grupo repetido con el mismo rol se acepta.
- Una entrada mal formada (sin `=`, sin grupo o sin rol), un rol inválido o `SOCIO`, o un grupo repetido con roles distintos detienen el arranque con `IllegalArgumentException` indicando `pjl.seguridad.idp.mapa-grupos`.

## 3. Requisitos de la federación LDAP/AD en el IdP (`T-310`)

La federación contra el directorio corporativo se configura **en el IdP institucional, no en `core-api`**:

- Conexión por **LDAPS (puerto 636)** con **validación estricta del certificado TLS** del controlador de dominio / servidor LDAP (sin deshabilitar la verificación de cadena ni de hostname).
- **Cuenta de servicio de solo lectura** con permisos mínimos para buscar usuarios y leer membresía de grupos.
- **Claim de grupos** (o rol) incluido en el access token JWT emitido por el IdP, con los nombres o DN exactos acordados para `PJL_IDP_MAPA_GRUPOS`.
- **Claim `amr`** incluido en el token acreditando el segundo factor (`mfa`, `otp` o `hwk`).

## 4. Casos de prueba con el IdP real (`T-311`)

Con las variables reales configuradas en un ambiente controlado:

1. **Ingreso válido con MFA:** un usuario de un grupo del personal (por ejemplo `ASESOR` o `ANALISTA`) con `amr` válido es aceptado y `core-api` le asigna `ROLE_<ROL>` y `origen=IDP`.
2. **Rechazo sin MFA:** un usuario válido cuyo token carece de `amr` o solo trae `pwd` es rechazado.
3. **Rechazo de emisor o firma ajena:** un token firmado por otra clave o con otro `iss` es rechazado.
4. **Rechazo de grupo no mapeado o ambiguo:** un usuario sin grupo mapeado o con grupos que mapean a dos roles distintos es rechazado.
5. **Rechazo del rol `SOCIO`:** `core-api` no acepta sesiones del socio emitidas por el IdP.
6. **Rotación de claves:** tras publicar una nueva clave en el JWKS del IdP, un token firmado con la clave nueva se valida sin reiniciar `core-api`.
7. **Tokens propios sin regresión:** los tokens locales emitidos por `core-api` siguen funcionando normalmente.

## 5. Reversión

Para desactivar la integración con el IdP sin revertir la imagen:

1. Vaciar `PJL_IDP_JWK_SET_URI` (en `.env` de Compose/release o en `k8s/configmap.yaml`).
2. Reiniciar `core-api` (o aplicar el `ConfigMap` y reiniciar el `Deployment`).

Al quedar vacía, `SeguridadConfig.jwtDecoder` vuelve a aceptar únicamente los tokens firmados por `core-api`.

## 6. Avisos importantes

- **`k8s/networkpolicies.yaml` (`core-api-salida`):** la regla de salida actual excluye los rangos privados (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`). Si el IdP institucional está en una red privada, habrá que agregar una regla de egress HTTPS (443) por el **CIDR específico del IdP**, que aún no se conoce.
- **`web-trx`:** la aplicación web del personal todavía **no implementa el inicio de sesión OIDC** (redirección al IdP y manejo del código/token); actualmente solo ofrece ingreso con usuario y clave.
