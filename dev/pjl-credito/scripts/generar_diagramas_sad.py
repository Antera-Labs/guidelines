#!/usr/bin/env python3
"""Genera los diagramas DC-00…DC-06 y el modelo entidad-relación del SAD v2.2.0 a partir del código y del SQL reales.

Las clases, métodos, tablas y columnas se leen de core-api, shared/core-security y database/01_esquema.sql: si el diagrama
nombra algo que no existe, el script falla. Los demás diagramas (secuencia, componentes, despliegue, ciclo de vida del
modelo, scoring y seguridad) se editan a mano en la misma carpeta y aquí solo se comprueban sus referencias al código.

Uso (desde dev/pjl-credito):
  python3 scripts/generar_diagramas_sad.py              # escribe los .puml generados y comprueba todos
  python3 scripts/generar_diagramas_sad.py --verificar  # no escribe: falla si hay cambios o referencias inexistentes
Imágenes: plantuml -tpng -o ../img docs/V9/diagramas/*.puml (desde la raíz del repositorio)
"""
import argparse
import re
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1]
SALIDA = RAIZ.parents[1] / 'docs' / 'V9' / 'diagramas'
FUENTES = [RAIZ / 'core-api/src/main/groovy', RAIZ / 'shared/core-security/src/main/groovy']

ESTILO = '''skinparam dpi 170
skinparam shadowing false
skinparam defaultFontName Liberation Sans
skinparam defaultFontSize 12
skinparam roundCorner 6
skinparam ArrowColor #3D4B45
skinparam ArrowFontSize 11
skinparam titleFontSize 15
skinparam legendFontSize 11
skinparam legendBackgroundColor #FFFFFF
skinparam legendBorderColor #B9C4BE
skinparam class {
  BorderColor #5B6B64
  BackgroundColor #FFFFFF
  BackgroundColor<<boundary>> #E6F0FA
  BackgroundColor<<control>> #E7F4EA
  BackgroundColor<<entity>> #FFF6DD
  BackgroundColor<<adaptador>> #F1EAF8
  BackgroundColor<<rol>> #F4F4F4
  AttributeFontSize 11
}
hide circle
hide empty members
skinparam classAttributeIconSize 0
skinparam nodesep 22
skinparam ranksep 38
'''

# ---------------------------------------------------------------------------------------------------------------------
#  Lectura del código
# ---------------------------------------------------------------------------------------------------------------------


def leer_clases():
    """Nombre de clase → cuerpo de código."""
    clases = {}
    for carpeta in FUENTES:
        for archivo in sorted(carpeta.rglob('*.groovy')):
            texto = archivo.read_text(encoding='utf-8')
            cortes = list(re.finditer(r'^(?:abstract |final )*(?:class|interface|enum) (\w+)', texto, re.M))
            for i, m in enumerate(cortes):
                fin = cortes[i + 1].start() if i + 1 < len(cortes) else len(texto)
                clases[m.group(1)] = texto[m.start():fin]
    return clases


def leer_tablas():
    """Tabla → (columnas {nombre: tipo}, claves primarias, claves foráneas {columna: (tabla, obligatoria, única)})."""
    sql = re.sub(r'--[^\n]*', '', (RAIZ / 'database/01_esquema.sql').read_text(encoding='utf-8'))
    tablas = {}
    for sentencia in sql.split('CREATE TABLE ')[1:]:
        tabla, cuerpo = sentencia.split('\n)', 1)[0].split(' (', 1)
        cols, pk, fk = {}, set(), {}
        for linea in cuerpo.splitlines():
            c = re.match(r'^  (\w+)\s+((?:NUMBER|VARCHAR2|CHAR|DATE|TIMESTAMP|CLOB)(?:\([^)]*\))?)', linea)
            if not c:
                continue
            cols[c.group(1).lower()] = c.group(2)
            if 'PRIMARY KEY' in linea:
                pk.add(c.group(1).lower())
            r = re.search(r'REFERENCES (\w+)', linea)
            if r:
                col = c.group(1).lower()
                unica = ' UNIQUE' in linea or 'PRIMARY KEY' in linea or re.search(rf'UNIQUE \({col}\)', cuerpo, re.I)
                fk[col] = (r.group(1).lower(), 'NOT NULL' in linea or 'PRIMARY KEY' in linea, bool(unica))
        tablas[tabla.lower()] = (cols, pk, fk)
    for t, col, ref in re.findall(r'ALTER TABLE (\w+) ADD CONSTRAINT \w+ FOREIGN KEY \((\w+)\) REFERENCES (\w+)', sql):
        tablas[t.lower()][2][col.lower()] = (ref.lower(), False, False)
    return tablas


CLASES, TABLAS = leer_clases(), leer_tablas()
PAQUETE = {m.lower() for m in re.findall(r'(?:PROCEDURE|FUNCTION) (\w+)',
           (RAIZ / 'database/03_pkg_credito.sql').read_text(encoding='utf-8').split('PACKAGE BODY')[0])}
VISTAS = {v.lower() for v in re.findall(r'VIEW (\w+)', (RAIZ / 'database/04_vistas.sql').read_text(encoding='utf-8'), re.I)}
COMPLEMENTARIAS = {'par_definicion', 'par_valor', 'int_mensaje_salida', 'int_operacion_core', 'int_aviso', 'rep_diario', 'lop_texto', 'lop_supresion', 'lop_archivo_borrar', 'ver_esquema'}


def firma(clase, metodo):
    """Firma UML del método real: «+ crear(f: Map, canal: String): Map»."""
    m = re.search(r'(?m)^ {4}(?:@.*?\) |@\w+ )?((?:(?:private|protected|public|static|synchronized|final) )*)'
                  r'(<\w+> )?([\w.]+(?:<.+?>)?(?:\[\])?) ' + re.escape(metodo) + r'\(', CLASES[clase])
    if not m or m.group(3) in ('return', 'new', 'throw'):
        raise SystemExit(f'El diagrama nombra un método que no existe: {clase}.{metodo}')
    i, nivel, inicio = m.end(), 1, m.end()
    cuerpo = CLASES[clase]
    while nivel:
        nivel += {'(': 1, ')': -1}.get(cuerpo[i], 0)
        i += 1
    partes, nivel, actual = [], 0, ''
    for c in cuerpo[inicio:i - 1]:
        nivel += {'(': 1, ')': -1, '<': 1, '>': -1}.get(c, 0)
        if c == ',' and not nivel:
            partes.append(actual)
            actual = ''
        else:
            actual += c
    partes.append(actual)
    params = []
    for p in (x.strip() for x in partes):
        if not p:
            continue
        p = re.sub(r'@\w+(?:\([^)]*\))? ?', '', p).split('=')[0].strip()
        tipo, _, nombre = p.rpartition(' ')
        params.append(f'{nombre}: {re.sub("<.*>", "", tipo).split(".")[-1]}')
    tipo = re.sub(r'<(?!Map|Long|String).*>', '', m.group(3))
    visib = '-' if 'private' in m.group(1) else '+'
    estatico = '{static} ' if 'static' in m.group(1) else ''
    texto = ', '.join(params)
    if len(texto) > 62:
        texto = ', '.join(p.split(':')[0] for p in params)
    if len(texto) > 62:
        texto = texto[:texto.rfind(',', 0, 56)] + ', …'
    return f'  {visib} {estatico}{metodo}({texto}){"" if tipo == "void" else ": " + tipo}'


def clase(nombre, estereotipo, metodos=(), alias=None):
    if nombre not in CLASES:
        raise SystemExit(f'El diagrama nombra una clase que no existe: {nombre}')
    cuerpo = '\n'.join(firma(nombre, m) for m in metodos)
    return f'class {nombre} <<{estereotipo}>> {{\n{cuerpo}\n}}' if cuerpo else f'class {nombre} <<{estereotipo}>>'


def tabla(nombre, columnas=(), estereotipo='entity'):
    if nombre not in TABLAS:
        raise SystemExit(f'El diagrama nombra una tabla que no existe: {nombre}')
    cols, pk, fk = TABLAS[nombre]
    filas = []
    for c in list(pk) + [x for x in columnas if x not in pk]:
        if c not in cols:
            raise SystemExit(f'El diagrama nombra una columna que no existe: {nombre}.{c}')
        marca = ' «PK»' if c in pk else ''
        marca += ' «FK»' if c in fk else ''
        filas.append('  {field} ' + f'{c}: {cols[c]}{marca}')
    return f'class {nombre} <<{estereotipo}>> {{\n' + '\n'.join(filas) + '\n}'


def rol(nombre, texto):
    if not re.search(rf'\b{nombre}\b', CLASES['Rol']):
        raise SystemExit(f'El diagrama nombra un rol que no existe: {nombre}')
    return f'class "{texto}\\nrol {nombre}" as R_{nombre} <<rol>>'


def legenda(pares):
    filas = '\n'.join(f'| {a} | {b} |' for a, b in pares)
    return f'legend bottom\n|= Clase del diccionario (SAD §6.3) |= Realización en el código |\n{filas}\nendlegend'


def cuadricula(filas):
    """Enlaces ocultos que fijan filas y columnas; las relaciones no influyen en la posición (norank)."""
    enlaces = []
    for i, fila in enumerate(filas):
        enlaces += [f'{a} -[hidden]right- {b}' for a, b in zip(fila, fila[1:])]
        if i:
            enlaces += [f'{filas[i - 1][min(j, len(filas[i - 1]) - 1)]} -[hidden]down- {x}' for j, x in enumerate(fila)]
    return enlaces


def sin_rango(relacion):
    """La flecha se dibuja, pero no mueve las clases de su lugar en la cuadrícula."""
    return re.sub(r'(?<= )(\*?)(-+|\.+)(?:\w+-)?(>?)(?= )', lambda m: f"{m.group(1)}{m.group(2)[0]}[norank]{m.group(2)[0]}{m.group(3)}", relacion, count=1)


def diagrama(nombre, titulo, bloques, relaciones, pares, filas=()):
    partes = [f'@startuml {nombre}', "' Generado por dev/pjl-credito/scripts/generar_diagramas_sad.py: no editar a mano.", ESTILO,
              f'title {titulo}', '']
    for _, elementos in bloques:
        partes += [*elementos, '']
    partes += cuadricula(filas) + [sin_rango(r) for r in relaciones]
    partes += ['', legenda(pares), '@enduml', '']
    return '\n'.join(partes)


# ---------------------------------------------------------------------------------------------------------------------
#  Diagramas de clases (patrón BCE: frontera → control → entidad, con adaptadores de integración)
# ---------------------------------------------------------------------------------------------------------------------

def dc01():
    return diagrama('dc-01', 'DC-01 · Solicitud y captación (CU-01)', [
        ('roles', [rol('SOCIO', 'ClienteSolicitante'), rol('ASESOR', 'AsesorNegocios'), rol('CUMPLIMIENTO', 'OficialCumplimientoPLAFT')]),
        ('frontera', [clase('MovilController', 'boundary', ['crear', 'identidad', 'documento', 'enviar']),
                      clase('SolicitudController', 'boundary', ['crear', 'kyc', 'documento'])]),
        ('control', [clase('SolicitudServicio', 'control', ['crear', 'validarIdentidad', 'registrarDocumento']),
                     clase('ConsentimientoServicio', 'control', ['firmar', 'revocar']), clase('Cedula', 'control')]),
        ('adaptadores', [clase('ServiciosExternosCliente', 'adaptador', ['registroCivil', 'listasRestrictivas']),
                         clase('NubePrivadaCliente', 'adaptador', ['guardarDocumento', 'leerDocumento'])]),
        ('entidad', [tabla('tb_consentimiento_lopdp', ['id_socio', 'firma_hash', 'vigente_hasta', 'revocado']),
                     tabla('tb_solicitud_credito', ['id_socio', 'id_producto', 'destino', 'monto_solicitado', 'plazo_meses', 'estado']),
                     tabla('tb_validacion_kyc', ['id_solicitud', 'cedula_verificada', 'datos_validados', 'lista_uafe', 'resultado']),
                     tabla('tb_documento', ['id_solicitud', 'tipo', 'hash_sha256', 'garantia', 'valor_garantia'])]),
    ], [
        'R_SOCIO --> MovilController : solicita desde la app', 'R_ASESOR --> SolicitudController : registra en agencia',
        'R_CUMPLIMIENTO --> tb_validacion_kyc : revisa BLOQUEADA',
        'MovilController --> SolicitudServicio', 'SolicitudController --> SolicitudServicio', 'MovilController --> ConsentimientoServicio',
        'SolicitudServicio ..> Cedula : valida', 'SolicitudServicio --> ServiciosExternosCliente : CU-1.2',
        'SolicitudServicio --> NubePrivadaCliente : CU-1.3', 'ConsentimientoServicio --> tb_consentimiento_lopdp : firma',
        'SolicitudServicio --> tb_solicitud_credito : CU-1.1', 'SolicitudServicio --> tb_validacion_kyc', 'SolicitudServicio --> tb_documento',
        'tb_consentimiento_lopdp "0..1" -- "0..*" tb_solicitud_credito', 'tb_solicitud_credito "1" *-- "0..1" tb_validacion_kyc',
        'tb_solicitud_credito "1" *-- "0..*" tb_documento',
    ], [('RecepcionDeSolicitud, BDSolicitudes', 'SolicitudServicio.crear · tb_solicitud_credito'),
        ('ValidacionDeIdentidadKYC, ServicioRegistroCivil', 'SolicitudServicio.validarIdentidad · ServiciosExternosCliente · tb_validacion_kyc'),
        ('RecoleccionDocumental, RepositorioExpedienteDigital', 'SolicitudServicio.registrarDocumento · NubePrivadaCliente · tb_documento')],
        [['R_ASESOR','R_SOCIO','R_CUMPLIMIENTO'],['SolicitudController','MovilController'],['SolicitudServicio','ConsentimientoServicio','Cedula'],['ServiciosExternosCliente','NubePrivadaCliente'],['tb_validacion_kyc','tb_solicitud_credito','tb_consentimiento_lopdp'],['tb_documento']])


def dc02():
    return diagrama('dc-02', 'DC-02 · Recolección y consolidación de datos (CU-02)', [
        ('roles', [rol('ANALISTA', 'AnalistaCreditoDatos')]),
        ('frontera', [clase('SolicitudController', 'boundary', ['datosInternos', 'datosExternos'])]),
        ('control', [clase('SolicitudServicio', 'control', ['validarDatosInternos', 'validarDatosExternos', 'procesar', 'consultarExternosEnParalelo']),
                     clase('EvaluacionServicio', 'control', ['armarEntrada', 'guardarVector']), clase('DatosConsolidados', 'control')]),
        ('adaptadores', [clase('CoreBancarioCliente', 'adaptador', ['socio']),
                         clase('ServiciosExternosCliente', 'adaptador', ['buro', 'centralRiesgos'])]),
        ('entidad', [tabla('tb_datos_internos', ['antiguedad_meses', 'saldo_ahorros', 'max_dias_mora_historico', 'comportamiento']),
                     tabla('tb_consulta_externa', ['id_solicitud', 'id_consentimiento', 'fuente', 'score_buro', 'deuda_vencida', 'consultas_30d']),
                     tabla('tb_feature_vector_local', ['id_solicitud', 'version_variables', 'variables', 'valores_imputados'])]),
    ], [
        'R_ANALISTA --> SolicitudController', 'SolicitudController --> SolicitudServicio',
        'SolicitudServicio --> CoreBancarioCliente : CU-2.1', 'SolicitudServicio --> ServiciosExternosCliente : CU-2.2 (en paralelo)',
        'SolicitudServicio ..> DatosConsolidados : publica', 'DatosConsolidados ..> EvaluacionServicio : dispara CU-03',
        'SolicitudServicio --> tb_datos_internos', 'SolicitudServicio --> tb_consulta_externa', 'EvaluacionServicio --> tb_feature_vector_local : CU-2.3',
    ], [('RecoleccionDatosInternos, CoreBancarioDatosInternos', 'SolicitudServicio.validarDatosInternos · CoreBancarioCliente · tb_datos_internos'),
        ('ConsultaDatosExternos, BuroCentralRiesgosSBSEPS', 'SolicitudServicio.validarDatosExternos · ServiciosExternosCliente · tb_consulta_externa'),
        ('IntegracionYLimpiezaDatos, MotorIntegracionDatos', 'EvaluacionServicio.armarEntrada/guardarVector · tb_feature_vector_local')],
        [['R_ANALISTA','SolicitudController'],['SolicitudServicio','DatosConsolidados'],['CoreBancarioCliente','ServiciosExternosCliente','EvaluacionServicio'],['tb_datos_internos','tb_consulta_externa','tb_feature_vector_local']])


def dc03():
    return diagrama('dc-03', 'DC-03 · Evaluación y cálculo del score (CU-03, automático)', [
        ('control', [clase('DatosConsolidados', 'control'),
                     clase('EvaluacionServicio', 'control', ['alConsolidar', 'recuperarPendientes', 'evaluar', 'aplicarParametros', 'guardarEvaluacion'])]),
        ('motores', [clase('MotorScoring', 'control', ['evaluar', 'glm', 'pisoInec', 'cuotaFrancesa', 'pdDesdeScoreBuro', 'scoreDesdePd', 'garantiaPropuesta', 'margenRaroc', 'raroc']),
                     clase('MotorNanocredito', 'control', ['evaluar', 'parametros', 'tasaPara']),
                     clase('ParametroServicio', 'control', ['paraEvaluacion', 'faltantesOficiales'])]),
        ('adaptadores', [clase('ScoringMlCliente', 'adaptador', ['pd', 'explicacion']),
                         'class "scoring-ml\\n(FastAPI: XGBoost + RAG TF-IDF)" as ML <<adaptador>>']),
        ('entidad', [tabla('tb_feature_vector_local', ['id_solicitud', 'variables']),
                     tabla('tb_evaluacion', ['id_solicitud', 'supera_filtros', 'ratio_cuota_ingreso', 'pd_interna', 'pd_buro', 'pd_maestra', 'score_num', 'categoria', 'tasa_raroc', 'factores_json']),
                     tabla('par_valor', ['codigo', 'id_producto', 'valor', 'origen', 'estado'])]),
    ], [
        'DatosConsolidados ..> EvaluacionServicio : evento (tras el commit)',
        'EvaluacionServicio --> MotorScoring : productos KISS GLM v15', 'EvaluacionServicio --> MotorNanocredito : producto 25',
        'MotorNanocredito ..> MotorScoring : fórmulas comunes', 'EvaluacionServicio --> ParametroServicio', 'EvaluacionServicio --> ScoringMlCliente',
        'ScoringMlCliente ..> ML : HTTP · respaldo: GLM v15', 'EvaluacionServicio --> tb_feature_vector_local', 'EvaluacionServicio --> tb_evaluacion',
        'ParametroServicio --> par_valor : vigente y aprobado',
    ], [('FiltroPolitica, MotorReglasPoliticas', 'MotorScoring.evaluar (filtros) · tb_evaluacion.supera_filtros'),
        ('AnalisisCapacidadDePago, MotorFinancieroCapacidad', 'MotorScoring.pisoInec/cuotaFrancesa · tb_evaluacion.ratio_cuota_ingreso'),
        ('AplicacionModeloScoring, MotorScoring_GLM_v15_y_scoring_ml', 'MotorScoring.glm/evaluar + ScoringMlCliente.pd · tb_evaluacion.pd_*'),
        ('SegmentacionRiesgoCrediticio, MotorSegmentacionRiesgo', 'MotorScoring.scoreDesdePd y cortes A–E · tb_evaluacion.categoria')],
        [['DatosConsolidados','EvaluacionServicio'],['MotorNanocredito','ScoringMlCliente'],['MotorScoring','ParametroServicio'],['tb_evaluacion','tb_feature_vector_local','par_valor','ML']])


def dc04():
    return diagrama('dc-04', 'DC-04 · Decisión crediticia (CU-04)', [
        ('roles', [rol('ANALISTA', 'AnalistaCredito'), rol('COMITE', 'ComiteCredito')]),
        ('frontera', [clase('DecisionController', 'boundary', ['derivar', 'fallo', 'condiciones'])]),
        ('control', [clase('EvaluacionServicio', 'control', ['evaluar', 'guardarCondiciones', 'resultado']),
                     clase('SolicitudServicio', 'control', ['derivarComite', 'resolverComite', 'definirCondiciones']),
                     clase('MotorScoring', 'control', ['condiciones', 'techoTna', 'plazoNecesario'])]),
        ('entidad', [tabla('tb_evaluacion', ['id_solicitud', 'score_num', 'categoria']),
                     tabla('tb_decision', ['id_evaluacion', 'id_solicitud', 'instancia', 'veredicto_maestro', 'cruce_score_monto', 'cumple_politica', 'acta_comite', 'usuario_dec']),
                     tabla('tb_condicion_credito', ['monto_aprobado', 'plazo_meses', 'tasa_nominal', 'tipo_garantia', 'definido_por']),
                     tabla('tb_producto_credito', ['subsegmento', 'monto_maximo', 'plazo_maximo_meses', 'tasa_referencial'])]),
    ], [
        'R_ANALISTA --> DecisionController', 'R_COMITE --> DecisionController : fallo con acta', 'DecisionController --> SolicitudServicio',
        'EvaluacionServicio --> tb_decision : CU-4.1 MATRIZ_AUTOMATICA', 'SolicitudServicio --> tb_decision : CU-4.2 COMITE',
        'SolicitudServicio --> MotorScoring : CU-4.3', 'EvaluacionServicio --> MotorScoring', 'SolicitudServicio --> tb_condicion_credito',
        'MotorScoring ..> tb_producto_credito : tarifario', 'tb_evaluacion "1" -- "0..*" tb_decision',
    ], [('EvaluacionMatrizDecision, MotorMatrizDecisionBDDictamenes', 'EvaluacionServicio.evaluar · tb_decision (MATRIZ_AUTOMATICA)'),
        ('RevisionManualComite, BDResolucionesActasComite', 'SolicitudServicio.derivarComite/resolverComite · tb_decision (COMITE)'),
        ('DefinicionCondicionesCrediticias, BDTarifarioCondiciones', 'SolicitudServicio.definirCondiciones · MotorScoring.condiciones · tb_condicion_credito, tb_producto_credito')],
        [['R_ANALISTA','R_COMITE'],['DecisionController','EvaluacionServicio'],['SolicitudServicio','MotorScoring'],['tb_decision','tb_condicion_credito','tb_producto_credito'],['tb_evaluacion']])


def dc05():
    return diagrama('dc-05', 'DC-05 · Formalización y desembolso (CU-05)', [
        ('roles', [rol('OPERACIONES', 'OficialOperaciones'), rol('JEFE_AGENCIA', 'JefeAgencia'), rol('SOCIO', 'SocioSolicitante')]),
        ('frontera', [clase('FormalizacionController', 'boundary', ['validar', 'formalizar', 'desembolsar', 'legalizar']),
                      clase('MovilController', 'boundary', ['aceptar', 'desistir'])]),
        ('control', [clase('SolicitudServicio', 'control', ['validarExpediente', 'aceptarOferta', 'formalizar', 'desistir', 'desembolsar', 'legalizar']),
                     clase('ContabilidadServicio', 'control', ['desembolso', 'partidasDesembolso'])]),
        ('adaptadores', [clase('CoreBancarioCliente', 'adaptador', ['acreditar']), clase('BandejaSalida', 'adaptador', ['registrar'])]),
        ('entidad', ['class PKG_CREDITO <<entity>> {\n  desembolsar()\n  generar_tabla_amortizacion()\n  legalizar_pagare()\n}',
                     tabla('tb_condicion_credito', ['aceptada_socio', 'contrato_firmado', 'pagare_firmado', 'monto_esperado', 'legalizado_por']),
                     tabla('tb_credito', ['id_solicitud', 'tipo_operacion', 'id_credito_origen', 'monto', 'valor_desgravamen', 'estado']),
                     tabla('tb_cuota', ['id_credito', 'numero', 'capital', 'interes', 'estado'])]),
    ], [
        'R_OPERACIONES --> FormalizacionController', 'R_JEFE_AGENCIA --> FormalizacionController : legaliza', 'R_SOCIO --> MovilController : acepta o desiste',
        'FormalizacionController --> SolicitudServicio', 'MovilController --> SolicitudServicio', 'SolicitudServicio --> PKG_CREDITO : CU-5.3',
        'SolicitudServicio --> CoreBancarioCliente : acredita el Monto Esperado', 'SolicitudServicio --> ContabilidadServicio', 'ContabilidadServicio --> BandejaSalida : MovimientoContable',
        'SolicitudServicio --> tb_condicion_credito : CU-5.2', 'PKG_CREDITO --> tb_credito', 'PKG_CREDITO --> tb_cuota', 'tb_credito "1" *-- "1..*" tb_cuota',
    ], [('ValidacionExpediente', 'SolicitudServicio.validarExpediente'),
        ('InstrumentacionYFirma, SistemaContratosBDGarantias', 'SolicitudServicio.formalizar · tb_condicion_credito, tb_documento'),
        ('DesembolsoYLegalizacion, CoreCooperativa', 'SolicitudServicio.desembolsar/legalizar · PKG_CREDITO · CoreBancarioCliente · tb_credito')],
        [['R_OPERACIONES','R_JEFE_AGENCIA','R_SOCIO'],['FormalizacionController','MovilController'],['SolicitudServicio','ContabilidadServicio'],['tb_condicion_credito','CoreBancarioCliente','BandejaSalida'],['PKG_CREDITO','tb_credito','tb_cuota']])


def dc06():
    return diagrama('dc-06', 'DC-06 · Seguimiento y cobranza (CU-06)', [
        ('roles', [rol('CARTERA', 'AnalistaCarteraRiesgos'), rol('COBRANZA', 'GestorCobranza')]),
        ('frontera', [clase('CarteraController', 'boundary', ['cartera', 'alertas', 'asignar', 'ejecutar', 'provisiones']),
                      clase('ReporteController', 'boundary', ['diarios', 'diario', 'backtesting'])]),
        ('control', [clase('Programador', 'control', ['monitoreoDiario', 'provisionesDiarias', 'recuperarEvaluaciones']),
                     clase('CandadoProgramador', 'control', ['unaVezAlDia']),
                     clase('CarteraServicio', 'control', ['monitorear', 'asignarCobranza', 'ejecutarCobranza', 'pagar', 'calcularProvisiones']),
                     clase('ReporteServicio', 'control', ['generarDiario', 'backtestingNanocredito']),
                     clase('ContabilidadServicio', 'control', ['pago', 'provision'])]),
        ('entidad', ['class PKG_CREDITO <<entity>> {\n  actualizar_cartera()\n  registrar_pago()\n  calcular_provisiones()\n  generar_reporte_diario()\n}',
                     tabla('tb_alerta_cartera', ['id_credito', 'tipo', 'severidad', 'atendida']),
                     tabla('tb_gestion_cobranza', ['id_credito', 'fase', 'accion', 'resultado', 'id_usuario']),
                     tabla('tb_provision', ['periodo', 'id_credito', 'pd', 'lgd', 'ead', 'perdida_esperada']),
                     tabla('rep_diario', ['periodo', 'contenido'])]),
    ], [
        'R_CARTERA --> CarteraController', 'R_COBRANZA --> CarteraController', 'R_CARTERA --> ReporteController',
        'Programador --> CandadoProgramador : una réplica por día', 'Programador --> CarteraServicio : CU-6.1 y CU-6.3', 'Programador --> ReporteServicio',
        'CarteraController --> CarteraServicio', 'ReporteController --> ReporteServicio', 'CarteraServicio --> ContabilidadServicio',
        'CarteraServicio --> PKG_CREDITO', 'ReporteServicio --> PKG_CREDITO', 'CarteraServicio --> tb_gestion_cobranza : CU-6.2',
        'PKG_CREDITO --> tb_alerta_cartera', 'PKG_CREDITO --> tb_provision', 'PKG_CREDITO --> rep_diario', 'tb_alerta_cartera "0..1" -- "0..*" tb_gestion_cobranza',
    ], [('MonitoreoCarteraActiva, BDMonitoreoCarteraAlertas', 'Programador.monitoreoDiario · PKG_CREDITO · tb_alerta_cartera'),
        ('EjecucionGestionCobranza, SistemaCobranzaClienteDeudor', 'CarteraServicio.asignarCobranza/ejecutarCobranza · tb_gestion_cobranza'),
        ('CalculoProvisionesContables, SistemaContableBDProvisiones', 'CarteraServicio.calcularProvisiones · ContabilidadServicio · tb_provision')],
        [['R_COBRANZA','R_CARTERA'],['CarteraController','ReporteController'],['Programador','CandadoProgramador'],['CarteraServicio','ReporteServicio'],['tb_gestion_cobranza','ContabilidadServicio'],['tb_alerta_cartera','PKG_CREDITO'],['tb_provision','rep_diario']])


def dc00():
    etapas = [
        ('1. Solicitud y captación (DC-01)', ['SolicitudController', 'MovilController', 'SolicitudServicio', 'ConsentimientoServicio'], ['tb_solicitud_credito', 'tb_consentimiento_lopdp', 'tb_validacion_kyc', 'tb_documento']),
        ('2. Recolección y consolidación (DC-02)', ['DatosConsolidados'], ['tb_datos_internos', 'tb_consulta_externa', 'tb_feature_vector_local']),
        ('3. Evaluación y score (DC-03)', ['EvaluacionServicio', 'MotorScoring', 'MotorNanocredito'], ['tb_evaluacion']),
        ('4. Decisión (DC-04)', ['DecisionController'], ['tb_decision', 'tb_condicion_credito']),
        ('5. Formalización y desembolso (DC-05)', ['FormalizacionController', 'ContabilidadServicio'], ['tb_credito', 'tb_cuota']),
        ('6. Seguimiento y cobranza (DC-06)', ['CarteraController', 'Programador', 'CarteraServicio'], ['tb_alerta_cartera', 'tb_gestion_cobranza', 'tb_provision', 'tb_pago']),
    ]
    frontera = {n for n in CLASES if n.endswith('Controller')}
    partes = ['@startuml dc-00', "' Generado por dev/pjl-credito/scripts/generar_diagramas_sad.py: no editar a mano.", ESTILO, 'hide members',
              'skinparam packageBorderColor #8A9A92', 'skinparam packageFontSize 13', 'title DC-00 · Diagrama de clases general integrado (6 etapas, patrón BCE)', '']
    for i, (titulo, codigo, tablas) in enumerate(etapas, 1):
        partes.append(f'package "{titulo}" as E{i} {{')
        partes += ['  ' + clase(c, 'boundary' if c in frontera else 'control') for c in codigo]
        for t in tablas:
            if t not in TABLAS:
                raise SystemExit(f'Tabla inexistente: {t}')
            partes.append(f'  class {t} <<entity>>')
        partes.append('}')
    partes += ['package "Adaptadores de integración" as A {'] + ['  ' + clase(c, 'adaptador') for c in
              ('ScoringMlCliente', 'ServiciosExternosCliente', 'NubePrivadaCliente', 'CoreBancarioCliente', 'BandejaSalida')] + ['}']
    partes += cuadricula([
        ['SolicitudController', 'MovilController', 'ConsentimientoServicio'], ['tb_validacion_kyc', 'SolicitudServicio', 'tb_consentimiento_lopdp'], ['tb_documento', 'tb_solicitud_credito'],
        ['DatosConsolidados', 'tb_datos_internos', 'tb_consulta_externa', 'tb_feature_vector_local'],
        ['EvaluacionServicio', 'MotorScoring', 'DecisionController'], ['tb_evaluacion', 'MotorNanocredito', 'tb_decision', 'tb_condicion_credito'],
        ['FormalizacionController', 'ContabilidadServicio', 'CarteraController', 'Programador'], ['tb_credito', 'tb_cuota', 'CarteraServicio', 'tb_pago'],
        ['ScoringMlCliente', 'ServiciosExternosCliente', 'tb_alerta_cartera', 'tb_gestion_cobranza', 'tb_provision'], ['NubePrivadaCliente', 'CoreBancarioCliente', 'BandejaSalida']])
    partes += [sin_rango(r) for r in '''SolicitudController --> SolicitudServicio
MovilController --> SolicitudServicio
MovilController --> ConsentimientoServicio
DecisionController --> SolicitudServicio
FormalizacionController --> SolicitudServicio
SolicitudServicio --> tb_validacion_kyc
SolicitudServicio --> tb_documento
SolicitudServicio --> tb_solicitud_credito
ConsentimientoServicio --> tb_consentimiento_lopdp
SolicitudServicio ..> DatosConsolidados : publica
DatosConsolidados ..> EvaluacionServicio : dispara
EvaluacionServicio --> MotorScoring
EvaluacionServicio --> MotorNanocredito
EvaluacionServicio --> tb_evaluacion
EvaluacionServicio --> tb_decision
SolicitudServicio --> ContabilidadServicio
Programador --> CarteraServicio
CarteraController --> CarteraServicio
CarteraServicio --> tb_gestion_cobranza
tb_solicitud_credito --> tb_credito : origina
tb_credito --> tb_cuota'''.splitlines()] + ['legend bottom', 'Los adaptadores los usan SolicitudServicio, EvaluacionServicio, CarteraServicio y ContabilidadServicio (detalle en DC-01 a DC-06).', 'endlegend', '@enduml', '']
    return '\n'.join(partes)


# ---------------------------------------------------------------------------------------------------------------------
#  Modelo entidad-relación (todas las tablas; la cardinalidad sale de las claves foráneas)
# ---------------------------------------------------------------------------------------------------------------------

ER_1 = [['tb_recuperacion_clave', 'tb_usuario', 'tb_socio', 'tb_credencial_webauthn'], ['tb_etapa', 'tb_solicitud_credito', 'tb_consentimiento_lopdp'],
        ['tb_subetapa', 'tb_historial_solicitud', 'tb_producto_credito'], ['lop_texto', 'lop_pedido', 'lop_supresion', 'lop_archivo_borrar', 'soc_cambio_contacto']]
ER_2 = [['tb_actividad_economica', 'tb_conyuge', 'tb_referencia', 'tb_bien'], ['tb_consulta_externa', 'tb_solicitud_credito', 'tb_situacion_financiera'],
        ['tb_validacion_kyc', 'tb_documento', 'tb_datos_internos', 'tb_feature_vector_local']]
ER_3 = [['tb_evaluacion', 'tb_solicitud_credito', 'tb_condicion_credito'], ['tb_decision', 'tb_credito', 'tb_pago', 'cob_recaudo'],
        ['tb_provision', 'tb_cuota', 'tb_alerta_cartera', 'tb_gestion_cobranza'], ['par_definicion', 'par_valor', 'int_mensaje_salida', 'int_reto_webauthn'], ['rep_diario', 'tb_auditoria', 'int_operacion_core', 'int_aviso', 'ver_esquema']]
CLAVE = {  # columnas de negocio que se muestran además de PK y FK
    'tb_socio': ['identificacion', 'nombres_completos', 'estado'], 'tb_usuario': ['usuario', 'rol', 'clave_hash'], 'tb_recuperacion_clave': ['hash_token', 'expira'],
    'tb_consentimiento_lopdp': ['firma_hash', 'huella_texto', 'vigente_hasta', 'revocado', 'reemplazado'], 'tb_credencial_webauthn': ['credential_id', 'algoritmo', 'metodo_biometrico', 'activa'], 'int_reto_webauthn': ['proposito', 'expira', 'usado'], 'tb_producto_credito': ['codigo', 'subsegmento', 'tasa_referencial', 'parametros_json'],
    'tb_etapa': ['nombre', 'caso_uso'], 'tb_subetapa': ['nombre', 'automatica'], 'tb_solicitud_credito': ['monto_solicitado', 'plazo_meses', 'tipo_operacion', 'estado', 'dictamen'],
    'tb_actividad_economica': ['condicion', 'sector'], 'tb_conyuge': ['cedula'], 'tb_referencia': ['tipo', 'nombre'], 'tb_bien': ['tipo', 'valor_comercial'],
    'tb_situacion_financiera': ['total_ingresos', 'total_egresos', 'patrimonio'], 'tb_validacion_kyc': ['datos_validados', 'resultado'],
    'tb_documento': ['tipo', 'hash_sha256', 'garantia', 'valor_garantia'], 'tb_datos_internos': ['antiguedad_meses', 'saldo_ahorros', 'comportamiento'],
    'tb_consulta_externa': ['fuente', 'score_buro', 'consultas_30d'], 'tb_feature_vector_local': ['version_variables', 'variables'], 'tb_historial_solicitud': ['evento', 'actor', 'fecha'],
    'tb_evaluacion': ['pd_interna', 'pd_buro', 'pd_maestra', 'score_num', 'categoria', 'tasa_raroc', 'modelo', 'factores_json'],
    'tb_decision': ['instancia', 'veredicto_maestro', 'monto_aprobado', 'plazo', 'acta_comite', 'usuario_dec'],
    'tb_condicion_credito': ['monto_aprobado', 'tasa_nominal', 'tipo_garantia', 'monto_esperado'],
    'tb_credito': ['monto', 'saldo_capital', 'dias_mora', 'categoria_riesgo', 'estado'], 'tb_cuota': ['numero', 'fecha_vencimiento', 'valor_cuota', 'estado'],
    'tb_pago': ['monto', 'canal', 'referencia'], 'tb_alerta_cartera': ['tipo', 'severidad'], 'tb_gestion_cobranza': ['fase', 'accion', 'resultado'],
    'tb_provision': ['periodo', 'pd', 'lgd', 'ead', 'perdida_esperada'], 'tb_auditoria': ['usuario', 'accion', 'entidad', 'fecha'],
    'par_definicion': ['ambito', 'obligatorio'], 'par_valor': ['version', 'valor', 'origen', 'estado', 'aprobado_por'],
    'int_mensaje_salida': ['tipo', 'estado', 'intentos'], 'int_operacion_core': ['clave_idempotencia', 'tipo', 'monto', 'estado'], 'int_aviso': ['tipo', 'resultado', 'estado_correo'], 'rep_diario': ['periodo', 'contenido'],
    'lop_texto': ['tipo', 'version', 'huella'], 'lop_pedido': ['tipo', 'estado', 'fecha_limite', 'resultado'], 'lop_supresion': ['causa', 'politica', 'fecha'], 'lop_archivo_borrar': ['uri', 'creado'],
    'cob_recaudo': ['monto', 'comprobante', 'estado'], 'soc_cambio_contacto': ['correo', 'celular', 'estado', 'expira'],
    'ver_esquema': ['migracion', 'aplicada'],
}


def er(nombre, titulo, filas):
    tablas = [t for fila in filas for t in fila]
    partes = [f'@startuml {nombre}', "' Generado por dev/pjl-credito/scripts/generar_diagramas_sad.py: no editar a mano.", ESTILO,
              'skinparam class {\n  BackgroundColor<<complementaria>> #F1EAF8\n}\nskinparam nodesep 60\nskinparam ranksep 60', f'title {titulo}', '']
    for t in tablas:
        cols, pk, fk = TABLAS[t]
        repetida = t == 'tb_solicitud_credito' and nombre != 'er-1'
        partes.append(tabla(t, [] if repetida else [*fk, *[c for c in CLAVE[t] if c not in fk]], 'complementaria' if t in COMPLEMENTARIAS else 'entity'))
    partes += cuadricula(filas)
    for t in tablas:
        cols, pk, fk = TABLAS[t]
        for ref, obligatoria, unica in fk.values():
            if ref in tablas:
                partes.append(f'{ref} "{"1" if obligatoria else "0..1"}" -[norank]- "{"0..1" if unica else "0..*"}" {t}')
    return '\n'.join(partes + ['@enduml', ''])


GENERADOS = {
    'dc-00.puml': dc00, 'dc-01.puml': dc01, 'dc-02.puml': dc02, 'dc-03.puml': dc03, 'dc-04.puml': dc04, 'dc-05.puml': dc05, 'dc-06.puml': dc06,
    'er-1.puml': lambda: er('er-1', 'Modelo entidad-relación (1 de 3) · Socio, usuarios, consentimiento, catálogos y solicitud', ER_1),
    'er-2.puml': lambda: er('er-2', 'Modelo entidad-relación (2 de 3) · Expediente de la solicitud y datos consolidados', ER_2),
    'er-3.puml': lambda: er('er-3', 'Modelo entidad-relación (3 de 3) · Evaluación, decisión, crédito, cartera y objetos complementarios', ER_3),
}


# ---------------------------------------------------------------------------------------------------------------------
#  Comprobación de referencias de TODOS los .puml (generados y manuales)
# ---------------------------------------------------------------------------------------------------------------------

def endpoints():
    texto, ruta, salida = (RAIZ / 'docs/openapi-v1.yaml').read_text(encoding='utf-8'), None, set()
    for linea in texto.splitlines():
        m = re.match(r'^  "?(/[^\s":]+)"?:\s*$', linea)
        if m:
            ruta = re.sub(r'\{[^}]*\}', '{}', m.group(1))
        m = re.match(r'^    (get|post|put|patch|delete):', linea)
        if m and ruta:
            salida.add(f'{m.group(1).upper()} {ruta}')
    return salida


def rutas_por_controlador():
    """Operaciones que declara cada controlador: «VERBO /ruta» → clase."""
    salida = {}
    for f in (RAIZ / 'core-api/src/main/groovy/ec/coop/pjl/credito/frontera').glob('*.groovy'):
        texto = f.read_text(encoding='utf-8')
        trozos = list(re.finditer(r"@RequestMapping\('([^']+)'\)(?:\n@[^\n]+)*\nclass (\w+)", texto))
        for m, fin in zip(trozos, [x.start() for x in trozos[1:]] + [len(texto)]):
            for verbo, args in re.findall(r'@(Get|Post|Put|Patch|Delete)Mapping(?:\(([^\n]*)\))?', texto[m.end():fin]):
                for ruta in re.findall(r"'(/[^']*)'", args) or ['']:
                    salida[f"{verbo.upper()} {re.sub(r'{[^}]*}', '{}', m.group(1) + ruta)}"] = m.group(2)
    return salida


def referencias(archivo, texto, eps, controladores):
    errores = []
    for c, m in re.findall(r'\b([A-Z]\w+)\.([a-z]\w+)(?=[(/\s,;·\\]|$)', texto):
        if c in CLASES and not re.search(rf'\b{m}\b', CLASES[c]):
            errores.append(f'{archivo}: {c}.{m} no existe en el código')
    # Secuencias: el primer identificador con paréntesis de un mensaje es un método de la clase que lo recibe
    alias = {al: c for c, al in re.findall(r'^\s*(?:boundary|control|participant|entity) "([A-Z]\w+)" as (\w+)', texto, re.M) if c in CLASES}
    for destino, mensaje in re.findall(r'^\s*\w+ ->>? (\w+) : (.+)$', texto, re.M):
        m = re.match(r'(\w+)\(', mensaje)
        if m and destino in alias and not re.search(rf'[\w>\]] {m.group(1)}\(', CLASES[alias[destino]]):
            errores.append(f'{archivo}: {alias[destino]}.{m.group(1)}() no existe en el código')
        for verbo, ruta in re.findall(r'(GET|POST|PUT|PATCH|DELETE) (/api/v1/[\w/{}\-]+)', mensaje):
            dueno = controladores.get(f"{verbo} {re.sub(r'{[^}]*}', '{}', ruta)}")
            if alias.get(destino, '').endswith('Controller') and dueno != alias[destino]:
                errores.append(f'{archivo}: {verbo} {ruta} lo atiende {dueno}, no {alias[destino]}')
    for t in set(re.findall(r'\b(?:tb|par|int|rep)_\w+', texto)):
        if t.rstrip('_') not in TABLAS and t not in ('tb_', 'par_', 'int_', 'rep_') and t not in PAQUETE:
            errores.append(f'{archivo}: la tabla {t} no existe en 01_esquema.sql')
    for v in set(re.findall(r'\b(?:LST|V)_[A-Z0-9_]+\b', texto)):
        if v.lower() not in VISTAS:
            errores.append(f'{archivo}: la vista {v} no existe en 04_vistas.sql')
    for verbo, ruta in re.findall(r'\b(GET|POST|PUT|PATCH|DELETE) (/[\w/{}\-]+)', texto):
        r = re.sub(r'\{[^}]*\}', '{}', re.sub(r'^/api/v1', '', ruta))
        if f'{verbo} {r}' not in eps and not ruta.startswith(('/v1/', '/eventos', '/sim')):
            errores.append(f'{archivo}: el endpoint {verbo} {ruta} no está en docs/openapi-v1.yaml')
    for m in set(re.findall(r'PKG_CREDITO\.(\w+)', texto)):
        if m.lower() not in PAQUETE:
            errores.append(f'{archivo}: PKG_CREDITO.{m} no existe')
    return errores


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    arg = argparse.ArgumentParser()
    arg.add_argument('--verificar', action='store_true')
    verificar = arg.parse_args().verificar
    SALIDA.mkdir(parents=True, exist_ok=True)
    errores = [f'{t} no aparece en el modelo entidad-relación' for t in TABLAS if t not in {x for m in (ER_1, ER_2, ER_3) for f in m for x in f}]
    for nombre, hacer in GENERADOS.items():
        texto, destino = hacer(), SALIDA / nombre
        if verificar:
            if not destino.exists() or destino.read_text(encoding='utf-8') != texto:
                errores.append(f'{nombre} no corresponde al código actual: ejecute scripts/generar_diagramas_sad.py')
        else:
            destino.write_text(texto, encoding='utf-8', newline='\n')
    eps, controladores, archivos = endpoints(), rutas_por_controlador(), sorted(SALIDA.glob('*.puml'))
    for a in archivos:
        errores += referencias(a.name, a.read_text(encoding='utf-8'), eps, controladores)
    print(f'{len(archivos)} diagramas ({len(GENERADOS)} generados del código) · {len(TABLAS)} tablas · {len(CLASES)} clases · {len(eps)} operaciones REST')
    for e in errores:
        print('  ERROR', e)
    sys.exit(1 if errores else 0)


if __name__ == '__main__':
    main()
