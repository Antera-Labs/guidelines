# ADR-006 · Integraciones síncronas por REST, con idempotencia y conciliación

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** arquitectura y desarrollo backend
- **SAD:** § 7.3 Concurrencia; § 7.4 Interfaces de la CoreAPI; CU-02, CU-05 y CU-06

## Contexto

core-api consulta y mueve dinero en sistemas que no controla:

- el **core bancario**, que acredita el desembolso y debita el pago;
- la **nube privada** de la institución;
- los **servicios externos**: buró, SB/SEPS, Registro Civil y listas.

El personal y el socio esperan la respuesta en pantalla. Un timeout no dice si el core aplicó o no el movimiento.

## Decisión

Las integraciones son llamadas REST síncronas desde `integracion/` (`ClienteHttp`: conexión 3 s, lectura 8 s, errores traducidos). Para que una llamada perdida no duplique ni pierda dinero:

- La llamada al core ocurre **fuera** de toda transacción de Oracle; `ClienteHttp` lo verifica y falla si no se cumple.
- El desembolso pasa por el estado `DESEMBOLSANDO` con una clave propia. El pago se registra primero en `tb_pago_intento` con la `Idempotency-Key` del cliente.
- `Conciliacion` (tarea programada, cada 5 min por defecto) pregunta al core por las operaciones pendientes (`GET /operaciones/{ref}`) y completa el registro o reversa el débito.

## Alternativas consideradas

- **Colas con entrega garantizada:** desacoplan el sistema, pero el usuario ya no ve el resultado en el momento y hace falta operar un broker (ADR-005).
- **Llamar al core dentro de la transacción:** era el diseño anterior. Mantiene bloqueos durante la red y deja estados inconsistentes si la red falla después del commit (bloque 1, T03).

## Consecuencias

- El usuario recibe la respuesta en la misma pantalla, y los reintentos con la misma clave son seguros.
- **Requisito sobre el core real:** debe ser idempotente por `referencia` y exponer la consulta de operaciones. Hay que confirmarlo con la institución antes de producción.
- Si el core no responde, el desembolso o el pago quedan pendientes hasta la conciliación. Falta mostrarlos como alerta a Operaciones (pendiente del bloque 1).
- Revisar si el volumen de operaciones o la latencia del core hacen necesario procesar en segundo plano.
