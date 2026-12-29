# 24 · Entrenamiento y validación del modelo de PD

Fecha: 2026-12-15. **Conclusión: el modelo candidato no reemplaza al actual.** Ordena mejor el riesgo que el GLM v15, pero sobrestima la PD y no pasa el criterio de calibración fijado antes de medir. El criterio no se movió.

Código: `scoring-ml/entrenamiento/{entrenar,validar,calibrar}.py`. Cifras agregadas: [ml-validacion-2026-12-15.json](evidencias/ml-validacion-2026-12-15.json). El modelo entrenado con cartera real es reservado: no está en Git ni en las imágenes.

> Las cifras de la cartera (volumen, tasas de impago, mezcla y resultados por grupo) son información reservada de la cooperativa y no se publican. Se entregan a Riesgos por un canal autorizado.

## Protección de datos

- El libro se procesó en esta máquina. Nada salió a servicios externos ni a los logs.
- El modelo no recibe nombres, identificaciones, contactos ni direcciones.
- `validar.py` usa los contactos solo en memoria, para agrupar las operaciones de una misma persona. No los guarda ni los imprime.
- Los grupos con pocas operaciones no se informan por separado.

## Datos

Se excluyen las operaciones sin historial de pago, con datos inválidos, duplicadas salvo el número y vigentes sin madurar.

Impago: mora máxima de 90 días o más, cobro legal o venta en estado legal.

**Separación temporal y por socio.** Se entrena con las operaciones antiguas y se prueba con las recientes, sin socios repetidos entre los dos tramos. El libro no trae fecha de concesión: el orden temporal se aproxima con la secuencia dentro de cada serie.

**Fuga de información.** Se descartó la cuota como variable: con ella el AUC sube a 0,787, pero en el consolidado puede reflejar condiciones posteriores a la concesión.

## Resultados en la muestra de prueba

| Modelo | AUC | KS | Error de calibración | Pendiente |
|---|---|---|---|---|
| **XGBoost candidato (sin cuota)** | **0,740** | 0,339 | **0,047** | 0,82 |
| Sin cuota ni garantía | 0,732 | 0,335 | 0,048 | 0,76 |
| Sin edad ni estado civil | 0,735 | 0,333 | 0,048 | 0,82 |
| Regresión logística | 0,724 | 0,327 | 0,064 | 1,05 |
| GLM v15 (términos disponibles) | 0,681 | 0,254 | 0,016 | 2,52 |

- Intervalo del 95 % del AUC del candidato: 0,721 a 0,761. Ventaja sobre el GLM: 0,038 a 0,081.
- El GLM se comparó con los términos que la cartera registra; le faltan ingresos, deuda y antigüedad. Con todos sus datos podría rendir mejor, y el candidato también.
- Por decil, el orden es casi siempre creciente, pero el candidato estima una PD mayor que la mora observada.

## Criterios y veredicto

| Criterio | Exigido | Obtenido | |
|---|---|---|---|
| AUC | ≥ 0,70 | 0,740 | Cumple |
| Mejora sobre el GLM (límite inferior del intervalo) | > 0 | 0,038 | Cumple |
| AUC mínima por grupo | ≥ 0,60 | 0,667 | Cumple |
| Pendiente de calibración | 0,8 a 1,2 | 0,82 | Cumple, en el límite |
| **Error de calibración** | ≤ 0,02 | **0,047** | **No cumple** |

Por qué falla: la tasa de impago baja entre los dos tramos. Parte puede ser mejora real y parte que las operaciones recientes aún no han tenido tiempo de caer en mora. Sin la fecha de concesión no se puede separar. Recalibrar con la propia muestra de prueba taparía el problema y dejaría la validación sin valor.

## Calibración: segunda revisión

`calibrar.py` probó cuatro formas de corregir la PD sin usar la muestra de prueba: ajuste del intercepto, Platt, beta e isotónica. Se separaron tres tramos en el tiempo (entrenar, calibrar y probar), sin socios repetidos, y se repitió en dos ventanas.

| Ventana de prueba | Mejor error de calibración | Pendiente | ¿Cumple? |
|---|---|---|---|
| Anterior | 0,024 | 0,87 | No: error > 0,02 |
| Final | 0,029 | 0,81 | No: error > 0,02 |

**Ningún método cumple en las dos ventanas.** El impago sigue bajando de un tramo al siguiente, y una calibración hecha con el pasado llega siempre alta. El GLM v15 tampoco pasaría estos criterios: su error es 0,038 y 0,016 según la ventana, y su pendiente está entre 2,3 y 2,5, es decir, separa poco entre riesgos altos y bajos. Sigue en uso porque es la metodología que fija el SAD, no porque haya ganado la comparación. Cifras: [ml-calibracion](evidencias/ml-calibracion-2026-12-15.json).

## Sesgo

El AUC mínima por grupo es 0,667, sobre el mínimo exigido. Los falsos positivos no se reparten por igual: hay diferencias importantes según la provincia y el segmento, y Riesgos debe revisarlas antes de aprobar cualquier modelo.

Quitar edad y estado civil cuesta solo 0,005 de AUC: conviene que Riesgos y Legal decidan si esas variables deben usarse.

## Qué queda en uso

- **En producción:** GLM v15. Ningún modelo tiene `apto_produccion = true`, y core-api ignora los que no lo tengan.
- **En desarrollo y UAT:** el modelo base sintético de la imagen, `xgb-pjl-sint`, para probar la integración.
- **Versionado y reversión:** cada modelo lleva versión y metadatos en `modelos/`. Vaciar la carpeta devuelve el modelo base; apagar el servicio devuelve el GLM. Ambos casos tienen prueba.

## Qué hace falta para un modelo aprobable

1. Fecha de concesión y de primer impago por operación, para medir el impago a 12 meses en todas.
2. Un identificador de socio seudonimizado, en lugar de agrupar por contactos.
3. Ingresos, deuda y antigüedad al momento de la solicitud.
4. Una decisión de Riesgos sobre las variables sensibles y el criterio de calibración.
5. Validación independiente y acta de aprobación. Solo entonces se marca `apto_produccion`.

## Control de la aprobación (2026-12-29, US-72)

Antes bastaba con poner `apto_produccion: true` en los metadatos. Ahora scoring-ml exige además los cinco criterios cumplidos, la referencia del acta y que el archivo del modelo sea el que se validó. Si falta algo, core-api recibe `aptoProduccion = false` y en producción decide el GLM v15.

Los metadatos no van firmados: quien pueda escribir en la carpeta del modelo puede falsificarlos. El control evita errores y sustituciones accidentales; el acceso a esa carpeta debe restringirse en el despliegue.
