"""Pruebas del Motor ML Scoring & RAG (src/Services/scoring-ml). Se ejecutan con scripts/run-tests.sh ml."""
import importlib

import pytest
from fastapi.testclient import TestClient

from entrenamiento import entrenar as E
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
