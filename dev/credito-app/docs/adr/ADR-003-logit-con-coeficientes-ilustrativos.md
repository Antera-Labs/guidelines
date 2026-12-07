# ADR-003 · Score con regresión logística de coeficientes ilustrativos

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** riesgo y desarrollo backend
- **SAD:** CU-03 Evaluación y score; capacidad 4 (scoring predictivo); versión 1.3.0 del SAD (el score sale del Buró AVAL, sin LLM ni RAG)

## Contexto

El SAD proponía XGBoost con explicabilidad por RAG; la versión 1.3.0 la reemplazó por el score del Buró AVAL. No hay cartera histórica etiquetada para entrenar ni para validar un modelo. Aun así, el analista y el comité necesitan una PD, una categoría A–E y una explicación por variable.

## Decisión

`MotorScoring.groovy` (`logit-credito-v1.2`) aplica primero los filtros knock-out. Después calcula la capacidad de pago y una regresión logística con ocho variables, una de ellas el score del buró. El score es 500 + 72,13 · ln((1 − PD)/PD), acotado entre 0 y 1000, y se segmenta en A–E. Cada variable guarda su aporte en `tb_evaluacion` para explicar el resultado. **Los coeficientes son ilustrativos**: los fijó el equipo con criterio experto, no salen de datos.

## Alternativas consideradas

- **XGBoost / Scikit-Learn:** sin datos para entrenar no aporta precisión. Además, obliga a un servicio Python y complica explicar cada dictamen.
- **Solo el score del buró:** no considera la capacidad de pago ni la relación con la cooperativa, que el reglamento exige evaluar.

## Consecuencias

- Es determinista, explicable variable por variable y probado con pruebas unitarias, incluidos los casos límite.
- **No debe usarse para decisiones reales sin recalibrar** los coeficientes con la cartera de la institución y validar su poder de discriminación (Gini / KS).
- Los mismos coeficientes deben registrarse con versión (`modelo`) en cada evaluación; hoy ya se guarda el nombre del modelo.
- Revisar cuando exista histórico suficiente: recalibrar el logit o evaluar otro modelo bajo un ADR nuevo.
