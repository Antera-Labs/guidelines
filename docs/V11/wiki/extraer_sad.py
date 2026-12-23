"""Convierte el SAD en Word en un Markdown base por página de la wiki y extrae sus figuras.

Uso: python -I extraer_sad.py <SAD.docx> <carpeta de páginas> <carpeta de figuras>

Solo usa la biblioteca estándar. El texto sale literal del Word: aquí se decide el
formato (código, listas, enlaces entre secciones), nunca el contenido.
"""
import pathlib
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET
import zipfile

W = '{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
A = '{http://schemas.openxmlformats.org/drawingml/2006/main}'
R = '{http://schemas.openxmlformats.org/officeDocument/2006/relationships}'
COLOR_CODIGO = '1f4e78'  # el Word distingue el código solo por este color

PAGINAS = {
    0: 'Home', 1: '1-introduccion', 2: '2-representacion-arquitectonica',
    3: '3-objetivos-y-restricciones', 4: '4-vista-de-casos-de-uso',
    5: '5-decisiones-arquitectonicas', 6: '6-vista-logica', 7: '7-vista-de-procesos',
    8: '8-vista-de-implementacion', 9: '9-vista-de-despliegue', 10: '10-vista-de-datos',
    11: '11-calidad', 12: '12-seguridad', 13: '13-informacion-de-contacto',
}
TITULOS = {
    0: 'Inicio', 1: '1. Introducción', 2: '2. Representación Arquitectónica',
    3: '3. Objetivos y Restricciones', 4: '4. Vista de Casos de Uso',
    5: '5. Decisiones Arquitectónicas', 6: '6. Vista Lógica', 7: '7. Vista de Procesos',
    8: '8. Vista de Implementación', 9: '9. Vista de Despliegue', 10: '10. Vista de Datos',
    11: '11. Calidad', 12: '12. Seguridad', 13: '13. Información de Contacto',
}
FIGURAS = {
    '2.1': 'arquitectura-general', '4.0': 'value-stream', '4.7': 'scoring-hibrido',
    '4.8': 'ciclo-vida-modelo', '8.1': 'componentes-eai', '9.1': 'despliegue-fisico',
    '9.2': 'topologias-canal', '10.1': 'datos-socio-solicitud',
    '10.2': 'datos-expediente', '10.3': 'datos-evaluacion-cartera',
    '12.1': 'seguridad-integraciones',
}
RE_LEYENDA = re.compile(r'^(Figura|Tabla) (\d+\.\d+[a-z]?)(\.| —)')
RE_CODIGO = re.compile(
    r'(?:GET|POST|PUT|PATCH|DELETE) /[\w/{}.*-]*[\w}*]'          # endpoints
    r'|(?<![\w/])@?/?(?:[\w.{}@-]+/)+(?:[\w.{}*-]*[\w}*]/?)?'     # rutas
    r'|(?<![\w/.])[\w.-]*\w\.(?:ya?ml|jar|war|json|conf|archimate|md|py|sql|bpmn|csv|apk|ipa)\b'
    r'|\b\w*_[\w*]*(?:\.\w+)*'                                   # tb_socio, V_*, PKG_CREDITO.x
)
RUTA_VALIDA = re.compile(r'^@|^/|^(?:dev|docs|iac|apps|services|platform|infra|database|shared|dist|devops|\.github)/')


def ancla(titulo):
    """Ancla que GitHub genera para un título."""
    t = re.sub(r'[^\w\- ]', '', titulo.strip().lower())
    return t.replace(' ', '-')


def slug(texto):
    t = unicodedata.normalize('NFD', texto).encode('ascii', 'ignore').decode().lower()
    return re.sub(r'[^a-z0-9]+', '-', t).strip('-')


def activo(rpr, etiqueta):
    n = rpr.find(W + etiqueta) if rpr is not None else None
    return n is not None and n.get(W + 'val') not in ('0', 'false', 'none')


def tramos(p):
    """Lista de (texto, negrita, cursiva, código) con los tramos iguales ya unidos."""
    out = []
    for r in p.iter(W + 'r'):
        t = ''
        for x in r:
            if x.tag == W + 't':
                t += (x.text or '').replace('\u200b', '')  # el Word corta así las rutas largas
            elif x.tag == W + 'br':
                t += '\n'
            elif x.tag == W + 'tab':
                t += ' '
        if not t:
            continue
        rpr = r.find(W + 'rPr')
        color = rpr.find(W + 'color') if rpr is not None else None
        cod = color is not None and (color.get(W + 'val') or '').lower() == COLOR_CODIGO
        fmt = (activo(rpr, 'b'), activo(rpr, 'i'), cod and not activo(rpr, 'b'))
        if out and (out[-1][1:] == fmt or not t.strip()):
            out[-1] = (out[-1][0] + t, *out[-1][1:])
        else:
            out.append((t, *fmt))
    return out


def plano(p):
    return re.sub(r'\s+', ' ', ''.join(t[0] for t in tramos(p))).strip()


class Conversor:
    def __init__(self, ruta):
        z = zipfile.ZipFile(ruta)
        self.z = z
        self.cuerpo = list(ET.fromstring(z.read('word/document.xml')).find(W + 'body'))
        rels = ET.fromstring(z.read('word/_rels/document.xml.rels'))
        self.rel = {r.get('Id'): r.get('Target') for r in rels}
        self.numerada = self._listas_numeradas()
        self.destinos = {}
        self.sin_destino = set()
        self.figuras = {}
        self.bloques = self._bloques()

    def _listas_numeradas(self):
        if 'word/numbering.xml' not in self.z.namelist():
            return {}
        raiz = ET.fromstring(self.z.read('word/numbering.xml'))
        fmt = {}
        for a in raiz.iter(W + 'abstractNum'):
            n = a.find(f'{W}lvl/{W}numFmt')
            fmt[a.get(W + 'abstractNumId')] = n is not None and n.get(W + 'val') != 'bullet'
        return {n.get(W + 'numId'): fmt.get(n.find(W + 'abstractNumId').get(W + 'val'))
                for n in raiz.iter(W + 'num')}

    def _bloques(self):
        """Secuencia (página, tipo, dato). La leyenda de cada figura queda antes de su imagen."""
        out, pag = [], 0
        for e in self.cuerpo:
            if e.tag == W + 'tbl':
                out.append([pag, 'tabla', e])
                continue
            if e.tag != W + 'p':
                continue
            texto = plano(e)
            est = e.find(f'{W}pPr/{W}pStyle')
            est = est.get(W + 'val') if est is not None else ''
            m = re.fullmatch(r'Heading(\d)', est)
            if m and texto:
                nivel = int(m.group(1))
                if nivel == 1:
                    pag = int(texto.split('.')[0])
                out.append([pag, f'h{nivel}', texto])
                num = re.match(r'(\d+(?:\.\d+)?)\. ', texto)
                if num:
                    self.destinos['s' + num.group(1)] = (pag, '' if nivel == 1 else ancla(texto))
                continue
            leyenda = RE_LEYENDA.match(texto)
            if leyenda:
                tipo, num = leyenda.group(1).lower(), leyenda.group(2)
                self.destinos[tipo[0] + num] = (pag, f"{tipo}-{num.replace('.', '-')}")
                b = [pag, tipo, (num, texto, e)]
                if tipo == 'figura' and out and out[-1][1] == 'imagen' and not self._con_leyenda(out):
                    out.insert(len(out) - 1, b)
                else:
                    out.append(b)
            elif texto:
                out.append([pag, 'p', e] if out else [pag, 'h1', texto])
            for blip in e.iter(A + 'blip'):
                out.append([pag, 'imagen', 'word/' + self.rel[blip.get(R + 'embed')]])
        num = texto = None
        for b in out:
            if b[1] == 'figura':
                num, texto = b[2][0], b[2][1]
            elif b[1] == 'imagen':
                cod = re.search(r'\b(CU|DC|SD)-\d\d\b', texto)
                resto = RE_LEYENDA.sub('', texto)
                nom = cod.group(0).lower() if cod else FIGURAS.get(num) or '-'.join(slug(resto).split('-')[:4])
                archivo = f"fig-{num}-{nom}{pathlib.Path(b[2]).suffix}"
                assert archivo not in self.figuras, f'dos imágenes para la figura {num}'
                self.figuras[archivo] = b[2]
                b[2] = (archivo, texto)
        return out

    @staticmethod
    def _con_leyenda(out):
        return len(out) > 1 and out[-2][1] == 'figura'

    # --- texto -----------------------------------------------------------------
    def _enlaces(self, t, pag):
        def cambia(m):
            clave = {'s': 's', 'f': 'f', 't': 't'}[m.group(1)[0].lower()] + m.group(2)
            if clave not in self.destinos:
                self.sin_destino.add(m.group(0))
                return m.group(0)
            p, a = self.destinos[clave]
            url = ('' if p == pag else PAGINAS[p]) + (f'#{a}' if a else '')
            return f'[{m.group(0)}]({url or PAGINAS[p]})'
        return re.sub(r'\b([Ss]ección|[Ff]igura|[Tt]abla) (\d+(?:\.\d+[a-z]?)?)\b', cambia, t)

    def _texto(self, t, pag, enlazar):
        """Escapa Markdown y marca como código rutas, endpoints e identificadores."""
        partes, i = [], 0
        for m in RE_CODIGO.finditer(t):
            c = m.group(0)
            if '/' in c and not re.match(r'[A-Z]+ /', c) and not RUTA_VALIDA.match(c):
                continue
            if m.start() < i:
                continue
            partes += [self._escapa(t[i:m.start()], pag, enlazar), f'`{c}`']
            i = m.end()
        return ''.join(partes) + self._escapa(t[i:], pag, enlazar)

    def _escapa(self, t, pag, enlazar):
        t = re.sub(r'([*_~`$<])', r'\\\1', t)
        return self._enlaces(t, pag) if enlazar else t

    def linea(self, p, pag, celda=False, enlazar=True, cabecera=False):
        out = ''
        for t, b, i, cod in tramos(p):
            for k, trozo in enumerate(t.split('\n')):
                if k:
                    out += '<br>'
                trozo = re.sub(r'\s+', ' ', trozo)
                if not trozo.strip():
                    out += trozo
                    continue
                izq = ' ' if trozo[0] == ' ' else ''
                der = ' ' if trozo[-1] == ' ' else ''
                s = trozo.strip()
                vineta = re.match(r'[•] ?', s) if b or not cod else None
                pre = ''
                if vineta:
                    pre, s = '• ', s[vineta.end():]
                if s:
                    s = f'`{s}`' if cod else self._texto(s, pag, enlazar and not cabecera)
                    if b and not cabecera:
                        s = f'**{s}**'
                    elif i:
                        s = f'*{s}*'
                out += izq + pre + s + der
        out = re.sub(r' {2,}', ' ', out).replace('` `', ' ').strip()
        out = re.sub(r' *<br> *', '<br>', out)
        return out.replace('|', r'\|') if celda else out

    # --- páginas ---------------------------------------------------------------
    def tabla(self, t, pag):
        trs = list(t.iter(W + 'tr'))
        filas = [['<br>'.join(x for x in (self.linea(p, pag, True, pag != 0, n == 0 and len(trs) > 1)
                                          for p in c.iter(W + 'p')) if x) for c in f.findall(W + 'tc')]
                 for n, f in enumerate(trs)]
        if len(filas) == 1:  # recuadro de metadatos de la portada
            return '<br>\n'.join(x.replace(r'\|', '|') for x in filas[0][0].split('<br>'))
        out = ['| ' + ' | '.join(filas[0]) + ' |', '|' + ' :--- |' * len(filas[0])]
        return '\n'.join(out + ['| ' + ' | '.join(f) + ' |' for f in filas[1:]])

    def indice(self, pag):
        hs = [(b[1], b[2]) for b in self.bloques if b[0] == pag and b[1] in ('h2', 'h3')]
        if pag == 0 or len(hs) < 3:
            return []
        return ['**En esta página**\n\n' + '\n'.join(
            f"{'  ' if n == 'h3' else ''}- [{t}](#{ancla(t)})" for n, t in hs)]

    def pie(self, pag):
        partes = []
        if pag > 1:
            partes.append(f'[← {TITULOS[pag - 1]}]({PAGINAS[pag - 1]})')
        if pag:
            partes.append('[Inicio](Home)')
        if pag + 1 in PAGINAS:
            partes.append(f'[{TITULOS[pag + 1]} →]({PAGINAS[pag + 1]})')
        return '---\n\n' + ' · '.join(partes)

    def pagina(self, pag):
        out, orden = [], 0
        for p, tipo, d in self.bloques:
            if p != pag:
                continue
            if tipo[0] == 'h':
                out.append('#' * int(tipo[1]) + ' ' + d)
                if tipo == 'h1':
                    out += self.indice(pag)
            elif tipo == 'tabla' and not isinstance(d, tuple):
                out.append(self.tabla(d, pag))
            elif tipo in ('figura', 'tabla'):
                num, texto, _ = d
                m = RE_LEYENDA.match(texto)
                resto = texto[m.end():].strip()
                sep = '.' if m.group(3) == '.' else ' —'
                marca = f"<a id=\"{tipo}-{num.replace('.', '-')}\"></a>"
                out.append(f'{marca}\n\n**{m.group(1)} {num}{sep}** {self._texto(resto, pag, False)}')
            elif tipo == 'imagen':
                out.append(f"![{d[1].replace('[', '(').replace(']', ')')}](img/{d[0]})")
            else:
                s = self.linea(d, pag, enlazar=pag != 0)
                n = d.find(f'{W}pPr/{W}numPr/{W}numId')
                num = n is not None and self.numerada.get(n.get(W + 'val'))
                orden = orden + 1 if num else 0
                if num:
                    s = f'{orden}. {s}'
                elif n is not None or s.startswith('• '):
                    s = '- ' + s.removeprefix('• ')
                if s[:2] == '- ' and out[-1].split('\n')[-1][:2] == '- ' or orden > 1:
                    out[-1] += '\n' + s
                else:
                    out.append(s)
        return '\n\n'.join(out + [self.pie(pag)]) + '\n'

    def unidades(self, pag):
        """Texto literal del SAD en el orden de la página: un elemento por párrafo o celda."""
        out = []
        for p, tipo, d in self.bloques:
            if p != pag or tipo == 'imagen':
                continue
            if tipo[0] == 'h':
                out.append(d)
            elif isinstance(d, tuple):
                out.append(d[1])
            elif tipo == 'tabla':
                filas = [[' '.join(plano(p) for p in c.iter(W + 'p')) for c in f.findall(W + 'tc')]
                         for f in d.iter(W + 'tr')]
                out += [plano(p) for p in d.iter(W + 'p')] if len(filas) == 1 else [c for f in filas for c in f]
            else:
                out.append(plano(d))
        return out


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    docx, paginas, figuras = sys.argv[1], pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3])
    c = Conversor(docx)
    paginas.mkdir(parents=True, exist_ok=True)
    figuras.mkdir(parents=True, exist_ok=True)
    for pag, nombre in PAGINAS.items():
        (paginas / f'{nombre}.md').write_text(c.pagina(pag), encoding='utf-8', newline='\n')
    for archivo, origen in c.figuras.items():
        (figuras / archivo).write_bytes(c.z.read(origen))
    print(f'{len(PAGINAS)} páginas, {len(c.figuras)} figuras')
    if c.sin_destino:
        print('Referencias sin destino en el SAD:', sorted(c.sin_destino))


if __name__ == '__main__':
    main()
