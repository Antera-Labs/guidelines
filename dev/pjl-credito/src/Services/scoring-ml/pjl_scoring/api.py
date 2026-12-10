"""Motor ML Scoring & RAG (SAD v7 §2, capa de Negocio): servicio interno que solo llama core-api.

  GET  /salud            estado del servicio y del modelo cargado
  GET  /v1/modelo        versión, métricas de validación y definición de impago
  POST /v1/pd            PD y score 0-1000 con XGBoost, y el aporte de cada variable
  POST /v1/explicacion   explicación del dictamen con los pasajes de política que lo respaldan (RAG)
"""
from __future__ import annotations

import os
from pathlib import Path

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from .modelo import ModeloPD
from .rag import BaseConocimiento

RAIZ = Path(__file__).resolve().parent.parent
modelo = ModeloPD(os.getenv("PJL_MODELO_DIR", RAIZ / "modelos"), os.getenv("PJL_MODELO_BASE", RAIZ / "modelos-base"))
conocimiento = BaseConocimiento(os.getenv("PJL_CONOCIMIENTO_DIR", RAIZ / "conocimiento"))

app = FastAPI(title="PJL Crédito · scoring-ml", version="1.0.0",
              description="PD con XGBoost entrenado con la cartera histórica y explicabilidad con RAG.")


class SolicitudPD(BaseModel):
    model_config = ConfigDict(populate_by_name=True)
    edad: float = Field(ge=0, lt=120)
    monto: float = Field(gt=0)
    plazo_meses: float = Field(gt=0, alias="plazoMeses")
    cuota: float | None = Field(default=None, ge=0)
    segmento: str
    estado_civil: str = Field(alias="estadoCivil")
    garantia: str | None = "NINGUNA"
    dependencia: str
    provincia: str | None = "OTRA"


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


@app.get("/v1/modelo")
def info_modelo() -> dict:
    return modelo.metadatos


@app.post("/v1/pd")
def calcular_pd(s: SolicitudPD) -> dict:
    try:
        return modelo.predecir(s.model_dump())
    except ValueError as e:
        raise HTTPException(status_code=422, detail=str(e)) from e


@app.post("/v1/explicacion")
def explicar(p: PedidoExplicacion) -> dict:
    return conocimiento.explicar(p.dictamen, p.motivo, [f.model_dump() for f in p.factores])
