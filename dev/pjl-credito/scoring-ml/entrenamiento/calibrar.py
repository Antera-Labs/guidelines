"""Estudio de calibración del modelo candidato con tres tramos temporales separados (doc 24).

  python -m entrenamiento.calibrar --excel <consolidado .xlsx> --salida <calibracion.json fuera de Git>

El candidato de validar.py ordena bien el riesgo pero sobrestima la PD. Aquí se prueba si una recalibración estándar lo
corrige, sin usar la muestra de prueba para ajustar nada:
  entrenamiento → árboles · calibración → método y sus parámetros · prueba → solo medir.
Cada socio queda en un único tramo y el orden es temporal dentro de cada serie (ver validar.py).

Dos ventanas: la previa (0-50 / 50-65 / 65-80 %) y la final (0-60 / 60-80 / 80-100 %). La prueba de la ventana final es la
misma de validar.py, ya vista; la previa comprueba que el resultado no dependa de un solo corte.
El método se elige por log-loss con validación cruzada por socio dentro del tramo de calibración. Los criterios de
aceptación son los de validar.py, sin cambios. Escribe solo agregados; no guarda ningún modelo.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import log_loss
from sklearn.model_selection import GroupKFold

from pjl_scoring import variables as V

from .validar import CRITERIOS, ajustar, glm_v15, leer, matriz, metricas, por_grupo, sigmoide, trae_grupo, umbral_f1

VENTANAS = {"previa": (0.50, 0.65, 0.80), "final": (0.60, 0.80, 1.00)}


def recortar(p: np.ndarray) -> np.ndarray:
    return np.clip(p, 1e-5, 1 - 1e-5)


def intercepto(z: np.ndarray, y: np.ndarray):
    """Solo desplaza el nivel (la pendiente queda en 1): busca que la PD media iguale el impago del tramo."""
    a, b = -10.0, 10.0
    for _ in range(80):
        m = (a + b) / 2
        a, b = (m, b) if sigmoide(z + m).mean() < y.mean() else (a, m)
    return lambda q: sigmoide(q + (a + b) / 2)


def platt(z: np.ndarray, y: np.ndarray):
    c = LogisticRegression(C=1e6).fit(z[:, None], y)
    return lambda q: c.predict_proba(q[:, None])[:, 1]


def beta(z: np.ndarray, y: np.ndarray):
    """Calibración beta: logística sobre ln p y −ln(1 − p)."""
    f = lambda q: np.column_stack([np.log(recortar(sigmoide(q))), -np.log(1 - recortar(sigmoide(q)))])
    c = LogisticRegression(C=1e6, max_iter=1000).fit(f(z), y)
    return lambda q: c.predict_proba(f(q))[:, 1]


def isotonica(z: np.ndarray, y: np.ndarray):
    c = IsotonicRegression(out_of_bounds="clip", y_min=1e-5, y_max=1 - 1e-5).fit(z, y)
    return lambda q: c.predict(q)


METODOS = {"intercepto": intercepto, "platt": platt, "beta": beta, "isotonica": isotonica}


def tramos(series: np.ndarray, grupos: np.ndarray, cortes: tuple) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Cortes por serie. Un socio se queda en el tramo más reciente en el que aparece: nada posterior enseña lo anterior."""
    tramo = np.full(len(series), -1)
    for s in np.unique(series[:, 0]):
        ix = np.flatnonzero(series[:, 0] == s)
        orden = ix[np.argsort(series[ix, 1], kind="stable")]
        if len(ix) < 100:
            tramo[ix] = 0
            continue
        a, b, c = (int(len(ix) * q) for q in cortes)
        tramo[orden[:a]], tramo[orden[a:b]], tramo[orden[b:c]] = 0, 1, 2
    pru = tramo == 2
    cal = (tramo == 1) & ~np.isin(grupos, grupos[pru])
    ent = (tramo == 0) & ~np.isin(grupos, grupos[pru]) & ~np.isin(grupos, grupos[cal])
    return ent, cal, pru


def cumple(m: dict, sesgo: dict, por_socio: bool) -> dict:
    lo, hi = CRITERIOS["pendiente_calibracion"]
    return {"auc_minima": m["roc_auc"] >= CRITERIOS["auc_minima"], "error_calibracion_max": m["error_calibracion"] <= CRITERIOS["error_calibracion_max"],
            "pendiente_calibracion": lo <= m["pendiente_calibracion"] <= hi,
            "auc_minima_por_grupo": min(v["auc"] for g in sesgo.values() for v in g.values()) >= CRITERIOS["auc_minima_por_grupo"],
            "separado_por_socio": por_socio}


def ventana(X: list[dict], y: np.ndarray, series: np.ndarray, grupos: np.ndarray, cortes: tuple, cols: list[str], por_socio: bool) -> dict:
    partes = tramos(series, grupos, cortes)
    (Xe, ye, ge), (Xc, yc, gc), (Xp, yp, _) = (([X[i] for i in np.flatnonzero(p)], y[p], grupos[p]) for p in partes)
    c, k, b = ajustar(matriz(Xe, cols), ye, ge)
    ze, zc, zp = (k * c.predict(matriz(Q, cols), output_margin=True) + b for Q in (Xe, Xc, Xp))
    # Elección del método solo con el tramo de calibración
    perdida = {}
    for nombre, ajuste in METODOS.items():
        fuera = np.zeros(len(yc))
        for a, v in GroupKFold(5).split(zc[:, None], yc, gc):
            fuera[v] = ajuste(zc[a], yc[a])(zc[v])
        perdida[nombre] = float(log_loss(yc, recortar(fuera)))
    elegido = min(perdida, key=perdida.get)
    r = {"tramos": {n: {"n": int(p.sum()), "impago": float(y[p].mean())} for n, p in zip(("entrenamiento", "calibracion", "prueba"), partes)},
         "logloss_calibracion_cv": perdida, "metodo_elegido": elegido, "prueba": {}}
    variantes = {"sin_recalibrar": sigmoide} | {n: f(zc, yc) for n, f in METODOS.items()}
    for nombre, f in variantes.items():
        m = metricas(yp, f(zp), umbral_f1(yc, f(zc)))
        sesgo = por_grupo(Xp, yp, f(zp), m["umbral"])
        r["prueba"][nombre] = {q: m[q] for q in ("roc_auc", "pr_auc", "brier", "brier_constante", "pd_media", "impago_observado", "error_calibracion",
                                                 "pendiente_calibracion", "precision", "recall", "f1")} | {"cumple": cumple(m, sesgo, por_socio)}
        if nombre == elegido:
            r["prueba"][nombre]["falsos_positivos_por_provincia"] = {g: v["falsos_positivos"] for g, v in sesgo.get("provincia", {}).items()}
    gc_, gp = np.array([glm_v15(x) for x in Xc]), np.array([glm_v15(x) for x in Xp])
    for nombre, f in {"glm_v15": sigmoide, "glm_v15_intercepto": intercepto(gc_, yc), "glm_v15_platt": platt(gc_, yc)}.items():
        m = metricas(yp, f(gp), 0.1)
        r["prueba"][nombre] = {q: m[q] for q in ("roc_auc", "brier", "pd_media", "impago_observado", "error_calibracion", "pendiente_calibracion")}
    return r


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--excel", required=True)
    ap.add_argument("--salida", required=True, help="archivo JSON de agregados")
    a = ap.parse_args()
    X, y, series, grupos, _ = leer(a.excel)
    por_socio = trae_grupo(a.excel)
    cols = [c for c in V.NOMBRES if c not in ("cuota", "cuota_sobre_monto")]
    r = {"criterios": CRITERIOS, "ventanas": {n: ventana(X, y, series, grupos, q, cols, por_socio) for n, q in VENTANAS.items()}}
    # Solo se propone un método si el elegido sin mirar la prueba cumple todo en las dos ventanas
    r["cumple_en_todas"] = all(all(v["prueba"][v["metodo_elegido"]]["cumple"].values()) for v in r["ventanas"].values())
    redondo = lambda o: ({q: redondo(v) for q, v in o.items()} if isinstance(o, dict) else [redondo(v) for v in o] if isinstance(o, (list, tuple))
                         else bool(o) if isinstance(o, np.bool_) else round(float(o), 4) if isinstance(o, (float, np.floating)) else o)
    texto = json.dumps(redondo(r), ensure_ascii=False, indent=2)
    Path(a.salida).write_text(texto + "\n", encoding="utf-8")
    print(texto)


if __name__ == "__main__":
    main()
