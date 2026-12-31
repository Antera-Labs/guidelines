"""Entrena el modelo de PD (XGBoost) y escribe pd_xgb.json y metadatos.json.

  python -m entrenamiento.entrenar --excel <consolidado de préstamos .xlsx> --salida modelos
  python -m entrenamiento.entrenar --sintetico 20000 --salida modelos-base

Con --excel lee el consolidado de préstamos de la cooperativa (una fila por operación). Solo usa las
columnas del vector vars-ml-v1 más las de mora y estado para la variable objetivo: nunca lee nombres,
identificaciones, correos, teléfonos ni direcciones, y no copia filas a la salida. Los metadatos solo
guardan agregados (conteos, tasas y métricas).

Impago (variable objetivo) = mora máxima de 90 días o más, o la operación pasó a cobro legal o se vendió
en estado legal. Se excluyen las operaciones sin historial de pago (aún en trámite: aprobado legal,
documentos por imprimir, asociación de garantías, desembolso, liquidación, anulación).

Con --sintetico genera una cartera artificial con las relaciones del modelo GLM v15 de la cooperativa,
para que la imagen funcione sin datos reales.
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import math
import random
import re
import unicodedata
from pathlib import Path

import numpy as np
import xgboost as xgb
from sklearn.metrics import brier_score_loss, roc_auc_score, roc_curve
from sklearn.model_selection import train_test_split

from pjl_scoring import variables as V
from pjl_scoring.modelo import ARCHIVO_METADATOS, ARCHIVO_MODELO

COLUMNAS = {
    "estado_civil": "Estado Civil", "edad": "Edad", "provincia": "Provincia", "producto": "Producto", "tipo": "Tipo",
    "monto": "Monto Otorgado", "estado": "Estado Operación", "plazo_dias": "Plazo", "cuota": "Monto Cuota",
    "mora_max": "Dias Vencidos Max", "garantia": "Tipo Garantia", "dependencia": "Relación Dependencia",
}
CON_HISTORIAL = {"PRECANCELACION", "CANCELACION", "NORMAL", "COBRO LEGAL", "LEGAL VENDIDO", "REESTRUCTURADO", "REFINANCIADO"}
ESTADOS_IMPAGO = {"COBRO LEGAL", "LEGAL VENDIDO"}
DIAS_IMPAGO = 90
SEGMENTO_PRODUCTO = {
    "LINEA CONSUMO": "CONSUMO", "LINEA CONSUMO VEHICULOS": "CONSUMO", "LINEA CONSUMO TITULARIZADO": "CONSUMO",
    "PRESTAMOS MICROCREDITO": "MICROCREDITO", "LINEA INMOBILIARIO": "INMOBILIARIO", "LINEA PRODUCTIVO CORPORATIVO": "PRODUCTIVO",
}

COLUMNA_GRUPO = "Grupo Socio"
# Palabras que delatan una columna de contacto, domicilio o identidad (cabecera sin tildes, en minúsculas)
PERSONALES = re.compile(r"\b(tel\w*|fono\w*|cel|celular\w*|movil\w*|whatsapp|correo\w*|e ?mail\w*|mail\w*|cedula\w*|ci|identifica\w*|identidad|ruc|dni|nui"
                        r"|pasaporte\w*|nombre\w*|apellido\w*|direccion\w*|domicilio\w*|calle\w*)\b")


def rechazar_datos_personales(cabecera: list[str]) -> None:
    """Se detiene antes de leer ninguna fila; el mensaje solo nombra las columnas."""
    simple = lambda c: re.sub(r"[^a-z0-9]+", " ", unicodedata.normalize("NFKD", c).encode("ascii", "ignore").decode().lower())
    hay = [c for c in cabecera if PERSONALES.search(simple(c))]
    if hay:
        raise SystemExit(f"El consolidado trae columnas de contacto o identidad: {hay}. Quítalas antes de entregarlo; "
                         f"para separar por socio usa un código sin significado en «{COLUMNA_GRUPO}».")


def codigo_grupo(fila: tuple, columna: int | None) -> str:
    """Código del socio en la fila; se detiene si parece una identificación o un contacto."""
    grupo = str(fila[columna] or "").strip() if columna is not None else ""
    if "@" in grupo or re.fullmatch(r"\d{7,13}", grupo):
        raise SystemExit(f"«{COLUMNA_GRUPO}» debe traer un código sin significado, no una identificación ni un contacto.")
    return grupo


def leer_consolidado(ruta: str) -> tuple[list[dict], list[int], dict]:
    import openpyxl

    hoja = openpyxl.load_workbook(ruta, read_only=True, data_only=True).worksheets[0]
    filas = hoja.iter_rows(values_only=True)
    cab = {str(c).strip(): i for i, c in enumerate(next(filas)) if c}
    rechazar_datos_personales(list(cab))
    faltan = [c for c in COLUMNAS.values() if c not in cab]
    if faltan:
        raise SystemExit(f"Al consolidado le faltan columnas: {faltan}")
    ix = {k: cab[c] for k, c in COLUMNAS.items()}
    X, y = [], []
    descartes = {"sin_historial": 0, "edad_fuera_de_rango": 0, "datos_invalidos": 0}
    for f in filas:
        codigo_grupo(f, cab.get(COLUMNA_GRUPO))
        estado = str(f[ix["estado"]] or "").strip().upper()
        if estado not in CON_HISTORIAL:
            descartes["sin_historial"] += 1
            continue
        try:
            edad = float(f[ix["edad"]]); monto = float(f[ix["monto"]]); dias = float(f[ix["plazo_dias"]])
            cuota = float(f[ix["cuota"]] or 0)
        except (TypeError, ValueError):
            descartes["datos_invalidos"] += 1
            continue
        if not 18 <= edad <= 90:
            descartes["edad_fuera_de_rango"] += 1
            continue
        if monto <= 0 or dias <= 0:
            descartes["datos_invalidos"] += 1
            continue
        producto = str(f[ix["producto"]] or "").strip().upper()
        segmento = SEGMENTO_PRODUCTO.get(producto) or ("CONSUMO" if "CONSUMO" in str(f[ix["tipo"]] or "").upper() else "MICROCREDITO")
        try:
            X.append(V.normalizar({
                "edad": edad, "monto": monto, "plazo_meses": max(1.0, round(dias / 30.4)), "cuota": cuota if cuota > 0 else None,
                "segmento": segmento, "estado_civil": f[ix["estado_civil"]], "garantia": f[ix["garantia"]],
                "dependencia": f[ix["dependencia"]], "provincia": f[ix["provincia"]],
            }))
        except ValueError:
            descartes["datos_invalidos"] += 1
            continue
        mora = float(f[ix["mora_max"]] or 0)
        y.append(int(mora >= DIAS_IMPAGO or estado in ESTADOS_IMPAGO))
    return X, y, descartes


def generar_sintetico(n: int, semilla: int) -> tuple[list[dict], list[int], dict]:
    """Cartera artificial: las relaciones siguen el GLM v15 (edad, plazo, estado civil, perfil y garantía)."""
    r = random.Random(semilla)
    beta_garantia = {"NINGUNA": 0, "A11": -0.15, "A12": -0.29, "A13": -0.76, "A16": -0.85, "A17": -1.29}
    X, y = [], []
    for _ in range(n):
        seg = r.choices(V.SEGMENTOS, (55, 40, 4, 1))[0]
        dep = r.choice(V.DEPENDENCIAS)
        civil = r.choices(V.ESTADOS_CIVILES, (52, 34, 9, 3, 2))[0]
        gar = r.choices(V.GARANTIAS, (86, 1, 1, 3, 3, 6))[0]
        edad = r.randint(19, 75)
        plazo = r.choice((6, 12, 18, 24, 36, 48, 60, 72))
        monto = round(math.exp(r.gauss(8.0, 0.9)), 2)
        tasa = 0.15 if seg == "CONSUMO" else 0.22
        i = tasa / 12
        cuota = monto * i / (1 - (1 + i) ** -plazo)
        z = (-2.79 + 0.0065 * plazo - 0.007 * edad + (0.09 if civil == "SOLTERO" else 0) + (0.12 if dep == "INDEPENDIENTE" else 0)
             + (0.35 if seg == "MICROCREDITO" else 0) + beta_garantia[gar] + 0.00002 * monto + r.gauss(0, 0.6))
        X.append(V.normalizar({"edad": edad, "monto": monto, "plazo_meses": plazo, "cuota": cuota, "segmento": seg,
                               "estado_civil": civil, "garantia": gar, "dependencia": dep, "provincia": r.choice(V.PROVINCIAS)}))
        y.append(int(r.random() < 1 / (1 + math.exp(-z))))
    return X, y, {}


def ks(y: np.ndarray, p: np.ndarray) -> float:
    fpr, tpr, _ = roc_curve(y, p)
    return float(np.max(tpr - fpr))


def entrenar(X: list[dict], y: list[int], semilla: int = 20261202) -> tuple[xgb.XGBClassifier, dict]:
    M = np.array([V.vector(x) for x in X], dtype=float)
    Y = np.array(y)
    m_ent, m_val, y_ent, y_val = train_test_split(M, Y, test_size=0.2, stratify=Y, random_state=semilla)
    clf = xgb.XGBClassifier(
        n_estimators=600, max_depth=4, learning_rate=0.05, subsample=0.8, colsample_bytree=0.8, min_child_weight=25,
        reg_lambda=2.0, objective="binary:logistic", eval_metric="auc", early_stopping_rounds=50, random_state=semilla,
        tree_method="hist", n_jobs=2,
    )
    clf.fit(m_ent, y_ent, eval_set=[(m_val, y_val)], verbose=False)
    clf.get_booster().feature_names = V.NOMBRES
    p = clf.predict_proba(m_val)[:, 1]
    auc = float(roc_auc_score(y_val, p))
    deciles = []
    orden = np.argsort(p)
    for parte in np.array_split(orden, 10):
        deciles.append({"pd_media": round(float(p[parte].mean()), 4), "impago_observado": round(float(y_val[parte].mean()), 4), "n": int(len(parte))})
    importancia = clf.get_booster().get_score(importance_type="gain")
    por_variable: dict[str, float] = {}
    for k, v in importancia.items():
        por_variable[V.variable_de(k)] = por_variable.get(V.variable_de(k), 0) + v
    total = sum(por_variable.values()) or 1
    metricas = {
        "auc": round(auc, 4), "gini": round(2 * auc - 1, 4), "ks": round(ks(y_val, p), 4),
        "brier": round(float(brier_score_loss(y_val, p)), 4),
        "pd_media_validacion": round(float(p.mean()), 4), "impago_validacion": round(float(y_val.mean()), 4),
        "arboles": int(clf.best_iteration + 1), "calibracion_por_decil": deciles,
        "importancia": {k: round(v / total, 4) for k, v in sorted(por_variable.items(), key=lambda kv: -kv[1])},
    }
    return clf, metricas


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    origen = ap.add_mutually_exclusive_group(required=True)
    origen.add_argument("--excel", help="consolidado de préstamos (.xlsx)")
    origen.add_argument("--sintetico", type=int, metavar="N", help="filas de la cartera artificial")
    ap.add_argument("--salida", required=True)
    ap.add_argument("--semilla", type=int, default=20261202)
    a = ap.parse_args()

    if a.excel:
        X, y, descartes = leer_consolidado(a.excel)
        fuente = f"Consolidado de préstamos de la cooperativa ({Path(a.excel).name}), sin datos personales"
    else:
        X, y, descartes = generar_sintetico(a.sintetico, a.semilla)
        fuente = "Cartera sintética con las relaciones del GLM v15 (solo desarrollo)"
    if len(set(y)) < 2:
        raise SystemExit("La muestra no tiene impagos y no impagos")
    clf, metricas = entrenar(X, y, a.semilla)
    hoy = dt.date.today()
    meta = {
        "version": f"xgb-pjl-{'real' if a.excel else 'sint'}-{hoy:%Y%m%d}",
        "fecha_entrenamiento": hoy.isoformat(),
        "fuente": fuente,
        # Solo lo cambia una persona autorizada, después de entrenamiento.validar (apto) y de la aprobación de Riesgos
        "apto_produccion": False,
        "vector": V.VERSION,
        "variables": V.NOMBRES,
        "definicion_impago": f"mora máxima >= {DIAS_IMPAGO} días o estado {', '.join(sorted(ESTADOS_IMPAGO))}",
        "operaciones": len(y),
        "impagos": int(sum(y)),
        "tasa_impago": round(sum(y) / len(y), 4),
        "descartes": descartes,
        "por_segmento": {s: {"n": n, "tasa_impago": round(t / n, 4)} for s in V.SEGMENTOS
                         if (n := sum(1 for x in X if x["segmento"] == s)) for t in [sum(yy for x, yy in zip(X, y) if x["segmento"] == s)]},
        "metricas_validacion": metricas,
    }
    salida = Path(a.salida)
    salida.mkdir(parents=True, exist_ok=True)
    clf.get_booster().save_model(str(salida / ARCHIVO_MODELO))
    (salida / ARCHIVO_METADATOS).write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: meta[k] for k in ("version", "operaciones", "tasa_impago")} | {k: metricas[k] for k in ("auc", "gini", "ks", "brier")}, ensure_ascii=False))


if __name__ == "__main__":
    main()
