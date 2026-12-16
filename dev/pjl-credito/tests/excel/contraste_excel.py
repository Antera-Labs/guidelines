#!/usr/bin/env python3
"""Contraste del motor de crédito con los libros Excel de la cooperativa (docs/compliance/22).

Solicitudes SINTÉTICAS (semilla fija) → los propios libros las calculan (LibreOffice) → se comparan con MotorScoring y
MotorNanocredito. Los libros se leen en local, no se copian al repositorio y no se usa ningún dato de socios.

  generar  --v15 <libro> --nano <libro> --dir <trabajo> [--casos 200]
  (LibreOffice)  ls <trabajo>/entrada/*.xlsx | xargs -n 100 soffice --headless --convert-to xlsx --outdir <trabajo>/calculado
  (motor)        ./gradlew contrasteExcel -Pvectores=<trabajo>/vectores.json -Psalida=<trabajo>/motor.json
  comparar --dir <trabajo> [--informe <archivo.json>]      sale con 1 si hay una diferencia no declarada
"""
import argparse
import json
import random
import sys
import warnings
from collections import Counter
from pathlib import Path

import openpyxl

warnings.filterwarnings('ignore', category=UserWarning)
EVAL, LEV, NANO = 'Evaluador_Scoring_v15', 'Levantamiento_Financiero', 'Evaluador_Nanocredito'
PERFIL = {1: '1 - Dependiente Formal', 2: '2 - Dependiente Informal', 3: '3 - Independiente / Microempresario',
          4: '4 - Mixto: Dep. Formal + Microemp.', 5: '5 - Mixto: Dep. Informal + Microemp.'}
GARANTIA = {'NINGUNA': '1 - Sin garantía', 'A11': '2 - A11', 'A12': '3 - A12', 'A13': '4 - A13', 'A16': '5 - A16', 'A17': '6 - A17'}
CIVIL = {'SOLTERO': '1 - Soltero', 'CASADO': '2 - Casado', 'DIVORCIADO': '3 - Divorciado', 'VIUDO': '4 - Viudo'}
# Veredicto del libro (B66, primeras palabras) → veredicto del motor
VEREDICTO = {
    'APROBACIÓN AUTÓNOMA / BACK': 'APROBACIÓN AUTÓNOMA / BACK', 'APROBACIÓN AUTÓNOMA / FÁB': 'APROBACIÓN AUTÓNOMA / FÁB',
    'APROBACIÓN CONDICIONADA': 'APROBACIÓN CONDICIONADA', 'NEGADO POR POLÍTICA FIN': 'NEGADO POR POLÍTICA FIN',
    'VIABLE POR COMPENSACIÓN': 'VIABLE POR COMPENSACIÓN', 'COMITÉ DE CRÉDITO': 'COMITÉ DE CRÉDITO', 'RECHAZADO': 'RECHAZADO'}


def vector_v15(r):
    """Sin mora, listas ni edad límite: esos filtros los añade el SAD (CU-3.1) y no existen en el libro."""
    consumo, garantia = r.random() < 0.5, r.choice(list(GARANTIA))
    monto = r.randrange(500, 20001, 100)
    formal, negocio = r.choice([0, r.randrange(400, 3000)]), r.choice([0, r.randrange(200, 3000)])
    return {
        'segmento': 'CONSUMO' if consumo else 'MICROCREDITO', 'subsegmento': '' if consumo else r.choice(['Minorista', 'Acumulación simple']),
        'monto': monto, 'plazo': 12 * r.randint(1, 6), 'tasa': r.choice([11, 14.5, 15.6, 18, 20, 22]), 'perfil': r.randint(1, 5),
        'estadoCivil': r.choice(list(CIVIL)), 'cargasFamiliares': r.randint(0, 5), 'edad': r.randint(21, 65),
        'ingresos': formal + negocio, 'ingresosFormales': formal, 'ingresosNegocio': negocio,
        'egresos': r.randrange(150, 900), 'cuotaSfn': r.choice([0, r.randrange(20, 400)]),
        'activos': r.randrange(0, 80000, 500), 'pasivos': r.randrange(0, 20000, 250), 'fortaleceActivos': r.random() < 0.5,
        'garantia': garantia, 'valorGarantia': 0 if garantia == 'NINGUNA' else round(monto * r.choice([0, 0.5, 1, 1.2, 1.5, 2])),
        'opsCanceladas': r.randint(0, 7), 'scoreBuro': 700, 'pdBuro': r.choice([0.01, 0.03, 0.065, 0.09, 0.14, 0.18, 0.3]),
        'tiempoTrabajoMeses': 12 * r.randint(0, 8)}


def vector_nano(r):
    # «Mujer cabeza de hogar» es un Sí/No en el libro; el motor lo deduce de sexo, estado civil y cargas
    hogar = r.random() < 0.5
    return {
        'segmento': 'MICROCREDITO', 'subsegmento': 'Nanocrédito digital', 'monto': r.choice([50, 100, 150, 200, 300, 400, 520, 600]),
        'plazo': r.randint(1, 6), 'tasa': 15.6, 'perfil': r.randint(1, 3), 'edad': r.choice([18, 21, 30, 45, 60, 70, 71]),
        'sexo': 'F' if hogar else 'M', 'estadoCivil': 'SOLTERO', 'cargasFamiliares': 1, 'ingresos': r.randrange(150, 2000, 10), 'egresos': 0,
        'cuotaSfn': r.choice([0, 0, r.randrange(10, 300)]), 'scoreBuro': 700, 'pdBuro': r.choice([0.01, 0.04, 0.06, 0.08, 0.1, 0.14, 0.2]),
        'demandaJudicial': r.random() < 0.1, 'identidadValidada': r.random() < 0.95, 'consultasBuro30d': r.randint(0, 6),
        'tiempoTrabajoMeses': 12 * r.randint(0, 4)}


def llenar_v15(libro, v):
    e, l = libro[EVAL], libro[LEV]
    l['H5'], l['H6'], l['I7'], l['H8'] = ('1 - Consumo' if v['segmento'] == 'CONSUMO' else '2 - Microcrédito'), v['monto'], v['plazo'], 'Mensual'
    l['C10'], l['C13'], l['D13'], l['H11'] = PERFIL[v['perfil']], v['edad'], CIVIL[v['estadoCivil']], v['cargasFamiliares'] + 1
    l['C11'] = l['C12'] = v['tiempoTrabajoMeses'] / 12
    l['I27'], l['I31'] = 'No', v['egresos']
    for c in ('I32', 'I33', 'I34', 'I35', 'I36'):
        l[c] = 0
    e['B10'], e['B12'], e['B15'], e['B16'] = v['tasa'] / 100, 'Sí' if v['fortaleceActivos'] else 'No', GARANTIA[v['garantia']], v['valorGarantia']
    e['B17'], e['B19'], e['B25'], e['B26'] = v['opsCanceladas'], v['pdBuro'], v['activos'], v['pasivos']
    e['B29'], e['B31'], e['B32'], e['B35'], e['B36'] = v['ingresosFormales'], v['ingresosNegocio'], 0, 0, v['cuotaSfn']


def llenar_nano(libro, v):
    e = libro[NANO]
    for celda, valor in {
        'B6': PERFIL[v['perfil']], 'B8': v['monto'], 'B9': v['plazo'], 'B11': v['edad'], 'B12': 'Sí' if v['sexo'] == 'F' else 'No',
        'B13': 'Validado' if v['identidadValidada'] else 'Pendiente', 'B14': v['tiempoTrabajoMeses'] / 12, 'B15': v['ingresos'],
        'B16': v['cuotaSfn'], 'B18': v['pdBuro'], 'B19': 0, 'B20': 'Sí' if v['demandaJudicial'] else 'No', 'B21': v['consultasBuro30d'],
    }.items():
        e[celda] = valor


def generar(a):
    r, d = random.Random(2100), Path(a.dir)
    (d / 'entrada').mkdir(parents=True, exist_ok=True)
    vectores = {'v15': [vector_v15(r) for _ in range(a.casos)], 'nano': [vector_nano(r) for _ in range(a.casos)]}
    for clase, libro, llenar in (('v15', a.v15, llenar_v15), ('nano', a.nano, llenar_nano)):
        for i, v in enumerate(vectores[clase]):
            copia = openpyxl.load_workbook(libro)
            llenar(copia, v)
            copia.save(d / 'entrada' / f'{clase}-{i:04d}.xlsx')
    (d / 'vectores.json').write_text(json.dumps(vectores, ensure_ascii=False), encoding='utf-8')
    print(f'{2 * a.casos} libros de trabajo en {d / "entrada"}')


def cifras_v15(v, m, e):
    """(concepto, valor del libro, valor del motor, tolerancia por el redondeo con que el motor expone cada cifra)."""
    d = m['detalle']
    liquido = e['F6'].value
    cifras = [
        ('cuota F5', e['F5'].value, m['cuota'], 0.0051), ('ingreso líquido F6', liquido, d['capacidad']['ingresoLiquido'], 0.0051),
        ('cuota máxima F8', max(0, e['F8'].value), d['capacidad']['cuotaMaxima'], 0.0051),
        ('endeudamiento F13', e['F13'].value if v['activos'] or v['fortaleceActivos'] else 99, d['solvencia']['endeudamientoProyectado'], 0.000051),
        ('z B57', e['B57'].value, m['z'], 1e-9), ('PD interna F57', e['F57'].value, d['riesgo']['pdInterna'], 0.0000051),
        ('PD maestra B58', e['B58'].value, d['riesgo']['pdMaestra'], 0.0000051), ('corte F58', e['F58'].value, d['riesgo']['corteApetito'], 0.0000051),
        ('carácter E40', e['E40'].value, d['cincoC']['caracter']['puntos'], 0.051),
        # La cuota entra redondeada a centavos: mueve la razón cuota/ingreso en la cuarta cifra
        ('capacidad E41', e['E41'].value, d['cincoC']['capacidad']['puntos'], 0.051 + (4 / liquido if liquido > 0 else 0)),
        ('capital E42', e['E42'].value, d['cincoC']['capital']['puntos'], 0.051),
        ('colateral E43', e['E43'].value, d['cincoC']['colateral']['puntos'], 0.051),
        ('condiciones E44', e['E44'].value, d['cincoC']['condiciones']['puntos'], 0.051),
        ('índice 5C E45', e['E45'].value, d['cincoC']['indice'], 0.0051 + (1.2 / liquido if liquido > 0 else 0)),
        ('LGD E49', e['E49'].value, d['pricing']['lgd'], 1e-9), ('EL E50', e['E50'].value, d['pricing']['perdidaEsperada'], 0.0000051),
        ('TNA* E51', e['E51'].value, d['pricing']['tnaOptima'], 0.0000051)]
    declaradas = []
    if d['pricing']['tasaAplicable'] == d['pricing']['tarifa']:      # misma tasa en ambos lados
        cifras.append(('margen neto E54', e['E54'].value, d['pricing']['margenNeto'], 0.0000051))
        esperado = next(x for k, x in VEREDICTO.items() if e['B66'].value.startswith(k))
        cifras.append(('veredicto B66', esperado, m['detalle']['veredicto'][:len(esperado)], 0))
    else:
        declaradas.append('tasa: el motor la sube a la TNA* hasta el techo legal (CU-4.3); el libro evalúa la tasa pactada')
    return cifras, declaradas


def cifras_nano(v, m, e):
    d, p = m['detalle'], m['detalle']['puntaje']
    rechazado = e['E14'].value.startswith('RECHAZADO')
    nivel = {'NIVEL O': 'ORO', 'NIVEL P': 'PLATA', 'NIVEL B': 'BRONCE'}.get(e['F29'].value[:7], 'RECHAZO')
    cifras = [
        ('cuota E5', e['E5'].value, m['cuota'], 0.0051), ('RCI E7', e['E7'].value, m['rci'], 0.00006 + 0.005 / v['ingresos']),
        ('carga E8', e['E8'].value, m['endeudamiento'], 0.00006 + 0.005 / v['ingresos']),
        ('buró E25', e['E25'].value, p['buro'], 0), ('capacidad E26', e['E26'].value, p['capacidad'], 0),
        ('estabilidad E27', e['E27'].value, p['estabilidad'], 0), ('inclusión E28', e['E28'].value, p['inclusion'], 0),
        ('filtros E14', rechazado, not m['superaFiltros'], 0), ('nivel F29', nivel, p['nivel'], 0),
        ('LGD E42', e['E42'].value, d['pricing']['lgd'], 1e-9),
        ('PD del nivel E43', 2 * e['E43'].value - v['pdBuro'], d['riesgo']['pdNivel'], 0.0000051),
        ('TNA* E45 con 60/40', e['B42'].value + e['B43'].value + e['B44'].value + (0.6 * d['riesgo']['pdNivel'] + 0.4 * v['pdBuro']) * e['E42'].value,
         d['pricing']['tnaOptima'], 0.0000051),
        ('dictamen B38', e['B38'].value.startswith('APROBADO'), m['dictamen'] == 'APROBADO', 0)]
    if m['dictamen'] == 'APROBADO':
        cifras += [('cupo B36', e['B36'].value, m['oferta']['monto'], 0.0051), ('plazo B33', min(v['plazo'], e['B33'].value), m['oferta']['plazo'], 0)]
    return cifras, ['PD: el libro combina 50/50 y el motor 60/40 (SAD §4.3)']


def comparar(a):
    d = Path(a.dir)
    vectores, motor = (json.loads((d / f'{n}.json').read_text(encoding='utf-8')) for n in ('vectores', 'motor'))
    informe = {'datos': 'solicitudes sintéticas (semilla 2100); los libros no están en Git', 'modulos': {}}
    fallos = 0
    for clase, hoja, cifras_de in (('v15', EVAL, cifras_v15), ('nano', NANO, cifras_nano)):
        iguales, distintas, declaradas, dictamenes, peor = Counter(), [], Counter(), Counter(), {}
        for i, (v, m) in enumerate(zip(vectores[clase], motor[clase], strict=True)):
            e = openpyxl.load_workbook(d / 'calculado' / f'{clase}-{i:04d}.xlsx', data_only=True)[hoja]
            cifras, dec = cifras_de(v, m, e)
            declaradas.update(dec)
            dictamenes[m['dictamen']] += 1
            for nombre, libro, mio, tol in cifras:
                numerico = isinstance(libro, (int, float)) and not isinstance(libro, bool)
                delta = abs(libro - float(mio)) if numerico else float(libro != mio)
                peor[nombre] = max(peor.get(nombre, 0.0), delta)
                if delta <= tol:
                    iguales[nombre] += 1
                else:
                    distintas.append({'caso': i, 'cifra': nombre, 'libro': libro, 'motor': mio})
        fallos += len(distintas)
        informe['modulos'][clase] = {
            'casos': len(motor[clase]), 'comparaciones': iguales.total() + len(distintas), 'coinciden': iguales.total(), 'distintas': distintas,
            'por_cifra': dict(iguales), 'diferencia_maxima': {k: round(x, 9) for k, x in peor.items()},
            'diferencias_declaradas': dict(declaradas), 'dictamenes_del_motor': dict(dictamenes)}
        print(f'{clase}: {len(motor[clase])} casos · {iguales.total()} de {iguales.total() + len(distintas)} comparaciones coinciden · {dict(dictamenes)}')
        for x in distintas[:15]:
            print('  DISTINTA', x)
        for k, n in declaradas.items():
            print(f'  declarada en {n} casos · {k}')
    if a.informe:
        Path(a.informe).write_text(json.dumps(informe, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
    return 1 if fallos else 0


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    s = p.add_subparsers(dest='accion', required=True)
    g = s.add_parser('generar')
    g.add_argument('--v15', required=True)
    g.add_argument('--nano', required=True)
    g.add_argument('--casos', type=int, default=200)
    c = s.add_parser('comparar')
    c.add_argument('--informe')
    for x in (g, c):
        x.add_argument('--dir', required=True)
    a = p.parse_args()
    return generar(a) if a.accion == 'generar' else comparar(a)


if __name__ == '__main__':
    sys.exit(main())
