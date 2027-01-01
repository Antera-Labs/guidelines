"""Pruebas del Motor ML Scoring & RAG (scoring-ml). Se ejecutan con scripts/run-tests.sh ml."""
import importlib
import json
import math
import os
import shutil

import numpy as np
import pytest
import xgboost as xgb
from fastapi.testclient import TestClient

from entrenamiento import entrenar as E
from entrenamiento import validar as VAL
from pjl_scoring import variables as V
from pjl_scoring.modelo import CRITERIOS_VALIDACION, ModeloPD, huella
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


# Valores de cada característica personal; en la edad, los extremos y el centro del rango de los filtros
SENSIBLES = {"edad": (18, 30, 46.5, 60, 75), "estadoCivil": V.ESTADOS_CIVILES, "provincia": V.PROVINCIAS}


@pytest.mark.parametrize("campo", list(SENSIBLES))
def test_un_dato_ausente_no_favorece_ni_perjudica(dir_modelo, campo):
    modelo = ModeloPD(dir_modelo)
    logit = lambda pd: math.log(pd / (1 - pd))
    todos = range(18, 76) if campo == "edad" else SENSIBLES[campo]
    con = [logit(modelo.predecir(SOLICITUD | {campo: v})["pd"]) for v in todos]
    for ausente in (None, "", "  "):
        r = modelo.predecir({**SOLICITUD, campo: ausente})
        assert logit(r["pd"]) == pytest.approx((min(con) + max(con)) / 2, abs=2e-3)
        assert "Sin dato" in next(f["valor"] for f in r["factores"] if f["factor"] == V.ETIQUETAS[V.CAMPO_ORIGEN[campo]])
    r = modelo.predecir({k: v for k, v in SOLICITUD.items() if k not in SENSIBLES})      # faltan los tres
    assert r["base"] + sum(f["aporte"] for f in r["factores"]) == pytest.approx(logit(r["pd"]), abs=5e-3)


def test_sensibilidad_a_las_caracteristicas_personales(dir_modelo, record_property):
    """Cambia una característica a la vez e informa la variación máxima de la PD. La tolerancia la aprueba la cooperativa:
    PJL_SENSIBILIDAD_TOLERANCIA (en puntos de PD, 0 a 1). Sin ella, la prueba solo informa."""
    modelo, maximas = ModeloPD(dir_modelo), {}
    for campo, valores in SENSIBLES.items():
        for segmento in ("CONSUMO", "MICROCREDITO"):
            pds = [modelo.predecir(SOLICITUD | {"segmento": segmento, campo: v})["pd"] for v in valores]
            maximas[campo] = max(maximas.get(campo, 0), max(pds) - min(pds))
    for campo, v in maximas.items():
        record_property(f"variacion_pd_{campo}", round(v, 5))
        print(f"Sensibilidad ML · {campo}: variación máxima de la PD {v:.5f}")
    tolerancia = os.getenv("PJL_SENSIBILIDAD_TOLERANCIA")
    if tolerancia:
        assert max(maximas.values()) <= float(tolerancia), maximas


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


def _api(monkeypatch, dir_modelo, **entorno):
    monkeypatch.setenv("PJL_MODELO_DIR", str(dir_modelo))
    for nombre, valor in entorno.items():
        monkeypatch.setenv(nombre, valor)
    return importlib.reload(importlib.import_module("pjl_scoring.api"))


def test_las_rutas_v1_exigen_el_secreto_compartido(dir_modelo, monkeypatch):
    c = TestClient(_api(monkeypatch, dir_modelo, PJL_ENTORNO="produccion", PJL_SCORING_ML_SECRETO="secreto-de-prueba").app)
    rutas = (("post", "/v1/pd", SOLICITUD), ("post", "/v1/explicacion", {"dictamen": "APROBADO"}), ("get", "/v1/modelo", None))
    for verbo, ruta, cuerpo in rutas:
        for cabeceras in ({}, {"X-PJL-Secreto": "otro"}, {"X-PJL-Secreto": "secreto-de-prueba-mas"}):
            assert c.request(verbo, ruta, json=cuerpo, headers=cabeceras).status_code == 401
        assert c.request(verbo, ruta, json=cuerpo, headers={"X-PJL-Secreto": "secreto-de-prueba"}).status_code == 200
    assert c.get("/salud/ready").status_code == 200


def test_el_secreto_es_ascii_y_produccion_no_publica_la_documentacion(dir_modelo, monkeypatch):
    with pytest.raises(RuntimeError, match="ASCII"):
        _api(monkeypatch, dir_modelo, PJL_SCORING_ML_SECRETO="contraseña")
    c = TestClient(_api(monkeypatch, dir_modelo, PJL_ENTORNO="produccion", PJL_SCORING_ML_SECRETO="secreto-de-prueba").app)
    assert [c.get(r).status_code for r in ("/docs", "/redoc", "/openapi.json")] == [404] * 3


def test_en_produccion_no_arranca_sin_secreto(dir_modelo, monkeypatch):
    monkeypatch.delenv("PJL_SCORING_ML_SECRETO", raising=False)
    for entorno in ("produccion", "PRODUCTION"):
        with pytest.raises(RuntimeError, match="PJL_SCORING_ML_SECRETO"):
            _api(monkeypatch, dir_modelo, PJL_ENTORNO=entorno)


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


@pytest.fixture(autouse=True)
def sin_modelo_aprobado(monkeypatch):
    monkeypatch.setenv("PJL_MODELO_HUELLA", "")  # cada prueba parte sin aprobación, y al terminar se restaura


def con_metadatos(origen, destino, **cambios):
    """Copia del modelo con todo lo que exige la aprobación, salvo lo que se cambie."""
    copia = shutil.copytree(origen, destino)
    meta = json.loads((copia / "metadatos.json").read_text(encoding="utf-8")) | {
        "apto_produccion": True, "acta_aprobacion": "ACTA-PRUEBA", "criterios_cumplidos": dict.fromkeys(CRITERIOS_VALIDACION, True),
        "sha256_modelo": huella((copia / "pd_xgb.json").read_bytes())} | cambios
    (copia / "metadatos.json").write_text(json.dumps(meta), encoding="utf-8")
    os.environ["PJL_MODELO_HUELLA"] = huella((copia / "metadatos.json").read_bytes())
    return copia


def test_un_modelo_con_validacion_acta_y_marca_es_apto(dir_modelo, tmp_path):
    assert ModeloPD(dir_modelo).predecir(SOLICITUD)["aptoProduccion"] is False  # sin nada en los metadatos
    m = ModeloPD(con_metadatos(dir_modelo, tmp_path / "aprobado"))
    assert m.predecir(SOLICITUD)["aptoProduccion"] is True and m.impedimentos == []


@pytest.mark.parametrize("cambio", [
    {"apto_produccion": False}, {"apto_produccion": "true"},
    {"acta_aprobacion": None}, {"acta_aprobacion": "  "}, {"acta_aprobacion": True},
    {"criterios_cumplidos": None}, {"criterios_cumplidos": {}},
    *({"criterios_cumplidos": dict.fromkeys(CRITERIOS_VALIDACION, True) | {c: False}} for c in sorted(CRITERIOS_VALIDACION)),
    {"sha256_modelo": None}, {"sha256_modelo": "0" * 64},
], ids=str)
def test_si_falta_un_requisito_la_marca_no_basta(dir_modelo, tmp_path, cambio):
    m = ModeloPD(con_metadatos(dir_modelo, tmp_path / "m", **cambio))
    assert m.predecir(SOLICITUD)["aptoProduccion"] is False and len(m.impedimentos) == 1


def test_cambiar_el_archivo_anula_la_aprobacion(dir_modelo, tmp_path):
    copia = con_metadatos(dir_modelo, tmp_path / "m")
    X, y, _ = E.generar_sintetico(1000, 9)
    otro = xgb.XGBClassifier(n_estimators=5, max_depth=2, n_jobs=1).fit(VAL.matriz(X, V.NOMBRES), y)
    otro.get_booster().feature_names = V.NOMBRES
    otro.get_booster().save_model(str(copia / "pd_xgb.json"))
    m = ModeloPD(copia)
    assert not m.apto_produccion and m.impedimentos == ["el archivo no es el que se validó"]


def test_cambiar_los_metadatos_anula_la_aprobacion(dir_modelo, tmp_path, monkeypatch):
    copia = con_metadatos(dir_modelo, tmp_path / "m")
    meta = json.loads((copia / "metadatos.json").read_text(encoding="utf-8"))
    (copia / "metadatos.json").write_text(json.dumps(meta | {"acta_aprobacion": "OTRA"}), encoding="utf-8")
    assert ModeloPD(copia).impedimentos == ["sus metadatos no son los aprobados (PJL_MODELO_HUELLA)"]
    monkeypatch.setenv("PJL_MODELO_HUELLA", "")
    assert len(ModeloPD(copia).impedimentos) == 1


def test_un_dato_no_valido_no_muestra_el_error_interno(dir_modelo, monkeypatch):
    api = _api(monkeypatch, dir_modelo)
    monkeypatch.setattr(api.modelo, "predecir", lambda _: (_ for _ in ()).throw(ValueError("detalle interno")))
    r = TestClient(api.app).post("/v1/pd", json=SOLICITUD)
    assert r.status_code == 422 and "interno" not in r.text


def test_la_api_informa_la_aprobacion_efectiva(dir_modelo, tmp_path, monkeypatch):
    monkeypatch.setenv("PJL_MODELO_DIR", str(con_metadatos(dir_modelo, tmp_path / "m", acta_aprobacion=None)))
    c = TestClient(importlib.reload(importlib.import_module("pjl_scoring.api")).app)
    r = c.get("/v1/modelo").json()
    assert r["apto_produccion"] is False and r["impedimentos_produccion"] == ["sin acta de aprobación"]
    assert c.post("/v1/pd", json=SOLICITUD).json()["aptoProduccion"] is False


BUENO = ({"roc_auc": 0.74, "error_calibracion": 0.015, "pendiente_calibracion": 0.9},
         {"diferencia_auc_ic95": [0.038, 0.081]}, {"segmento": {"CONSUMO": {"auc": 0.667}}})


def test_el_candidato_se_aprueba_solo_si_cumple_todos_los_criterios():
    m, ic, sesgo = BUENO
    r = VAL.evaluar_criterios(m, ic, sesgo, True)
    assert set(r) == set(VAL.CRITERIOS) == CRITERIOS_VALIDACION and all(r.values())
    fallos = {
        "auc_minima": (m | {"roc_auc": 0.69}, ic, sesgo),
        "mejora_auc_sobre_glm": (m, {"diferencia_auc_ic95": [0.0, 0.05]}, sesgo),
        "error_calibracion_max": (m | {"error_calibracion": 0.047}, ic, sesgo),  # el candidato del 2026-12-15
        "pendiente_calibracion": (m | {"pendiente_calibracion": 1.21}, ic, sesgo),
        "auc_minima_por_grupo": (m, ic, {"segmento": {"CONSUMO": {"auc": 0.59}}}),
    }
    for criterio, caso in fallos.items():
        assert [k for k, v in VAL.evaluar_criterios(*caso, True).items() if not v] == [criterio]
    assert [k for k, v in VAL.evaluar_criterios(m, ic, sesgo, False).items() if not v] == ["separado_por_socio"]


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


def test_el_glm_de_la_validacion_coincide_con_el_de_la_hoja():
    # −2,745 + 0,0072·24 − 0,0065·40 − 0,185 (A11) = −3,0172 (casado, independiente, microcrédito)
    assert VAL.glm_v15(V.normalizar(SOLICITUD)) == pytest.approx(-3.0172, abs=1e-6)
