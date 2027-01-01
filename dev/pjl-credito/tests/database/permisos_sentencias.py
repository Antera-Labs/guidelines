"""Privilegios que piden las sentencias de core-api: una línea «OBJETO:PRIVILEGIO» por cada uno.

La usa usuario_aplicacion_test.sh para comprobar que PJL_APP (database/07_permisos_aplicacion.sql) los tiene todos.
"""
import pathlib
import re

FUENTES = pathlib.Path(__file__).resolve().parents[2] / 'core-api/src/main'
ESCRITURAS = (
    ('INSERT', r'\bINSERT\s+INTO\s+(\w+)'),
    ('INSERT', r"\binsertar\(\s*'(\w+)'"),
    ('UPDATE', r'\bUPDATE\s+(\w+)\s+(?:\w+\s+)?SET\b'),
    ('DELETE', r'\bDELETE\s+FROM\s+(\w+)'),
)
PREFIJOS = r'(?:tb|v|lst|par|int|rep|lop|cob|soc|ver)_\w+'


def privilegios():
    pedidos = set()
    for archivo in FUENTES.rglob('*.groovy'):
        texto = archivo.read_text(encoding='utf-8')
        for privilegio, patron in ESCRITURAS:
            pedidos.update((m.group(1).upper(), privilegio) for m in re.finditer(patron, texto, re.I))
        # El borrado de expedientes arma la sentencia a partir de esta lista
        for lista in re.findall(r'TABLAS_EXPEDIENTE\s*=\s*\[(.*?)\]', texto, re.S):
            pedidos.update((t.upper(), 'DELETE') for t in re.findall(r"'(\w+)'", lista))
        pedidos.update((t.upper(), 'LECTURA') for t in re.findall(rf'\b(?:FROM|JOIN)\s+({PREFIJOS})', texto, re.I))
        # Vistas cuyo nombre se elige antes de armar la consulta
        pedidos.update((t.upper(), 'LECTURA') for t in re.findall(r"'((?:v|lst)_\w+)'", texto))
        pedidos.update(('PKG_CREDITO', 'EXECUTE') for _ in re.findall(r'\bpkg_credito\.\w+', texto))
    return sorted(pedidos)


if __name__ == '__main__':
    for objeto, privilegio in privilegios():
        print(f'{objeto}:{privilegio}')
