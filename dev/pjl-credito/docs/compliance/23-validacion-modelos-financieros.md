# 23 · Validación de los modelos financieros

Fecha: 2026-12-15. Qué se comprobó, con qué tolerancia y qué no se puede afirmar. El detalle celda por celda está en [22](22-trazabilidad-fuentes-financieras.md).

## Resultado

| Modelo | Método | Casos | Tolerancia | Resultado |
|---|---|---|---|---|
| KISS GLM v15 (respaldo de la PD interna) | Equivalencia con los valores calculados por Excel | Caso del Evaluador: 24 valores | PD 0,000006 · z 0,00001 · 5 C's 0,051 por redondeo a 1 decimal | Igual |
| Pricing en TNA | Equivalencia con Excel | 5 perfiles × 4 valores y 4 conversiones TEA → TNA | 0,000006 · 0,000001 | Igual |
| Nanocrédito v2 | Equivalencia con Excel, salvo la mezcla de PD (60/40 del SAD) | Evaluador, 4 cuotas y la regla de consultas | 0,000006 | Igual |
| Backtesting del Nanocrédito | Equivalencia con las 12 operaciones ilustrativas | 3 niveles, total, cabeza de hogar y diagnóstico | 0,001 o menor | Igual |
| RAROC | Prueba de la fórmula con valores sintéticos | Con y sin parámetros; capital alto | 0,00001 | Fórmula correcta; **sin valores oficiales** |
| GLM v15 en scoring-ml (comparación) | Igualdad con el motor de core-api | `tests/scoring-ml/test_scoring.py` | — | Igual |

Comando: `./scripts/run-tests.sh api` (74/74, de ellas 11 de equivalencia) y `./scripts/run-tests.sh ml` (15/15).

## Qué se corrigió al validar

1. Un caso de Nanocrédito que falla un filtro recibía nivel BRONCE. El libro no le da nivel (E29) y ahora el motor tampoco.
2. Faltaba la penalización por más de 3 consultas recientes al buró. Está implementada. Si el buró no informa el dato, no se penaliza y el expediente dice `NO_INFORMADO`.
3. El margen del pricing se presentaba como si fuera un RAROC. Ahora son dos campos distintos y el RAROC queda vacío sin parámetros oficiales.
4. En producción, el modelo XGBoost sintético de la imagen habría intervenido en la PD. Ahora core-api ignora cualquier modelo sin `aptoProduccion = true` y usa el GLM v15.

## Qué no demuestra esta validación

- **Que el GLM v15 prediga bien.** Equivalencia numérica significa que el código hace lo mismo que el libro. El desempeño sobre la cartera histórica está en [24](24-entrenamiento-validacion-ml.md): AUC 0,681 con los términos que la cartera registra.
- **Que los parámetros sean los aprobados.** Los libros no llevan acta.
- **Que el Nanocrédito esté calibrado.** Las 12 operaciones del backtesting son ilustrativas. Su razón A/E de 2,18 describe el ejemplo, no la cartera.
