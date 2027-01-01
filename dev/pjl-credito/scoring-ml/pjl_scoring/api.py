"""Motor ML Scoring & RAG (SAD v2.1.0 §2 y §4.3, capa de Negocio): servicio interno que solo llama core-api.

  GET  /salud            estado del servicio y del modelo cargado
  GET  /salud/live       sonda de vida (Kubernetes livenessProbe)
  GET  /salud/ready      sonda de disponibilidad: modelo y base de conocimiento cargados (readinessProbe)
  GET  /v1/modelo        versión, métricas de validación y definición de impago
  POST /v1/pd            PD interna y score 0-1000 con XGBoost, el aporte de cada variable y el tiempo de inferencia
  POST /v1/explicacion   explicación del dictamen con los pasajes de política que lo respaldan (RAG TF-IDF)

Las rutas /v1 exigen la cabecera X-PJL-Secreto cuando hay PJL_SCORING_ML_SECRETO; en producción (PJL_ENTORNO) el secreto es
obligatorio y el servicio no arranca sin él. Las sondas /salud quedan abiertas.

Este servicio no decide: entrega la PD interna (que core-api combina 60/40 con la PD del buró) y una
explicación recuperada de políticas. Ningún LLM interviene ni dicta el veredicto (SAD §4.3).
La inferencia se mide aparte del tiempo de red (campo inferenciaMs) para contrastarla con el ASR de 300 ms.
"""
from __future__ import annotations

import hmac
import logging
import os
import time
from pathlib import Path

from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from .modelo import ModeloPD
from .rag import BaseConocimiento

log = logging.getLogger("uvicorn.error")

SECRETO = os.getenv("PJL_SCORING_ML_SECRETO", "").strip()
PRODUCCION = os.getenv("PJL_ENTORNO", "").strip().lower() in ("produccion", "prod", "production")
if not SECRETO.isascii():
    raise RuntimeError("PJL_SCORING_ML_SECRETO solo admite caracteres ASCII: viaja en una cabecera HTTP.")
if not SECRETO and PRODUCCION:
    raise RuntimeError("Falta PJL_SCORING_ML_SECRETO: en producción scoring-ml no arranca sin el secreto compartido con core-api.")


def exigir_secreto(x_pjl_secreto: str | None = Header(default=None)) -> None:
    # Comparación en tiempo constante: la respuesta no deja adivinar el secreto
    if SECRETO and not hmac.compare_digest((x_pjl_secreto or "").encode("latin-1"), SECRETO.encode("ascii")):
        raise HTTPException(status_code=401, detail="No autorizado")


PROTEGIDA = [Depends(exigir_secreto)]

RAIZ = Path(__file__).resolve().parent.parent
modelo = ModeloPD(os.getenv("PJL_MODELO_DIR", RAIZ / "modelos"), os.getenv("PJL_MODELO_BASE", RAIZ / "modelos-base"))
conocimiento = BaseConocimiento(os.getenv("PJL_CONOCIMIENTO_DIR", RAIZ / "conocimiento"))

app = FastAPI(title="PJL Crédito · scoring-ml", version="1.0.0",
              description="PD con XGBoost entrenado con la cartera histórica y explicabilidad con RAG.",
              **(dict(docs_url=None, redoc_url=None, openapi_url=None) if PRODUCCION else {}))


class SolicitudPD(BaseModel):
    model_config = ConfigDict(populate_by_name=True)
    edad: float | None = Field(default=None, ge=0, lt=120)  # sin edad, estado civil o provincia: valor neutro
    monto: float = Field(gt=0)
    plazo_meses: float = Field(gt=0, alias="plazoMeses")
    cuota: float | None = Field(default=None, ge=0)
    segmento: str
    estado_civil: str | None = Field(default=None, alias="estadoCivil")
    garantia: str | None = "NINGUNA"
    dependencia: str
    provincia: str | None = None


class Factor(BaseModel):
    factor: str
    valor: str | None = None
    aporte: float = 0


class PedidoExplicacion(BaseModel):
    dictamen: str
    motivo: str = ""
    factores: list[Factor] = []


@app.get("/salud")
def salud() -> dict:
    return {"estado": "UP", "modelo": modelo.version, "pasajes": len(conocimiento.pasajes)}


@app.get("/salud/live")
def vivo() -> dict:
    return {"estado": "UP"}


@app.get("/salud/ready")
def listo() -> dict:
    if not conocimiento.pasajes:
        raise HTTPException(status_code=503, detail="Base de conocimiento vacía")
    return {"estado": "UP", "modelo": modelo.version, "pasajes": len(conocimiento.pasajes)}


@app.get("/v1/modelo", dependencies=PROTEGIDA)
def info_modelo() -> dict:
    # Lo que rige es la aprobación efectiva, no lo que diga la marca del archivo
    return modelo.metadatos | {"apto_produccion": modelo.apto_produccion, "impedimentos_produccion": modelo.impedimentos}


@app.post("/v1/pd", dependencies=PROTEGIDA)
def calcular_pd(s: SolicitudPD) -> dict:
    try:
        inicio = time.perf_counter()
        r = modelo.predecir(s.model_dump())
        r["inferenciaMs"] = round((time.perf_counter() - inicio) * 1000, 3)
        return r
    except ValueError as e:
        log.warning("Solicitud de PD no válida: %s", e)
        raise HTTPException(status_code=422, detail="Los datos de la solicitud no son válidos") from e


@app.post("/v1/explicacion", dependencies=PROTEGIDA)
def explicar(p: PedidoExplicacion) -> dict:
    return conocimiento.explicar(p.dictamen, p.motivo, [f.model_dump() for f in p.factores])
