"""Edición del Word del SAD con python-docx: reemplazos verificados y clones del formato institucional.

Cada reemplazo comprueba cuántas veces aparece el texto original. Si no coincide, se detiene: así un cambio no se pierde
en silencio cuando el original es otro. Lo usa generar_sad_v2_2_0.py.
"""
import copy
import struct
from pathlib import Path

import docx
from docx.oxml.ns import qn

EMU = 914400
ANCHO_MAX, ALTO_MAX = int(6.5 * EMU), int(8.1 * EMU)
CERO = '​'            # las tablas 7.x llevan espacios de ancho cero para partir las rutas
AZUL = '1f4e78'


class Documento:
    def __init__(self, original: str):
        self.doc = docx.Document(original)
        self.cuerpo = self.doc.element.body
        self.B = list(self.cuerpo)          # índices del original: no cambian al insertar
        self.cambios = 0
        self._id = 9000
        self._plantillas()

    # ------------------------------------------------------------ texto
    @staticmethod
    def texto(el) -> str:
        return ''.join(t.text or '' for t in el.iter(qn('w:t')))

    def parrafos(self, ambito=None):
        return list((self.cuerpo if ambito is None else ambito).iter(qn('w:p')))

    @staticmethod
    def _mapa(p):
        """(texto sin espacios de ancho cero, [(nodo w:t, posición)])."""
        letras, mapa = [], []
        for t in p.iter(qn('w:t')):
            for i, c in enumerate(t.text or ''):
                if c != CERO:
                    letras.append(c)
                    mapa.append((t, i))
        return ''.join(letras), mapa

    def rep(self, viejo: str, nuevo: str, n: int = 1, ambito=None):
        """Reemplaza `viejo` por `nuevo` conservando el formato del primer carácter. Exige exactamente `n` apariciones."""
        hechos = 0
        for p in self.parrafos(ambito):
            desde = 0
            while True:
                texto, mapa = self._mapa(p)
                k = texto.find(viejo, desde)
                if k < 0:
                    break
                quitar = {}
                for t, i in mapa[k:k + len(viejo)]:
                    quitar.setdefault(id(t), (t, set()))[1].add(i)
                primero, pos = mapa[k]
                for t, idx in quitar.values():
                    s = t.text
                    if t is primero:
                        t.text = s[:pos] + nuevo + ''.join(c for j, c in enumerate(s) if j > pos and j not in idx)
                    else:
                        t.text = ''.join(c for j, c in enumerate(s) if j not in idx)
                    t.set(qn('xml:space'), 'preserve')
                desde = k + len(nuevo)
                hechos += 1
        if hechos != n:
            raise SystemExit(f'«{viejo[:90]}»: se esperaban {n} apariciones y hay {hechos}')
        self.cambios += hechos

    def poner(self, p, texto: str):
        """Sustituye todo el texto de un párrafo con el formato de su tramo más largo."""
        nodos = list(p.iter(qn('w:t')))
        base = max(nodos, key=lambda t: len(t.text or ''))
        for t in nodos:
            t.text = texto if t is base else ''
            t.set(qn('xml:space'), 'preserve')
        self.cambios += 1

    def formato_vineta(self, p):
        """Viñetas que el original trae enteras en un solo formato: título en negrita y texto normal, como sus vecinas."""
        texto = self.texto(p)
        bullet, resto = ('• ', texto[2:]) if texto.startswith('• ') else ('', texto)
        titulo, sep, cola = resto.partition(': ')
        if not sep or len(titulo) > 90:
            titulo, cola = '', resto
        runs = [r for r in self.fmt_vineta.iter(qn('w:r')) if r.find(qn('w:t')) is not None]
        for r in list(p.iter(qn('w:r'))):
            r.getparent().remove(r)
        for base, t in zip(runs, (bullet, titulo + sep if titulo else '', cola)):
            if t:
                r = copy.deepcopy(base)
                r.find(qn('w:t')).text = t
                r.find(qn('w:t')).set(qn('xml:space'), 'preserve')
                p.append(r)

    @staticmethod
    def junto_al_siguiente(p):
        pr = p.find(qn('w:pPr'))
        if pr.find(qn('w:keepNext')) is None:
            k = pr.makeelement(qn('w:keepNext'), {qn('w:val'): '1'})
            estilo = pr.find(qn('w:pStyle'))
            pr.insert(0 if estilo is None else 1, k)

    # ------------------------------------------------------------ plantillas del formato original
    def _buscar(self, inicio: str):
        for e in self.B:
            if e.tag == qn('w:p') and self.texto(e).startswith(inicio):
                return e
        raise SystemExit(f'No está el párrafo «{inicio}»')

    def _plantillas(self):
        self.fmt_h1 = self._buscar('3. OBJETIVOS Y RESTRICCIONES')
        self.fmt_h2 = self._buscar('1.1. Propósito')
        self.fmt_h3 = self._buscar('CU-01: Solicitud y Captación')
        self.fmt_cuerpo = self._buscar('Este Documento de Arquitectura de Software')
        self.fmt_vineta = self._buscar('• Consentimiento LOPDP previo')
        self.fmt_pie_tabla = self._buscar('Tabla 2.1.')
        self.fmt_pie_figura = self._buscar('Figura 4.0.')
        self.fmt_imagen = self.B[self.B.index(self.fmt_pie_figura) + 1]
        self.fmt_tabla = next(e for e in self.B if e.tag == qn('w:tbl') and self.texto(e).startswith('Componente Principal'))
        # copias: los originales pueden cambiar después
        for k in ('fmt_h1', 'fmt_h2', 'fmt_h3', 'fmt_cuerpo', 'fmt_vineta', 'fmt_pie_tabla', 'fmt_pie_figura', 'fmt_imagen', 'fmt_tabla'):
            setattr(self, k, self._limpio(getattr(self, k)))

    @staticmethod
    def _limpio(el):
        c = copy.deepcopy(el)
        for m in list(c.iter(qn('w:bookmarkStart'), qn('w:bookmarkEnd'))):
            m.getparent().remove(m)
        for x in c.iter():
            for a in list(x.attrib):
                if a.endswith('}paraId') or a.endswith('}textId'):
                    del x.attrib[a]
        return c

    def _parrafo(self, plantilla, *tramos):
        """Clona la plantilla y reparte los textos en sus primeros tramos con texto."""
        p = copy.deepcopy(plantilla)
        runs = [r for r in p.iter(qn('w:r')) if r.find(qn('w:t')) is not None]
        for i, r in enumerate(runs):
            if i >= len(tramos):
                r.getparent().remove(r)
                continue
            t = r.find(qn('w:t'))
            t.text = tramos[i]
            t.set(qn('xml:space'), 'preserve')
        return p

    def h1(self, t): return self._parrafo(self.fmt_h1, t)
    def h2(self, t): return self._parrafo(self.fmt_h2, t)
    def h3(self, t): return self._parrafo(self.fmt_h3, t)
    def p(self, t): return self._parrafo(self.fmt_cuerpo, t)
    def vineta(self, titulo, t): return self._parrafo(self.fmt_vineta, '• ', titulo + ':', ' ' + t)
    def pie_tabla(self, t): return self._parrafo(self.fmt_pie_tabla, t)

    def tabla(self, cabecera, filas, anchos):
        assert sum(anchos) == 9360, (sum(anchos), cabecera)
        tbl = copy.deepcopy(self.fmt_tabla)
        trs = tbl.findall(qn('w:tr'))
        cab, claras = trs[0], (trs[1], trs[2])
        for tr in trs:
            tbl.remove(tr)
        grid = tbl.find(qn('w:tblGrid'))
        for g in list(grid):
            grid.remove(g)
        for a in anchos:
            grid.append(grid.makeelement(qn('w:gridCol'), {qn('w:w'): str(a)}))
        for i, fila in enumerate([cabecera] + filas):
            assert len(fila) == len(anchos), fila
            tbl.append(self._fila(cab if i == 0 else claras[(i - 1) % 2], fila, anchos))
        return tbl

    def _fila(self, plantilla, textos, anchos=None):
        tr = self._limpio(plantilla)
        tcs = tr.findall(qn('w:tc'))
        for tc in tcs[1:]:
            tr.remove(tc)
        resto = tcs[1] if len(tcs) > 1 else tcs[0]
        for i, texto in enumerate(textos):
            tc = tcs[0] if i == 0 else copy.deepcopy(resto)
            if i:
                tr.append(tc)
            self._celda(tc, texto)
            if anchos:
                pr = tc.find(qn('w:tcPr'))
                w = pr.find(qn('w:tcW'))
                if w is None:
                    w = pr.makeelement(qn('w:tcW'), {})
                    pr.insert(0, w)
                w.set(qn('w:w'), str(anchos[i]))
                w.set(qn('w:type'), 'dxa')
        return tr

    @staticmethod
    def _celda(tc, texto):
        ps = tc.findall(qn('w:p'))
        for x in ps[1:]:
            tc.remove(x)
        nodos = list(ps[0].iter(qn('w:t')))
        for i, t in enumerate(nodos):
            t.text = texto if i == 0 else ''
            t.set(qn('xml:space'), 'preserve')
        for br in list(ps[0].iter(qn('w:br'))):
            br.getparent().remove(br)

    def agregar_fila(self, tbl, textos):
        """Añade una fila al final con el formato de la penúltima, para mantener la alternancia de color."""
        trs = tbl.findall(qn('w:tr'))
        base = trs[-2] if len(trs) > 2 else trs[-1]
        tr = self._limpio(base)
        tcs = tr.findall(qn('w:tc'))
        assert len(tcs) == len(textos), (len(tcs), textos)
        for tc, texto in zip(tcs, textos):
            self._celda(tc, texto)
        trs[-1].addnext(tr)
        self.cambios += 1

    def despues(self, ancla, *elementos):
        for e in elementos:
            ancla.addnext(e)
            ancla = e
        self.cambios += len(elementos)
        return ancla

    def antes(self, ancla, *elementos):
        for e in elementos:
            ancla.addprevious(e)
        self.cambios += len(elementos)

    # ------------------------------------------------------------ figuras
    @staticmethod
    def _medidas(png: Path):
        with png.open('rb') as f:
            cab = f.read(24)
        ancho, alto = struct.unpack('>II', cab[16:24])
        escala = min(ANCHO_MAX / ancho, ALTO_MAX / alto, EMU / 170)      # las figuras salen a 170 ppp: no se amplían
        return int(ancho * escala), int(alto * escala)

    def imagen(self, p, png: Path, descripcion: str):
        """Cambia la imagen de un párrafo por otra, con tamaño proporcional dentro de los márgenes y texto alternativo."""
        rid, _ = self.doc.part.get_or_add_image(str(png))
        cx, cy = self._medidas(png)
        blips = [x for x in p.iter() if x.tag.endswith('}blip')]
        assert len(blips) == 1, (png, len(blips))
        blips[0].set(qn('r:embed'), rid)
        for x in p.iter():
            if x.tag in (qn('wp:extent'), qn('a:ext')) and x.get('cx'):
                x.set('cx', str(cx))
                x.set('cy', str(cy))
            elif x.tag == qn('a:srcRect'):
                for lado in ('l', 't', 'r', 'b'):
                    x.set(lado, '0')
            elif x.tag == qn('wp:docPr'):
                x.set('name', png.name)
                x.set('descr', descripcion)
            elif x.tag == qn('pic:cNvPr'):
                x.set('name', png.name)
        self.cambios += 1

    def figura(self, numero: str, titulo: str, png: Path):
        pie = self._parrafo(self.fmt_pie_figura, f'Figura {numero}.', ' ' + titulo)
        img = copy.deepcopy(self.fmt_imagen)
        self._id += 1
        for x in img.iter(qn('wp:docPr')):
            x.set('id', str(self._id))
        self.imagen(img, png, f'Figura {numero}. {titulo}')
        return pie, img

    # ------------------------------------------------------------ cierre
    def guardar(self, salida: str) -> int:
        """Separa los párrafos que siguen a una tabla, quita las imágenes que ya nadie usa y guarda."""
        originales = set(map(id, self.B))
        for e in self.cuerpo:
            previo = e.getprevious()
            if e.tag == qn('w:p') and id(e) not in originales and previo is not None and previo.tag == qn('w:tbl'):
                e.find(qn('w:pPr') + '/' + qn('w:spacing')).set(qn('w:before'), '160')
        usados = {x.get(qn('r:embed')) for x in self.cuerpo.iter() if x.tag.endswith('}blip')}
        rels = self.doc.part.rels
        sobran = [k for k, r in rels.items() if r.reltype.endswith('/image') and k not in usados]
        for k in sobran:
            rels.pop(k)
        self.doc.save(salida)
        return len(sobran)
