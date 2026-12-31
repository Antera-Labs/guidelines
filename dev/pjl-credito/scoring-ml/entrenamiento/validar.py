"""Validación rigurosa del modelo de PD con el consolidado histórico de préstamos (doc 24).

  python -m entrenamiento.validar --excel <consolidado .xlsx> --salida <carpeta fuera de Git>

Diferencias con entrenar.py (que separa al azar):
  - Orden temporal aproximado: el consolidado no trae fecha de otorgamiento. El número de préstamo es
    «serie + secuencia» y dentro de cada serie la proporción de operaciones vigentes crece con la secuencia.
    El 20 % final de cada serie es la prueba; nada posterior entra al entrenamiento.
  - Datos personales: el archivo se rechaza si trae una columna de teléfono, correo, identificación o nombre.
  - Separación por socio: la columna «Grupo Socio» trae un código sin significado que la cooperativa asigna antes
    de entregar el archivo; un grupo no queda en los dos lados. Sin ella cada operación va sola y el informe no
    puede dar por apto al candidato: el mismo socio podría estar en el entrenamiento y en la prueba.
  - Madurez: una operación vigente y al día solo cuenta como buena si ya transcurrió, según su saldo,
    la mitad del plazo o 12 meses. Las demás se excluyen: aún no se sabe cómo terminan.
  - Fugas: saldo, estado, días de mora, dirección y contacto no son predictores. «Monto Cuota» tampoco:
    tiene valores que no son una cuota de origen. Se mide aparte cuánto cambiaría el resultado (ablación).
  - Comparación con el GLM v15 en las mismas operaciones.

Escribe solo agregados y el modelo candidato. No escribe filas, contactos ni números de préstamo.
"""
from __future__ import annotations

import argparse
import collections
import datetime as dt
import json
import math
import re
import unicodedata
from pathlib import Path

import numpy as np
import xgboost as xgb
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, brier_score_loss, confusion_matrix, roc_auc_score, roc_curve
from sklearn.model_selection import GroupKFold

from pjl_scoring import variables as V
from pjl_scoring.modelo import ARCHIVO_METADATOS, ARCHIVO_MODELO, huella

from .entrenar import COLUMNAS, CON_HISTORIAL, DIAS_IMPAGO, ESTADOS_IMPAGO, SEGMENTO_PRODUCTO

SEMILLA = 20261202
COLUMNA_GRUPO = "Grupo Socio"
# Palabras que delatan una columna de contacto o identidad (cabecera sin tildes, en minúsculas)
PERSONALES = re.compile(r"\b(tel\w*|fono\w*|cel|celular\w*|movil\w*|whatsapp|correo\w*|e ?mail\w*|mail\w*|cedula\w*|ci|identifica\w*|identidad|ruc|dni|nui"
                        r"|pasaporte\w*|nombre\w*|apellido\w*)\b")

# Criterios de aceptación, fijados antes de ejecutar la validación.
CRITERIOS = {
    "auc_minima": 0.70,
    "mejora_auc_sobre_glm": 0.0,  # el límite inferior del IC 95 % de (AUC XGB − AUC GLM) debe superarlo
    "error_calibracion_max": 0.02,
    "pendiente_calibracion": (0.8, 1.2),
    "auc_minima_por_grupo": 0.60,
}

# GLM v15 (hoja Evaluador_Scoring_v15, E17:F36). Solo los términos que el consolidado permite calcular.
GLM = {  # (consumo, microcrédito)
    "intercepto": (-2.821, -2.745), "plazo": (0.0058, 0.0072), "edad": (-0.0074, -0.0065),
    "SOLTERO": (0.1016, 0.085), "DIVORCIADO": (-0.0443, -0.031), "VIUDO": (-0.0443, -0.031),
    "DEPENDIENTE": (0.0, 0.045), "INDEPENDIENTE": (0.1376, 0.0),
    "A11": (-0.15, -0.185), "A12": (-0.293, -0.34), "A13": (-0.7645, -0.82), "A16": (-0.85, -0.88), "A17": (-1.2869, -1.35),
}


def glm_v15(x: dict) -> float:
    """Logit del GLM v15 sin ingresos, deuda, antigüedad ni operaciones previas (el consolidado no los trae)."""
    s = 1 if x["segmento"] == "MICROCREDITO" else 0
    b = lambda k: GLM.get(k, (0.0, 0.0))[s]
    return (b("intercepto") + b("plazo") * x["plazo_meses"] + b("edad") * x["edad"] + b(x["estado_civil"])
            + b(x["dependencia"]) + b(x["garantia"]))


def meses_transcurridos(saldo: float, monto: float, plazo: float, i: float = 0.15 / 12) -> float:
    """Meses pagados que explican el saldo en una tabla francesa. Solo selecciona la muestra; no es un predictor."""
    f = min(max(saldo / monto, 0.0), 1.0)
    resto = 1 - f * (1 - (1 + i) ** -plazo)
    return plazo + math.log(resto) / math.log(1 + i)


def rechazar_datos_personales(cabecera: list[str]) -> None:
    """Se detiene antes de leer ninguna fila; el mensaje solo nombra las columnas."""
    simple = lambda c: re.sub(r"[^a-z0-9]+", " ", unicodedata.normalize("NFKD", c).encode("ascii", "ignore").decode().lower())
    hay = [c for c in cabecera if PERSONALES.search(simple(c))]
    if hay:
        raise SystemExit(f"El consolidado trae columnas de contacto o identidad: {hay}. Quítalas antes de entregarlo; "
                         f"para separar por socio usa un código sin significado en «{COLUMNA_GRUPO}».")


def leer(ruta: str) -> tuple[list[dict], np.ndarray, np.ndarray, np.ndarray, dict]:
    import openpyxl

    filas = openpyxl.load_workbook(ruta, read_only=True, data_only=True).worksheets[0].iter_rows(values_only=True)
    cab = {str(c).strip(): i for i, c in enumerate(next(filas)) if c}
    rechazar_datos_personales(list(cab))
    ix = {k: cab[c] for k, c in COLUMNAS.items()}
    i_num, i_saldo, i_grupo = cab["Nro Prestamo"], cab["Saldo"], cab.get(COLUMNA_GRUPO)
    X, y, series, grupos = [], [], [], []
    fuera: collections.Counter = collections.Counter()
    vistas = set()
    for f in filas:
        if not f[i_num]:
            continue
        grupo = str(f[i_grupo] or "").strip() if i_grupo is not None else ""
        if "@" in grupo or re.fullmatch(r"\d{7,13}", grupo):
            raise SystemExit(f"«{COLUMNA_GRUPO}» debe traer un código sin significado, no una identificación ni un contacto.")
        estado = str(f[ix["estado"]] or "").strip().upper()
        if estado not in CON_HISTORIAL:
            fuera["sin_historial_de_pago"] += 1
            continue
        edad, monto, dias = float(f[ix["edad"]]), float(f[ix["monto"]]), float(f[ix["plazo_dias"]])
        if not 18 <= edad <= 90 or monto <= 0 or dias <= 0:
            fuera["datos_invalidos"] += 1
            continue
        plazo = max(1.0, round(dias / 30.4))
        malo = int(float(f[ix["mora_max"]] or 0) >= DIAS_IMPAGO or estado in ESTADOS_IMPAGO)
        if not malo and estado not in ("PRECANCELACION", "CANCELACION"):
            if meses_transcurridos(float(f[i_saldo] or 0), monto, plazo) < min(12.0, plazo / 2):
                fuera["vigente_sin_madurar"] += 1
                continue
        if f[1:] in vistas:
            fuera["duplicada_salvo_numero"] += 1
            continue
        vistas.add(f[1:])
        producto = str(f[ix["producto"]] or "").strip().upper()
        tipo = str(f[ix["tipo"]] or "").upper()
        segmento = SEGMENTO_PRODUCTO.get(producto) or ("CONSUMO" if "CONSUMO" in tipo else "MICROCREDITO")
        X.append(V.normalizar({"edad": edad, "monto": monto, "plazo_meses": plazo, "cuota": f[ix["cuota"]], "segmento": segmento,
                               "estado_civil": f[ix["estado_civil"]], "garantia": f[ix["garantia"]],
                               "dependencia": f[ix["dependencia"]], "provincia": f[ix["provincia"]]}))
        y.append(malo)
        numero = int(str(f[i_num]).split("-")[0])
        series.append((numero // 10**6, numero % 10**6))
        grupos.append(grupo or f"operacion {len(grupos)}")
    return X, np.array(y), np.array(series), np.unique(grupos, return_inverse=True)[1], dict(fuera)


def separar(series: np.ndarray, grupos: np.ndarray, fraccion: float = 0.2) -> tuple[np.ndarray, np.ndarray]:
    """Prueba = último `fraccion` de cada serie (≥ 100 operaciones). Entrenamiento = el resto, sin socios de la prueba."""
    prueba = np.zeros(len(series), bool)
    for s in np.unique(series[:, 0]):
        ix = np.flatnonzero(series[:, 0] == s)
        if len(ix) >= 100:
            orden = ix[np.argsort(series[ix, 1], kind="stable")]
            prueba[orden[int(len(orden) * (1 - fraccion)):]] = True
    return ~prueba & ~np.isin(grupos, grupos[prueba]), prueba


def matriz(X: list[dict], columnas: list[str]) -> np.ndarray:
    ix = [V.NOMBRES.index(c) for c in columnas]
    return np.array([V.vector(x) for x in X], dtype=float)[:, ix]


def ajustar(M: np.ndarray, y: np.ndarray, g: np.ndarray) -> tuple[xgb.XGBClassifier, float, float]:
    """XGBoost regularizado. Árboles por validación cruzada agrupada y calibración Platt con las PD fuera de pliegue."""
    pars = dict(max_depth=4, learning_rate=0.05, subsample=0.8, colsample_bytree=0.8, min_child_weight=25, reg_lambda=2.0,
                objective="binary:logistic", eval_metric="logloss", random_state=SEMILLA, tree_method="hist", n_jobs=2)
    fuera = np.zeros(len(y))
    arboles = []
    for ent, val in GroupKFold(5).split(M, y, g):
        c = xgb.XGBClassifier(n_estimators=800, early_stopping_rounds=50, **pars)
        c.fit(M[ent], y[ent], eval_set=[(M[val], y[val])], verbose=False)
        arboles.append(c.best_iteration + 1)
        fuera[val] = c.predict(M[val], output_margin=True)
    platt = LogisticRegression(C=1e6).fit(fuera[:, None], y)
    final = xgb.XGBClassifier(n_estimators=int(np.mean(arboles)), **pars).fit(M, y)
    return final, float(platt.coef_[0, 0]), float(platt.intercept_[0])


def sigmoide(z: np.ndarray) -> np.ndarray:
    return 1 / (1 + np.exp(-z))


def metricas(y: np.ndarray, p: np.ndarray, umbral: float) -> dict:
    fpr, tpr, _ = roc_curve(y, p)
    tn, fp, fn, tp = (int(v) for v in confusion_matrix(y, p >= umbral, labels=[0, 1]).ravel())
    precision, recall = tp / max(1, tp + fp), tp / max(1, tp + fn)
    z = np.log(np.clip(p, 1e-6, 1 - 1e-6) / (1 - np.clip(p, 1e-6, 1 - 1e-6)))
    cal = LogisticRegression(C=1e6).fit(z[:, None], y)
    partes = [q for q in np.array_split(np.argsort(p), 10) if len(q)]
    return {
        "n": len(y), "impagos": int(y.sum()), "roc_auc": float(roc_auc_score(y, p)), "pr_auc": float(average_precision_score(y, p)),
        "pr_auc_azar": float(y.mean()), "ks": float(np.max(tpr - fpr)), "brier": float(brier_score_loss(y, p)),
        "brier_constante": float(y.mean() * (1 - y.mean())), "umbral": float(umbral), "precision": precision, "recall": recall,
        "f1": 2 * precision * recall / max(1e-9, precision + recall), "matriz_confusion": {"vn": tn, "fp": fp, "fn": fn, "vp": tp},
        "pd_media": float(p.mean()), "impago_observado": float(y.mean()),
        "error_calibracion": float(sum(len(q) * abs(p[q].mean() - y[q].mean()) for q in partes) / len(y)),
        "pendiente_calibracion": float(cal.coef_[0, 0]), "intercepto_calibracion": float(cal.intercept_[0]),
        "deciles": [{"pd": float(p[q].mean()), "observado": float(y[q].mean()), "n": len(q)} for q in partes],
    }


def umbral_f1(y: np.ndarray, p: np.ndarray) -> float:
    cand = np.quantile(p, np.linspace(0.5, 0.995, 100))
    return float(max(cand, key=lambda t: 2 * ((p >= t) & (y == 1)).sum() / max(1, (p >= t).sum() + y.sum())))


def bootstrap(y: np.ndarray, g: np.ndarray, p_xgb: np.ndarray, p_glm: np.ndarray, n: int = 500) -> dict:
    """IC 95 % remuestreando socios (no operaciones, que no son independientes)."""
    r = np.random.default_rng(SEMILLA)
    _, inv = np.unique(g, return_inverse=True)
    miembros = [[] for _ in range(inv.max() + 1)]
    for i, k in enumerate(inv):
        miembros[k].append(i)
    a, d = [], []
    for _ in range(n):
        ix = np.concatenate([miembros[k] for k in r.integers(0, len(miembros), len(miembros))]).astype(int)
        if 0 < y[ix].sum() < len(ix):
            x, b = roc_auc_score(y[ix], p_xgb[ix]), roc_auc_score(y[ix], p_glm[ix])
            a.append(x); d.append(x - b)
    q = lambda v: [float(np.quantile(v, 0.025)), float(np.quantile(v, 0.975))]
    return {"auc_xgb_ic95": q(a), "diferencia_auc_ic95": q(d)}


def por_grupo(X: list[dict], y: np.ndarray, p: np.ndarray, umbral: float) -> dict:
    tramo = lambda e: "18-29" if e < 30 else "30-44" if e < 45 else "45-59" if e < 60 else "60+"
    vistas = {"edad": [tramo(x["edad"]) for x in X], "estado_civil": [x["estado_civil"] for x in X],
              "dependencia": [x["dependencia"] for x in X], "provincia": [x["provincia"] for x in X], "segmento": [x["segmento"] for x in X]}
    r: dict = {}
    for nombre, v in vistas.items():
        v = np.array(v)
        for k in np.unique(v):
            m = v == k
            if y[m].sum() >= 20 and (~y[m].astype(bool)).sum() >= 20:  # sin base suficiente no se publica el grupo
                r.setdefault(nombre, {})[str(k)] = {
                    "n": int(m.sum()), "auc": float(roc_auc_score(y[m], p[m])), "pd_media": float(p[m].mean()),
                    "observado": float(y[m].mean()), "marcados_riesgo": float((p[m] >= umbral).mean()),
                    "falsos_positivos": float((p[m & (y == 0)] >= umbral).mean())}
    return r


def evaluar_criterios(m: dict, ic: dict, sesgo: dict) -> dict:
    """Criterio por criterio (doc 24). El candidato es apto solo si cumple todos."""
    lo, hi = CRITERIOS["pendiente_calibracion"]
    return {
        "auc_minima": m["roc_auc"] >= CRITERIOS["auc_minima"],
        "mejora_auc_sobre_glm": ic["diferencia_auc_ic95"][0] > CRITERIOS["mejora_auc_sobre_glm"],
        "error_calibracion_max": m["error_calibracion"] <= CRITERIOS["error_calibracion_max"],
        "pendiente_calibracion": lo <= m["pendiente_calibracion"] <= hi,
        "auc_minima_por_grupo": min(v["auc"] for gr in sesgo.values() for v in gr.values()) >= CRITERIOS["auc_minima_por_grupo"],
    }


def _trae_grupo(ruta: str) -> bool:
    import openpyxl

    cabecera = next(openpyxl.load_workbook(ruta, read_only=True, data_only=True).worksheets[0].iter_rows(values_only=True))
    return COLUMNA_GRUPO in {str(c).strip() for c in cabecera if c}


def es_apto(cumple: dict, por_socio: bool) -> bool:
    """Sin separar por socio las métricas pueden ser optimistas: no bastan para dar por apto al candidato."""
    return por_socio and all(cumple.values())


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--excel", required=True)
    ap.add_argument("--salida", required=True, help="carpeta fuera de Git: el modelo entrenado es información reservada")
    a = ap.parse_args()

    X, y, series, grupos, fuera = leer(a.excel)
    por_socio = _trae_grupo(a.excel)
    ent, pru = separar(series, grupos)
    base = [c for c in V.NOMBRES if c not in ("cuota", "cuota_sobre_monto")]
    variantes = {
        "sin_cuota": base, "con_cuota": V.NOMBRES,
        "sin_cuota_ni_garantia": [c for c in base if not c.startswith("garantia")],
        "sin_edad_ni_estado_civil": [c for c in base if c != "edad" and not c.startswith("estado_civil")],
    }
    Xp = [X[i] for i in np.flatnonzero(pru)]
    Xe = [X[i] for i in np.flatnonzero(ent)]
    modelos, res = {}, {}
    for nombre, cols in variantes.items():
        c, k, b = ajustar(matriz(Xe, cols), y[ent], grupos[ent])
        pe = sigmoide(k * c.predict(matriz(Xe, cols), output_margin=True) + b)
        pp = sigmoide(k * c.predict(matriz(Xp, cols), output_margin=True) + b)
        modelos[nombre] = (c, k, b, pp, umbral_f1(y[ent], pe))
        res[nombre] = metricas(y[pru], pp, modelos[nombre][4])

    ze, zp = np.array([glm_v15(x) for x in Xe]), np.array([glm_v15(x) for x in Xp])
    res["glm_v15_original"] = metricas(y[pru], sigmoide(zp), umbral_f1(y[ent], sigmoide(ze)))
    rec = LogisticRegression(C=1e6).fit(ze[:, None], y[ent])
    res["glm_v15_recalibrado"] = metricas(y[pru], rec.predict_proba(zp[:, None])[:, 1], umbral_f1(y[ent], rec.predict_proba(ze[:, None])[:, 1]))
    logit = LogisticRegression(C=1.0, max_iter=2000)
    media, desv = matriz(Xe, base).mean(0), matriz(Xe, base).std(0) + 1e-9
    logit.fit((matriz(Xe, base) - media) / desv, y[ent])
    res["regresion_logistica"] = metricas(y[pru], logit.predict_proba((matriz(Xp, base) - media) / desv)[:, 1], 0.1)

    c, k, b, pp, u = modelos["sin_cuota"]
    ic = bootstrap(y[pru], grupos[pru], pp, sigmoide(zp))
    sesgo = por_grupo(Xp, y[pru], pp, u)
    m = res["sin_cuota"]
    cumple = evaluar_criterios(m, ic, sesgo)
    informe = {
        "fecha": dt.date.today().isoformat(), "definicion_impago": f"mora máxima >= {DIAS_IMPAGO} días o {', '.join(sorted(ESTADOS_IMPAGO))}",
        "muestra": {"usadas": len(y), "impagos": int(y.sum()), "excluidas": fuera, "socios_aproximados": int(len(np.unique(grupos)))},
        "separacion": {"entrenamiento": int(ent.sum()), "impago_entrenamiento": float(y[ent].mean()), "prueba": int(pru.sum()),
                       "impago_prueba": float(y[pru].mean()), "retiradas_por_socio_en_prueba": int((~ent & ~pru).sum()),
                       "series": int(len(np.unique(series[:, 0]))), "por_socio": por_socio},
        "resultados": res, "intervalos": ic, "por_grupo": sesgo, "criterios": CRITERIOS, "cumple": cumple, "apto": es_apto(cumple, por_socio),
    }
    redondo = lambda o: ({k: redondo(v) for k, v in o.items()} if isinstance(o, dict) else [redondo(v) for v in o] if isinstance(o, (list, tuple))
                         else bool(o) if isinstance(o, np.bool_) else round(o, 4) if isinstance(o, float) else o)
    salida = Path(a.salida)
    salida.mkdir(parents=True, exist_ok=True)
    c.get_booster().feature_names = base
    c.get_booster().save_model(str(salida / ARCHIVO_MODELO))
    meta = {"version": f"xgb-pjl-cand-{dt.date.today():%Y%m%d}", "estado": "CANDIDATO", "apto_produccion": False, "acta_aprobacion": None,
            "criterios_cumplidos": redondo(cumple), "sha256_modelo": huella(c.get_booster().save_raw(raw_format="json")), "vector": V.VERSION, "variables": base,
            "calibracion": {"pendiente": k, "intercepto": b}, "definicion_impago": informe["definicion_impago"],
            "operaciones": len(y), "impagos": int(y.sum()), "metricas_validacion": redondo({q: v for q, v in m.items() if q != "deciles"})}
    (salida / ARCHIVO_METADATOS).write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    (salida / "validacion.json").write_text(json.dumps(redondo(informe), ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"apto": informe["apto"], "cumple": redondo(cumple)} |
                     {n: {q: round(v[q], 4) for q in ("roc_auc", "pr_auc", "brier", "error_calibracion", "pendiente_calibracion", "f1")} for n, v in res.items()},
                     ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
