# US-02 · Validación de la recuperación de la clave

Validación del 28/12/2026 por Seguridad (Alberto Herrera). El código venía de [Antera-Labs/guidelines#12](https://github.com/Antera-Labs/guidelines/pull/12). La revisión encontró tres desvíos en core-api y se corrigieron en la rama `fix/recuperacion-clave-limites`.

Las rutas son relativas a `dev/pjl-credito/`. La corrida completa está en [us-02-recuperacion-clave-2026-12-28.log](../../../dev/pjl-credito/docs/compliance/evidencias/us-02-recuperacion-clave-2026-12-28.log).

## Criterios de aceptación

| Criterio | Resultado | Evidencia |
|---|---|---|
| Enlace válido: cambia la clave, queda usado y llega un aviso | Cumple | E2E con el enlace leído de Mailpit; navegador |
| La clave nueva pide 10 caracteres con letras y números | Cumple | `RecuperacionClaveTest`, `acceso.spec.ts` y E2E (422) |
| Cuenta inexistente: misma respuesta | Cumple: 202 y el mismo cuerpo | E2E. No se midió el tiempo de respuesta |
| Cuarto pedido en 15 minutos: no envía otro enlace | Cumple tras la corrección | E2E: seis pedidos simultáneos crean tres enlaces |
| Enlace vencido o usado: se rechaza | Cumple: 410 y la clave no cambia | E2E y navegador |

## Definition of Done

| Punto | Resultado | Evidencia |
|---|---|---|
| El token vence en 30 minutos y sirve una vez | Cumple | E2E: vigencia leída en Oracle |
| La base no guarda el token en claro | Cumple | E2E: solo el SHA-256; la bitácora tampoco lo contiene |
| Cada paso queda en `tb_auditoria` | Cumple tras la corrección | E2E: pedido, apertura, cambio y rechazos |
| PR en staging con `pr-policy`, `ci-ok` y 1 aprobación | Cumple para el código original (PR 12) | La corrección entra por `rol/seguridad` |

## Desvíos corregidos

1. **Auditoría incompleta.** Abrir el enlace y los rechazos no dejaban registro.
2. **Límite por cuenta.** El servicio contaba y después insertaba, sin bloqueo: pedidos simultáneos podían pasar de tres.
3. **Límite por IP.** El contador vivía en la memoria de cada réplica. Ahora se cuenta en Oracle. En una ráfaga simultánea, cada réplica todavía podría aceptar hasta 10.

## Riesgos que quedan fuera de US-02

- Cambiar la clave no cierra las sesiones abiertas: un JWT ya emitido vale hasta 8 horas. Es el más importante.
- El correo se lanza antes de confirmar la transacción. Si esta falla, llega un enlace que no sirve.
- El contador de IP en memoria no tiene tope de tamaño, a diferencia del de `BloqueoAcceso`.
