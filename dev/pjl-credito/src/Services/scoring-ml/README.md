# scoring-ml · Motor ML Scoring & RAG

Servicio interno de la capa de Negocio (SAD v7 §2): «Motor ML Scoring & RAG (Python: XGBoost/Scikit-Learn)». Solo lo llama core-api. Si no responde en 3 segundos, core-api sigue con el GLM v15 institucional.

| Endpoint | Respuesta |
|---|---|
| `POST /v1/pd` | `pd`, `score` (0-1000, la escala de core-api), `modelo` y `factores`: el aporte de cada variable en log-odds (contribuciones SHAP nativas de XGBoost) |
| `POST /v1/explicacion` | `explicacion` y `fuentes`: los pasajes de política que respaldan el dictamen |
| `GET /v1/modelo` | Versión, fuente, definición de impago, conteos y métricas de validación |
| `GET /salud` | Estado, modelo cargado y pasajes de la base de conocimiento |

## Modelo de PD

- **Variables (`vars-ml-v1`):** edad, monto, plazo, cuota, cuota/monto, segmento, estado civil, garantía (A11 a A17), relación de dependencia y provincia. Son datos que existen al originar y que la cartera histórica registra. No entran nombres, identificaciones, contactos ni direcciones.
- **Impago:** mora máxima de 90 días o más, o la operación pasó a cobro legal o se vendió en estado legal. Se excluyen las operaciones sin historial de pago (en trámite, anuladas).
- **Validación:** 20 % estratificado; AUC, Gini, KS, Brier y calibración por decil en `metadatos.json`.

```bash
# Con el consolidado de préstamos de la cooperativa. El archivo no se copia a la imagen ni al repo.
docker build -t pjl-scoring-ml .
docker run --rm -v "<carpeta del xlsx>:/datos:ro" -v "$PWD/modelos:/salida" -u root \
  pjl-scoring-ml python -m entrenamiento.entrenar --excel /datos/<consolidado>.xlsx --salida /salida

# Cartera sintética (relaciones del GLM v15): es el modelo base que trae la imagen
python -m entrenamiento.entrenar --sintetico 20000 --salida modelos-base
```

El modelo entrenado con la cartera real es información reservada de la cooperativa: `modelos/` está en `.gitignore` y el Compose lo monta en `/app/modelos`. Si la carpeta está vacía, el servicio usa `modelos-base/`.

## RAG

`conocimiento/*.md` es la base de conocimiento: la metodología KISS GLM v15, el nanocrédito digital v2 y las políticas del SAD v7, un pasaje por cada `## `. La recuperación es TF-IDF (scikit-learn). La redacción es determinista, por plantilla: los datos del socio no salen a ningún proveedor externo. Para cambiar la política se edita el Markdown y se reconstruye la imagen.

## Pruebas

```bash
./scripts/run-tests.sh ml      # desde dev/pjl-credito (pytest en python:3.12-slim si no hay las librerías)
```
