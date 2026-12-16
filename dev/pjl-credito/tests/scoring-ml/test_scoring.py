"""Pruebas del Motor ML Scoring & RAG (scoring-ml). Se ejecutan con scripts/run-tests.sh ml."""
import importlib
import json
import shutil

import numpy as np
import pytest
import xgboost as xgb
from fastapi.testclient import TestClient

from entrenamiento import entrenar as E
from entrenamiento import validar as VAL
from pjl_scoring import variables as V
from pjl_scoring.modelo import ModeloPD
from pjl_scoring.rag import BaseConocimiento

SOLICITUD = {"edad": 40, "monto": 5000, "plazoMeses": 24, "cuota": 255.0, "segmento": "MICROCREDITO",
             "estadoCivil": "CASADO", "garantia": "A11", "dependencia": "INDEPENDIENTE", "provincia": "LOJA"}


@pytest.fixture(scope="module")
def dir_modelo(tmp_path_factory):
    salida = tmp_path_factory.mktemp("modelo")
    X, y, _ = E.generar_sintetico(4000, 7)
    clf, metricas = E.entrenar(X, y, 7)
    clf.get_booster().save_model(str(salida / "pd_xgb.json"))
    (salida / "metadatos.json").write_text('{"version": "xgb-prueba", "variables": %s}' % __import__("json").dumps(V.NOMBRES), encoding="utf-8")
    assert 0.5 < metricas["auc"] <= 1
    return salida


def test_codificacion_estable():
    n = V.normalizar(SOLICITUD)
    fila = V.vector(n)
    assert len(fila) == len(V.NOMBRES)
    assert fila[V.NOMBRES.index("garantia=A11")] == 1.0
    assert sum(fila[V.NOMBRES.index("garantia=NINGUNA"):V.NOMBRES.index("garantia=A17") + 1]) == 1.0


def test_valores_desconocidos():
    assert V.normalizar(SOLICITUD | {"provincia": "AZUAY", "garantia": None})["provincia"] == "OTRA"
    assert V.normalizar(SOLICITUD | {"estadoCivil": "Union Libre"})["estado_civil"] == "UNION_LIBRE"
    with pytest.raises(ValueError):
        V.normalizar(SOLICITUD | {"segmento": "TARJETA"})


def test_score_en_la_escala_de_core_api():
    assert V.score_desde_pd(0.5) == 500
    assert V.score_desde_pd(1 / 3) == 550  # odds 2:1 → +72 puntos
    assert 0 <= V.score_desde_pd(0.9999) < V.score_desde_pd(0.0001) <= 1000


def test_prediccion_con_aportes(dir_modelo):
    r = ModeloPD(dir_modelo).predecir(SOLICITUD)
    assert 0 < r["pd"] < 1 and 0 <= r["score"] <= 1000
    assert {f["variable"] for f in r["factores"]} == set(V.ETIQUETAS)
    aportes = [abs(f["aporte"]) for f in r["factores"]]
    assert aportes == sorted(aportes, reverse=True)


def test_la_garantia_real_reduce_la_pd(dir_modelo):
    m = ModeloPD(dir_modelo)
    assert m.predecir(SOLICITUD | {"garantia": "A17"})["pd"] < m.predecir(SOLICITUD | {"garantia": "NINGUNA"})["pd"]


def test_rag_recupera_la_politica_que_corresponde():
    base = BaseConocimiento(E.Path(E.__file__).resolve().parent.parent / "conocimiento")
    assert base.buscar("cupo nivel oro plata bronce", 1)[0]["fuente"] == "nanocredito-digital.md"
    assert "endeudamiento" in base.buscar("endeudamiento proyectado 70 %", 1)[0]["titulo"].lower()
    r = base.explicar("RECHAZADO", "Endeudamiento proyectado sobre 70 %.",
                      [{"factor": "Nivel de endeudamiento", "valor": "82 %", "aporte": 0.8}])
    assert r["fuentes"] and "Nivel de endeudamiento (82 %)" in r["explicacion"]


def test_api(dir_modelo, monkeypatch):
    monkeypatch.setenv("PJL_MODELO_DIR", str(dir_modelo))
    api = importlib.reload(importlib.import_module("pjl_scoring.api"))
    c = TestClient(api.app)
    assert c.get("/salud").json()["modelo"] == "xgb-prueba"
    r = c.post("/v1/pd", json=SOLICITUD)
    assert r.status_code == 200 and 0 < r.json()["pd"] < 1
    assert c.post("/v1/pd", json=SOLICITUD | {"segmento": "TARJETA"}).status_code == 422
    e = c.post("/v1/explicacion", json={"dictamen": "SUJETO_VERIFICACION", "motivo": "Zona gris", "factores": []})
    assert e.status_code == 200 and e.json()["fuentes"]
    assert c.get("/salud/live").json()["estado"] == "UP"
    assert c.get("/salud/ready").status_code == 200


def test_inferencia_medida_y_bajo_el_asr(dir_modelo, monkeypatch):
    """SAD ASR: inferencia < 300 ms. Se mide solo el cómputo del modelo (no la red ni el timeout del cliente)."""
    monkeypatch.setenv("PJL_MODELO_DIR", str(dir_modelo))
    api = importlib.reload(importlib.import_module("pjl_scoring.api"))
    c = TestClient(api.app)
    c.post("/v1/pd", json=SOLICITUD)  # calentamiento
    tiempos = sorted(c.post("/v1/pd", json=SOLICITUD).json()["inferenciaMs"] for _ in range(50))
    p95 = tiempos[int(len(tiempos) * 0.95) - 1]
    assert p95 < 300, f"p95 de inferencia {p95} ms"


def test_conocimiento_refleja_la_pd_hibrida_60_40():
    base = BaseConocimiento(E.Path(E.__file__).resolve().parent.parent / "conocimiento")
    pasaje = base.buscar("PD maestra híbrida 60 % interna 40 % buró", 1)[0]
    assert "60 %" in pasaje["texto"] and "40 %" in pasaje["texto"]


def test_un_modelo_sin_aprobar_no_es_apto_para_produccion(dir_modelo, tmp_path):
    assert ModeloPD(dir_modelo).predecir(SOLICITUD)["aptoProduccion"] is False  # sin el dato en los metadatos
    otro = shutil.copytree(dir_modelo, tmp_path / "aprobado")
    meta = json.loads((otro / "metadatos.json").read_text(encoding="utf-8")) | {"apto_produccion": True}
    (otro / "metadatos.json").write_text(json.dumps(meta), encoding="utf-8")
    assert ModeloPD(otro).predecir(SOLICITUD)["aptoProduccion"] is True


def test_calibracion_y_subconjunto_de_variables(tmp_path):
    """Un candidato de validar.py usa parte del vector y trae calibración Platt: la PD es sigmoide(k · logit + b)."""
    cols = [c for c in V.NOMBRES if c not in ("cuota", "cuota_sobre_monto")]
    X, y, _ = E.generar_sintetico(2000, 3)
    clf = xgb.XGBClassifier(n_estimators=20, max_depth=3, n_jobs=1).fit(VAL.matriz(X, cols), y)
    clf.get_booster().feature_names = cols
    clf.get_booster().save_model(str(tmp_path / "pd_xgb.json"))
    (tmp_path / "metadatos.json").write_text(json.dumps({"variables": cols, "calibracion": {"pendiente": 0.8, "intercepto": -0.3}}), encoding="utf-8")
    logit = clf.predict(VAL.matriz([V.normalizar(SOLICITUD)], cols), output_margin=True)[0]
    r = ModeloPD(tmp_path).predecir(SOLICITUD)
    assert r["pd"] == pytest.approx(VAL.sigmoide(0.8 * logit - 0.3), abs=2e-5)
    assert r["base"] + sum(f["aporte"] for f in r["factores"]) == pytest.approx(0.8 * logit - 0.3, abs=2e-3)
    assert "cuota" not in {f["variable"] for f in r["factores"]}


def test_el_modelo_anterior_se_recupera_quitando_el_montado(dir_modelo, tmp_path):
    """Versionado y reversión: gana el directorio montado; sin modelo en él, vuelve el de la imagen."""
    montado = shutil.copytree(dir_modelo, tmp_path / "modelos")
    (montado / "metadatos.json").write_text(json.dumps({"version": "nuevo", "variables": V.NOMBRES}), encoding="utf-8")
    assert ModeloPD(montado, dir_modelo).version == "nuevo"
    (montado / "pd_xgb.json").unlink()
    assert ModeloPD(montado, dir_modelo).version == "xgb-prueba"


def test_validacion_separa_en_el_tiempo_y_por_socio():
    series = np.array([(1, i) for i in range(200)] + [(2, i) for i in range(50)])
    grupos = np.arange(250)
    grupos[10] = grupos[190]  # el mismo socio, al inicio y al final de la serie 1
    ent, pru = VAL.separar(series, grupos)
    assert pru.sum() == 40 and pru[160:200].all()  # último 20 % de la serie; una serie corta no aporta prueba
    assert not ent[10] and not set(grupos[ent]) & set(grupos[pru])


def test_validacion_agrupa_contactos_y_descarta_los_genericos():
    g = VAL.agrupar([(1, None), (None, 7), (1, 7), (2, None)])
    assert g[0] == g[1] == g[2] != g[3]
    generico = VAL.agrupar([(9, None)] * (VAL.MAX_CONTACTO_COMPARTIDO + 1))
    assert len(set(generico)) == VAL.MAX_CONTACTO_COMPARTIDO + 1


def test_el_glm_de_la_validacion_coincide_con_el_de_la_hoja():
    # −2,745 + 0,0072·24 − 0,0065·40 − 0,185 (A11) = −3,0172 (casado, independiente, microcrédito)
    assert VAL.glm_v15(V.normalizar(SOLICITUD)) == pytest.approx(-3.0172, abs=1e-6)
