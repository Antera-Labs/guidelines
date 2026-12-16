# 22 · Trazabilidad de las fuentes financieras

Fecha: 2026-12-15. Fuentes: tres libros Excel entregados para esta iteración. **No están en Git**, ni sus hojas ni sus datos de socios: se leyeron en local. El SAD v2.1.0 prevalece; los libros lo complementan.

| Alias | Libro | Contenido | Tratamiento |
|---|---|---|---|
| **V15** | Modulo_Scoring_Pricing_RAROC_v15_0_KISS_TNA | Metodología KISS GLM v15, pricing y matriz TEA → TNA | Fuente de fórmulas y parámetros |
| **NANO** | Modulo_Scoring_Nanocredito_Digital_v2 | Evaluador, simulador y backtesting del Nanocrédito | Fuente de fórmulas y parámetros |
| **CONS** | Consolidado de préstamos | Cartera histórica con datos personales | Solo para la validación del modelo ML ([24](24-entrenamiento-validacion-ml.md)); reservado |

Clases de valor: **P** parámetro del módulo, configurable en el sistema · **F** fórmula · **I** escenario ilustrativo del libro (se usa solo como caso de prueba).

Todas las pruebas citadas están en `tests/core-api/ec/coop/pjl/credito/EquivalenciaExcelTest.groovy` (11/11; batería completa 84/84). «Evidencia» es esa ejecución, salvo que se indique otra.

## 1. KISS GLM v15 (SAD §4.3, CU-03)

| Hoja · celda | Clase | Fórmula o valor | Código | Prueba |
|---|---|---|---|---|
| Evaluador_Scoring_v15 · E17:F36 | P | Coeficientes del GLM por segmento | `MotorScoring.BETA` | `evaluadorV15RiesgoYCincoC` (B57 = −3,22199) |
| Evaluador · F57 | F | PD interna = 1 / (1 + e^−z) | `MotorScoring.glm` | ídem (0,03835) |
| Evaluador · B58 | F | PD maestra = 0,60 × interna + 0,40 × buró | `MotorScoring.evaluar` | ídem (0,09501) |
| Evaluador · B5, F58 | P, F | Apetito 4 % × 1,625 consumo / × 1,95 microcrédito; condicionado hasta +2 pp | `Parametros.apetitoMora`, `corte` | ídem (0,078) |
| Evaluador · B34 | P, F | Piso de gasto INEC: canasta 558,50 × factor por tamaño del hogar | `pisoInec`, `FACTOR_INEC` | `evaluadorV15CapacidadYSolvencia` |
| Evaluador · F5, F6, F8 | F | Cuota francesa; ingreso líquido; cuota máxima 60 % consumo / 50 % micro | `cuotaFrancesa`, `evaluar` | ídem (152,15 · 304,83 · 152,42) |
| Evaluador · F13 | F | Endeudamiento proyectado ≤ 70 % | `evaluar`, `ENDEUDAMIENTO_MAXIMO` | ídem (0,34) |
| Evaluador · B69, F69, F68, B68 | F, P | Monto máximo al plazo y al plazo tope (72 meses); plazo mínimo viable | `valorPresente`, `plazoNecesario` | ídem (5.000 · 6.300 · 48) |
| Evaluador · E40:E45 | F | 5 C's y su índice (mínimo 65) | `evaluar` (`c5`, `pesos`) | `evaluadorV15RiesgoYCincoC` (índice 55,68) |
| Evaluador · B64, B66 | F | Dictamen estadístico y veredicto maestro | `veredicto` | ambos casos: CONDICIONADO y comité |

## 2. Pricing y RAROC (SAD §4.3, CU-03)

Unidades: tasas en **TNA como fracción** dentro del motor (0,16 = 16 %) y en porcentaje en la API. Se calcula en doble precisión; se redondea solo al exponer: dinero a 2 decimales, tasas y PD a 5 (HALF_UP). La tasa final de las condiciones se redondea hacia arriba a 2 decimales, para no quedar por debajo de la TNA*.

| Hoja · celda | Clase | Fórmula o valor | Código | Prueba |
|---|---|---|---|---|
| Evaluador · B49, B50, B51 | P | Fondeo 6,5 %, gasto operativo 3,8 %, margen 1,5 % | `pjl.motor.costo-fondeo`, `.gasto-operativo`, `.margen-raroc` | `evaluadorV15PricingYVeredicto` |
| Evaluador · E49 | P | LGD por garantía (55 % sin garantía … 10 % A17) | `MotorScoring.LGD` | ídem (0,45) |
| Evaluador · E50 | F | EL = PD maestra × LGD | `evaluar` | ídem (0,04275) |
| Evaluador · E51 | F | **Pricing:** TNA* = fondeo + operativo + EL + margen | `evaluar`, `margenRaroc` | ídem (0,16075) |
| Evaluador · E54 | F | Margen neto = tasa − fondeo − operativo − EL | `evaluar` | ídem (0,05425) |
| Simulacion_Perfiles_Pricing (5 perfiles) | I | Cadena completa PD → EL → TNA* | `evaluar` | `simulacionDePerfilesPricing` |
| Matriz_Compensacion_y_TNA | P, F | TNA = 12 × ((1 + TEA)^(1/12) − 1) | `tnaDesdeTea`, `techoTna` | `matrizDeConversionTeaTna` |
| **No existe en los libros** | — | **RAROC** = margen neto / capital económico, frente al costo del capital | `MotorScoring.raroc` | `elRarocUsaElCapitalEconomicoYNoSeConfundeConElMargen` (valores sintéticos) |

**Pricing no es RAROC.** El libro rotula «Prima RAROC» a un margen fijo del 1,5 %. Eso es una parte del precio. Un RAROC necesita capital económico y costo del capital, y ninguno de los tres libros los trae. El motor calcula el RAROC solo cuando existen esos dos parámetros oficiales; mientras tanto devuelve `null`, no cero ni una estimación.

## 3. Nanocrédito Digital v2 (SAD §4.4)

Los parámetros viven en Oracle: `tb_producto_credito.parametros_json` del producto 25.

| Hoja · celda | Clase | Fórmula o valor | Código | Prueba |
|---|---|---|---|---|
| Evaluador_Nanocredito · E5, E7, E8 | F | Cuota, RCI y endeudamiento | `MotorNanocredito` | `nanocreditoEvaluador` |
| Evaluador_Nanocredito · E14 | F | Filtros eliminatorios (edad, buró, capacidad) | `MotorNanocredito` | ídem (RECHAZADO) |
| Evaluador_Nanocredito · E25:E28 | F, P | Puntaje: buró, capacidad, estabilidad, inclusión | `MotorNanocredito` | ídem (40 · 0 · 12 · 10) |
| Evaluador_Nanocredito · E25 | P | −5 puntos con más de 3 consultas al buró en 30 días | `MAX_CONSULTAS_30D`, `PENALIZACION_CONSULTAS` | `nanocreditoConsultasRecientesAlBuro` |
| Evaluador_Nanocredito · E29 | F | Sin nivel si falla un filtro | `MotorNanocredito` | `nanocreditoEvaluador` |
| Evaluador_Nanocredito · E42, E44:E46 | P, F | LGD por nivel, TNA* y margen | `MotorNanocredito` | ídem |
| Simulador_Perfiles_Nano · H5:H8 | I | Cuotas de 4 perfiles | `cuotaFrancesa` | `nanocreditoCuotasDelSimulador` |
| Backtesting_Nano · B6:I9, K6:N7, B11 | F, I | PD estimada frente a mora real, razón A/E, margen real | `BacktestingNano`, `GET /api/v1/reportes/nanocredito/backtesting` | `backtestingNanocredito` (12 operaciones) |

## 4. Diferencias entre los libros y el sistema

| Tema | Libro | Sistema | Motivo |
|---|---|---|---|
| PD del Nanocrédito | NANO E43 combina 50/50 | 60 % interna / 40 % buró | Prevalece el SAD §4.3 |
| Biometría y prueba de vida | NANO las puntúa | No se usan; la identidad la valida el Registro Civil | Exclusión del SAD |
| Techos de TNA | V15 B52/B53: 14,5 % y 20 % | 15,60 · 22,93 · 20,47 · 18,79 % | B52/B53 contradicen la propia Matriz del libro; se usa la Matriz |
| Gasto estacional | V15 lo suma después del piso INEC | máx(gasto declarado con estacionales, piso INEC) | Evita contar dos veces el gasto cubierto por el piso |
| Plazo mínimo | V15 usa tramos fijos | NPER redondeado hacia arriba | Más preciso; mismo resultado en el caso del libro |
| Referencias vacías | Flujo_Caja_Estacional fila 12 apunta a celdas vacías del Evaluador | No se reproduce | Defecto del libro; conviene que Riesgos lo corrija |
| Puntaje del simulador | NANO caso 2 dice 86; la fórmula del propio libro da 88 | Se usa la fórmula | Valor escrito a mano en el libro |
| Garantía del cliente | V15 la toma de una lista | Solo puntúa si hay un documento validado, con tipo y valor | CU-1.3 pide registrar respaldos |
| Periodicidad de pago, consolidación de deudas, flujo de caja estacional | V15 los ofrece | No están en el motor | El SAD §4.3 no los pide |

## 5. Parámetros que los libros no traen

Se buscaron en todas las hojas. **No están**, así que siguen siendo una entrega de la cooperativa ([17](17-requisitos-institucionales-pendientes.md) §A):

- tasa del seguro de desgravamen;
- capital económico y costo del capital;
- antigüedad mínima del socio para el Nanocrédito.

`CU3-08` sigue bloqueado. Los valores `SINTETICO_UAT` se usan solo en pruebas, y en producción la decisión se bloquea si falta el valor `OFICIAL`.

También falta una confirmación: que los parámetros de V15 y NANO son los **vigentes**. Los libros no llevan acta de aprobación.

## 6. Contraste masivo con los libros

Las pruebas de la sección 1 usan casos sueltos. Para cubrir más combinaciones, los propios libros calcularon 400 solicitudes sintéticas y sus resultados se compararon con los motores de core-api ([evidencia](evidencias/contraste-excel-2026-12-15.json)).

| Módulo | Solicitudes | Cifras comparadas | Coinciden |
|---|---|---|---|
| V15: capacidad, 5 C's, PD, LGD, pérdida esperada, TNA*, margen y veredicto | 200 | 3.672 | **3.672** |
| NANO: cuota, capacidad, pilares, PD, nivel y cupo | 200 | 2.760 | **2.760** |

Las diferencias máximas son de redondeo: 0,005 en la cuota y 0,000005 en la PD. La prueba también se verificó a sí misma: al alterar un coeficiente a propósito, detecta el cambio en los dos módulos.

Dos diferencias son intencionales y no cuentan como coincidencia:

- En 64 solicitudes V15, el motor sube la tasa a la TNA* hasta el techo legal (CU-4.3) y el libro evalúa la tasa pactada. En esos casos no se comparan el margen ni el veredicto.
- La PD del Nanocrédito se mezcla 50/50 en el libro y 60/40 en el sistema, como pide el SAD §4.3.

El RAROC quedó sin valor en las 400, porque faltan el capital económico y el costo del capital oficiales. El contraste prueba que las fórmulas coinciden, **no** que los parámetros de los libros estén vigentes.

Para repetirlo hacen falta los libros: las instrucciones están al inicio de `tests/excel/contraste_excel.py`.
