"""Pruebas de scripts/sad_word.py con un documento mínimo que imita el formato del SAD (el original no está en Git)."""
import struct
import sys
import zlib
from pathlib import Path

import pytest

docx = pytest.importorskip("docx", reason="python-docx solo hace falta para editar el Word del SAD")
from docx.oxml.ns import qn  # noqa: E402

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import sad_word as W  # noqa: E402


def png(ruta, ancho, alto):
    parte = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    ruta.write_bytes(b"\x89PNG\r\n\x1a\n" + parte(b"IHDR", struct.pack(">IIBBBBB", ancho, alto, 8, 0, 0, 0, 0))
                     + parte(b"IDAT", zlib.compress(b"".join(b"\0" + b"\xff" * ancho for _ in range(alto)))) + parte(b"IEND", b""))
    return ruta


@pytest.fixture
def sad(tmp_path):
    d = docx.Document()

    def parrafo(*tramos):
        p = d.add_paragraph()
        p.paragraph_format.space_before = 0
        for i, t in enumerate(tramos):
            p.add_run(t).bold = True if i == 1 else None
        return p
    parrafo("3. OBJETIVOS Y RESTRICCIONES")
    parrafo("1.1. Propósito")
    parrafo("CU-01: Solicitud y Captación")
    parrafo("Este Documento de Arquitectura de Software describe el sistema.")
    parrafo("• ", "Consentimiento LOPDP previo:", " se exige antes.")
    parrafo("Tabla 2.1.", " Componentes")
    parrafo("Figura 4.0.", " Vista general")
    d.add_paragraph().add_run().add_picture(str(png(tmp_path / "vieja.png", 40, 20)))
    t = d.add_table(rows=3, cols=2)
    for i, fila in enumerate([("Componente Principal", "Función"), ("API", "a"), ("Base", "b")]):
        for c, texto in zip(t.rows[i].cells, fila):
            c.text = texto
    parrafo("Ruta /api/", "v1/cr\u200beditos", " y otra vez /api/v1/creditos")
    ruta = tmp_path / "original.docx"
    d.save(ruta)
    return W.Documento(str(ruta))


def buscar(sad, inicio):
    return next(p for p in sad.parrafos() if sad.texto(p).startswith(inicio))


def test_reemplaza_aunque_el_texto_este_partido_en_tramos(sad):
    sad.rep("/api/v1/creditos", "/api/v1/operaciones", n=2)
    p = buscar(sad, "Ruta")
    assert sad.texto(p).replace("\u200b", "") == "Ruta /api/v1/operaciones y otra vez /api/v1/operaciones"
    assert sad.cambios == 2


def test_un_reemplazo_que_no_encuentra_su_texto_detiene_el_proceso(sad):
    with pytest.raises(SystemExit, match="se esperaban 1 apariciones y hay 0"):
        sad.rep("no está", "x")
    with pytest.raises(SystemExit, match="se esperaban 1 apariciones y hay 2"):
        sad.rep("/api/v1/creditos", "x")


def test_sin_un_parrafo_de_referencia_no_se_edita(tmp_path):
    d = docx.Document()
    d.add_paragraph("otro documento")
    d.save(tmp_path / "otro.docx")
    with pytest.raises(SystemExit, match="No está el párrafo"):
        W.Documento(str(tmp_path / "otro.docx"))


def test_los_clones_conservan_el_formato_de_la_plantilla(sad):
    ancla = buscar(sad, "Este Documento")
    sad.despues(ancla, sad.h1("4. NUEVO"), sad.h2("4.1."), sad.h3("CU-09"), sad.p("Cuerpo"), sad.vineta("Título", "texto"), sad.pie_tabla("Tabla 9."))
    textos = [sad.texto(e) for e in sad.cuerpo if e.tag == qn("w:p")]
    i = textos.index("4. NUEVO")
    assert textos[i:i + 6] == ["4. NUEVO", "4.1.", "CU-09", "Cuerpo", "• Título: texto", "Tabla 9."]
    negrita = [r.find(qn("w:rPr") + "/" + qn("w:b")) is not None for r in buscar(sad, "• Título").iter(qn("w:r"))]
    assert negrita == [False, True, False]


def test_formato_de_vineta_separa_titulo_y_texto(sad):
    p = sad.p("• Cifrado: en reposo")
    sad.antes(buscar(sad, "Ruta"), p)
    sad.formato_vineta(p)
    assert [t.text for t in p.iter(qn("w:t"))] == ["• ", "Cifrado: ", "en reposo"]
    q = sad.p("Sin título")
    sad.formato_vineta(q)
    assert sad.texto(q) == "Sin título"


def test_poner_y_mantener_con_el_siguiente(sad):
    p = buscar(sad, "Tabla 2.1.")
    sad.poner(p, "Tabla 2.1. Otro título")
    assert sad.texto(p) == "Tabla 2.1. Otro título"
    sad.junto_al_siguiente(p)
    sad.junto_al_siguiente(p)
    assert len(p.findall(qn("w:pPr") + "/" + qn("w:keepNext"))) == 1


def test_tabla_nueva_y_fila_agregada(sad):
    t = sad.tabla(["A", "B", "C"], [["1", "2", "3"], ["4", "5", "6"], ["7", "8", "9"]], [3000, 3000, 3360])
    filas = [[sad.texto(c) for c in f.findall(qn("w:tc"))] for f in t.findall(qn("w:tr"))]
    assert filas == [["A", "B", "C"], ["1", "2", "3"], ["4", "5", "6"], ["7", "8", "9"]]
    assert [g.get(qn("w:w")) for g in t.find(qn("w:tblGrid"))] == ["3000", "3000", "3360"]
    sad.agregar_fila(t, ["10", "11", "12"])
    assert sad.texto(t.findall(qn("w:tr"))[-1]) == "101112"
    with pytest.raises(AssertionError):
        sad.tabla(["A"], [["1"]], [100])


def test_figura_y_guardado_quitan_la_imagen_que_ya_no_se_usa(sad, tmp_path):
    nueva = png(tmp_path / "nueva.png", 3400, 1000)
    vieja = next(p for p in sad.parrafos() if any(x.tag.endswith("}blip") for x in p.iter()))
    sad.imagen(vieja, nueva, "Vista general corregida")
    tabla = next(e for e in sad.cuerpo if e.tag == qn("w:tbl"))
    sad.despues(tabla, *sad.figura("4.9", "Otra", nueva))
    salida = tmp_path / "nuevo.docx"
    assert sad.guardar(str(salida)) == 1
    d = docx.Document(str(salida))
    assert [r.target_ref for r in d.part.rels.values() if r.reltype.endswith("/image")] and len(d.inline_shapes) == 2
    for s in d.inline_shapes:
        assert s.width <= W.ANCHO_MAX and s.width / s.height == pytest.approx(3.4, rel=0.01)
        assert s._inline.docPr.get("descr") in ("Vista general corregida", "Figura 4.9. Otra")
    pie = next(p for p in d.paragraphs if p.text.startswith("Figura 4.9."))
    assert pie._p.find(qn("w:pPr") + "/" + qn("w:spacing")).get(qn("w:before")) == "160"
