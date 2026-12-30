# scoring-ml · Motor ML Scoring & RAG

Servicio interno de la capa de Negocio (SAD v2.1.0 §2 y §4.3), en el puerto 8000: «Motor ML Scoring & RAG (Python: XGBoost/Scikit-Learn)». Solo lo llama core-api. Si no responde en 3 segundos, core-api sigue con el GLM v15 institucional.

| Endpoint | Respuesta |
|---|---|
| `POST /v1/pd` | `pd`, `score` (0-1000, la escala de core-api), `modelo` y `factores`: el aporte de cada variable en log-odds (contribuciones SHAP nativas de XGBoost) |
| `POST /v1/explicacion` | `explicacion` y `fuentes`: los pasajes de política que respaldan el dictamen |
| `GET /v1/modelo` | Versión, fuente, definición de impago, conteos y métricas de validación |
| `GET /salud` | Estado, modelo cargado y pasajes de la base de conocimiento |
| `GET /salud/live`, `GET /salud/ready` | Sondas de vida y de disponibilidad (Kubernetes) |

## Modelo de PD

- **Variables (`vars-ml-v1`):** edad, monto, plazo, cuota, cuota/monto, segmento, estado civil, garantía (A11 a A17), relación de dependencia y provincia. Son datos que existen al originar y que la cartera histórica registra. No entran nombres, identificaciones, contactos ni direcciones. `validar.py` usa los contactos solo en memoria, para que una misma persona no quede a la vez en entrenamiento y prueba; no los guarda ni los imprime.
- **Impago:** mora máxima de 90 días o más, o la operación pasó a cobro legal o se vendió en estado legal. Se excluyen las operaciones sin historial de pago (en trámite, anuladas).
- **Validación al entrenar:** 20 % estratificado; AUC, Gini, KS, Brier y calibración por decil en `metadatos.json`.
- **Validación para decidir:** `entrenamiento/validar.py` separa por tiempo y por socio, compara con el GLM v15 y una regresión logística, y mide calibración, backtesting y sesgo por grupo. Los criterios están fijados en el código. Resultado de 2026-12-15: el candidato **no** los cumple ([doc 24](../docs/compliance/24-entrenamiento-validacion-ml.md)).

```bash
# Con el consolidado de préstamos de la cooperativa. El archivo no se copia a la imagen ni al repo.
docker build -t pjl-scoring-ml .
docker run --rm -v "<carpeta del xlsx>:/datos:ro" -v "$PWD/modelos:/salida" -u root \
  pjl-scoring-ml python -m entrenamiento.entrenar --excel /datos/<consolidado>.xlsx --salida /salida

# Cartera sintética (relaciones del GLM v15): es el modelo base que trae la imagen
python -m entrenamiento.entrenar --sintetico 20000 --salida modelos-base
```

El modelo entrenado con la cartera real es información reservada de la cooperativa: `modelos/` está en `.gitignore` y el Compose lo monta en `/app/modelos`. Si la carpeta está vacía, el servicio usa `modelos-base/`.

### Aprobación, versiones y reversión

- `metadatos.json` lleva `version`, `apto_produccion` y, si la tiene, la calibración. Los scripts siempre escriben `apto_produccion: false`: solo lo cambia una persona autorizada, con el acta de aprobación de Riesgos.
- La marca sola no basta. El servicio informa `aptoProduccion = true` solo si se cumple todo esto:
  - `apto_produccion` es `true`.
  - `criterios_cumplidos` trae los cinco criterios de `validar.py`, todos en `true`. `entrenar.py` no los escribe: un modelo que solo pasó por él nunca es apto.
  - `acta_aprobacion` tiene la referencia del acta (número o código, sin nombres de personas).
  - `sha256_modelo` coincide con `pd_xgb.json`. Si se cambia el archivo, la aprobación deja de valer.
- `GET /v1/modelo` devuelve la aprobación efectiva y, en `impedimentos_produccion`, lo que falta. Si un modelo está marcado y no cumple, el servicio lo avisa en el log al arrancar.
- En producción, core-api ignora cualquier modelo sin `aptoProduccion = true` y decide con el GLM v15. La versión ignorada queda en la evaluación (`detalle.riesgo.modeloIgnorado`). El modelo sintético de la imagen nunca decide un crédito real.
- **Revertir:** restaura la carpeta `modelos/` anterior y reinicia el servicio. Con la carpeta vacía vuelve el modelo base; con el servicio apagado, el GLM v15.

## RAG

`conocimiento/*.md` es la base de conocimiento: la metodología KISS GLM v15, el nanocrédito digital v2 y las políticas del SAD v2.1.0, un pasaje por cada `## `. La recuperación es TF-IDF (scikit-learn). La redacción es determinista, por plantilla: los datos del socio no salen a ningún proveedor externo. Para cambiar la política se edita el Markdown y se reconstruye la imagen.

## Pruebas

```bash
./scripts/run-tests.sh ml      # desde dev/pjl-credito (pytest en python:3.12-slim si no hay las librerías)
```
