# 35. Tercera revisión técnica: contraofertas del Nanocrédito

16 de diciembre de 2026 · Rama `feat/scoring-sin-historial-buro` · Prototipo UAT, datos sintéticos

## 1. El defecto

Un Nanocrédito con deuda alta podía quedar para siempre en 3.1 «Datos integrados y depurados», sin dictamen.

1. El motor comprobaba la cuota y la carga con el plazo **pedido**.
2. El nivel acortaba el plazo (Bronce, 3 meses). La cuota subía, pero la oferta no se volvía a comprobar.
3. `validarOferta` la rechazaba al guardar las condiciones y la transacción se revertía entera.
4. El programador repetía la misma evaluación cada 5 minutos, siempre con el mismo error. El motivo solo quedaba en el registro de core-api.

Se reprodujo antes de corregir, con una prueba unitaria y en Oracle. La solicitud 81 falló 93 veces y seguía en 3.1, con 0 evaluaciones y 0 decisiones.

## 2. La corrección

| Parte | Qué cambia |
|---|---|
| `MotorNanocredito.evaluar` | Si la cuota de la oferta no cabe en los límites de cuota (25 %) y de carga (60 %) al plazo ofrecido, el monto baja al mayor capital en dólares enteros que sí cabe. Bajo el mínimo del producto: `RECHAZO POR CAPACIDAD`, que ya existía |
| `MotorNanocredito.topesDeCuota` | Un solo cálculo de los límites, en decimales exactos, para los filtros, la oferta y `validarOferta` |
| `validarOferta` | Se conserva como última defensa |
| `EvaluacionServicio` | Los fallos transitorios se reintentan sin límite, como antes. Los demás se auditan (`EVALUACION_FALLA`) y, al tercero, la evaluación se detiene y el expediente lo avisa. Validar otra vez los datos externos la reanuda |

No cambian los límites, los plazos, las tasas, los niveles, el esquema, los estados ni la API.

## 3. Antes y después

Socio Bronce, tasa de 15,60 %, límite de carga de 60 %.

| | Solicitud original | Contraoferta anterior | Contraoferta corregida |
|---|---|---|---|
| Ingreso | $300 | $300 | $300 |
| Otras cuotas | $135 | $135 | $135 |
| Monto y plazo | $150 a 6 meses | $150 a 3 meses | **$131 a 3 meses** |
| Cuota | $26,15 | $51,31 | **$44,81** |
| Carga | 53,72 % | **62,10 %** | **59,94 %** |
| Resultado | Pasa los filtros | Error, reversión y bloqueo en 3.1 | `APROBADO`, oferta en 5.1 |

Con otras cuotas de $165 y $60 pedidos solo caben $43. Termina en `RECHAZADO` por capacidad, sin oferta.

## 4. Solicitudes ya bloqueadas

No hace falta un script. Con el código corregido sobre la misma base, el programador evaluó la solicitud 81 en su primera vuelta: una evaluación, una decisión y una oferta de $131 a 3 meses.

Las solicitudes que ya esperan al comité conservan el cupo calculado antes. Si ese monto no cabe al plazo del nivel, la API lo rechaza (422) y el comité fija uno menor. No se bloquean.

## 5. Revisión de rutas parecidas

- **KISS GLM v15:** la aprobación automática no genera oferta. El analista define las condiciones y ahí se valida la capacidad.
- **Nanocrédito sin historial:** no genera oferta automática. El comité y las condiciones ya respetan la capacidad.
- **Antigüedad sin parametrizar:** el caso va a una persona. El cupo que ve ya está ajustado.
- **Tasa:** la oferta y la validación usan la del perfil, también si la entrada trae otra.

## 6. Pruebas

Resultados y enlaces en [07 §27](07-informe-pruebas.md). Los casos T01 a T30 se cubren así:

| Casos | Prueba |
|---|---|
| T01, T02, T03, T13 a T15, T19, T20 | `MotorScoringTest` |
| T04, T05, T07 y coherencia entre lo ofrecido y lo validado | Barrido `nanoTodaOfertaEmitidaPasaLaValidacion`: 133.430 ofertas, 1.501 ajustadas, con tasa normal y tasa cero |
| T06, T11, T12 | `nanoLaCargaExactaEnElLimiteCumpleYUnCentavoMasNo` |
| T08, T09, T10 | `nanoContraofertaEnElMinimoDelProducto` |
| T16 | 4.000 casos con buró: mismo resultado que antes |
| T17, T18, T27, T28, T29 | `MotorScoringTest` y `riesgos_sad.py` |
| T21, T22, T25, T26 y configuración inválida | `riesgos_sad.py`, sección M |
| T23 | Solicitud 81, en la misma base antes y después |
| T24 | `soloLosFallosTransitoriosSeReintentanSinLimite` y la caída de core-api (sección F) |
| T30 | `inclusion_cartera_test.py` |
| Concurrencia | `riesgos_sad.py`, sección G |

T24 prueba la clasificación del error y la recuperación tras una caída. No se simuló un corte de Oracle en plena evaluación.

## 7. Riesgos y decisiones pendientes

- Riesgos debe confirmar la regla: ofrecer menos monto al plazo del nivel en lugar de rechazar o derivar.
- El límite de tres intentos es una decisión técnica, no una política de crédito. Está fijo en el código.
- El aviso de evaluación detenida llega al expediente y al registro como error. No hay una alerta propia en Prometheus.
- No se repitieron Kubernetes, WAF, DAST ni migraciones. No hay cambios de esquema.
- Siguen abiertas las decisiones del [ADR 0008](../adr/0008-socio-sin-historial-buro.md) y la aprobación del SAD v2.2.0.

La conformidad no cambia: 82 de 103.
