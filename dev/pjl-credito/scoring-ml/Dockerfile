# ---- Motor ML Scoring & RAG (Python · XGBoost · scikit-learn) — SAD v2.1.0 §2 y §4.3
# Multi-etapa: la etapa de construcción instala dependencias y entrena el modelo de respaldo;
# la de ejecución solo lleva el entorno virtual, el código y los artefactos, y corre sin root.
FROM python:3.12-slim@sha256:df5f432ededef71dda688441d1e57f631b2427541ac6cce5cf65da41745d3f76 AS construccion
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 VIRTUAL_ENV=/opt/venv PATH=/opt/venv/bin:$PATH
RUN python -m venv /opt/venv
# Lock con hashes (requirements.txt → requirements.lock, ver devops/README.md § Dependencias de Python):
# versiones resueltas fijas y solo wheels, sin ejecutar setup.py de terceros.
COPY requirements.lock .
# pip sale del entorno al terminar: el servicio no instala paquetes en ejecución.
RUN pip install --no-cache-dir --require-hashes --only-binary :all: -r requirements.lock \
    && pip uninstall --yes pip
COPY pjl_scoring ./pjl_scoring
COPY entrenamiento ./entrenamiento
# Modelo de respaldo, entrenado con una cartera sintética: el real se monta en /app/modelos.
RUN python -m entrenamiento.entrenar --sintetico 20000 --salida /app/modelos-base

FROM python:3.12-slim@sha256:df5f432ededef71dda688441d1e57f631b2427541ac6cce5cf65da41745d3f76
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PATH=/opt/venv/bin:$PATH \
    PJL_MODELO_DIR=/app/modelos PJL_MODELO_BASE=/app/modelos-base
# Parches de seguridad de Debian publicados después de la imagen base (el release la escanea con Trivy).
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/* \
    && /usr/local/bin/python -m pip uninstall --yes --root-user-action=ignore pip \
    && useradd --system --uid 10001 pjl && mkdir -p /app/modelos && chown pjl /app/modelos
COPY --from=construccion /opt/venv /opt/venv
COPY --from=construccion /app/modelos-base /app/modelos-base
COPY pjl_scoring ./pjl_scoring
COPY conocimiento ./conocimiento
USER 10001
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=3s --start-period=20s CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/salud/ready', timeout=2)" || exit 1
CMD ["uvicorn", "pjl_scoring.api:app", "--host", "0.0.0.0", "--port", "8000"]
