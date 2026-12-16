# ADR 0008 · El socio sin historial en el buró pasa a verificación manual

- **Estado:** Aceptada técnicamente; **pendiente de ratificación de Riesgos**
- **Fecha:** 2026-12-16

## Contexto

Cuando el buró no tenía score del socio, `EvaluacionServicio` asumía 600 y seguía. Ese valor no viene del SAD ni de los libros de la cooperativa. Equivale a una PD del buró de 41 %, y con él el motor decidía solo:

- un Nanocrédito se aprobaba en nivel Bronce, en cuanto hubiera una antigüedad mínima definida;
- un crédito con póliza se aprobaba;
- un consumo con buen perfil se rechazaba.

El socio sin historial es justo el que el proyecto quiere atender mejor.

## Decisión

- No se imputa ningún score. `scoreBuro` queda vacío en el vector y en `tb_consulta_externa`.
- La PD maestra es la PD interna. `tb_evaluacion.pd_buro` es obligatoria en el SAD v2.1.0 (§10.3), así que guarda el mismo valor que `pd_interna`; `detalle.riesgo.fuentePdBuro = SIN_HISTORIAL` y `pesos` lo dejan claro. La pantalla muestra «Sin historial».
- El dictamen es `SUJETO_VERIFICACION`. No hay aprobación automática, tampoco con póliza, ni rechazo por riesgo o por puntaje.
- Los filtros objetivos siguen rechazando: edad, mora, listas, capacidad, endeudamiento y elegibilidad del Nanocrédito.
- El buró lo indica con un 404 o con `score: null`. Un score de 0 se trata igual hasta que AVAL confirme qué significa.
- Si el buró **no responde**, no se evalúa: la consulta da error, la solicitud conserva su etapa y el analista la repite.

## Alternativas no aplicadas

Cambian la fórmula 60/40 del SAD o añaden un valor financiero. Las decide Riesgos:

1. Reducir el peso del buró cuando el historial es corto.
2. Sumar un recargo a la PD interna.
3. Dar un cupo inicial automático, por ejemplo el del nivel Bronce.

## Consecuencias

- Más casos llegan al comité. Se mide con `iac/observabilidad/inclusion-y-cartera.sql` (INC-01).
- Las evaluaciones anteriores no se recalculan. Se reconocen porque su consulta al buró no tiene score y su detalle no trae `fuentePdBuro`.
- No cambia el esquema ni la API.

Pruebas: `MotorScoringTest` (tres casos), `IntegracionContratosTest` y `tests/e2e/riesgos_sad.py`.
