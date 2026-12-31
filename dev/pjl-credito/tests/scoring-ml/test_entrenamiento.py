"""Pruebas del entrenamiento, la validación y la calibración con una cartera artificial en un .xlsx temporal.

No se usa ningún dato de la cooperativa: las filas salen de entrenar.generar_sintetico.
"""
import json
import random
import sys

import numpy as np
import openpyxl
import pytest

from entrenamiento import calibrar as C
from entrenamiento import entrenar as E
from entrenamiento import validar as VAL
from pjl_scoring import variables as V
from pjl_scoring.modelo import huella

CABECERA = ["Nro Prestamo", "Saldo", VAL.COLUMNA_GRUPO, *E.COLUMNAS.values()]
FILAS = 4000


def fila(numero, x, malo, r, **cambios):
    datos = {
        "Nro Prestamo": f"{numero}-1", "Saldo": 0, VAL.COLUMNA_GRUPO: f"g{numero}",
        "Estado Civil": x["estado_civil"], "Edad": x["edad"], "Provincia": x["provincia"], "Producto": "", "Tipo": f"CARTERA {x['segmento']}",
        "Monto Otorgado": x["monto"], "Estado Operación": r.choice(["COBRO LEGAL", "CANCELACION"]) if malo else "CANCELACION",
        "Plazo": round(x["plazo_meses"] * 30.4), "Monto Cuota": x["cuota"], "Dias Vencidos Max": 120 if malo else r.randint(0, 60),
        "Tipo Garantia": x["garantia"], "Relación Dependencia": x["dependencia"],
    }
    datos.update(cambios)
    return [datos[c] for c in CABECERA]


def guardar(ruta, filas):
    libro = openpyxl.Workbook()
    for f in filas:
        libro.active.append(f)
    libro.save(ruta)
    return str(ruta)


@pytest.fixture(scope="module")
def consolidado(tmp_path_factory):
    """Dos series de 2000 operaciones y, al final, una fila de cada motivo de descarte."""
    r = random.Random(11)
    X, _, _ = E.generar_sintetico(FILAS, 11)
    filas = [CABECERA]
    for i, x in enumerate(X):
        # Relación más marcada que la del GLM, para que el modelo tenga algo que aprender con pocas filas
        z = -2.2 + 1.6 * (x["estado_civil"] == "SOLTERO") + 0.03 * (x["plazo_meses"] - 30) - 0.04 * (x["edad"] - 45)
        filas.append(fila((1 + i % 2) * 10**6 + i, x, r.random() < 1 / (1 + np.exp(-z)), r))
    x = X[0]
    filas += [
        fila(1_900_001, x, False, r, **{"Estado Operación": "APROBADO LEGAL"}),
        fila(1_900_002, x, False, r, **{"Edad": 17}),
        fila(1_900_003, x, False, r, **{"Monto Otorgado": 0}),
        fila(1_900_004, x, False, r, **{"Estado Operación": "NORMAL", "Saldo": x["monto"]}),
        filas[1][:0] + ["1900005-1"] + filas[1][1:],
        [None] * len(CABECERA),
    ]
    return guardar(tmp_path_factory.mktemp("excel") / "consolidado.xlsx", filas)


def test_leer_consolidado_cuenta_los_descartes(consolidado):
    X, y, descartes = E.leer_consolidado(consolidado)
    # Esta lectura no mira la madurez ni los duplicados: esas dos filas entran
    assert len(X) == len(y) == FILAS + 2
    assert descartes == {"sin_historial": 2, "edad_fuera_de_rango": 1, "datos_invalidos": 1}
    assert 0 < sum(y) < len(y)


def test_leer_consolidado_rechaza_un_libro_incompleto(tmp_path):
    with pytest.raises(SystemExit, match="faltan columnas"):
        E.leer_consolidado(guardar(tmp_path / "malo.xlsx", [["Edad"], [30]]))


def test_leer_consolidado_descarta_numeros_ilegibles(tmp_path):
    r, x = random.Random(1), E.generar_sintetico(1, 1)[0][0]
    ruta = guardar(tmp_path / "t.xlsx", [CABECERA, fila(1_000_001, x, True, r), fila(1_000_002, x, False, r, **{"Edad": "treinta"})])
    X, y, descartes = E.leer_consolidado(ruta)
    assert (len(X), y, descartes["datos_invalidos"]) == (1, [1], 1)


def test_la_validacion_excluye_lo_que_no_puede_juzgar(consolidado):
    X, y, series, grupos, fuera = VAL.leer(consolidado)
    assert len(X) == len(y) == len(series) == len(grupos) == FILAS
    assert fuera == {"sin_historial_de_pago": 1, "datos_invalidos": 2, "vigente_sin_madurar": 1, "duplicada_salvo_numero": 1}
    assert set(series[:, 0]) == {1, 2}


@pytest.mark.parametrize("columna", ["Teléfono 2", "Celular", "Correo Electrónico", "E-mail", "Cédula", "Nro. Identificación", "RUC",
                                     "Nombre del Socio", "NOMBRES", "Apellidos", "Dirección domicilio"])
def test_la_validacion_rechaza_columnas_de_contacto_o_identidad(tmp_path, columna):
    r, x = random.Random(1), E.generar_sintetico(1, 1)[0][0]
    ruta = guardar(tmp_path / "t.xlsx", [CABECERA + [columna], fila(1_000_001, x, True, r) + ["VALOR-RESERVADO"]])
    for leer in (VAL.leer, E.leer_consolidado):
        with pytest.raises(SystemExit) as e:
            leer(ruta)
        assert columna in str(e.value) and "VALOR-RESERVADO" not in str(e.value)


def test_el_grupo_de_socio_es_un_codigo_y_no_un_dato_personal(tmp_path):
    r, x = random.Random(1), E.generar_sintetico(1, 1)[0][0]
    for valor in ("1712345678", "alguien@ejemplo.test"):
        ruta = guardar(tmp_path / "t.xlsx", [CABECERA, fila(1_000_001, x, True, r, **{VAL.COLUMNA_GRUPO: valor})])
        with pytest.raises(SystemExit) as e:
            VAL.leer(ruta)
        assert valor not in str(e.value)


def test_sin_grupo_de_socio_cada_operacion_va_sola_y_no_hay_candidato_apto(tmp_path):
    r, x = random.Random(1), E.generar_sintetico(1, 1)[0][0]
    i = CABECERA.index(VAL.COLUMNA_GRUPO)
    filas = [CABECERA] + [fila(1_000_000 + n, x | {"edad": 30 + n}, True, r, **{VAL.COLUMNA_GRUPO: "g1"}) for n in range(3)]
    assert len(set(VAL.leer(guardar(tmp_path / "con.xlsx", filas))[3])) == 1
    sin = VAL.leer(guardar(tmp_path / "sin.xlsx", [f[:i] + f[i + 1:] for f in filas]))
    assert len(set(sin[3])) == 3
    filas[2][i] = None
    with pytest.raises(SystemExit, match="sin «Grupo Socio»"):
        VAL.leer(guardar(tmp_path / "vacia.xlsx", filas))


def test_meses_transcurridos_de_una_tabla_francesa():
    i, n, monto = 0.15 / 12, 24, 1000.0
    cuota = monto * i / (1 - (1 + i) ** -n)
    saldo = monto
    for _ in range(9):
        saldo -= cuota - saldo * i
    assert VAL.meses_transcurridos(saldo, monto, n) == pytest.approx(9)
    assert VAL.meses_transcurridos(0, monto, n) == pytest.approx(n)
    assert VAL.meses_transcurridos(monto, monto, n) == pytest.approx(0)


def test_entrenar_desde_el_excel_nunca_habilita_el_modelo(consolidado, tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(sys, "argv", ["entrenar", "--excel", consolidado, "--salida", str(tmp_path / "m")])
    E.main()
    meta = json.loads((tmp_path / "m" / E.ARCHIVO_METADATOS).read_text(encoding="utf-8"))
    assert meta["apto_produccion"] is False and "-real-" in meta["version"]
    assert meta["operaciones"] == FILAS + 2 and sum(s["n"] for s in meta["por_segmento"].values()) == FILAS + 2
    assert (tmp_path / "m" / E.ARCHIVO_MODELO).exists()
    assert json.loads(capsys.readouterr().out)["auc"] == meta["metricas_validacion"]["auc"]


def test_entrenar_exige_las_dos_clases(tmp_path, monkeypatch):
    r, x = random.Random(1), E.generar_sintetico(1, 1)[0][0]
    ruta = guardar(tmp_path / "t.xlsx", [CABECERA] + [fila(1_000_000 + i, x, False, r) for i in range(5)])
    monkeypatch.setattr(sys, "argv", ["entrenar", "--excel", ruta, "--salida", str(tmp_path / "m")])
    with pytest.raises(SystemExit, match="no tiene impagos"):
        E.main()
    assert not (tmp_path / "m").exists()


def test_validar_publica_solo_agregados_y_un_candidato(consolidado, tmp_path, monkeypatch):
    monkeypatch.setattr(sys, "argv", ["validar", "--excel", consolidado, "--salida", str(tmp_path)])
    VAL.main()
    texto = (tmp_path / "validacion.json").read_text(encoding="utf-8")
    informe = json.loads(texto)
    meta = json.loads((tmp_path / VAL.ARCHIVO_METADATOS).read_text(encoding="utf-8"))
    assert set(informe["resultados"]) == {"sin_cuota", "con_cuota", "sin_cuota_ni_garantia", "sin_edad_ni_estado_civil",
                                          "glm_v15_original", "glm_v15_recalibrado", "regresion_logistica"}
    assert informe["apto"] == all(informe["cumple"].values()) and informe["separacion"]["por_socio"] is True
    assert informe["separacion"]["prueba"] == 800
    assert informe["resultados"]["sin_cuota"]["roc_auc"] > 0.6           # aprendió la relación sembrada
    assert meta["estado"] == "CANDIDATO" and meta["apto_produccion"] is False
    assert meta["criterios_cumplidos"] == informe["cumple"] and meta["acta_aprobacion"] is None
    assert meta["sha256_modelo"] == huella((tmp_path / VAL.ARCHIVO_MODELO).read_bytes())  # la del archivo que se guardó
    assert not any(c.startswith("cuota") for c in meta["variables"])
    assert "Teléfono" not in texto and "Nro Prestamo" not in texto and "@" not in texto


def test_los_calibradores_corrigen_una_pd_inflada():
    r = np.random.default_rng(5)
    z = r.normal(-2, 1, 6000)
    y = (r.random(6000) < VAL.sigmoide(z)).astype(int)
    inflada = z + 1.5
    assert abs(VAL.sigmoide(inflada).mean() - y.mean()) > 0.1
    for nombre, ajuste in C.METODOS.items():
        p = ajuste(inflada, y)(inflada)
        assert p.mean() == pytest.approx(y.mean(), abs=0.005), nombre
        assert ((p > 0) & (p < 1)).all()


def test_los_tramos_no_comparten_socios_ni_invierten_el_tiempo():
    series = np.array([(1, i) for i in range(200)] + [(2, i) for i in range(30)])
    grupos = np.arange(230)
    grupos[5], grupos[130] = 195, 195                                     # el mismo socio en los tres tramos
    ent, cal, pru = C.tramos(series, grupos, (0.6, 0.8, 1.0))
    assert (ent.sum(), cal.sum(), pru.sum()) == (119 + 30, 39, 40)        # la serie corta solo entrena
    assert pru[195] and not cal[130] and not ent[5]
    assert series[ent & (series[:, 0] == 1), 1].max() < series[cal, 1].min() <= series[cal, 1].max() < series[pru, 1].min()


def test_el_estudio_de_calibracion_no_cambia_los_criterios(consolidado, tmp_path, monkeypatch):
    salida = tmp_path / "calibracion.json"
    monkeypatch.setattr(sys, "argv", ["calibrar", "--excel", consolidado, "--salida", str(salida)])
    C.main()
    r = json.loads(salida.read_text(encoding="utf-8"))
    assert r["criterios"] == json.loads(json.dumps(VAL.CRITERIOS))
    assert set(r["ventanas"]) == {"previa", "final"}
    for v in r["ventanas"].values():
        assert v["metodo_elegido"] == min(v["logloss_calibracion_cv"], key=v["logloss_calibracion_cv"].get)
        assert set(C.METODOS) | {"sin_recalibrar", "glm_v15"} <= set(v["prueba"])
    assert r["cumple_en_todas"] == all(all(v["prueba"][v["metodo_elegido"]]["cumple"].values()) for v in r["ventanas"].values())


def test_el_vector_no_contiene_datos_personales():
    assert not [v for v in V.NOMBRES if any(p in v.lower() for p in ("nombre", "cedula", "correo", "telefono", "direccion"))]
