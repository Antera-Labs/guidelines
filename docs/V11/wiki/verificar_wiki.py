"""Compara la wiki con el SAD en Word y revisa enlaces, anclas, figuras y navegación.

Uso: python -I verificar_wiki.py <SAD.docx> <carpeta de la wiki> [página ...]

Sale con código 1 si falta o sobra texto, o si hay un enlace roto. El único texto que
la wiki puede agregar al SAD es navegación: índice, pie y citas que empiezan con "> ".
"""
import difflib
import importlib.util
import pathlib
import re
import sys

sys.dont_write_bytecode = True  # sin __pycache__ en el repositorio
aqui = pathlib.Path(__file__).resolve().parent
espec = importlib.util.spec_from_file_location('extraer_sad', aqui / 'extraer_sad.py')
ex = importlib.util.module_from_spec(espec)
espec.loader.exec_module(ex)

RE_ENLACE = re.compile(r'(!?)\[((?:\\.|[^\[\]\\]|\[[^\]]*\])*)\]\(([^)\s]+)\)')


def visible(t):
    """Texto que ve el lector, sin espacios ni marcas de Markdown."""
    codigo = []

    def guarda(m):
        codigo.append(m.group(1).replace(r'\|', '|'))
        return f'\x00{len(codigo) - 1}\x00'
    t = re.sub(r'`([^`]+)`', guarda, t)
    t = re.sub(r'<a id="[^"]*"></a>|</?(?:br|sub|sup)\s*/?>', '', t)
    t = RE_ENLACE.sub(lambda m: '' if m.group(1) else m.group(2), t)
    t = re.sub(r'(?<!\\)\*', '', t)
    t = re.sub(r'\\([\\*_~`$<>|\[\]#])', r'\1', t)
    t = re.sub('\x00(\\d+)\x00', lambda m: codigo[int(m.group(1))], t)
    return re.sub(r'[\s\u200b]+', '', t).removeprefix('•')


def unidades(md, portada):
    md = md.rsplit('\n---\n', 1)[0]
    md = re.sub(r'\*\*En esta página\*\*\n\n(?:\s*- .*\n)+', '', md)
    if portada:  # la tabla de contenido de la portada es navegación
        md = re.sub(r'\n## Contenido de la wiki\n.*?(?=\n## |\Z)', '\n', md, flags=re.S)
    out = []
    for ln in md.split('\n'):
        if ln.startswith('> ') or re.fullmatch(r'\|(?: *:?-+:? *\|)+', ln):
            continue
        if ln.startswith('|'):
            out += [visible(c) for c in re.split(r'(?<!\\)\|', ln)[1:-1]]
        else:
            out.append(visible(re.sub(r'^\s*(?:#{1,6} |- |\d+\. )', '', ln, count=1)
                               if not ln.startswith('#') else ln.lstrip('# ')))
    return [u for u in out if u]


def anclas(md):
    vistas, out = {}, set(re.findall(r'<a id="([^"]+)"', md))
    for t in re.findall(r'^#{1,6} (.+)$', md, flags=re.M):
        t = RE_ENLACE.sub(r'\2', t).replace('`', '').replace('*', '')
        a = ex.ancla(t)
        n = vistas.get(a, 0)
        vistas[a] = n + 1
        out.add(f'{a}-{n}' if n else a)
    return out


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    sad, wiki = ex.Conversor(sys.argv[1]), pathlib.Path(sys.argv[2])
    pedidas = set(sys.argv[3:]) or set(ex.PAGINAS.values()) | {'_Sidebar'}
    md = {p.stem: p.read_text(encoding='utf-8') for p in wiki.glob('*.md')}
    ids = {n: anclas(t) for n, t in md.items()}
    errores, usadas = [], set()
    for pag, nombre in ex.PAGINAS.items():
        if nombre not in md:
            errores.append(f'{nombre}: falta la página')
            continue
        usadas |= set(re.findall(r'\]\(img/([^)]+)\)', md[nombre]))
        if nombre not in pedidas:
            continue
        esperado = [u for u in (re.sub(r'\s+', '', x).removeprefix('•') for x in sad.unidades(pag)) if u]
        hallado = unidades(md[nombre], pag == 0)
        for op, a, b, c, d in difflib.SequenceMatcher(None, esperado, hallado, autojunk=False).get_opcodes():
            if op != 'equal':
                errores.append(f'{nombre}: texto distinto\n    SAD : {esperado[a:b]}\n    wiki: {hallado[c:d]}')
        if not md[nombre].rstrip().endswith(sad.pie(pag)):
            errores.append(f'{nombre}: el pie de navegación no es el esperado')
        titulos = len(re.findall(r'^# ', md[nombre], flags=re.M))
        if titulos != 1:
            errores.append(f'{nombre}: {titulos} títulos de nivel 1')
    for nombre in sorted(pedidas & md.keys()):
        for img, _, url in RE_ENLACE.findall(md[nombre]):
            if re.match(r'https?://', url):
                print(f'  aviso {nombre}: enlace externo {url}')
            elif img:
                if not (wiki / url).is_file():
                    errores.append(f'{nombre}: no existe la imagen {url}')
            else:
                p, _, a = url.partition('#')
                p = p or nombre
                if p not in md:
                    errores.append(f'{nombre}: enlace a una página que no existe: {url}')
                elif a and a not in ids[p]:
                    errores.append(f'{nombre}: ancla inexistente: {url}')
    if len(sys.argv) == 3:
        if set(sad.figuras) != usadas:
            errores.append(f'figuras sin usar o de más: {sorted(set(sad.figuras) ^ usadas)}')
        lateral = [u for _, _, u in RE_ENLACE.findall(md.get('_Sidebar', ''))]
        if lateral != list(ex.PAGINAS.values()):
            errores.append('la barra lateral no enlaza todas las páginas en orden')
    print('\n'.join(errores) or 'OK: la wiki coincide con el SAD y no hay enlaces rotos')
    sys.exit(bool(errores))


if __name__ == '__main__':
    main()
