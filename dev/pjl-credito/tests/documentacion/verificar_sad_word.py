"""Comprueba el Word del SAD v2.2.0 (propuesta) contra el original v2.1.0 y contra el código. No modifica nada.

Uso: python3 -I tests/documentacion/verificar_sad_word.py --nuevo <v2.2.0.docx> --original <v2.1.0.docx>
Solo usa la biblioteca estándar. La validación contra los esquemas de Office es aparte.
"""
import argparse
import hashlib
import json
import pathlib
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

sys.stdout.reconfigure(encoding='utf-8')
W = '{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
R = '{http://schemas.openxmlformats.org/officeDocument/2006/relationships}'
A = '{http://schemas.openxmlformats.org/drawingml/2006/main}'
WP = '{http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing}'
ORIGINAL_SHA256 = '9af83902557e4fba4a353b078cc732949a5c5b0b0c5372674a82b3ec2902ccd4'

a = argparse.ArgumentParser()
a.add_argument('--nuevo', required=True)
a.add_argument('--original', required=True)
a = a.parse_args()
fallas = 0


def ok(cond, que, detalle=''):
    global fallas
    fallas += not cond
    print(f"[{'OK ' if cond else 'FALLA'}] {que}{' — ' + str(detalle) if detalle != '' else ''}")


class Word:
    def __init__(self, ruta):
        self.z = zipfile.ZipFile(ruta)
        self.raiz = ET.fromstring(self.z.read('word/document.xml'))
        self.cuerpo = self.raiz.find(W + 'body')
        rels = ET.fromstring(self.z.read('word/_rels/document.xml.rels'))
        self.rels = {r.get('Id'): r.get('Target') for r in rels}
        self.parrafos = [self.texto(p) for p in self.raiz.iter(W + 'p')]
        self.todo = '\n'.join(self.parrafos)
        self.bloques = [(e.tag.replace(W, ''), self.texto(e), e) for e in self.cuerpo]

    @staticmethod
    def texto(e):
        return ''.join(t.text or '' for t in e.iter(W + 't')).replace('\u200b', '').strip()

    def titulos(self):
        """Títulos numerados «N. …» y «N.M. …» en orden (párrafos del cuerpo, no celdas)."""
        return [t for tag, t, _ in self.bloques if tag == 'p' and re.match(r'^\d{1,2}\.(\d\.)? ?[A-ZÁÉÍÓÚ]', t) and len(t) < 110
                and not t.endswith((',', ';'))]


o, n = Word(a.original), Word(a.nuevo)

# 1. Archivo e integridad
ok(hashlib.sha256(open(a.original, 'rb').read()).hexdigest() == ORIGINAL_SHA256, 'el original v2.1.0 está intacto (SHA-256)')
ok(n.z.testzip() is None and not [x for x in n.z.namelist() if x.endswith('/')], 'ZIP íntegro y sin entradas de carpeta')
ok('<!ENTITY' not in n.z.read('word/document.xml').decode('utf-8'), 'XML sin entidades')
ids = [x.get('id') for x in n.raiz.iter(WP + 'docPr')]
ok(len(ids) == len(set(ids)), 'identificadores de imagen únicos', len(ids))

# 2. Formato institucional: las partes que no se tocan son idénticas byte a byte
partes = [x for x in o.z.namelist() if re.match(r'word/(styles|numbering|settings|fontTable|header\d*|footer\d*|theme/.*)\.xml', x)]
distintas = [x for x in partes if x not in n.z.namelist()
             or ET.canonicalize(o.z.read(x).decode('utf-8')) != ET.canonicalize(n.z.read(x).decode('utf-8'))]
ok(partes and not distintas, 'estilos, numeración, encabezado, pie y tema iguales al original', distintas or len(partes))


def pagina(w):
    s = w.cuerpo.findall(f'.//{W}sectPr')[-1]
    return {k: dict(s.find(W + k).attrib) for k in ('pgSz', 'pgMar')}


ok(pagina(o) == pagina(n), 'mismo tamaño de página y márgenes')

# 3. Secciones
t_o, t_n = o.titulos(), n.titulos()
num = lambda t: re.match(r'^[\d.]+', t).group(0)
perdidas = [t for t in t_o if num(t) not in {num(x) for x in t_n}]
ok(not perdidas, 'ninguna sección del original se perdió', perdidas or f'{len(t_o)} → {len(t_n)}')
caps = [int(num(t)[:-1]) for t in t_n if num(t).count('.') == 1]
ok(caps == list(range(1, 14)), 'capítulos 1 a 13 sin huecos ni repetidos', caps)
orden = [tuple(map(int, num(t).strip('.').split('.'))) for t in t_n]
ok(orden == sorted(orden) and len(orden) == len(set(orden)), 'subsecciones en orden y sin repetir', len(orden))
nuevas = ['4.5. Gobierno de Modelos Predictivos', '4.6. Fuentes y Trazabilidad Financiera', '4.7. Variables Alternativas y Socios sin Historial en el Buró', '5. DECISIONES ARQUITECTÓNICAS',
          '9.5. Preparación Institucional y Puesta en Producción', '11.3. Estrategia de Verificación y Conformidad', '12.4. Protección de Datos Personales']
ok(all(any(t.startswith(x) for t in t_n) for x in nuevas), 'están las siete secciones nuevas')

# 4. Figuras: cada pie tiene una imagen contigua, numeración única, dentro de los márgenes, sin recorte y proporcionada
ANCHO = int(6.5 * 914400) + 10
pies = [(i, re.match(r'^Figura (\d+\.\d+)', t).group(1)) for i, (tag, t, _) in enumerate(n.bloques)
        if tag == 'p' and re.match(r'^Figura \d+\.\d+(\.| —) ?\S', t) and not re.match(r'^Figura \d+\.\d+ (muestra|ilustra)', t)]
numeros = [x for _, x in pies]
ok(len(numeros) == len(set(numeros)), 'pies de figura sin números repetidos', len(numeros))
tiene = lambda i: 0 <= i < len(n.bloques) and any(True for _ in n.bloques[i][2].iter(A + 'blip'))
ok(all(tiene(i + 1) or tiene(i - 1) for i, _ in pies), 'cada pie de figura tiene su imagen al lado')
imagenes = list(n.raiz.iter(WP + 'inline')) + list(n.raiz.iter(WP + 'anchor'))
ok(len(imagenes) == len(numeros), 'tantas imágenes como pies de figura', f'{len(imagenes)} y {len(numeros)}')
malas = []
for im in imagenes:
    ext = im.find(WP + 'extent')
    cx, cy = int(ext.get('cx')), int(ext.get('cy'))
    rid = next(im.iter(A + 'blip')).get(R + 'embed')
    datos = n.z.read('word/' + n.rels[rid])
    desc = im.find(WP + 'docPr').get('descr') or ''
    if datos[:4] == b'\x89PNG':
        w, h = struct.unpack('>II', datos[16:24])
        recorte = [x for x in im.iter(A + 'srcRect') if any(int(v) for v in x.attrib.values())]
        ppp = w / (cx / 914400)
        if cx > ANCHO or cy > 9 * 914400 or (not recorte and abs(cx / cy - w / h) > 0.03 * w / h) or ppp < 110 or not desc:
            malas.append((desc[:40] or rid, round(cx / 914400, 2), round(cy / 914400, 2), round(ppp), bool(desc)))
ok(not malas, 'imágenes dentro de los márgenes, proporcionadas, a 110 ppp o más y con texto alternativo', malas or len(imagenes))
usados = {n.rels[x.get(R + 'embed')].split('/')[-1] for x in n.raiz.iter(A + 'blip')}
medios = {x.split('/')[-1] for x in n.z.namelist() if x.startswith('word/media/')}
ok(medios == usados, 'sin imágenes huérfanas en el archivo', sorted(medios ^ usados))

# 5. Tablas y referencias cruzadas
tablas = [re.match(r'^Tabla (\d+\.\d+[a-z]?)', t).group(1) for tag, t, _ in n.bloques if tag == 'p' and re.match(r'^Tabla \d+\.\d+[a-z]?\. \S', t)]
ok(len(tablas) == len(set(tablas)), 'títulos de tabla sin números repetidos', len(tablas))
for nombre, hay in (('Tabla', set(tablas)), ('Figura', set(numeros))):
    citas = set(re.findall(rf'\b{nombre}s? (\d+\.\d+[a-z]?)', n.todo, re.I))
    ok(citas <= hay, f'cada {nombre.lower()} citada existe', sorted(citas - hay) or len(citas))
secciones = {num(t).rstrip('.') for t in t_n}
citas = set(re.findall(r'Secci(?:ón|ones) (\d{1,2}(?:\.\d)?)', n.todo))
ok(citas <= secciones, 'cada sección citada existe', sorted(citas - secciones) or len(citas))
filas_mal = 0
for tbl in n.cuerpo.findall(W + 'tbl'):
    cols = len(tbl.findall(f'{W}tblGrid/{W}gridCol'))
    for tr in tbl.findall(W + 'tr'):
        k = sum(int((c.find(f'{W}tcPr/{W}gridSpan').get(W + 'val')) if c.find(f'{W}tcPr/{W}gridSpan') is not None else 1) for c in tr.findall(W + 'tc'))
        filas_mal += k != cols
ok(not filas_mal, 'todas las filas tienen las columnas de su tabla', filas_mal or len(n.cuerpo.findall(W + 'tbl')))

# 6. Contenido: metas intactas, estado de propuesta y versiones del código
for meta in ('300 ms', '99.9%', '40%', '80%'):
    ok(o.todo.count(meta) and n.todo.count(meta) >= o.todo.count(meta), f'la meta «{meta}» sigue en el texto', f'{o.todo.count(meta)} → {n.todo.count(meta)}')
ok('2.2.0 (Propuesta)' in n.todo and 'Propuesta pendiente de aprobación institucional' in n.todo, 'se declara propuesta pendiente de aprobación')
for viejo in ('Groovy 4', 'Spring Boot 3.5'):
    sitios = [t for t in n.parrafos if viejo in t and not re.search(r'ADR|vuelve|en lugar de', t)]
    ok(not sitios, f'«{viejo}» solo aparece como antecedente', sitios[:2])
for cu in [f'CU-0{i}' for i in range(1, 7)] + [f'DC-0{i}' for i in range(7)] + [f'SD-0{i}' for i in range(7)]:
    if n.todo.count(cu) == 0:
        ok(False, f'falta {cu}')
ok(not re.search(r'(?<!\d)(?:0[1-9]|1\d|2[0-4])\d{8}(?!\d)', n.todo), 'sin números de cédula')

# 7. Coherencia con el código: lo que el documento nombra existe, y los recuentos son los reales
P = pathlib.Path(__file__).resolve().parents[2]
lee = lambda *r: P.joinpath(*r).read_text(encoding='utf-8')
rutas = {'/api/v1' + re.sub(r'\{[^}]+\}', '{}', x) for x in re.findall(r'^  "(/\S+)":', lee('docs', 'openapi-v1.yaml'), re.M)}
citadas = {re.sub(r'\{[^}]+\}', '{}', x).rstrip('./,;)') for x in re.findall(r'/api/v1/[\w{}/-]+', n.todo)}
ok(rutas and citadas <= rutas, 'cada ruta /api/v1 citada está en OpenAPI', sorted(citadas - rutas) or len(citadas))
sql = '\n'.join(p.read_text(encoding='utf-8') for p in sorted((P / 'database').glob('0*.sql'))).lower()
objetos = set(re.findall(r'create (?:or replace )?(?:force )?(?:table|view)\s+(\w+)', sql))
citados = {x.lower() for x in re.findall(r'\b(?:tb|par|int|rep|lst)_[a-z_0-9]+', n.todo, re.I)} - {'tb_dictamen_scoring'}
ok(citados <= objetos, 'cada tabla citada existe en el esquema', sorted(citados - objetos) or len(citados))
tb = {x for x in objetos if x.startswith('tb_')}
vistas = {x for x in objetos if x.startswith('v_')}
ok((len(tb), len(vistas)) == (29, 12) and '29 tablas' in n.todo and '12 vistas' in n.todo, '29 tablas y 12 vistas en el texto y en el esquema', (len(tb), len(vistas)))
groovy = '\n'.join(p.read_text(encoding='utf-8') for p in (P / 'core-api/src/main').rglob('*.groovy'))
clases = set(re.findall(r'\b(?:class|interface|enum|record)\s+(\w+)', groovy))
nombres = set(re.findall(r'\b[A-Z][a-z][A-Za-z]*(?:Servicio|Controller|Cliente|Programador|Salida|Nano)\b', n.todo)) | \
    {x for x in ('MotorScoring', 'MotorNanocredito', 'Programador') if x in n.todo}
del_original = {x for x in nombres if x in o.todo}                  # clases de dominio del diccionario (§6.3)
ok(nombres - del_original <= clases, 'cada clase añadida al texto existe en core-api', sorted(nombres - del_original - clases) or len(nombres - del_original))


def version_groovy() -> str:
    """La fija el BOM de Spring Boot: se lee del jar construido (./gradlew bootJar)."""
    jar = P / 'core-api/build/libs/core-api.jar'
    libs = zipfile.ZipFile(jar).namelist() if jar.is_file() else []
    return next((m.group(1) for x in libs if (m := re.search(r'/groovy-(\d[\d.]+)\.jar$', x))), '')


gradle = lee('core-api', 'build.gradle')
web, pwa = (json.loads(lee(x, 'package.json'))['dependencies'] for x in ('web-trx', 'app-socio'))
real = {'Spring Boot 4.1': re.search(r"springframework\.boot['\"] version ['\"]4\.1", gradle), 'Groovy 5': version_groovy().startswith('5.'),
        'Angular 22': web['@angular/core'].lstrip('^~').startswith('22'), 'React 19': pwa['react'].lstrip('^~').startswith('19')}
ok(all(v and k in n.todo for k, v in real.items()), 'versiones del texto = versiones del código', [k for k, v in real.items() if not v] or len(real))
raiz = P.parents[1]
flujos, reglas = len(list((raiz / '.github/workflows').glob('*.yml'))), len(list((raiz / '.github/rulesets').glob('*.json')))
ok((flujos, reglas) == (7, 4) and '7 flujos' in n.todo and '4 rulesets' in n.todo, '7 flujos y 4 rulesets', (flujos, reglas))
k8s = '\n'.join(p.read_text(encoding='utf-8') for p in (P / 'k8s').rglob('*.yaml'))
ok(k8s.count('kind: PodDisruptionBudget') == 4 and 'Cuatro PodDisruptionBudget' in n.todo, '4 PodDisruptionBudget')
hpa = sorted((int(x), int(y)) for x, y in re.findall(r'minReplicas: (\d+)\s+maxReplicas: (\d+)', k8s))
ok(hpa == [(2, 4), (2, 6)] and '2–4 réplicas' in n.todo and '2–6 réplicas' in n.todo, 'HPA 2–4 y 2–6', hpa)
adr = len(list((P / 'docs/adr').glob('0*.md')))
ok(adr == 8 and all(f'{i:04d}' in n.todo for i in range(1, 9)), 'los 8 ADR están en la Sección 5', adr)

# ADR 0008. Comprobar el contenido del DOCX y las relaciones de cada figura generada.
figuras = {'2.1': 'arquitectura-general', '4.0': 'vista-general', '4.1': 'cu-01', '4.3': 'cu-03',
           '4.7': 'scoring-hibrido', '4.8': 'ciclo-vida-modelo', '8.1': 'componentes', '9.1': 'despliegue',
           '9.2': 'topologias-canal', '12.1': 'seguridad-integraciones',
           **{f'6.{i}': f'dc-0{i}' for i in range(7)}, **{f'7.{i}': f'sd-0{i}' for i in range(7)},
           **{f'10.{i}': f'er-{i}' for i in range(1, 4)}}
diferencias = set(figuras)
for i, numero in pies:
    if numero in figuras:
        png = raiz / 'docs/V9/img' / (figuras[numero] + '.png')
        for vecino in (i - 1, i + 1):
            for imagen in n.bloques[vecino][2].iter(A + 'blip'):
                if n.z.read('word/' + n.rels[imagen.get(R + 'embed')]) == png.read_bytes():
                    diferencias.discard(numero)
ok(not diferencias, 'cada figura generada coincide byte a byte con su PNG de V9', sorted(diferencias) or len(figuras))
ok(any('CU-3.3' in t and 'nano-digital-v2-sin-pd' in t and 'precedencia' in t for t in n.parrafos)
   and any('CU-3.4' in t and 'Solo con PD válida' in t and 'sin pd' in t.lower() for t in n.parrafos),
   'SD-03 distingue ausencia de PD y filtros obligatorios')
indice = next(i for i, (_, t, _) in enumerate(n.bloques) if t.startswith('Tabla 11.3.'))
indicadores = n.bloques[indice + 1][1]
ok(all(x in indicadores for x in ('INC-01b', 'tb_auditoria', 'por mes', 'INTEGRACION_FALLA',
                                  'INTEGRACION_CIRCUITO_ABIERTO', 'INTEGRACION_RESPUESTA_INVALIDA')),
   'INC-01b en Tabla 11.3 con fuente, periodicidad y acciones')
campos = {'pd_interna': '1.0', 'pd_buro': '1.0', 'pd_maestra': '1.0', 'score_num': '0', 'categoria': 'E', 'punto_corte': '0'}
diccionario = next(el for tag, t, el in n.bloques if tag == 'tbl' and 'nano-digital-v2-sin-pd' in t and 'pd_maestra' in t)
filas = [[n.texto(tc) for tc in tr.findall(W + 'tc')] for tr in diccionario.findall(W + 'tr')]
ok(all(any(f[0] == campo and 'relleno ' + valor.lower() in f[-1].lower() for f in filas)
       for campo, valor in campos.items()), 'seis campos de SIN_PD con rellenos individuales')
ok('pricing.tasaAplicable' in n.todo and 'detalle.puntaje.nivel' in n.todo, 'tasa por producto y precio, nivel separado de la categoría')

print(f"\nWord: {'OK' if not fallas else f'{fallas} falla(s)'}")
sys.exit(1 if fallas else 0)
