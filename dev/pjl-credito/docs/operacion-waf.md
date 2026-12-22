# Operación del WAF institucional (`SEC-11`, US-68)

> **Estado:** reglas y pruebas listas en local. **El WAF institucional no está activo**: falta que TI decida su posición (D-24) y dé acceso a un ambiente. Lo verificado en Docker no acredita el control en la cooperativa.

El WAF es ModSecurity v3 con OWASP CRS 4.31.0 y las reglas propias de [`iac/waf/reglas-pjl.conf`](../iac/waf/reglas-pjl.conf). En local corre con el perfil `waf` de Compose, delante del gateway.

## 1. Posición del WAF: decisión pendiente de TI (`T-312`, D-24)

| Opción | A favor | En contra |
|---|---|---|
| **A. WAF de la cooperativa en la DMZ, delante del Ingress (propuesta)** | Es la posición del diagrama de despliegue. Filtra antes de entrar al clúster y no depende del controlador de Ingress | El TLS termina en el WAF: hay que volver a cifrar hacia el Ingress y conservar la IP del cliente |
| B. ModSecurity propio (la misma imagen de Compose) en la DMZ, delante del Ingress | Es exactamente lo que se probó en local. Sirve si la cooperativa no tiene WAF | Alguien de TI tiene que operarlo y actualizarlo. Requiere al menos dos réplicas |
| C. ModSecurity dentro del controlador de Ingress | No agrega otro salto | La versión del CRS queda atada al controlador, que es de todo el clúster. No se ha probado aquí |

Preguntas para TI:

1. ¿Ya existe un WAF? ¿Qué producto y versión? ¿Admite reglas de ModSecurity (`SecRule`) y CRS 4.31?
2. ¿Dónde termina el TLS 1.3 y con qué certificado se vuelve a cifrar hacia el Ingress?
3. ¿Desde qué IP o CIDR llega el WAF al Ingress?
4. ¿Quién opera las reglas, atiende las alertas y aprueba las excepciones?
5. ¿Dónde se guardan los logs del WAF, quién los lee y por cuánto tiempo?

**Decisión:** _pendiente_ · **Responsable en TI:** _pendiente_ · **Fecha:** _pendiente_

## 2. Traslado de las reglas (`T-313`)

`reglas-pjl.conf` se carga **antes** de las reglas del CRS, como `REQUEST-900-EXCLUSION-RULES-BEFORE-CRS.conf`. Valores probados:

| Ajuste | Valor | Motivo |
|---|---|---|
| Motor | `SecRuleEngine On` | Con `DetectionOnly` no se bloquea nada |
| CRS | 4.31.0, paranoia 1, umbral de entrada 5 y de salida 4 | Con otro nivel hay que repetir las pruebas de falsos positivos |
| Métodos | `GET HEAD POST PUT PATCH OPTIONS` | Son los del contrato OpenAPI |
| Cuerpo | 12 MB (`SecRequestBodyLimit 12582912`) | El mismo límite del Ingress |
| Cuerpo JSON | Procesador JSON activo | Sin él, el CRS no separa los campos y la excepción 10010 (`ARGS:json.clave`) no aplica |
| **Auditoría** | **`SecAuditLogParts AHZ`** | El valor por defecto de la imagen (`ABIJDEFHZ`) guarda las cabeceras: el JWT completo de cada petición registrada |

Reglas propias:

| Id | Qué hace |
|---|---|
| 10001 | Bloquea (403) `/actuator`, `/sim` y `/v3`, también codificadas, con doble barra o con parámetros de ruta |
| 10002 | Bloquea (405) los métodos fuera del contrato |
| 10010 | El CRS no inspecciona el campo `clave` en `/auth/login` y `/auth/recuperar/restablecer`. Los demás campos sí |

Si el WAF no es ModSecurity, estas tres reglas y los ajustes se traducen a su sintaxis, y valen las mismas pruebas.

### IP real del cliente

Con el WAF delante, el Ingress ve la IP del WAF. Hay que hacer dos cosas:

- El Ingress acepta `X-Forwarded-For` **solo** desde el CIDR del WAF (en ingress-nginx, `use-forwarded-headers` y `proxy-real-ip-cidr`). Si lo acepta de cualquiera, un cliente puede falsificar su IP en la auditoría.
- `PJL_ACCESO_MAX_FALLOS_IP` sigue en `0` hasta comprobar en `tb_auditoria` que llega la IP real. Si llega la del WAF, todos los usuarios comparten el tope y se bloquean entre sí.

Además, el Ingress no debe ser accesible sin pasar por el WAF (firewall o security group).

### Datos personales en los logs

Con `AHZ` quedan la URI, la regla y el fragmento que coincidió. Algunas rutas llevan la cédula (`/core/socios/{cedula}`) y el fragmento puede contener texto del usuario. Por eso los logs del WAF necesitan acceso restringido y un plazo de retención.

## 3. Pruebas en el ambiente institucional (`T-314`)

Necesitan un ambiente **UAT** con datos sintéticos y el perfil `simulador`: el E2E crea solicitudes y usa cuentas de demostración, que en producción no existen. No se ejecutan contra producción. TI debe autorizar la ventana, porque los ataques generan alertas.

```bash
# URL pública, a través del WAF
python3 -I tests/waf/ataques_waf.py --waf https://<host-uat>
# --sim: acceso interno a core-api, porque el WAF bloquea /sim con razón
python3 -I tests/e2e/flujo_sad.py --api https://<host-uat> --sim http://<core-api-interno>:8080
```

Se acepta si:

- las dos terminan con código 0: todos los ataques bloqueados y ningún falso positivo en el E2E;
- el log del WAF registra los bloqueos sin claves ni tokens (en Docker lo comprueba `--waf-contenedor`; aquí se revisa a mano);
- `tb_auditoria` guarda la IP real del cliente;
- el Ingress no responde si se lo llama sin pasar por el WAF.

La salida se guarda en `docs/compliance/evidencias/` y se actualiza `SEC-11` en la matriz. SEC-11 incluye además TDE y logs inmutables, así que el WAF solo no lo cierra.

## 4. Falsos positivos y reversión

1. Buscar en el log el `ruleId` y el campo que coincidió.
2. Excluir **ese campo en esa ruta** (como la regla 10010). No desactivar reglas completas ni subir el umbral.
3. Agregar el caso a `tests/waf/ataques_waf.py` y repetir las pruebas de la sección 3.

Si el WAF impide operar, TI pasa el motor a `DetectionOnly`: deja de bloquear y sigue registrando. Es temporal y se registra quién lo autorizó. Volver a `On` exige repetir las pruebas.
