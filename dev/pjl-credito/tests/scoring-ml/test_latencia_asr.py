"""US-76 (AL-102): verificación del ASR-01 de inferencia del score (< 300 ms en p95, sin red)."""
from __future__ import annotations

import importlib
import importlib.util
import json
import math
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from entrenamiento import entrenar as E
from pjl_scoring import variables as V

SOLICITUD = {
    "edad": 40,
    "monto": 5000,
    "plazoMeses": 24,
    "cuota": 255.0,
    "segmento": "MICROCREDITO",
    "estadoCivil": "CASADO",
    "garantia": "A11",
    "dependencia": "INDEPENDIENTE",
    "provincia": "LOJA",
}


def _cargar_medir_latencia():
    ruta = Path(__file__).resolve().parents[1] / "rendimiento" / "medir_latencia.py"
    spec = importlib.util.spec_from_file_location("medir_latencia_asr", ruta)
    mod = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(mod)
    return mod


@pytest.fixture(scope="module")
def dir_modelo_asr(tmp_path_factory):
    salida = tmp_path_factory.mktemp("modelo_asr")
    X, y, _ = E.generar_sintetico(4000, 7)
    clf, _ = E.entrenar(X, y, 7)
    clf.get_booster().save_model(str(salida / "pd_xgb.json"))
    (salida / "metadatos.json").write_text(
        json.dumps({"version": "xgb-asr-test", "variables": V.NOMBRES}),
        encoding="utf-8",
    )
    return salida


def test_post_v1_pd_devuelve_inferencia_ms_bajo_300ms_en_p95(dir_modelo_asr, monkeypatch):
    """POST /v1/pd mide solo modelo.predecir(...) sin red y su p95 en 50 llamadas es < 300 ms."""
    monkeypatch.setenv("PJL_MODELO_DIR", str(dir_modelo_asr))
    api = importlib.reload(importlib.import_module("pjl_scoring.api"))
    cliente = TestClient(api.app)

    calentamiento = cliente.post("/v1/pd", json=SOLICITUD)
    assert calentamiento.status_code == 200
    assert isinstance(calentamiento.json()["inferenciaMs"], (int, float))
    assert calentamiento.json()["inferenciaMs"] >= 0

    tiempos = [cliente.post("/v1/pd", json=SOLICITUD).json()["inferenciaMs"] for _ in range(50)]
    medir = _cargar_medir_latencia()
    p50 = medir.percentil(tiempos, 50)
    p95 = medir.percentil(tiempos, 95)

    assert p50 >= 0
    assert p95 < 300, f"p95 de inferenciaMs excede ASR-01 (300 ms): {p95} ms"


def test_medir_latencia_calcula_percentiles_exactos():
    medir = _cargar_medir_latencia()
    muestra = [float(i) for i in range(1, 101)]
    assert medir.percentil(muestra, 50) == 51.0
    assert medir.percentil(muestra, 95) == 95.0
    assert medir.percentil(muestra, 99) == 99.0
    assert math.isnan(medir.percentil([], 95))
