# ---- Motor ML Scoring & RAG (Python · XGBoost · scikit-learn) — SAD v7 §2
FROM python:3.12-slim
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
# Parches de seguridad de Debian publicados después de la imagen base (el release la escanea con Trivy).
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY pjl_scoring ./pjl_scoring
COPY entrenamiento ./entrenamiento
COPY conocimiento ./conocimiento
# Modelo de respaldo, entrenado con una cartera sintética: el real se monta en /app/modelos.
RUN python -m entrenamiento.entrenar --sintetico 20000 --salida /app/modelos-base \
    && useradd --system --uid 10001 pjl && mkdir -p /app/modelos
ENV PJL_MODELO_DIR=/app/modelos PJL_MODELO_BASE=/app/modelos-base
USER pjl
EXPOSE 8090
HEALTHCHECK --interval=15s --timeout=3s --start-period=20s CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8090/salud', timeout=2)" || exit 1
CMD ["uvicorn", "pjl_scoring.api:app", "--host", "0.0.0.0", "--port", "8090"]
