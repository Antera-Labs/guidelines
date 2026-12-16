# ADR 0003 · Consolidación en paralelo y evaluación por evento después del commit

- **Estado:** Aceptada
- **Fecha:** 2026-12-14

## Contexto

El SAD (CU-02, SD-02 y SD-03) pide consultas externas en paralelo y que la evaluación (CU-03) y la matriz (CU-4.1) no se expongan como endpoints públicos.

## Decisión

- `SolicitudServicio.consolidar` consulta el buró, SB/SEPS y las listas en paralelo (`CompletableFuture` sobre el ejecutor `integraciones`, 4–16 hilos, tiempo límite de 20 s → 502).
- Al consolidar se publica `DatosConsolidados`. `EvaluacionServicio` lo atiende con `@TransactionalEventListener(AFTER_COMMIT)` en una transacción nueva.
- La evaluación es idempotente: si ya existe la decisión `MATRIZ_AUTOMATICA`, devuelve el resultado guardado.
- El `Programador` recupera cada 5 minutos las solicitudes que quedaron en 3.1 sin decisión (caída entre el commit y el evento).
- Los fallos transitorios (Oracle, red o integración) se reintentan sin límite. Los demás darían lo mismo al repetirlos: se auditan como `EVALUACION_FALLA` y, al tercero, la evaluación se detiene. El expediente lo avisa al personal y el registro de core-api lo marca como error.
- Para reanudarla, el analista corrige la causa y vuelve a validar los datos externos. Eso reinicia la cuenta.

## Consecuencias

- Si la evaluación falla después del commit, la solicitud no se pierde: la recupera el programador.
- En el prototipo el evento es interno (Spring). El SAD [Objetivo] prevé una Message Queue; el contrato del evento (`idSolicitud`) es el mismo.
