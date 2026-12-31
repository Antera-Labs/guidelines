"""Pruebas de scripts/verificar_consentimientos.py con filas sintéticas."""
import csv
import hashlib
import importlib.util
from pathlib import Path

import pytest

RUTA = Path(__file__).resolve().parents[2] / "scripts" / "verificar_consentimientos.py"
spec = importlib.util.spec_from_file_location("verificar_consentimientos", RUTA)
VC = importlib.util.module_from_spec(spec)
spec.loader.exec_module(VC)
CEDULA = "1100000007"


def fila(n, **cambios):
    f = {"ID_CONSENTIMIENTO": str(n), "CEDULA": CEDULA, "VERSION_TEXTO": "2026.2", "HUELLA_TEXTO": "c" * 64,
         "FIRMADO_EN": f"2027-01-0{n}T10:00:00.123Z", "CANAL": "MOVIL"}
    f["FIRMA_HASH"] = hashlib.sha256("|".join(f[c] for c in ("CEDULA", "VERSION_TEXTO", "HUELLA_TEXTO", "FIRMADO_EN", "CANAL")).encode()).hexdigest()
    return f | cambios


def exportar(ruta, filas, separador=","):
    with ruta.open("w", newline="", encoding="utf-8-sig") as a:
        w = csv.DictWriter(a, fieldnames=list(fila(1)), delimiter=separador)
        w.writeheader()
        w.writerows(filas)
    return str(ruta)


@pytest.mark.parametrize("separador", [",", ";"])
def test_recalcula_todas_las_huellas(tmp_path, capsys, separador):
    ruta = exportar(tmp_path / "c.csv", [fila(1), fila(2, CANAL="MOVIL"), fila(3, FIRMADO_EN="", HUELLA_TEXTO="")], separador)
    assert VC.main([ruta]) == 0
    salida = capsys.readouterr().out
    assert "2 correctas" in salida and "1 anteriores" in salida and CEDULA not in salida


@pytest.mark.parametrize("campo,valor", [("CANAL", "AGENCIA"), ("VERSION_TEXTO", "2026.1"), ("CEDULA", "1100000015"), ("FIRMA_HASH", "0" * 64)])
def test_detecta_una_fila_que_no_corresponde_a_su_firma(tmp_path, capsys, campo, valor):
    assert VC.main([exportar(tmp_path / "c.csv", [fila(1), fila(2, **{campo: valor})])]) == 1
    salida = capsys.readouterr().out
    assert "2" in salida and CEDULA not in salida


def test_una_fila_a_medias_no_pasa_por_anterior(tmp_path):
    assert VC.main([exportar(tmp_path / "c.csv", [fila(1, FIRMADO_EN="")])]) == 1


def test_un_archivo_sin_columnas_o_vacio_no_se_da_por_bueno(tmp_path, capsys):
    malo = tmp_path / "m.csv"
    malo.write_text("CEDULA,OTRA\n1100000007,x\n", encoding="utf-8")
    assert VC.main([str(malo)]) == 2 and "FIRMA_HASH" in capsys.readouterr().err
    assert VC.main([exportar(tmp_path / "v.csv", [])]) == 2
