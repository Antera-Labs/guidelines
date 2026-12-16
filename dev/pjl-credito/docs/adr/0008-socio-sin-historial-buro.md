# ADR 0008 · Verificación manual sin historial tras superar los filtros

- **Estado:** Aceptada técnicamente; **pendiente de ratificación de Riesgos**
- **Fecha:** 2026-12-16

## Contexto

Cuando el buró no tenía score del socio, `EvaluacionServicio` asumía 600 y seguía. Ese valor no viene del SAD ni de los libros de la cooperativa. Equivale a una PD del buró de 41 %, y con él el motor decidía solo:

- un Nanocrédito se aprobaba en nivel Bronce, en cuanto hubiera una antigüedad mínima definida;
- un crédito con póliza se aprobaba;
- un consumo con buen perfil se rechazaba.

El socio sin historial es justo el que el proyecto quiere atender mejor.

## Decisión

- No se imputa ningún score. El vector normaliza 0 y `null` a `null`. La columna `tb_consulta_externa.score_buro` conserva el dato original, incluido 0. Un 404 por socio desconocido deja la consulta registrada sin puntaje.
- **KISS GLM v15:** la PD maestra es la PD interna. `tb_evaluacion.pd_buro` es obligatoria en el SAD v2.1.0 (§10.3), así que guarda el mismo valor que `pd_interna`; `detalle.riesgo.fuentePdBuro = SIN_HISTORIAL` y `pesos` lo dejan claro. La pantalla muestra «Sin historial».
- **Nanocrédito:** la PD, el score, la categoría y la TNA óptima quedan **no determinados**. La PD interna de este producto sale del nivel, y el nivel sale de un puntaje de 100 en el que el buró vale 40. Sin buró el máximo es 60 y el corte más bajo es 58: casi todos caían en «sin nivel» y recibían su PD de 22 %, que es una PD de rechazo.
  - El puntaje se informa como «41 de 60». No se reescala a 100: los niveles y sus PD están definidos para un puntaje que incluye el buró.
  - `tb_evaluacion` exige esas columnas (SAD v2.1.0 §10.3), así que guarda un relleno (PD 1, score 0, categoría E, corte 0) con el modelo `nano-digital-v2-sin-pd`. La API y las vistas `V_*` devuelven `NULL`. Quien lea la tabla directamente debe filtrar por `modelo`.
  - La capacidad se valida con el flujo. Se usa el nivel más favorable: si ni así alcanza el monto mínimo, ningún dato del buró cambiaría el rechazo. El comité ve cuánto soporta el flujo, sin un cupo asignado.
- Solo si supera los filtros el dictamen es `SUJETO_VERIFICACION`. No hay aprobación automática, tampoco con póliza, ni rechazo por riesgo o por puntaje.
- Los filtros objetivos se evalúan **antes** y siguen rechazando, también si una póliza cubre el monto: edad, mora, listas, capacidad, endeudamiento y elegibilidad del Nanocrédito.
- El buró lo indica con un 404 o con `score: null`. Un score de 0 se trata igual hasta que AVAL confirme qué significa.
- Si el buró **no responde**, no se evalúa: la consulta da error, la solicitud conserva su etapa y el analista la repite.

## Capacidad en el fallo y en las condiciones

La [metodología de cupos](../../scoring-ml/conocimiento/nanocredito-digital.md) limita el capital por flujo. En el producto 25, para cada nivel se calcula el valor presente de la cuota (ingresos por factor de flujo), con la tasa del perfil y el menor entre plazo propuesto y plazo máximo del nivel. Se redondea al dólar. Sin historial, `detalle.cupo.flujo` es el mayor de esos capitales. Superarlo excedería la capacidad de todos los niveles. No equivale a una cuota mensual ni concede un nivel. Con historial se respeta `cupo.final` y el plazo del nivel guardado en `detalle.puntaje.nivel`, independiente de la categoría A–E.

**Contraoferta automática.** El plazo máximo del nivel puede acortar el plazo pedido, y eso sube la cuota. Por eso, si la oferta no cabe en los límites de cuota (25 % del ingreso) y de carga total (60 %) al plazo ofrecido, el motor baja el monto al mayor capital en dólares enteros que sí cabe. Si queda bajo el mínimo del producto, el dictamen es `RECHAZO POR CAPACIDAD`. `detalle.cupo.cargaFinanciera` y `cuotaMaxima` guardan el ajuste. El motor y `validarOferta` usan el mismo cálculo de topes, en decimales exactos. Antes la oferta se emitía sin este control, `validarOferta` la rechazaba y la solicitud quedaba en 3.1.

Al aprobar y al modificar la oferta se comprueban el límite guardado y el flujo al plazo propuesto, la cuota y la carga. No se puede exceder lo solicitado ni, al definir condiciones, el monto aprobado. Sin límite disponible o con flujo cero no se aprueba. No se encontró autorización para exceptuar estos controles. El exceso se rechaza antes de escribir. La tasa del Nanocrédito es la del perfil aun sin PD. En KISS las condiciones toman la mayor entre tarifa y precio aplicable, con la TNA óptima limitada por el techo en el cálculo del precio. La categoría no determina la tasa.

## Alternativas no aplicadas

Cambian la fórmula 60/40 del SAD o añaden un valor financiero. Las decide Riesgos:

1. Reducir el peso del buró cuando el historial es corto.
2. Sumar un recargo a la PD interna.
3. Dar un cupo inicial automático, por ejemplo el del nivel Bronce.
4. Dar al Nanocrédito sin buró una PD: con el GLM v15, con un puntaje reescalado o con una tabla propia. Requiere una calibración aprobada.

Con buró, una póliza que cubre el monto se aprueba aunque falte capacidad: es la regla del módulo v15 de la cooperativa y no se tocó. Sin buró no se aplica. Riesgos debe confirmar esa diferencia.

## Consecuencias

- Más casos llegan al comité. Se mide con `iac/observabilidad/inclusion-y-cartera.sql` (INC-01).
- INC-01b cuenta por mes y acción los fallos técnicos del buró y la central. Un éxito con score 0 no es un fallo. Las evaluaciones anteriores no se recalculan ni se modifican. INC-01 las clasifica por su consulta al buró; sin evidencia suficiente quedan como `SIN_CONSULTA` o `INFORMACION_INSUFICIENTE`.
- No cambian las tablas ni los contratos de la API. Cambian cuatro vistas: la migración `2026-12-16_pd_no_determinada` se aplica **antes** de desplegar core-api.

Pruebas: `MotorScoringTest`, `IntegracionContratosTest`, `tests/e2e/riesgos_sad.py`, `tests/database/inclusion_cartera_test.py` y `tests/database/migraciones_test.sh`. Resultados en [07 §26 y §27](../compliance/07-informe-pruebas.md).
