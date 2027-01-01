"""Modelo de PD con XGBoost: carga, predicción y aporte de cada variable (SHAP nativo de XGBoost)."""
from __future__ import annotations

import hashlib
import itertools
import json
import logging
import os
from pathlib import Path

import numpy as np
import xgboost as xgb

from . import variables as V

ARCHIVO_MODELO = "pd_xgb.json"
ARCHIVO_METADATOS = "metadatos.json"
CRITERIOS_VALIDACION = {"auc_minima", "mejora_auc_sobre_glm", "error_calibracion_max", "pendiente_calibracion", "auc_minima_por_grupo", "separado_por_socio"}

log = logging.getLogger("uvicorn.error")


def huella(contenido: bytes) -> str:
    return hashlib.sha256(contenido).hexdigest()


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
        contenido = meta.read_bytes() if meta.is_file() else b"{}"
        self.huella_metadatos = huella(contenido)
        self.metadatos = json.loads(contenido)
        self.variables: list[str] = self.metadatos.get("variables", V.NOMBRES)  # un modelo puede usar una parte del vector
        if not set(self.variables) <= set(V.NOMBRES):
            raise ValueError("El modelo se entrenó con otro vector de variables; vuelve a entrenarlo.")
        cal = self.metadatos.get("calibracion") or {}  # Platt sobre el logit; sin calibración es la identidad
        self.pendiente, self.intercepto = float(cal.get("pendiente", 1.0)), float(cal.get("intercepto", 0.0))
        self.impedimentos = self._impedimentos()
        if self.metadatos.get("apto_produccion") is True and self.impedimentos:
            log.warning("El modelo %s está marcado como apto, pero no se acepta para producción: %s", self.version, "; ".join(self.impedimentos))

    @property
    def version(self) -> str:
        return self.metadatos.get("version", "xgb-pjl")

    @property
    def apto_produccion(self) -> bool:
        """Solo con la validación aprobada (entrenamiento.validar) y la aprobación de Riesgos registrada en los metadatos."""
        return not self.impedimentos

    def _impedimentos(self) -> list[str]:
        """Lo que falta para decidir en producción. La marca sola no basta: exige criterios, acta y el mismo archivo validado."""
        m, faltan = self.metadatos, []
        if m.get("apto_produccion") is not True:
            faltan.append("sin la marca apto_produccion")
        criterios = m.get("criterios_cumplidos")
        if not isinstance(criterios, dict) or not all(criterios.get(c) is True for c in CRITERIOS_VALIDACION):
            faltan.append("no cumple todos los criterios de validación")
        acta = m.get("acta_aprobacion")
        if not isinstance(acta, str) or not acta.strip():
            faltan.append("sin acta de aprobación")
        if m.get("sha256_modelo") != huella((self.directorio / ARCHIVO_MODELO).read_bytes()):
            faltan.append("el archivo no es el que se validó")
        # Los metadatos llevan la huella del modelo; la de los metadatos la fija el despliegue. Quien cambie los archivos de la
        # carpeta no puede, solo con eso, aprobar otro modelo.
        if os.getenv("PJL_MODELO_HUELLA", "").strip().lower() != self.huella_metadatos:
            faltan.append("sus metadatos no son los aprobados (PJL_MODELO_HUELLA)")
        return faltan

    def predecir(self, solicitud: dict) -> dict:
        # Sin edad, estado civil o provincia se evalúan todos sus valores y se toma el punto medio entre el menor y el mayor
        # riesgo: el dato que falta no favorece ni perjudica. Con los datos completos hay una sola combinación.
        faltan = V.ausentes(solicitud)
        presentes = {k: v for k, v in solicitud.items() if V.CAMPO_ORIGEN.get(k, k) not in faltan}
        opciones = [V.normalizar(presentes | dict(zip(faltan, c))) for c in itertools.product(*(V.OPCIONES[f] for f in faltan))]
        ix = [V.NOMBRES.index(v) for v in self.variables]
        dm = xgb.DMatrix(np.array([V.vector(o) for o in opciones], dtype=float)[:, ix], feature_names=self.variables)
        riesgo = self.booster.predict(dm, output_margin=True) * self.pendiente
        # Aportes en log-odds ya calibrados, solo de los dos extremos: es el cálculo caro. La última columna es el sesgo; su suma es el logit
        extremos = sorted({int(riesgo.argmin()), int(riesgo.argmax())})
        contrib = (self.booster.predict(dm.slice(extremos), pred_contribs=True) * self.pendiente).mean(axis=0)
        n = opciones[0] | {f: V.SIN_DATO for f in faltan}
        contrib[-1] += self.intercepto
        pd = 1 / (1 + float(np.exp(-contrib.sum())))
        por_variable: dict[str, float] = {}
        for nombre, aporte in zip(self.variables, contrib[:-1]):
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
            "aptoProduccion": self.apto_produccion,
            "variables": V.VERSION,
            "base": round(float(contrib[-1]), 4),
            "factores": factores,
        }


def _mostrar(var: str, valor: object) -> str:
    if valor == V.SIN_DATO:
        return V.SIN_DATO
    if var in ("monto", "cuota"):
        return f"${valor:,.2f}"
    if var == "plazo_meses":
        return f"{valor:.0f} meses"
    if var == "edad":
        return f"{valor:.0f} años"
    if var == "cuota_sobre_monto":
        return f"{valor * 100:.1f} %"
    return str(valor)
