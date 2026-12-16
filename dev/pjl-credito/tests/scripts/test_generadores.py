"""Pruebas de los generadores de scripts/ y del cálculo de conformidad.

Los que escriben archivos versionados se ejecutan con --verificar (deben coincidir con el repositorio) y, para comprobar que
detectan una diferencia, sobre una copia temporal. Nada de lo que hay en el repositorio se modifica.
"""
import csv
import importlib.util
import json
import re
import runpy
import shutil
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

import pytest

RAIZ = Path(__file__).resolve().parents[2]
SCRIPTS = RAIZ / "scripts"
CONFORMIDAD = RAIZ / "docs/compliance/calcular_conformidad.py"


def ejecutar(ruta, *args, monkeypatch):
    """Ejecuta un script como programa y devuelve su código de salida (0 si termina sin SystemExit)."""
    monkeypatch.setattr(sys, "argv", [str(ruta), *args])
    monkeypatch.setattr(sys.stdout, "reconfigure", lambda **_: None, raising=False)
    try:
        runpy.run_path(str(ruta), run_name="__main__")
    except SystemExit as e:
        return e.code or 0
    return 0


def modulo(ruta):
    spec = importlib.util.spec_from_file_location(ruta.stem, ruta)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def copia(tmp_path, *rutas):
    """Copia parcial del producto con la misma profundidad (dev/pjl-credito), para los generadores que leen docs/ de la raíz."""
    destino = tmp_path / "dev" / "pjl-credito"
    for r in rutas:
        origen = RAIZ / r
        (destino / r).parent.mkdir(parents=True, exist_ok=True)
        shutil.copytree(origen, destino / r) if origen.is_dir() else shutil.copyfile(origen, destino / r)
    return destino


# ------------------------------------------------------------------ contratos, BPMN y diagramas
@pytest.mark.parametrize("script", ["generar_contratos.py", "generar_bpmn.py", "generar_diagramas_sad.py"])
def test_lo_generado_coincide_con_el_repositorio(script, monkeypatch, capsys):
    assert ejecutar(SCRIPTS / script, "--verificar", monkeypatch=monkeypatch) == 0, capsys.readouterr().out


def test_contratos_detecta_una_edicion_manual_y_la_corrige(tmp_path, monkeypatch, capsys):
    raiz = copia(tmp_path, "scripts/generar_contratos.py", "docs/openapi-v1.yaml", "shared/contracts/src/index.ts", "iac/api-manager/kong.yaml",
                 "web-trx/src/app/nucleo/contratos.ts", "app-socio/src/contratos.ts")
    script, yaml = raiz / "scripts/generar_contratos.py", raiz / "docs/openapi-v1.yaml"
    original = yaml.read_text(encoding="utf-8")
    yaml.write_text(original + "# a mano\n", encoding="utf-8", newline="\n")
    assert ejecutar(script, "--verificar", monkeypatch=monkeypatch) == 1
    assert "docs/openapi-v1.yaml" in capsys.readouterr().out
    assert ejecutar(script, monkeypatch=monkeypatch) == 0
    assert yaml.read_text(encoding="utf-8") == original


def test_bpmn_es_xml_valido_y_detecta_diferencias(tmp_path, monkeypatch):
    raiz = copia(tmp_path, "scripts/generar_bpmn.py", "database/02_catalogos.sql")
    script, salida = raiz / "scripts/generar_bpmn.py", raiz / "iac/bpmn/proceso-credito-pjl.bpmn"
    assert "no coincide" in ejecutar(script, "--verificar", monkeypatch=monkeypatch)
    assert ejecutar(script, monkeypatch=monkeypatch) == 0
    assert salida.read_text(encoding="utf-8") == (RAIZ / "iac/bpmn/proceso-credito-pjl.bpmn").read_text(encoding="utf-8")
    ns = {"b": "http://www.omg.org/spec/BPMN/20100524/MODEL"}
    for proceso in ET.parse(salida).getroot().findall("b:process", ns):
        ids = {n.get("id") for n in proceso}
        flujos = proceso.findall("b:sequenceFlow", ns)
        assert flujos and all(f.get("sourceRef") in ids and f.get("targetRef") in ids for f in flujos)


def test_diagramas_detecta_referencias_que_no_existen():
    d = modulo(SCRIPTS / "generar_diagramas_sad.py")
    eps, controladores = d.endpoints(), d.rutas_por_controlador()
    assert d.referencias("bien.puml", "POST /api/v1/solicitudes tb_solicitud_credito PKG_CREDITO.calcular_provisiones", eps, controladores) == []
    malo = d.referencias("mal.puml", "tb_inventada V_INVENTADA GET /api/v1/inventado PKG_CREDITO.inventado", eps, controladores)
    assert len(malo) == 4 and all(e.startswith("mal.puml") for e in malo)


def test_diagramas_escribe_lo_mismo_que_esta_en_el_repositorio(tmp_path, monkeypatch):
    d = modulo(SCRIPTS / "generar_diagramas_sad.py")
    repositorio = d.SALIDA
    monkeypatch.setattr(d, "SALIDA", tmp_path)
    monkeypatch.setattr(sys, "argv", ["generar_diagramas_sad.py"])
    monkeypatch.setattr(sys.stdout, "reconfigure", lambda **_: None, raising=False)
    with pytest.raises(SystemExit) as fin:
        d.main()
    assert fin.value.code == 0
    assert {p.name for p in tmp_path.iterdir()} == set(d.GENERADOS)
    for p in tmp_path.iterdir():
        assert p.read_text(encoding="utf-8") == (repositorio / p.name).read_text(encoding="utf-8")


def test_figuras_de_casos_de_uso_coinciden_con_las_versionadas():
    f = modulo(SCRIPTS / "generar_figuras_cu.py")
    for nombre, hacer in f.FIGURAS.items():
        svg = hacer().replace("-miento", "miento").replace("-tación", "tación")
        ET.fromstring(svg)
        assert svg == (f.SALIDA / f"{nombre}.svg").read_text(encoding="utf-8"), nombre


# ------------------------------------------------------------------ datos de prueba
def cedula_valida(c):
    suma = sum((d * 2 - 9 if d * 2 > 9 else d * 2) if i % 2 == 0 else d for i, d in enumerate(map(int, c[:9])))
    return len(c) == 10 and (10 - suma % 10) % 10 == int(c[9])


def inserciones(sql):
    return Counter(re.findall(r"INSERT INTO (\w+)", sql))


def test_datos_de_prueba_reproducibles_y_coherentes(tmp_path, capsys):
    salidas = []
    for i in (1, 2):
        g = modulo(SCRIPTS / "generar_datos_prueba.py")
        g.SALIDA_SQL, g.SIM = tmp_path / f"{i}.sql", tmp_path / f"sim{i}"
        g.main()
        salidas.append((g.SALIDA_SQL.read_text(encoding="utf-8"),
                        {p.name: p.read_text(encoding="utf-8") for p in sorted(g.SIM.rglob("*.json"))}))
    assert salidas[0] == salidas[1]                                       # misma semilla, mismo resultado
    sql, simulador = salidas[0]
    assert set(simulador) == {"core-bancario.json", "externos.json", "productos.json", "agencias.json", "avisos.json"}
    assert inserciones(sql).keys() == inserciones((RAIZ / "database/05_datos_prueba.sql").read_text(encoding="utf-8")).keys()
    assert "$ANIO" not in sql and "None" not in re.sub(r"'[^']*'", "", sql)
    cedulas = set(re.findall(r'"cedula": "(\d+)"', simulador["core-bancario.json"]))
    assert cedulas and all(map(cedula_valida, cedulas))
    assert "Socio demo" in capsys.readouterr().out


# ------------------------------------------------------------------ cálculo de conformidad
@pytest.fixture
def matriz(tmp_path):
    """Copia de la matriz que se puede alterar: devuelve (filas, guardar)."""
    with open(CONFORMIDAD.with_name("02-matriz-trazabilidad.csv"), encoding="utf-8") as f:
        filas = list(csv.DictReader(f))
    (tmp_path / "evidencias").symlink_to(CONFORMIDAD.parent / "evidencias", target_is_directory=True)

    def guardar():
        ruta = tmp_path / "matriz.csv"
        with open(ruta, "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, filas[0].keys())
            w.writeheader()
            w.writerows(filas)
        return str(ruta)
    return filas, guardar


def test_conformidad_del_repositorio(monkeypatch, capsys):
    assert ejecutar(CONFORMIDAD, monkeypatch=monkeypatch) == 0
    texto = capsys.readouterr().out
    assert ejecutar(CONFORMIDAD, "--json", monkeypatch=monkeypatch) == 0
    r = json.loads(capsys.readouterr().out)
    assert r["total"]["requisitos"] == 103                                # el denominador no se reduce
    assert r["total"]["verificados"] + len(r["no_verificados"]) == 103
    assert len(r["indicadores"]) == 9 and f"{r['total']['estricto']:.1f} %" in texto


@pytest.mark.parametrize("cambio, mensaje", [
    ({"estado_final": "cumplido"}, "estado «cumplido»"),
    ({"clasificacion": "Futuro"}, "clasificación «Futuro»"),
    ({"id": "XXX-01"}, "prefijo sin dominio"),
    ({"estado_final": "verificado", "evidencia": "—"}, "verificado sin evidencia concreta"),
    ({"evidencia": "evidencias/no-existe.log"}, "no existe evidencias/no-existe.log"),
    ({"estado_preparacion": "casi"}, "estado de preparación u operación inválido"),
    ({"estado_final": "bloqueado", "estado_preparacion": "no_aplica"}, "falta la evidencia de preparación"),
    ({"estado_final": "parcial", "estado_operacion": "verificada"}, "operación verificada pero el requisito no"),
])
def test_la_conformidad_rechaza_una_matriz_inconsistente(matriz, cambio, mensaje, monkeypatch):
    filas, guardar = matriz
    filas[0].update(cambio)
    assert mensaje in ejecutar(CONFORMIDAD, "--csv", guardar(), monkeypatch=monkeypatch)


def test_la_conformidad_rechaza_un_id_duplicado(matriz, monkeypatch):
    filas, guardar = matriz
    filas.append(dict(filas[0]))
    assert "id duplicado" in ejecutar(CONFORMIDAD, "--csv", guardar(), monkeypatch=monkeypatch)
