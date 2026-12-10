"""Modelo de PD con XGBoost: carga, predicción y aporte de cada variable (SHAP nativo de XGBoost)."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import xgboost as xgb

from . import variables as V

ARCHIVO_MODELO = "pd_xgb.json"
ARCHIVO_METADATOS = "metadatos.json"


class ModeloPD:
    """Carga el primer directorio que tenga un modelo: el montado (entrenado con la cartera real) o el de la imagen."""

    def __init__(self, *directorios: str | Path):
        for d in directorios:
            if d and (Path(d) / ARCHIVO_MODELO).is_file():
                self.directorio = Path(d)
                break
        else:
            raise FileNotFoundError(f"No hay {ARCHIVO_MODELO} en: {', '.join(map(str, directorios))}")
        self.booster = xgb.Booster()
        self.booster.load_model(str(self.directorio / ARCHIVO_MODELO))
        meta = self.directorio / ARCHIVO_METADATOS
        self.metadatos = json.loads(meta.read_text(encoding="utf-8")) if meta.is_file() else {}
        if self.metadatos.get("variables", V.NOMBRES) != V.NOMBRES:
            raise ValueError("El modelo se entrenó con otro vector de variables; vuelve a entrenarlo.")

    @property
    def version(self) -> str:
        return self.metadatos.get("version", "xgb-pjl")

    def predecir(self, solicitud: dict) -> dict:
        n = V.normalizar(solicitud)
        dm = xgb.DMatrix(np.array([V.vector(n)], dtype=float), feature_names=V.NOMBRES)
        pd = float(self.booster.predict(dm)[0])
        contrib = self.booster.predict(dm, pred_contribs=True)[0]  # log-odds; la última columna es el sesgo
        por_variable: dict[str, float] = {}
        for nombre, aporte in zip(V.NOMBRES, contrib[:-1]):
            var = V.variable_de(nombre)
            por_variable[var] = por_variable.get(var, 0.0) + float(aporte)
        factores = sorted(
            (
                {
                    "variable": var,
                    "factor": V.ETIQUETAS[var],
                    "valor": _mostrar(var, n[var]),
                    "aporte": round(aporte, 4),
                    "efecto": "eleva el riesgo" if aporte > 0 else "reduce el riesgo",
                }
                for var, aporte in por_variable.items()
            ),
            key=lambda f: -abs(f["aporte"]),
        )
        return {
            "pd": round(pd, 5),
            "score": V.score_desde_pd(pd),
            "modelo": self.version,
            "variables": V.VERSION,
            "base": round(float(contrib[-1]), 4),
            "factores": factores,
        }


def _mostrar(var: str, valor: object) -> str:
    if var in ("monto", "cuota"):
        return f"${valor:,.2f}"
    if var == "plazo_meses":
        return f"{valor:.0f} meses"
    if var == "edad":
        return f"{valor:.0f} años"
    if var == "cuota_sobre_monto":
        return f"{valor * 100:.1f} %"
    return str(valor)
