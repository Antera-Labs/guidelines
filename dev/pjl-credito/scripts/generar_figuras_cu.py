#!/usr/bin/env python3
"""Figuras 4.0, 4.1 y 4.3 del SAD v2.2.0 (SVG editables, mismo estilo que el v2.1.0).

  python3 -I scripts/generar_figuras_cu.py     → docs/V9/diagramas/{vista-general,cu-01,cu-03}.svg

Corrigen tres contradicciones entre las figuras y el texto del SAD v2.1.0: la validación biométrica (eliminada en la
2.0.0), los tres subcasos de CU-03 (son cuatro desde la 2.0.0) y la mora de «~2 meses» de CU-6.2 (el texto dice ~4).
Las demás figuras de casos de uso (4.2, 4.4, 4.5 y 4.6) coinciden con el texto y se conservan.
"""
from html import escape
from pathlib import Path

SALIDA = Path(__file__).resolve().parents[3] / "docs/V9/diagramas"
FUENTE = 'font-family="DejaVu Sans"'


def texto(x, y, lineas, tam=15, negrita=False, color="#0f172a", cursiva=False, alto=None):
    alto = alto or tam * 1.35
    y0 = y - (len(lineas) - 1) * alto / 2 + tam * 0.36
    estilo = (' font-weight="bold"' if negrita else "") + (' font-style="italic"' if cursiva else "")
    return "".join(f'<text x="{x:.1f}" y="{y0 + i * alto:.1f}" text-anchor="middle" font-size="{tam}" fill="{color}"{estilo} {FUENTE}>{escape(l)}</text>'
                   for i, l in enumerate(lineas))


def partir(t, ancho):
    lineas = [""]
    for p in t.split():
        if len(lineas[-1]) + len(p) + 1 > ancho and lineas[-1]:
            lineas.append(p)
        else:
            lineas[-1] = (lineas[-1] + " " + p).strip()
    return lineas


# ---------------------------------------------------------------------------------------------- Figura 4.0

def vista_general(etapas):
    ancho, cuerpo, y = 2046, [], 80
    cuerpo.append('<rect x="20" y="20" width="2006" height="44" rx="6" fill="#1f4e78"/>' +
                  texto(1023, 42, ["Figura 4.0. Vista General: Value Stream (Fases y Subfases) + Capability (Funcionalidades)"], 16, True, "#ffffff"))

    def flecha(x, y, w, h, color):
        return f'<path d="M{x} {y} h{w - 14} l14 {h / 2} l-14 {h / 2} h-{w - 14} z" fill="{color}" stroke="#946f1c" stroke-width="1.5"/>'

    for fila in (etapas[:3], etapas[3:]):
        alto = 0
        for c, (nombre, subfases) in enumerate(fila):
            x, w = 20 + c * 680, 646
            cuerpo.append(flecha(x, y, w, 48, "#f4d08a") + texto(x + w / 2, y + 24, [nombre], 16, True, "#4a3510"))
            if c < 2:
                cuerpo.append(f'<path d="M{x + w + 4} {y + 24} h26" stroke="#5c4a21" stroke-width="2" marker-end="url(#f)"/>')
            n, sep = len(subfases), 14
            ws = (w - sep * (n - 1)) / n
            car = 25 if n == 3 else 18
            tam = 12 if n == 3 else 11
            for i, (sub, funcion, pasos) in enumerate(subfases):
                xs = x + i * (ws + sep)
                cuerpo.append(flecha(xs, y + 64, ws, 50, "#f5dea9") + texto(xs + ws / 2 - 4, y + 89, partir(sub, car - 3), tam, True, "#4a3510"))
                yb = y + 138
                cuerpo.append(f'<path d="M{xs + ws / 2} {y + 115} v19" stroke="#5c4a21" stroke-width="2" marker-end="url(#f)"/>')
                titulo = partir(funcion, car - 2)
                bloque, yp = [], yb + 16 + 18 * len(titulo) + 12
                for p in pasos:
                    ls = partir("✓ " + p, car)
                    h = 16 * len(ls) + 18
                    bloque.append(f'<rect x="{xs + 8:.1f}" y="{yp}" width="{ws - 16:.1f}" height="{h}" rx="4" fill="#faebd7" stroke="#c9a865"/>' +
                                  texto(xs + ws / 2, yp + h / 2, ls, tam - 1, color="#3f2d0c", alto=15.5))
                    yp += h + 14
                cuerpo.append((xs, yb, ws, titulo, tam, bloque))
                alto = max(alto, yp - yb)
        for i, e in enumerate(cuerpo):
            if isinstance(e, tuple):
                xs, yb, ws, titulo, tam, bloque = e
                cuerpo[i] = (f'<rect x="{xs:.1f}" y="{yb}" width="{ws:.1f}" height="{alto}" rx="6" fill="#f5dea9" stroke="#946f1c" stroke-width="1.5"/>' +
                             texto(xs + ws / 2, yb + 10 + 9 * len(titulo), titulo, tam, True, "#4a3510", alto=17) + "".join(bloque))
        y += 138 + alto + 34
    marca = '<defs><marker id="f" markerWidth="8" markerHeight="8" refX="6" refY="4" orient="auto"><path d="M0 0 L8 4 L0 8 z" fill="#5c4a21"/></marker></defs>'
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{ancho}" height="{y}" viewBox="0 0 {ancho} {y}"><rect width="100%" height="100%" fill="#ffffff"/>{marca}{"".join(cuerpo)}</svg>\n'


# ---------------------------------------------------------------------------------------- Diagramas de casos de uso

def persona(x, y, nombre, borde, relleno):
    return (f'<g stroke="{borde}" stroke-width="2.4" fill="none"><circle cx="{x}" cy="{y}" r="14" fill="{relleno}"/><path d="M{x} {y + 14} v46 M{x - 33} {y + 28} h66 '
            f'M{x} {y + 60} l-33 44 M{x} {y + 60} l33 44"/></g>' + texto(x, y + 146, nombre, 17, True))


def etiqueta(x, y, t, color):
    return f'<rect x="{x - 51}" y="{y - 11}" width="102" height="22" rx="3" fill="#ffffff" stroke="{color}" stroke-width="1.3"/>' + texto(x, y, [f"<<{t}>>"], 14, color=color, cursiva=True)


def caso_de_uso(titulo, actores, motores, subcasos, cadena=False):
    """subcasos: (nombre, [(texto, 'include'|'extend', índice del motor)]). actores: (nombre, [índices de subcaso])."""
    y, filas = 192, []
    for nombre, usos in subcasos:
        ys = [y + 94 * i for i in range(len(usos))]
        filas.append((sum(ys) / len(ys), ys))
        y = ys[-1] + (136 if len(subcasos) < 4 else 116)
    fondo = filas[-1][1][-1] + 96
    s = [f'<rect x="339" y="58" width="1325" height="{fondo - 58}" rx="10" fill="#f8fafc" stroke="#1e293b" stroke-width="2.4"/><path d="M339 115 h1325" stroke="#1e293b" stroke-width="2.4"/>',
         texto(1001, 87, [titulo], 20, True)]
    ym = [100 + (fondo - 270) * i / max(1, len(motores) - 1) for i in range(len(motores))] if len(motores) > 1 else [fondo / 2 - 60]
    ya = [fondo * (i + 1) / (len(actores) + 1) - 60 for i in range(len(actores))]
    for (nombre, casos), yy in zip(actores, ya):  # líneas primero: quedan por debajo de las elipses
        s += [f'<path d="M162 {yy + 28:.0f} L563 {filas[k][0]:.0f}" stroke="#1d4ed8" stroke-width="2.2" fill="none"/>' for k in casos]
    for (yc, ys), (nombre, usos) in zip(filas, subcasos):
        for yu, (t, tipo, m) in zip(ys, usos):
            s.append(f'<path d="M1576 {yu} L1803 {ym[m] + 28:.0f}" stroke="#b45309" stroke-width="2.2"/>')
            color, dy = ("#15803d" if tipo == "include" else "#be185d"), (yu - yc) * 0.22
            if tipo == "include":
                ini, fin = (720, yc + dy), (1020 + abs(yu - yc) * 0.75, yu - (yu - yc) * 0.28)
            else:
                ini, fin = (1020 + abs(yu - yc) * 0.75, yu - (yu - yc) * 0.28), (724, yc + dy)
            s.append(f'<path d="M{ini[0]:.0f} {ini[1]:.0f} L{fin[0]:.0f} {fin[1]:.0f}" stroke="{color}" stroke-width="1.7" stroke-dasharray="8 5" marker-end="url(#{tipo})"/>')
            s.append(etiqueta(885, (ini[1] + fin[1]) / 2, tipo, color))
            e = ("#d5e8d4", "#82b366") if tipo == "include" else ("#fce7f3", "#db2777")
            s.append(f'<ellipse cx="1296" cy="{yu}" rx="280" ry="38" fill="{e[0]}" stroke="{e[1]}" stroke-width="2"/>' + texto(1296, yu, partir(t, 48), 16))
        s.append(f'<ellipse cx="563" cy="{yc:.0f}" rx="166" ry="44" fill="#fff2cc" stroke="#d6b656" stroke-width="2"/>' + texto(563, yc, partir(nombre, 25), 17, True))
    if cadena:
        for (a, _), (b, _) in zip(filas, filas[1:]):
            s.append(f'<path d="M563 {a + 44:.0f} V{b - 46:.0f}" stroke="#b45309" stroke-width="1.8" stroke-dasharray="8 5" marker-end="url(#cadena)"/>' + etiqueta(563, (a + b) / 2, "include", "#b45309"))
    s += [persona(129, yy, n, "#1d4ed8", "#dbeafe") for (n, _), yy in zip(actores, ya)] + [persona(1836, yy, n, "#b45309", "#ffedd5") for n, yy in zip(motores, ym)]
    marcas = "".join(f'<marker id="{i}" markerWidth="11" markerHeight="11" refX="9" refY="5" orient="auto" markerUnits="userSpaceOnUse"><path d="M0 0 L10 5 L0 10" fill="none" stroke="{c}" stroke-width="1.8"/></marker>'
                     for i, c in (("include", "#15803d"), ("extend", "#be185d"), ("cadena", "#b45309")))
    alto = int(fondo + 60)
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="2046" height="{alto}" viewBox="0 0 2046 {alto}"><defs>{marcas}</defs><rect width="100%" height="100%" fill="#ffffff"/>{"".join(s)}</svg>\n'


ETAPAS = [
    ("1. Solicitud y captación", [
        ("1.1 Recepción de solicitud", "F1.1 Recepción y Registro Centralizado de Solicitud", ["Registro centralizado del socio (atención simultánea)", "Selección de línea, monto y plazo", "Presupuesto de línea y destino del crédito"]),
        ("1.2 Validación de identidad (KYC)", "F1.2 Validación de Identidad y Autorización AVAL", ["Cédula y datos civiles en el Registro Civil (sin biometría)", "Autorización LOPDP para consultar AVAL", "Consulta en listas restrictivas (PLA/FT)"]),
        ("1.3 Recolección documental", "F1.3 Simplificación y Digitalización Documental", ["Justificación de ingresos y roles de pago", "Unificación de declaraciones y seguros", "Registro digital de respaldos y garantías"])]),
    ("2. Recolección y consolidación de datos", [
        ("2.1 Validación de datos internos", "F2.1 Extracción de Datos Internos de la Cooperativa", ["Historial crediticio con la entidad", "Saldos, encaje y ahorros del socio", "Comportamiento de pago y días de vencimiento"]),
        ("2.2 Validación de datos externos (AVAL)", "F2.2 Consulta a Buró AVAL y Central de Riesgos", ["Score y reporte crediticio del Buró AVAL", "Endeudamiento y central de riesgos (SB/SEPS)"]),
        ("2.3 Centralización y limpieza", "F2.3 Centralización, Limpieza y Estandarización", ["Depuración de registros (interno + AVAL)", "Sin pérdida de datos en solicitudes simultáneas", "Normalización de variables"])]),
    ("3. Evaluación y cálculo del score híbrido", [
        ("3.1 Filtros de política", "F3.1 Motor de Reglas y Políticas", ["Edad y capacidad mínima", "Mora vigente propia y externa", "Umbral de sobreendeuda-miento"]),
        ("3.2 Capacidad de pago", "F3.2 Indicadores Financieros", ["Ratio cuota / ingreso con piso INEC", "Endeudamiento consolidado", "Flujo de caja disponible"]),
        ("3.3 Modelo de scoring", "Scoring Híbrido 60/40", ["PD interna: XGBoost o KISS GLM v15", "PD maestra con 40 % Buró AVAL", "5 C's y pricing"]),
        ("3.4 Segmen-tación", "F3.3 Rating de Riesgo", ["Puntos de corte sobre el score", "Categoría A, B, C, D o E", "Veredicto maestro"])]),
    ("4. Decisión crediticia", [
        ("4.1 Matriz de decisión automatizada", "F4.1 Evaluación en Matriz de Decisión Automatizada", ["Cruce de score y monto", "Contrastación contra la política de riesgo", "Dictamen automático sin dependencia externa"]),
        ("4.2 Revisión manual / comité", "F4.2 Gestión de Comité y Revisión de Crédito", ["Análisis de casos en zona gris o excepción", "Evaluación y fallo para montos altos"]),
        ("4.3 Definición de condiciones por línea", "F4.3 Estructuración de Condiciones por Línea", ["Tasa de interés según riesgo y línea", "Plazo y cupo aprobado", "Garantías y seguros requeridos"])]),
    ("5. Formalización y desembolso", [
        ("5.1 Validación del expediente", "F5.1 Control Operativo del Expediente Aprobado", ["Verificación de aprobación (fábrica / comité)", "Revisión de la ficha del socio", "Situación económica y declaraciones (PEPS)"]),
        ("5.2 Instrumentación y firma", "F5.2 Instrumentación y Firma de la Operación", ["Registro según tipo (original / renovación)", "Contrato, pagaré, garantías y tabla de amortización", "Firma y validación con cédula"]),
        ("5.3 Desembolso y legalización", "F5.3 Desembolso y Legalización", ["Acreditación en cuenta y débito de desgravamen", "Verificación del crédito desembolsado", "Legalización y carga de pagarés"])]),
    ("6. Seguimiento y cobranza", [
        ("6.1 Descarga y monitoreo de cartera", "F6.1 Descarga, Filtrado y Notificación de Cartera", ["Descarga diaria de cartera", "Filtrado por asesor, riesgo y días de vencimiento", "Alertas y notificaciones de cobranza"]),
        ("6.2 Gestión de cobranza y visitas", "F6.2 Notificación, Renovaciones y Recuperación", ["Notificación en domicilio (mora de ~4 meses)", "Renovaciones y acuerdos para socios sin capacidad", "Cobranza extrajudicial / judicial"]),
        ("6.3 Previsiones y reportes diarios", "F6.3 Previsiones y Retroalimentación al Score", ["Cálculo automático de previsiones", "Reportes diarios de gestión y pérdida esperada", "Mora y renovaciones hacia el score"])]),
]

I, X = "include", "extend"
FIGURAS = {
    "vista-general": lambda: vista_general(ETAPAS),
    "cu-01": lambda: caso_de_uso("CU-01 — Sistema de Originación y Captación Crediticia — Etapa 1: Solicitud y Captación",
        [(["Socio", "Solicitante"], [0, 1, 2]), (["Asesor de Negocios"], [0, 1, 2])],
        [["Base de Datos de", "Solicitudes (centralizada)"], ["Registro Civil", "(sin biometría)"], ["Oficial de Cumplimiento", "/ Listas PLA-FT"], ["Repositorio de", "Expediente Digital"]],
        [("CU-1.1 Recepción de solicitud", [("Registro de datos del cliente", I, 0), ("Definición de monto y plazo", I, 0), ("Registro de destino del crédito", I, 0)]),
         ("CU-1.2 Validación de identidad (KYC)", [("Verificación de cédula y datos civiles", I, 1), ("Consulta en listas restrictivas (PLA/FT)", I, 2)]),
         ("CU-1.3 Recolección documental", [("Recolección de ingresos y roles de pago", I, 3), ("Recepción de declaraciones tributarias", I, 3), ("Registro de respaldos y garantías", X, 3)])]),
    "cu-03": lambda: caso_de_uso("CU-03 — Sistema de Evaluación y Cálculo del Score Híbrido — Etapa 3 (automático)",
        [(["Analista de", "Riesgo Crediticio"], [3])],
        [["Motor de Reglas y", "BD de Políticas"], ["Motor Financiero", "(piso INEC)"], ["KISS GLM v15", "y scoring-ml"], ["Motor de Segmentación", "(categorías A–E)"]],
        [("CU-3.1 Aplicar filtros de política", [("Validación de edad y capacidad mínima", I, 0), ("Verificación de mora vigente", I, 0), ("Control de umbral de sobreendeudamiento", I, 0)]),
         ("CU-3.2 Analizar capacidad de pago", [("Ratio cuota / ingreso con piso de gasto INEC", I, 1), ("Evaluación de endeudamiento", I, 1), ("Determinación de flujo de caja disponible", I, 1)]),
         ("CU-3.3 Aplicar modelo de scoring híbrido", [("Inferencia de la PD interna (XGBoost o GLM v15)", I, 2), ("PD maestra = 60 % interna + 40 % Buró AVAL", I, 2), ("Evaluación de las 5 C's y pricing", I, 2)]),
         ("CU-3.4 Segmentar riesgo crediticio", [("Evaluación de puntos de corte (cut-offs)", I, 3), ("Categoría (A, B, C, D, E) y veredicto maestro", I, 3)])], cadena=True),
}

if __name__ == "__main__":
    for nombre, hacer in FIGURAS.items():
        (SALIDA / f"{nombre}.svg").write_text(hacer().replace("-miento", "miento").replace("-tación", "tación"), encoding="utf-8", newline="\n")
        print(nombre)
