"""Genera la propuesta SAD v2.2.0 a partir del Word oficial v2.1.0, que no se modifica.

Uso (la imagen pjl-doc-tools trae python-docx):
  python3 scripts/generar_sad_v2_2_0.py --original SAD_v2.1.0.docx --figuras ../../docs/V9/img --salida ../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx

Los números B[i] son la posición de cada bloque en el cuerpo del original. Todos los reemplazos comprueban el texto de partida.
"""
import argparse
from pathlib import Path

from docx.oxml.ns import qn
from sad_word import Documento

a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
a.add_argument('--original', required=True)
a.add_argument('--figuras', required=True, type=Path)
a.add_argument('--salida', required=True)
arg = a.parse_args()

D = Documento(arg.original)
B, rep, p, v, h2, h3 = D.B, D.rep, D.p, D.vineta, D.h2, D.h3


def png(nombre):
    f = arg.figuras / f'{nombre}.png'
    if not f.is_file():
        raise SystemExit(f'Falta la figura {f}')
    return f


def leyenda(i, inicio):
    """Comprueba que el bloque i es el esperado."""
    if not D.texto(B[i]).startswith(inicio):
        raise SystemExit(f'El bloque {i} no empieza con «{inicio}»: {D.texto(B[i])[:80]}')
    return B[i]


# ====================================================================== Portada y control del documento
rep('2.1.0 (Oficial)', '2.2.0 (Propuesta)', ambito=B[1])
rep('Aprobado para Desarrollo y Prototipado UAT',
    'Propuesta pendiente de aprobación institucional. La versión oficial vigente es la 2.1.0.', ambito=B[1])
D.despues(B[4], p('La versión 2.2.0 todavía no tiene la aprobación de estas personas. Hasta que la firmen, rige la versión 2.1.0.'))
D.agregar_fila(B[10], ['2.2.0', '16/12/2026', 'Equipo Antera (propuesta)',
    'Propuesta sin aprobar. Actualiza el documento con el sistema construido: core-api en Spring Boot 4.1 / Groovy 5 por seguridad '
    '(Sección 5, ADR 0007); estado «Preparado» para los componentes objetivo probados en local; separación entre pricing y RAROC; '
    'garantía con respaldo validado; diagramas regenerados desde el código; variables que usa cada motor (Tabla 10.2); verificación manual del socio sin historial en el buró. '
    'Secciones nuevas: 4.5 Gobierno de modelos, 4.6 Fuentes financieras, 4.7 Variables alternativas y socios sin historial, 5 Decisiones de arquitectura, 9.5 Preparación institucional, 11.3 Verificación y conformidad, y 12.4 Protección de datos. '
    'Conserva las metas y aclara las excepciones al 60/40. Aclara la fila 1.3.0: se eliminó el LLM, no el RAG (TF-IDF) que explica el dictamen.'])

# ====================================================================== 1. Introducción
rep('la descomposición del sistema a través de las 4+1 Vistas de Kruchten (Lógica, Procesos, Implementación, Despliegue y Casos de Uso).',
    'la descomposición del sistema a través de las 4+1 Vistas de Kruchten (Lógica, Procesos, Implementación, Despliegue y Casos de Uso). '
    'La Sección 5 registra las decisiones de arquitectura.')
rep('(comportamiento transaccional, estabilidad de actividad comercial y patrones socioeconómicos)',
    '(comportamiento transaccional, estabilidad de actividad comercial y patrones socioeconómicos; la Sección 4.7 indica cuáles usa hoy el sistema y cuáles faltan)', ambito=B[16])
rep('una interfaz de explicabilidad agéntica para el analista humano', 'una explicación de cada dictamen para el analista humano, con los factores del modelo y las políticas aplicadas', ambito=B[16])

# ====================================================================== 2. Representación arquitectónica
D.despues(B[30], *D.figura('2.1', 'Arquitectura general del sistema: lo que opera en el prototipo, lo preparado y lo externo.', png('arquitectura-general')))
rep('Registro Civil (validación de datos sin biometría) y PLA/FT.',
    'Registro Civil (validación de datos sin biometría) y PLA/FT. La Tabla 2.1 indica cuáles de estas piezas operan en el prototipo y cuáles no.', ambito=B[26])
rep('(con evolución móvil React Native .apk/.ipa)', '(con una app nativa React Native preparada y sin publicar)', ambito=B[24])
rep('que opera junto al motor determinístico KISS GLM v15 en core-api como respaldo (fallback) para calcular la PD maestra híbrida (60 % PD interna + 40 % PD buró), las 5 C\'s y el pricing RAROC, y un Orquestador BPMN',
    'que solo devuelve la PD de su modelo, los factores y la explicación. core-api combina la PD maestra híbrida cuando tiene ambas fuentes (Sección 4.7) y calcula las 5 C\'s y el pricing; su motor KISS GLM v15 da la PD interna '
    'cuando scoring-ml no responde o su modelo no está aprobado. Completa la capa un Orquestador BPMN', ambito=B[25])
rep('Pipelines automatizados (.github/workflows/ci-cd.yml)', 'Siete flujos de GitHub Actions (.github/workflows)', ambito=B[30])
rep('biblioteca JVM shared-core-security.jar y paquete NPM interno @pjl/shared-contracts.',
    'biblioteca JVM shared-core-security.jar y paquete interno @pjl/shared-contracts, generado desde el contrato OpenAPI.', ambito=B[28])
D.antes(leyenda(32, 'Tabla 2.1.'), p(
    'Esta versión usa tres estados. Implementado: opera en el prototipo. Preparado: está construido y probado en local, pero no opera en la '
    'cooperativa. Objetivo: depende de una plataforma, un contrato o una decisión institucional. «Preparado» no equivale a «Implementado» '
    'y no cuenta como cumplido.'))
T = B[33]
rep('Implementado (App nativa React Native .apk/.ipa: Objetivo)', 'Implementado (app nativa React Native: Preparado, sin compilar ni publicar)', ambito=T)
rep('core-api (Groovy 4 / Spring Boot 3.5', 'core-api (Groovy 5 / Spring Boot 4.1', ambito=T)
rep('Implementado (Orquestador BPMN externo: Objetivo)', 'Implementado: core-api, KISS GLM v15 (motor de decisión vigente) y servicio scoring-ml con explicación TF-IDF. Modelo XGBoost: candidato no aprobado para producción (Sección 4.5). '
    'Modelo BPMN de las 6 etapas: Preparado; motor BPMN externo: Objetivo. Versiones pendientes de aprobación: ADR 0007', ambito=T)
rep('Parcial — Implementado (WAF, API Manager dedicado, SSO/LDAP, ESB y Message Queue: Objetivo)',
    'Parcial — Implementado (WAF, API Manager, validación OIDC y bandeja de eventos hacia el ESB: Preparado; plataformas institucionales y Message Queue: Objetivo)', ambito=T)
rep('Implementado — Kubernetes (Terraform/Ansible, APM y Log Storage centralizado: Objetivo)',
    'Implementado — Kubernetes (Terraform/Ansible, métricas, trazas y logs centralizados: Preparado; operación en la IaaS: Objetivo)', ambito=T)
rep('Contrato openapi-v1.yaml, DTOs estandarizados y utilidades de seguridad/validación.',
    'Contrato openapi-v1.yaml, shared/contracts (tipos TypeScript) y shared/core-security (roles, cédula y claves RSA).', ambito=T)
rep('(29 tablas con claves NUMBER IDENTITY, 12 vistas V_* y PKG_CREDITO)',
    '(29 tablas tb_* con claves NUMBER IDENTITY, 12 vistas V_*, PKG_CREDITO y tablas de apoyo)', ambito=T)
rep('Pipelines CI/CD GitHub Actions con análisis estático (CodeQL, CodeNarc, SpotBugs, Trivy) y versionamiento por tags.',
    '7 flujos de GitHub Actions (build, ci-cd, pr-policy, release, rollback, sast, sonarqube) y 4 rulesets, con CodeQL, CodeNarc, SpotBugs, SonarQube y Trivy.', ambito=T)

# ====================================================================== 3. Objetivos y restricciones (las metas no cambian)
D.despues(B[35],
    p('Las metas de esta tabla son las mismas de la versión 2.1.0. La Sección 11.3 define cómo se mide cada una.'),
    v('Restricción de seguridad de la plataforma', 'la línea de Spring Framework en uso debe tener soporte público de seguridad. Una vulnerabilidad '
      'crítica o alta con corrección disponible bloquea la publicación, sin listas de exclusión.'),
    v('Restricción de parámetros financieros', 'en producción el sistema solo usa valores aprobados por la cooperativa. Si falta uno obligatorio, no hay '
      'aprobación automática: el caso pasa a verificación.'))

rep('Modelo XGBoost versionado e independiente en scoring-ml', 'Modelo XGBoost (candidato, sin aprobar para producción: Sección 4.5) versionado e independiente en scoring-ml', ambito=B[35])

# ====================================================================== 4. Casos de uso
rep(' — modelo_score_crediticio_v4.archimate', ' — basada en modelo_score_crediticio_v4.archimate y actualizada al score híbrido', ambito=B[39])
D.imagen(B[40], png('vista-general'), 'Figura 4.0. Vista general: flujo de valor y capacidades')
# CU-01
rep('y el registro de respaldos y garantías en el RepositorioExpedienteDigital. Entregables',
    'y el registro de respaldos y garantías en el RepositorioExpedienteDigital. Una garantía solo aporta cobertura al score cuando su documento de respaldo, '
    'con el tipo y el valor, está validado; el valor declarado sin respaldo no puntúa. Entregables', ambito=B[48])
# CU-03
for i in (63, 68, 72, 80):
    rep('reporte y Score AVAL', 'reporte de AVAL con score si existe', ambito=B[i])
for i in (42, 75):
    rep('la calificación de riesgo calculada automáticamente', 'la evaluación generada automáticamente', ambito=B[i])
rep('evalúa automáticamente edad, antigüedad, mora vigente y sobreendeudamiento; si falla alguna regla dura, rechaza y detiene el flujo.',
    'evalúa automáticamente edad, mora vigente (la de la cooperativa y la del sistema financiero), sobreendeudamiento, listas restrictivas y, en el Nanocrédito, '
    'la antigüedad; si falla alguna regla dura, el dictamen es Rechazado y la solicitud se cierra.', ambito=B[83])
D.poner(leyenda(38, 'Los casos de uso'), 'El mapa de capacidades de la cooperativa (modelo_score_crediticio_v4.archimate) organiza el proceso en seis etapas (CU-01 a CU-06). '
    'Con dos PD válidas se combina 60 % de la interna y 40 % de la del buró. La Sección 4.7 explica las excepciones.')
rep('y la PD externa del buró (40 % de la PD maestra)', 'y los datos disponibles del buró (Sección 4.7)', ambito=B[42])
rep("PD maestra = 60 % PD interna XGBoost/GLM v15 + 40 % PD buró AVAL, 5 C's y pricing RAROC", 'según producto y disponibilidad de datos, Sección 4.7', ambito=B[42])
rep('categorías A–E y veredicto maestro', 'categoría A–E si hay PD y veredicto maestro', ambito=B[42])
rep(' (60 % Interno / 40 % Buró AVAL)', '', ambito=B[74])
rep('Inferencia PD interna (scoring-ml XGBoost + RAG TF-IDF o respaldo KISS GLM v15)', 'PD interna según producto y datos disponibles', ambito=B[75])
rep('Combinación PD maestra = 60 % PD interna + 40 % PD Buró AVAL', 'Combinación 60/40 si existen ambas PD (Sección 4.7)', ambito=B[75])
rep('Asignación de categoría (A, B, C, D, E)', 'Asignación de categoría A–E si hay PD', ambito=B[75])
D.poner(leyenda(78, 'Tercera etapa'), 'La evaluación automática aplica filtros (CU-3.1) y calcula la capacidad según el producto (CU-3.2). '
    'CU-3.3 determina la PD cuando dispone de datos suficientes (Sección 4.7). CU-3.4 registra el veredicto, su fundamento y los indicadores disponibles.')
for parrafo in D.parrafos(B[83]):
    if D.texto(parrafo).startswith('CU-3.3'):
        D.poner(parrafo, 'CU-3.3. KISS usa XGBoost o GLM v15, las cinco C y el pricing. El Nanocrédito usa el puntaje del producto. Con ambas PD se aplica 60/40 (Sección 4.7).')
    elif D.texto(parrafo).startswith('CU-3.4'):
        D.poner(parrafo, 'CU-3.4. El analista recibe el dictamen y su fundamento. Solo con PD válida se asignan score, corte y categoría A–E.')
D.poner(leyenda(88, '• Queda calculado'), '• Queda registrada la evaluación en tb_evaluacion (CU-3.3) y el veredicto en tb_decision (CU-3.4 y CU-4.1). '
    'Score y categoría requieren PD válida (Sección 4.7).')
# CU-04
for i in (90, 101):
    rep('score vs. monto solicitado', 'monto y score disponible', ambito=B[i])
for i in (90, 103):
    rep('tasa de interés según riesgo', 'tasa según producto y pricing (SD-04)', ambito=B[i])
rep('realizando el cruce del Score AVAL contra el monto solicitado', 'contrastando el monto con el score cuando existe', ambito=B[93])
rep('según el riesgo (diferenciada entre consumo y vivienda)', 'según producto y pricing (SD-04)', ambito=B[93])
rep('según el perfil AVAL', 'según la capacidad y la decisión', ambito=B[93])
rep('cruce de score vs. monto solicitado', 'análisis del monto y del score disponible', n=2, ambito=B[98])
rep('tasa de interés según riesgo', 'tasa según producto y pricing (SD-04)', ambito=B[98])
D.poner(leyenda(95, '• Debe haberse obtenido'), '• Deben constar la evaluación del CU-03 y sus filtros. En el caso sin PD de la Sección 4.7 no se exige categoría.')
D.despues(B[93], p(
    'Pendiente de confirmación: este caso de uso asigna la definición de condiciones (CU-4.3) al AsesorNegocios, mientras que DC-04, SD-04 y la Tabla 7.3 la '
    'asignan al AnalistaCredito. El prototipo sigue a DC-04 y SD-04. La cooperativa debe confirmar el rol; aquí no se cambia el actor.'))
# CU-05
D.despues(B[108], p(
    'Comportamiento del prototipo mientras se confirman los puntos (a) y (b): si la garantía real no está constituida, el desembolso se bloquea salvo que el '
    'Oficial de Operaciones registre el pendiente. El Monto Esperado se calcula como el monto aprobado menos el desgravamen y, en una operación que sustituye a otra, '
    'menos el saldo del crédito de origen; el valor registrado no puede superar ese neto. Ambas reglas son provisionales.'))
# CU-06
D.despues(B[123], p(
    'Reportes: el programador genera cada día el reporte de gestión y pérdida esperada, y la CoreAPI lo publica al analista. También publica el contraste entre '
    'la PD estimada y la mora real del Nanocrédito. En este documento, «previsión» (CU-06) y «provisión» (DC-06 y SD-06) designan el mismo valor: PD × LGD × EAD.'))
# §4.2 Diagramas: solo cambian los que no reflejaban la garantía respaldada o el score híbrido
D.imagen(B[136], png('cu-01'), 'Figura 4.1. CU-01: Solicitud y captación')
rep('CU-03: Evaluación y Cálculo del Score (AVAL)', 'CU-03: Evaluación y Cálculo del Score Híbrido (Sección 4.7)', ambito=leyenda(139, 'Figura 4.3'))
D.imagen(B[140], png('cu-03'), 'Figura 4.3. CU-03: Evaluación y cálculo del score híbrido')

# §4.3 Metodología
rep(' (Modelo Híbrido 60 % / 40 %)', '', ambito=B[151])
rep('Combina la Probabilidad de Incumplimiento interna (60 %, estimada por scoring-ml XGBoost o por el modelo logístico KISS GLM v15) con la PD derivada del Buró AVAL (40 %): PD_maestra = 0.60 × PD_interna + 0.40 × PD_buró.',
    'Con ambas PD válidas, PD maestra = 60 % PD interna + 40 % PD buró. Sin historial, KISS conserva la interna y el Nanocrédito queda sin PD (Sección 4.7).', ambito=B[151])
rep('Transforma la PD maestra', 'Con PD válida, transforma la PD maestra', ambito=B[153])
leyenda(152, 'Pricing Ajustado por Riesgo')
rep('Determina la tasa de interés objetivo incorporando costo de fondeo, gastos operativos, pérdida esperada (PD × LGD × EAD) y retorno mínimo requerido sobre el '
    'capital económico asignado al segmento.',
    'Son dos cálculos distintos. Pricing: TNA objetivo = costo de fondeo + gasto operativo + PD maestra × LGD + margen; en KISS la tasa de evaluación es '
    'máx(tarifario, mín(TNA objetivo, techo)). Si el tarifario supera el techo, el motor lo señala con tarifaSuperaTecho y conserva el piso. Esto requiere revisión institucional. Los techos se convierten de TEA a TNA con 12 × ((1 + TEA)^(1/12) − 1). '
    'RAROC: (tasa − fondeo − gasto operativo − PD × LGD) / capital económico, y se compara con el costo del capital. Solo se calcula con capital económico y costo del '
    'capital oficiales; sin ellos queda sin valor.', ambito=B[152])
rep('Colateral (respaldo y garantías)', 'Colateral (garantías con respaldo validado)', ambito=B[150])
D.despues(B[153], p(
    'El modelo de scoring-ml interviene en producción solo si tiene acta de aprobación (Sección 4.5). Si no la tiene, si el servicio no responde en 3 segundos o si '
    'está caído, la PD interna es la del KISS GLM v15. La figura 4.7 muestra el recorrido completo. Ningún LLM participa en la decisión.'),
    *D.figura('4.7', 'Motor de scoring híbrido: entradas, filtros, PD según disponibilidad, 5 C\'s, pricing y veredicto.', png('scoring-hibrido')),
    v('PD del buró', 'con score positivo y sin PD directa, se deriva de ese score con la curva del libro v15: PD = 1 / (1 + e^−(5,907 − 0,010455 × score)). Un score de 710 equivale a 18 % y uno de 820, a 6,5 %.'),
    v('Peso 60/40', 'lo fija la versión 2.1.0. Los libros de la cooperativa no traen un estudio que lo respalde, y el del Nanocrédito usaba 50/50. Riesgos debe ratificarlo con datos.'),
    v('Uso de las 5 C\'s', 'forman un índice de 0 a 100 (Carácter 25 %, Capacidad 30 %, Capital 20 %, Colateral 15 %, Condiciones 10 %). No cambian la PD ni la tasa: solo intervienen en el veredicto. '
      'En la vía ordinaria con historial y sin garantía autoliquidable, la aprobación automática exige 65 puntos o más; con menos, el caso va al comité si la tasa compensa el riesgo y se rechaza si no.'),
    v('Buró en una sola parte', 'ni el GLM v15 ni scoring-ml usan datos del buró para la PD interna, así que en estos productos el buró no se cuenta dos veces. En el Nanocrédito sí ocurre (Sección 4.4).'))

# §4.4 Nanocrédito
T = B[156]
rep('consentimiento LOPDP firmado y antigüedad mínima cumplida.',
    'consentimiento LOPDP firmado y antigüedad mínima cumplida. Sin antigüedad parametrizada solo se deriva si supera los demás filtros.', ambito=T)
rep('Evalúa el comportamiento interno del socio y su score híbrido para clasificarlo automáticamente en tres niveles operativos',
    'Con buró, el puntaje sobre 100 (más de 3 consultas en 30 días restan 5 puntos) permite alcanzar uno de tres niveles', ambito=T)
rep('Cada nivel (Oro, Plata, Bronce) asigna sin intervención manual el monto máximo preaprobado, el plazo permitido y la tasa preferencial parametrizada en Oracle (tarifario Producto 25), habilitando formalización y acreditación inmediata.',
    'El nivel limita monto y plazo. La tasa depende del perfil laboral. Solo la aprobación automática genera la oferta sin intervención manual. '
    'Si el plazo del nivel acorta el pedido y la cuota no cabe en los límites de cuota y carga, el monto baja hasta que quepa. Bajo el mínimo del producto se rechaza por capacidad.', ambito=T)

D.despues(T,
    p('PD interna del Nanocrédito: MotorNanocredito no llama a scoring-ml ni al GLM v15. Con buró usa la PD del nivel o, si no lo alcanza, la de rechazo sin nivel. Solo con ambas PD se aplica el 60/40. Sin historial no se usa la PD de rechazo (Sección 4.7).'),
    p('Punto por resolver: el buró da hasta 40 de los 100 puntos que fijan el nivel y vuelve a pesar 40 % en la PD maestra, de modo que se cuenta dos veces. La regla viene del libro de la cooperativa combinado con el 60/40 de la '
      'versión 2.1.0. El sistema la aplica tal cual; cambiarla corresponde a Riesgos.'))

# §4.5, §4.6 y §4.7
D.antes(leyenda(158, '6. VISTA LÓGICA'),
    h2('4.5. Gobierno de Modelos Predictivos'),
    p('Esta sección fija quién puede poner un modelo en producción y con qué pruebas. El motor de decisión vigente es el KISS GLM v15; el modelo XGBoost es un '
      'candidato que puede reemplazar su PD interna cuando cumpla lo siguiente.'),
    v('Separación de funciones', 'quien entrena el modelo no lo aprueba. Riesgos valida y la cooperativa firma el acta.'),
    v('Separación de datos', 'entrenamiento, calibración y prueba usan tramos temporales distintos y socios distintos. La muestra de prueba se usa una sola vez.'),
    v('Aprobación técnica en el sistema', 'cada modelo declara su versión y la marca apto_produccion. En producción, core-api ignora la PD de un modelo sin esa marca.'),
    v('Seguimiento', 'se vigilan la calibración, el contraste entre PD estimada y mora real, y las diferencias entre grupos. Si un criterio deja de cumplirse, el modelo se retira.'),
    v('Reversión', 'retirar el modelo devuelve el KISS GLM v15 sin cambiar contratos ni código.'),
    D.pie_tabla('Tabla 4.1. Criterios para aprobar un modelo y resultado del candidato.'),
    D.tabla(['Criterio', 'Exigido', 'Candidato XGBoost (muestra de prueba de la cartera histórica)'], [
        ['Discriminación (AUC)', '≥ 0,70', '0,740. Cumple.'],
        ['Mejora sobre el GLM v15', 'Límite inferior del intervalo > 0', '0,038. Cumple.'],
        ['AUC mínima por grupo', '≥ 0,60', '0,667. Cumple.'],
        ['Pendiente de calibración', '0,8 a 1,2', '0,82. Cumple, en el límite.'],
        ['Error de calibración', '≤ 0,02', '0,047. No cumple. Ningún método de recalibración probado cumplió todos los criterios en las dos ventanas temporales.'],
    ], [2300, 2300, 4760]),
    p('Resultado: el candidato no se aprueba y el GLM v15 sigue decidiendo. La causa es que la tasa de impago baja entre el tramo de entrenamiento y el de prueba, y el modelo '
      'sobrestima la PD. Los umbrales son criterios técnicos del equipo, fijados antes de medir; Riesgos debe ratificarlos.'),
    v('El GLM v15 con la misma vara', 'en la misma muestra obtuvo AUC 0,681, error de calibración 0,016 y pendiente 2,52: tampoco alcanzaría todos los criterios. Se midió sin ingresos, deuda ni antigüedad, que la cartera histórica no registra. '
      'Decide porque es la metodología vigente de la cooperativa, no porque haya superado esta validación.'),
    v('Fuera de producción', 'en desarrollo y UAT sí interviene un modelo sin aprobar, entrenado con datos sintéticos, para poder probarlo. tb_evaluacion.modelo guarda el motor de cada evaluación, y las métricas se informan por motor: '
      'en la medición de UAT, el dictamen automático fue 33,3 % con XGBoost y 35,0 % solo con el GLM v15.'),
    v('Variables sensibles', 'el GLM v15 y el candidato usan edad y estado civil; el candidato usa además la provincia, y el Nanocrédito suma puntos a la mujer cabeza de hogar (sexo, estado civil y cargas). Sin edad ni estado civil, la AUC del '
      'candidato baja de 0,740 a 0,735. Falta medirlo sin provincia. Riesgos y Legal deben ratificar o retirar estas variables.'),
    *D.figura('4.8', 'Ciclo de vida de un modelo predictivo, del entrenamiento al retiro.', png('ciclo-vida-modelo')),
    h2('4.6. Fuentes y Trazabilidad Financiera'),
    p('Las fórmulas y los parámetros del motor provienen de los libros de cálculo de la cooperativa. Este documento prevalece cuando un libro lo contradice.'),
    D.pie_tabla('Tabla 4.2. Fuentes financieras y su uso en el sistema.'),
    D.tabla(['Fuente', 'Qué aporta', 'Cómo se usa', 'Diferencias con el sistema'], [
        ['Módulo Scoring, Pricing y RAROC v15.0', 'Coeficientes del GLM, piso INEC, 5 C\'s, LGD, pricing y conversión TEA a TNA.',
         'MotorScoring. Las pruebas comparan los resultados con las celdas del libro.', 'El libro llama «prima RAROC» a un margen fijo. El sistema separa margen y RAROC (Sección 4.3).'],
        ['Módulo Nanocrédito Digital v2', 'Filtros, puntaje, niveles Oro, Plata y Bronce, y backtesting.',
         'MotorNanocredito y BacktestingNano. Los parámetros están en Oracle (producto 25).', 'El libro mezcla la PD 50/50 y puntúa biometría. El sistema usa 60/40 con ambas PD y prescinde de biometría.'],
        ['Consolidado de préstamos', 'Historial de operaciones de crédito.', 'Solo para validar modelos, en local y sin identificadores.', 'Contiene datos personales: no se guarda en el repositorio ni en las imágenes.'],
    ], [1900, 2400, 2560, 2500]),
    p('Los libros no traen tres parámetros: la tasa del seguro de desgravamen, el capital económico con su costo, y la antigüedad mínima para el Nanocrédito. Cada valor se registra '
      'con versión, vigencia, documento de respaldo y doble control. Su origen es OFICIAL o SINTETICO_UAT, y el segundo nunca se usa en producción.'),
    h2('4.7. Variables Alternativas y Socios sin Historial en el Buró'),
    p('El proyecto busca evaluar mejor a microempresarios y comerciantes que el buró refleja mal. Hoy el sistema automatiza y ordena la metodología vigente de la cooperativa, pero todavía no demuestra que reduzca los rechazos '
      'innecesarios: usa pocas variables alternativas y su aporte no está medido.'),
    D.pie_tabla('Tabla 4.3. Variables alternativas: qué hay, qué se usa y qué falta.'),
    D.tabla(['Categoría', 'Datos que ya se guardan', 'Uso actual en el score', 'Qué falta'], [
        ['Comportamiento transaccional', 'Saldos, créditos anteriores y cancelados, mora histórica y comportamiento de pago (tb_datos_internos).',
         'Créditos cancelados. La mora propia vigente es un filtro. La mora histórica y los saldos no puntúan.', 'Movimientos de cuenta: frecuencia de depósitos, variación del saldo y estacionalidad.'],
        ['Estabilidad de la actividad', 'Tiempo en la actividad y en el mercado, ventas anuales, local propio, trabajadores y afiliación (tb_actividad_economica).',
         'Tiempo en la actividad, perfil laboral e ingresos diversificados.', 'Historial con estos campos y su resultado de pago, para estimar el peso de los que no puntúan.'],
        ['Patrones regionales', 'Provincia, cantón y parroquia del socio y del negocio.', 'Solo la provincia, en el candidato no aprobado.',
         'Indicadores económicos por cantón o parroquia, con análisis de equidad. La provincia sola no los sustituye.'],
    ], [1960, 2700, 2300, 2400]),
    p('Los pesos de las variables nuevas no se inventan: se estiman con datos históricos de la cooperativa. El camino previsto es ampliar el GLM v15, que es explicable, y comparar AUC y calibración con y sin las variables '
      'alternativas, en general y en el segmento de negocio propio.'),
    v('Respuesta de AVAL', 'un score positivo permite derivar la PD del buró. Un 404 de socio desconocido o un score null indican ausencia de historial. '
      'El vector también normaliza el 0 numérico a null hasta que AVAL confirme su significado. La consulta conserva el dato recibido (Tabla 10.2).'),
    v('Socio sin historial en el buró', 'si AVAL no tiene score del socio, el sistema no supone uno. Primero se aplican los filtros objetivos (edad, mora, listas, capacidad, endeudamiento y elegibilidad), que siguen rechazando aunque una póliza cubra el monto. '
      'Si los pasa, el dictamen es Sujeto a Verificación: nunca se aprueba de forma automática ni se rechaza por riesgo. En el KISS la PD maestra usa solo la PD interna. Decisión: ADR 0008.'),
    v('Nanocrédito sin historial', 'su PD sale de un puntaje en el que el buró vale 40 de 100, así que sin buró la PD, el score, la categoría y la TNA óptima quedan no determinados. La capacidad se valida con el flujo. '
      'El comité ve el puntaje parcial sobre 60. El límite de capital en USD (cupo.flujo) es el mayor valor presente entre niveles, sin asignar uno. '
      'Se usa la cuota de cada nivel (ingreso por factor de flujo), la tasa del perfil y el menor plazo entre el pedido y el máximo del nivel, con redondeo al dólar. Usar otra PD exige una calibración aprobada por Riesgos.'),
    v('Póliza autoliquidable', 'en KISS con historial, la cobertura back-to-back permite aprobar aunque falle la capacidad. Sin historial esta excepción no opera. Riesgos debe ratificar la diferencia.'),
    v('Buró sin respuesta', 'no equivale a no tener historial. La consulta falla con un error, la solicitud conserva su etapa y el analista la repite.'),
    v('Decisión pendiente de Riesgos', 'reducir el peso del buró cuando el historial es corto, o dar al socio sin historial un cupo inicial automático, cambia la fórmula 60/40. Requiere una política y parámetros aprobados; el sistema no lo aplica.'))

# ====================================================================== 5. Decisiones arquitectónicas (la v2.1.0 salta de la 4 a la 6)
D.antes(B[158],
    D.h1('5. DECISIONES ARQUITECTÓNICAS (ADR)'),
    p('La versión 2.1.0 pasa de la Sección 4 a la 6. Esta versión usa el número libre para reunir las decisiones de arquitectura. El texto completo de cada una, con su contexto, '
      'sus alternativas y su reversión, está en dev/pjl-credito/docs/adr.'),
    D.pie_tabla('Tabla 5.1. Registro de decisiones de arquitectura.'),
    D.tabla(['ADR', 'Decisión', 'Motivo y consecuencia', 'Estado'], [
        ['0001', 'Oracle 23, esquema SCORE_PJL, como única base transaccional.', 'Claves IDENTITY, sin PostgreSQL ni NoSQL. Los cambios van por migraciones con reversión y validación.', 'Aceptada'],
        ['0002', 'PD maestra 60/40 con ambas fuentes y ningún LLM en la decisión.', 'Se aplica también al Nanocrédito. El RAG (TF-IDF) solo explica.', 'Aceptada'],
        ['0003', 'Consolidación en paralelo y evaluación por evento, después del commit.', 'CU-03 y CU-4.1 no tienen endpoint público. Si core-api cae, el programador retoma la solicitud.', 'Aceptada'],
        ['0004', 'Integraciones por adaptador; simuladores solo en desarrollo y UAT.', 'En producción la aplicación no arranca con simuladores.', 'Aceptada'],
        ['0005', 'Redis opcional y deshabilitado.', 'Ningún componente depende de él.', 'Aceptada'],
        ['0006', 'Kubernetes y programador con candado en Oracle.', 'Con varias réplicas, cada tarea diaria la ejecuta una sola.', 'Aceptada'],
        ['0007', 'core-api en Spring Boot 4.1.3 y Groovy 5, en lugar de 3.5 y 4.', 'Cierra CVE-2026-47884 y CVE-2026-47890, que no tienen corrección pública en la línea 3.5.',
         'Aceptada técnicamente. Pendiente de aprobación arquitectónica'],
        ['0008', 'Sin historial, solo se deriva si se superan los filtros.', 'No se imputa un score. En KISS la PD maestra es la PD interna. En el Nanocrédito queda no determinada. Sustituye un valor supuesto de 600 que permitía decidir sin una persona.',
         'Aceptada técnicamente. Pendiente de ratificación de Riesgos'],
    ], [700, 3000, 3760, 1900]),
    p('Sobre el ADR 0007: si se rechaza, core-api vuelve a Spring Boot 3.5 y quedan abiertas las dos vulnerabilidades críticas, porque su corrección en esa línea solo existe con '
      'soporte comercial. La migración no cambió ningún endpoint ni regla de negocio.'))

# ====================================================================== 6. Vista lógica
D.despues(leyenda(161, '6.2. Diagrama de Clases'), p(
    'Las figuras 6.0 a 6.6 muestran las clases que existen en el código, con sus nombres reales. El diccionario de la Sección 6.3 conserva el modelo de dominio, y la Tabla 6.1 relaciona ambos.'))
for i, (bloque, nombre) in enumerate(zip((163, 165, 167, 169, 171, 173, 175), [f'dc-0{n}' for n in range(7)])):
    D.imagen(B[bloque], png(nombre), D.texto(B[bloque - 1]))
rep('«Entity / CU-3.3 (Automático LLM y RAG)»', '«Entity / CU-3.3 (Automático, XGBoost o GLM v15 y RAG TF-IDF)»', ambito=B[185])
D.antes(leyenda(196, '7. VISTA DE PROCESOS'),
    h3('Correspondencia entre el modelo de dominio y el código'),
    p('El prototipo no crea una clase por cada entidad del diccionario. Un actor es un rol, una base de datos es una tabla, y cada paso de un caso de uso es un método de control y la fila que guarda.'),
    p('Los motores del diccionario (MotorReglasPoliticas, MotorFinancieroCapacidad, MotorScoring_GLM_v15_y_scoring_ml y MotorSegmentacionRiesgo, entre otros) son objetos de control, no entidades: no tienen tabla ni clave primaria. '
      'El diccionario les conserva la clave que traía la versión 2.1.0, y la Figura 6.3 los muestra como control.'),
    D.pie_tabla('Tabla 6.1. Clases del diccionario y su realización en core-api y Oracle.'),
    D.tabla(['Etapa', 'Clases del diccionario', 'Control en el código', 'Persistencia e integración'], [
        ['Transversal', 'GuardrailLOPDP, CoreAPI', 'ConsentimientoServicio, SolicitudServicio, JWT y @PreAuthorize en cada endpoint', 'tb_consentimiento_lopdp, tb_auditoria'],
        ['1', 'RecepcionDeSolicitud, ValidacionDeIdentidadKYC, RecoleccionDocumental', 'SolicitudServicio, ConsentimientoServicio', 'tb_solicitud_credito, tb_validacion_kyc, tb_documento; ServiciosExternosCliente, NubePrivadaCliente'],
        ['2', 'RecoleccionDatosInternos, ConsultaDatosExternos, IntegracionYLimpiezaDatos, MotorIntegracionDatos', 'SolicitudServicio, EvaluacionServicio', 'tb_datos_internos, tb_consulta_externa, tb_feature_vector_local; CoreBancarioCliente, ServiciosExternosCliente'],
        ['3', 'FiltroPolitica, AnalisisCapacidadDePago, AplicacionModeloScoring, SegmentacionRiesgoCrediticio y sus motores', 'EvaluacionServicio, MotorScoring, MotorNanocredito, ParametroServicio', 'tb_evaluacion, par_valor; ScoringMlCliente hacia scoring-ml'],
        ['4', 'EvaluacionMatrizDecision, RevisionManualComite, DefinicionCondicionesCrediticias', 'EvaluacionServicio, SolicitudServicio, MotorScoring', 'tb_decision, tb_condicion_credito, tb_producto_credito'],
        ['5', 'ValidacionExpediente, InstrumentacionYFirma, DesembolsoYLegalizacion', 'SolicitudServicio, ContabilidadServicio, PKG_CREDITO', 'tb_condicion_credito, tb_credito, tb_cuota, int_mensaje_salida; CoreBancarioCliente'],
        ['6', 'MonitoreoCarteraActiva, EjecucionGestionCobranza, CalculoProvisionesContables', 'Programador, CandadoProgramador, CarteraServicio, ReporteServicio, BacktestingNano, ContabilidadServicio, PKG_CREDITO', 'tb_alerta_cartera, tb_gestion_cobranza, tb_provision, rep_diario, int_mensaje_salida'],
    ], [1200, 2800, 2700, 2660]))

# ====================================================================== 7. Vista de procesos
leyenda(199, 'Los participantes respetan el patrón')
D.poner(B[199],
    'Los participantes respetan el patrón Borde-Control-Entidad (BCE) de la Vista Lógica. Los diagramas usan los nombres del código: «actor» (socio, asesor y personal de crédito), '
    '«boundary» (web-trx en Angular, app-socio en React PWA, los controladores REST y los clientes de integración), «control» (SolicitudServicio, ConsentimientoServicio, EvaluacionServicio, '
    'MotorScoring, MotorNanocredito, CarteraServicio, ReporteServicio, ContabilidadServicio y Programador) y «database» (Oracle SCORE_PJL, con el paquete PKG_CREDITO). '
    'Los textos de esta sección citan también las clases de dominio; la Tabla 6.1 da la equivalencia. El «GuardrailLOPDP» del dominio corresponde a ConsentimientoServicio y a la verificación que hace '
    'SolicitudServicio. Toda interacción de una interfaz con el dominio pasa por la CoreAPI (/api/v1); ninguna interfaz invoca directamente a un sistema externo.')
rep('el GuardrailLOPDP registra el consentimiento y cifra los datos antes de registrar la solicitud (SD-01) y vuelve a verificarlo',
    'el GuardrailLOPDP registra el consentimiento y la huella SHA-256 de su firma antes de registrar la solicitud (SD-01). El tránsito va cifrado con TLS; el cifrado en reposo (TDE) es [Objetivo] (Sección 12.2). El consentimiento se vuelve a verificar', ambito=B[201])
D.despues(B[205],
    v('Evento y dato en la misma transacción', 'los eventos de negocio se guardan en la bandeja INT_MENSAJE_SALIDA junto con el dato que los origina y se envían después, con reintentos. Si el ESB no responde, el crédito no se pierde ni se duplica.'),
    v('Recuperación', 'si core-api cae entre la consolidación y la evaluación, el programador retoma la solicitud pendiente. La evaluación es idempotente. Un fallo no transitorio se intenta tres veces. Después espera a que el analista corrija la causa y repita la validación de datos externos.'))
rep('→ dictamen, desembolso, alertas, provisiones y cobranza (43 mensajes).', '→ dictamen, desembolso, alertas, provisiones y cobranza.', ambito=B[209])
D.poner(leyenda(212, 'Resume de extremo a extremo'),
    'Resume de extremo a extremo el flujo de valor: el socio o el asesor, el personal de crédito, las interfaces, los servicios de core-api, scoring-ml, los sistemas externos y Oracle (SCORE_PJL). '
    'La CoreAPI orquesta todos los mensajes y cada etapa referencia su diagrama detallado (SD-01 a SD-06).')
for i, viejo, nuevo in ((213, 'Etapa 1 (mensajes 1–8):', 'Etapa 1:'), (214, 'Etapa 2 (9–14):', 'Etapa 2:'), (215, 'Etapa 3 (15–21):', 'Etapa 3:'),
                        (216, 'Etapa 4 (22–29):', 'Etapa 4:'), (217, 'Etapa 5 (30–36):', 'Etapa 5:'), (218, 'Etapa 6 (37–43):', 'Etapa 6:')):
    rep(viejo, nuevo, ambito=B[i])
rep('la CoreAPI verifica consentimiento y cifrado con el GuardrailLOPDP', 'la CoreAPI verifica el consentimiento', ambito=B[213])
rep('→ PD, Score (0–1000), categoría A–E y explicación', '→ evaluación explicada, con score y categoría solo si hay PD', ambito=B[209])
rep('recibirResultadoScoring(score, categoría)', 'Resultado de SD-03', ambito=B[209])
D.poner(B[215], '• Etapa 3. Se aplican filtros y capacidad. Solo con PD válida se calculan el score y la categoría A–E (Sección 4.7).')
rep('JSON con score, dictamen', 'JSON con score si existe, dictamen', ambito=B[216])
rep('el comité registra su fallo (POST /api/v1/decisiones/{id}/comite)', 'el comité registra su fallo (PUT /api/v1/decisiones/{id}/comite/fallo)', ambito=B[216])
for bloque, nombre in zip((220, 227, 234, 242, 249, 256, 263), [f'sd-0{n}' for n in range(7)]):
    D.imagen(B[bloque], png(nombre), D.texto(B[bloque - 1]))
D.poner(leyenda(222, 'Participan ClienteSolicitante'),
    'Participan el socio o el asesor, la interfaz (web-trx o app-socio), SolicitudController, SolicitudServicio, ConsentimientoServicio, ServiciosExternosCliente (Registro Civil y listas PLA/FT), '
    'NubePrivadaCliente (expediente digital) y Oracle.')
rep('El GuardrailLOPDP registra el consentimiento (idCliente, finalidad) y cifra los datos.', 'El GuardrailLOPDP registra el consentimiento, con su finalidad y la huella de la firma.', ambito=B[223])
rep('registra respaldos y garantías; almacena', 'registra respaldos y garantías con su tipo y su valor; almacena', ambito=B[225])
D.poner(leyenda(229, 'Participan AnalistaCreditoDatos'),
    'Participan AnalistaCreditoDatos, SolicitudController, SolicitudServicio, EvaluacionServicio, CoreBancarioCliente, ServiciosExternosCliente, BandejaSalida y Oracle.')
D.poner(leyenda(236, 'Flujo completamente automático'),
    'Flujo completamente automático. Participan EvaluacionServicio, ParametroServicio, MotorScoring, MotorNanocredito, ScoringMlCliente, scoring-ml y Oracle. EvaluacionServicio lo inicia en alConsolidar, '
    'al recibir el evento «DatosConsolidados» después del commit; el analista no inicia ni calcula el modelo.')
rep('dictamen Rechazado (filtro de política), notificación de rechazo al analista y fin de la evaluación.',
    'dictamen Rechazado (filtro de política), notificación de rechazo al analista y cierre de la solicitud, sin pasar por el comité. El motor guarda los indicadores disponibles de CU-3.2 a CU-3.4. '
    'Los rellenos técnicos se identifican en la Sección 10.3.', ambito=B[237])
D.poner(leyenda(239, '• CU-3.3'),
    '• CU-3.3 Aplicar modelo de scoring: Con ambas PD, core-api combina 60 % interna y 40 % del buró. En KISS usa XGBoost si responde y el modelo está habilitado, o GLM v15 como respaldo. '
    'El Nanocrédito usa su propio motor. Fragmento alt [sin historial] (Sección 4.7). En KISS la PD maestra es la interna. En Nanocrédito (nano-digital-v2-sin-pd) queda sin determinar. '
    'Los filtros obligatorios tienen precedencia. Solo si los supera, incluida la capacidad, el socio sin historial pasa a Sujeto a Verificación.')
D.poner(leyenda(240, '• CU-3.4'),
    '• CU-3.4 Segmentar riesgo crediticio: Solo con PD válida se calculan el score (0–1000), el corte y la categoría A–E. Sin PD, el analista recibe el estado, el motivo, los filtros y los datos disponibles '
    'para SD-04. El puntaje parcial sobre 60 no sustituye al score crediticio.')
rep('cruza el score con el monto solicitado', 'evalúa el monto y el score cuando existe', ambito=B[245])
D.poner(leyenda(244, 'Participan AnalistaCredito, ComiteCredito'),
    'Participan AnalistaCredito, ComiteCredito, DecisionController, EvaluacionServicio (matriz), SolicitudServicio (comité y condiciones), MotorScoring y Oracle. '
    'Inicia cuando EvaluacionServicio guarda la evaluación de SD-03.')
D.despues(B[246], p('Al aprobar, el comité debe respetar el monto solicitado y la capacidad. En Nanocrédito el límite evaluado es cupo.flujo sin historial o cupo.final con nivel. '
    'Se verifica también el flujo al plazo propuesto, la cuota respecto del ingreso y la carga total. La API rechaza los excesos (422) antes de guardar el fallo o cambiar la oferta.'))
D.poner(leyenda(247, '• CU-4.3'),
    '• CU-4.3 Definir condiciones: Con aprobación final, PUT /api/v1/decisiones/{id}/condiciones permite fijar y ajustar monto, plazo y garantías dentro del monto aprobado y la capacidad, antes de aceptar o firmar. '
    'El Nanocrédito aprobado automáticamente genera su oferta por nivel, con la cuota y la carga ya verificadas al plazo ofrecido. Una verificación requiere fallo favorable. El rechazo cierra la solicitud.')
D.despues(B[247], p('La categoría A–E no fija la tasa. MotorScoring.condiciones toma el máximo entre tasa del producto y pricing.tasaAplicable × 100, redondeado hacia arriba a dos decimales. '
    'KISS aplica la fórmula de la Sección 4.3. En Nanocrédito ambas tasas corresponden al perfil del producto 25. Su TNA óptima es solo una referencia y sin PD queda indeterminada.'))
D.poner(leyenda(251, 'Participan SocioSolicitante'),
    'Participan SocioSolicitante, OficialOperaciones, JefeAgencia, FormalizacionController, SolicitudServicio, ContabilidadServicio, PKG_CREDITO, CoreBancarioCliente y Oracle.')
rep('CoreCooperativa acredita fondos y debita valores, y JefeAgencia',
    'CoreCooperativa acredita fondos y debita valores. El evento del desembolso y su movimiento contable se guardan en la bandeja de salida, en la misma transacción. JefeAgencia', ambito=B[254])
D.poner(leyenda(258, 'Participan AnalistaCarteraRiesgos'),
    'Participan AnalistaCarteraRiesgos, GestorCobranza, CarteraController, Programador, CandadoProgramador, CarteraServicio, ReporteServicio, PKG_CREDITO y Oracle.')
rep('el scheduler ejecuta dispararMonitoreoProgramado() y,', 'el Programador ejecuta el monitoreo diario, con un candado en Oracle para que solo lo haga una réplica, y', ambito=B[259])
rep('y la CoreAPI publica el reporte de provisiones al analista.', 'y la CoreAPI publica el reporte de provisiones al analista. Después, ReporteServicio genera el reporte diario (rep_diario), que el analista consulta en GET /api/v1/reportes/diarios.', ambito=B[261])
T = B[267]
rep('Dispara iniciarEvaluacionAutomatica(idSolicitud) sin intervención del analista.', 'Dispara EvaluacionServicio.alConsolidar sin intervención del analista.', ambito=T)
rep('Dictamen Rechazado (filtro de política) y notificación; no se calcula capacidad de pago ni score.',
    'Dictamen Rechazado (filtro de política) y notificación; la solicitud se cierra sin comité. Se guardan los indicadores disponibles para explicar el rechazo.', ambito=T)
D.agregar_fila(T, ['SD-03', 'alt', '[modelo disponible y aprobado] / [sin respuesta en 3 s o no aprobado en producción]', 'PD interna de scoring-ml (XGBoost) o del respaldo KISS GLM v15.'])
D.agregar_fila(T, ['SD-03', 'alt', '[el buró no tiene historial del socio]', 'KISS usa la PD interna. Nanocrédito queda sin PD, score ni categoría. Solo se deriva a verificación si supera los filtros (Sección 4.7).'])
D.agregar_fila(T, ['SD-03', 'alt', '[la cuota al plazo del nivel no cabe en los límites]', 'MotorNanocredito reduce el monto de la contraoferta. Si queda bajo el mínimo del producto, dictamen Rechazado por capacidad.'])
D.agregar_fila(T, ['SD-03', 'Recuperación', '[la evaluación falla y se revierte]', 'La solicitud queda en 3.1 y el programador la retoma. Un fallo no transitorio se audita y se intenta hasta tres veces.'])
D.agregar_fila(T, ['SD-05 y SD-06', 'Bandeja de salida', 'Evento pendiente en INT_MENSAJE_SALIDA', 'El dato y su evento se guardan en la misma transacción. El envío al ESB es posterior y se reintenta.'])
D.agregar_fila(T, ['SD-06', 'Candado del programador', '[fila de la tarea libre]', 'Con varias réplicas de core-api, solo una ejecuta cada tarea diaria; las demás la omiten.'])
D.agregar_fila(B[272], ['GET /api/v1/reportes/diarios y /reportes/nanocredito/backtesting', 'SD-06', 'InterfazCartera', 'Consulta de los reportes de CU-6.3 ya generados. No ejecuta ningún cálculo de provisiones.'])
rep('o por el scheduler.', 'o por el scheduler. Los GET de reportes solo consultan resultados guardados.', ambito=B[274])

# ====================================================================== 8. Vista de implementación
rep('Esta estructura articula los canales móviles (React Native) y web (Angular)', 'Esta estructura articula los canales móvil (React PWA, con una app React Native preparada) y web (Angular)', ambito=B[277])
T = B[280]
rep('App Móvil Socios (React Native)', 'App del Socio (React PWA; app React Native preparada)', ambito=T)
rep('Paquetes nativos .apk (Android) y .ipa (iOS)', 'Bundle de la PWA; paquetes .apk e .ipa [Objetivo]', ambito=T)
rep('(TypeScript para Angular y React Native)', '(TypeScript para Angular, React PWA y React Native)', ambito=T)
rep('Workflows YAML (.github/workflows/ci-cd.yml)', 'Siete workflows YAML (.github/workflows) y 4 rulesets', ambito=T)
T = B[283]
rep('dev/pjl-credito/web-trx/  y  dev/pjl-credito/app-socio/', 'dev/pjl-credito/web-trx/, app-socio/ y app-nativa/', ambito=T)
rep('Web Trx (Angular 22) y App del Socio (React 19 PWA)', 'Web Trx (Angular 22), App del Socio (React 19 PWA) y app nativa (React Native)', ambito=T)
rep('core-api (Groovy 4/Spring Boot 3.5 + KISS GLM v15)', 'core-api (Groovy 5 / Spring Boot 4.1 + KISS GLM v15)', ambito=T)
rep('dev/pjl-credito/nginx/  y  core-api/.../seguridad/', 'dev/pjl-credito/nginx/, iac/waf/, iac/api-manager/, iac/bpmn/ y core-api/.../seguridad/', ambito=T)
rep('Parcial (WAF/ESB/SSO: Objetivo)', 'Parcial (WAF, API Manager, BPMN y OIDC: Preparado; ESB y SSO institucionales: Objetivo)', ambito=T)
rep('dev/pjl-credito/k8s/  y  docker-compose.yml / Dockerfiles', 'dev/pjl-credito/k8s/, iac/terraform/, iac/ansible/, iac/observabilidad/ y docker-compose.yml', ambito=T)
rep('Implementado — Kubernetes (Terraform/Ansible: Objetivo)', 'Implementado — Kubernetes (Terraform, Ansible y observabilidad: Preparado)', ambito=T)
rep('Oracle SCORE_PJL: 29 tablas, 12 vistas V_* y paquete PKG_CREDITO', 'Oracle SCORE_PJL: 29 tablas tb_*, 12 vistas V_*, PKG_CREDITO, tablas de apoyo y migraciones', ambito=T)
rep('dev/pjl-credito/docs/openapi-v1.yaml  y  DTOs', 'dev/pjl-credito/docs/openapi-v1.yaml, shared/contracts/ y shared/core-security/', ambito=T)
rep('6 flujos CI/CD y SAST (CodeQL, CodeNarc, SpotBugs, Trivy)', '7 flujos (build, ci-cd, pr-policy, release, rollback, sast, sonarqube) y 4 rulesets', ambito=T)
rep('Implementado', 'Implementado. XGBoost: candidato no aprobado; decide el KISS GLM v15', ambito=T.findall(qn('w:tr'))[2])
D.imagen(B[286], png('componentes'), 'Figura 8.1. Diagrama de componentes de desarrollo')
rep('y delimitando con borde punteado el componente opcional de caché (Redis):', 'y delimitando con borde punteado el componente opcional de caché (Redis). Los colores distinguen lo implementado, lo preparado y lo externo:', ambito=B[285])
rep('App Móvil (React Native)', 'App del Socio (React PWA)', ambito=B[289])
rep(' (Rojo y Amarillo)', '', ambito=B[289])
rep(' (Verde y Azul)', '', ambito=B[290])
rep('como respaldo— combinando 60 % PD interna + 40 % PD Buró AVAL;', 'como respaldo—, y core-api combina ambas PD si están disponibles (Sección 4.7);', ambito=B[290])
rep(' (Azul y Zona Derecha)', '', ambito=B[291])
D.despues(B[291], p(
    'Los tres párrafos anteriores describen la arquitectura objetivo. En el prototipo, el Ingress NGINX enruta hacia core-api, que valida el JWT y el consentimiento; las etapas las coordina core-api; '
    'y los eventos salen de la bandeja INT_MENSAJE_SALIDA hacia un receptor simulado. La Tabla 8.4 indica el estado de cada pieza.'))
D.antes(B[294], D.pie_tabla('Tabla 8.4. Componentes de la arquitectura EAI y su estado.'))
T = B[294]
rep('Implementado (NGINX Ingress Controller K8s) / Objetivo (WAF IaaS)', 'Implementado (NGINX Ingress). WAF: Preparado (ModSecurity CRS). WAF de la IaaS: Objetivo', ambito=T)
rep('Objetivo (JWT RS256 implementado en core-api)', 'Preparado (OIDC con MFA, probado con un IdP local). JWT RS256: Implementado. SSO/LDAP institucional: Objetivo', ambito=T)
rep('Front-end / Single Page App (Angular & React Native)', 'Front-end / Single Page App (Angular y React)', ambito=T)
rep('y App Móvil en React Native (socios)', 'y App del Socio en React PWA, con una app React Native preparada', ambito=T)
rep('Implementado (Angular Web Trx + React PWA)', 'Implementado (Angular y React PWA). App nativa: Preparado', ambito=T)
rep('Objetivo (Validación LOPDP implementada en core-api)', 'Preparado (configuración declarativa validada). Validación LOPDP: Implementada en core-api', ambito=T)
rep('Objetivo (Simuladores/Adaptadores implementados en core-api)', 'Preparado (adaptadores, contratos y bandeja de eventos CloudEvents). Integraciones reales: Objetivo', ambito=T)
rep('Objetivo (Flujo orquestado en core-api)', 'Preparado (modelo BPMN de las 6 etapas). Hoy orquesta core-api', ambito=T)
rep('conectada a Web (Angular) y Móvil (React Native)', 'conectada a Web (Angular) y Móvil (React PWA) a través de core-api', ambito=T)
rep('Parcial (Auditoría y vistas V_* implementadas; APM/Log Storage: Objetivo)',
    'Implementado (auditoría, vistas V_* y reporte diario). Métricas, trazas y logs centralizados: Preparado. Plataforma institucional: Objetivo', ambito=T)
T = B[298]
rep('(Solicitud, Consolidación, Score AVAL/ML, Decisión,', '(Solicitud, Consolidación, Score híbrido, Decisión,', ambito=T)
rep('pantallas en /apps/mobile (React Native)', 'pantallas en la App del Socio (React PWA)', ambito=T)
rep('y servicios/controladores en /services/backend-groovy, orquestados en /services/orchestration-bpmn.', 'y servicios/controladores en core-api, que orquesta las etapas (modelo BPMN: Preparado).', ambito=T)
rep('.apk/.ipa React Native, manifiestos', 'PWA del socio, manifiestos', ambito=T)

# ====================================================================== 9. Vista de despliegue
leyenda(309, 'La Figura 9.1')
rep('ilustra el diagrama UML de despliegue físico objetivo del sistema', 'ilustra el diagrama UML de despliegue físico del sistema y distingue lo implementado, lo preparado y lo externo', ambito=B[309])
D.imagen(B[310], png('despliegue'), 'Figura 9.1. Diagrama de despliegue físico')
T = B[313]
rep('app-socios.apk / .ipa / React PWA', 'React PWA; .apk e .ipa [Objetivo]', ambito=T)
rep('(deshabilitado en v1.5)', '(deshabilitado)', ambito=T)
rep('Agentes APM, repositorio inmutable de logs LOPDP, vistas BI', 'Prometheus, Grafana, OpenTelemetry Collector y Loki (Preparado); repositorio inmutable de logs [Objetivo]; vistas BI', ambito=T)
D.agregar_fila(T, ['Subred DMZ (Nube Privada IaaS)', 'WAF ModSecurity (Preparado)', 'Reglas OWASP CRS, delante del gateway', 'Filtra ataques web antes de llegar a core-api. Probado en local; el WAF institucional es [Objetivo].'])
rep('App Móvil para socios en React Native / PWA', 'App del Socio en React PWA (con una app React Native preparada)', ambito=B[315])
D.imagen(B[316], png('topologias-canal'), 'Figura 9.2. Topologías físicas por canal')
D.despues(B[319], p(
    'La Tabla 9.2 describe la topología objetivo. En el prototipo operan HTTPS con TLS 1.3 en el Ingress, REST interno entre pods y JDBC por el puerto 1521 dentro de la red privada. '
    'El API Manager, el Identity Server, el ESB, la VPN y mTLS dependen de la infraestructura institucional (Sección 9.5). JDBC sobre TLS (2484) está Preparado: se probó en una base desechable cambiando solo la configuración, y falta el certificado de la base institucional.'))
T = B[323]
rep('Groovy 4 / Spring Boot 3.5', 'Groovy 5 / Spring Boot 4.1', ambito=T)
rep('y firewall interno entre Pods vía NetworkPolicies.', 'y firewall interno entre Pods vía NetworkPolicies. Cuatro PodDisruptionBudget mantienen réplicas durante el mantenimiento.', ambito=T)
D.despues(B[323],
    p('Los instantes de la bandeja de eventos y del reporte diario se guardan en UTC, para que el reenvío no dependa de la zona horaria del servidor.'),
    h2('9.5. Preparación Institucional y Puesta en Producción'),
    p('El prototipo opera en local con integraciones simuladas. La Tabla 9.3 lista lo que debe entregar la cooperativa para operar en producción. Cada requisito sigue pendiente y conserva su clasificación original: '
      'tener la preparación lista no lo cumple.'),
    D.pie_tabla('Tabla 9.3. Entregas institucionales necesarias.'),
    D.tabla(['Tema', 'Preparado en el repositorio', 'Entrega de la cooperativa', 'Cómo se verifica el cierre'], [
        ['Parámetros financieros', 'Registro versionado con doble control', 'Antigüedad mínima del Nanocrédito, tasa de desgravamen, capital económico y su costo, con acta', 'Valor OFICIAL vigente y sin bloqueo en producción'],
        ['Core bancario, AVAL, Registro Civil, SB/SEPS y PLA/FT', 'Adaptadores, contratos, reintentos de consultas y auditoría enmascarada', 'URL de UAT, credenciales por bóveda, contrato y caso de prueba', 'Prueba de contrato contra el sistema real'],
        ['Contabilidad', 'Movimiento contable del desembolso y la provisión en la bandeja de eventos', 'Plan de cuentas y formato del asiento', 'Asiento registrado y conciliado'],
        ['ESB, Message Queue, API Manager y BPMN', 'CloudEvents, configuración declarativa y modelo BPMN', 'Plataformas y responsables de operación', 'Evento recibido por el ESB institucional'],
        ['Identidad (SSO, LDAP, MFA)', 'Validación OIDC con MFA y mapa de grupos a roles', 'IdP, emisor, grupos y cuentas de prueba', 'Inicio de sesión con una cuenta institucional'],
        ['Seguridad de la plataforma', 'WAF, procedimiento TDE y auditoría de solo inserción', 'WAF, licencia y activación de TDE, almacén inmutable y plazo de retención', 'Veredicto de TDE activo y logs retenidos'],
        ['Infraestructura y observabilidad', 'Terraform, Ansible, Kubernetes, métricas, trazas y logs', 'IaaS, clúster, certificado y plataforma de monitoreo', 'Despliegue aplicado y alertas recibidas'],
        ['App nativa', 'Código React Native con almacén seguro y Certificate Pinning', 'Cuentas de tienda, firma y huellas del certificado', 'Paquete publicado'],
        ['Base histórica', 'Inspección, respaldo, migración y conciliación de tb_dictamen_scoring', 'Estructura y extracto reales', 'Conciliación firmada por el DBA'],
        ['Variables alternativas', 'Campos del negocio y de la vivienda en el formulario, y métricas de aprobación y mora por segmento', 'Historial con ingresos, antigüedad y ventas del negocio, movimientos de cuenta y solicitudes rechazadas', 'Comparación del modelo con y sin estas variables'],
        ['Política de riesgo', 'Verificación manual del socio sin historial (ADR 0008)', 'Regla para el socio sin historial o con historial corto, y PD del Nanocrédito sin buró; ratificación del 60/40, del buró en el Nanocrédito y de las variables sensibles', 'Acta de Riesgos y Legal'],
        ['Decisiones', 'ADR 0007 y 0008, y esta propuesta', 'Aprobación de arquitectura; alcance de CU-5.1 (a) y (b); rol de CU-4.3', 'Acta y versión oficial del SAD'],
    ], [1700, 2500, 2760, 2400]),
    v('Orden sugerido', 'aprobar la arquitectura y los parámetros; conectar las integraciones en UAT; migrar los datos históricos; hacer un piloto con personal autorizado; pasar a producción; y medir durante 30 días.'),
    v('Protección de arranque', 'en producción, la aplicación no arranca con simuladores ni datos de prueba, y sin parámetros oficiales no aprueba de forma automática.'),
    v('Reversión', 'cada migración de base tiene su reversión y su validación, y el flujo rollback vuelve a publicar la versión anterior.'))

# ====================================================================== 10. Vista de datos
rep('compuesto por 29 tablas transaccionales con claves primarias', 'compuesto por 29 tablas transaccionales tb_* con claves primarias', ambito=B[327])
rep('cálculo de provisiones (PD × LGD × EAD). No se utilizan', 'cálculo de provisiones (PD × LGD × EAD). Además hay tablas de apoyo para parámetros versionados, eventos y reportes (Tabla 10.1). No se utilizan', ambito=B[327])
rep('sustituyendo la antigua tabla monolítica tb_dictamen_scoring.',
    'sustituyendo la antigua tabla monolítica tb_dictamen_scoring. Sus registros históricos se respaldan sin transformar, porque no tienen las columnas obligatorias de tb_evaluacion.', ambito=B[329])
D.despues(B[329],
    p('Las figuras 10.1 a 10.3 muestran las tablas y sus relaciones. Se generan desde los scripts de la base.'),
    *D.figura('10.1', 'Modelo de datos: socio, usuarios, consentimiento, catálogos y solicitud.', png('er-1')),
    *D.figura('10.2', 'Modelo de datos: expediente de la solicitud y datos consolidados.', png('er-2')),
    *D.figura('10.3', 'Modelo de datos: evaluación, decisión, crédito, cartera y tablas de apoyo.', png('er-3')))
rep('(vector de variables internas y externas para scoring-ml y KISS GLM v15)', '(vector de variables internas y externas; la Tabla 10.2 indica qué motor usa cada una)', ambito=B[329])
rep('PD maestra 60/40', 'PD maestra cuando procede (Sección 4.7)', ambito=B[329])
T = B[335]
D.antes(T, p('EvaluacionServicio.SIN_PD satisface las restricciones NOT NULL. Solo cuando modelo = nano-digital-v2-sin-pd, los seis rellenos siguientes son datos técnicos sin valor financiero. '
    'Consultas, auditoría y consumidores deben leerlos como NULL, como en V_EVALUACION_SCORING, y excluirlos de la calibración. Una E o un cero por sí solos no identifican este caso.'))
# Conserva las claves y separa las columnas agrupadas en el original.
for fila in T.findall(qn('w:tr'))[3:]:
    T.remove(fila)
for campo, tipo, descripcion in [
    ('modelo', 'VARCHAR2(40)', 'Motor y versión. nano-digital-v2-sin-pd identifica el Nanocrédito sin PD determinada.'),
    ('pd_interna', 'NUMBER(6,5)', 'De 0 a 1. XGBoost, GLM v15 o parámetros del Nanocrédito. Relleno 1.0.'),
    ('pd_buro', 'NUMBER(6,5)', 'De 0 a 1. Sin historial, KISS repite pd_interna y marca SIN_HISTORIAL. En Nanocrédito sin PD, relleno 1.0.'),
    ('pd_maestra', 'NUMBER(6,5)', 'De 0 a 1. Con ambas fuentes, 60 % interna y 40 % buró. Excepciones en la Sección 4.7. Relleno 1.0.'),
    ('score_num', 'NUMBER(4)', 'Score de 0 a 1000 con PD válida. Relleno 0.'),
    ('categoria', 'VARCHAR2(2)', 'Riesgo A–E según el score. Relleno E sin PD. El nivel Oro, Plata o Bronce se guarda en detalle.puntaje.nivel.'),
    ('punto_corte', 'NUMBER(4)', 'Umbral de la categoría. Relleno 0.'),
    ('tasa_raroc', 'NUMBER(5,2)', 'Tasa aplicable de evaluación (%) por pricing en KISS o por perfil en Nanocrédito, incluso sin PD. La tasa final se guarda en tb_condicion_credito.tasa_nominal (CU-4.3).'),
    ('factores_json', 'CLOB (JSON)', 'Factores de contribución disponibles.'),
]:
    D.agregar_fila(T, [campo, tipo, 'No', '-', descripcion])
D.agregar_fila(T, ['detalle', 'CLOB (JSON)', 'Sí', '-', 'Capacidad, origen y pesos de las PD, pricing, veredicto y, según el motor, cinco C o puntaje y cupo.'])
# Dar espacio a las descripciones sin cambiar el ancho ni el estilo de la tabla original.
anchos = (1900, 1830, 920, 1050, 3660)
for columna, ancho in zip(T.find(qn('w:tblGrid')).findall(qn('w:gridCol')), anchos):
    columna.set(qn('w:w'), str(ancho))
for fila in T.findall(qn('w:tr')):
    for celda, ancho in zip(fila.findall(qn('w:tc')), anchos):
        propiedades = celda.find(qn('w:tcPr'))
        medida = propiedades.find(qn('w:tcW'))
        if medida is None:
            medida = propiedades.makeelement(qn('w:tcW'), {})
            propiedades.insert(0, medida)
        medida.set(qn('w:type'), 'dxa')
        medida.set(qn('w:w'), str(ancho))
D.despues(B[338],
    h3('Columnas y tablas de apoyo añadidas'),
    D.pie_tabla('Tabla 10.1. Columnas y tablas de apoyo del esquema SCORE_PJL.'),
    D.tabla(['Tabla', 'Contenido', 'Regla'], [
        ['tb_documento', 'garantia y valor_garantia', 'Solo cuentan en el score cuando el documento está validado. El valor exige un tipo de garantía.'],
        ['tb_consulta_externa', 'consultas_30d', 'Opcional. Consultas al buró en los últimos 30 días; la usa el puntaje del Nanocrédito.'],
        ['tb_auditoria', 'Bitácora de accesos y operaciones', 'Solo inserción: la base rechaza UPDATE, DELETE y TRUNCATE.'],
        ['par_definicion y par_valor', 'Parámetros institucionales con unidad, rango, versión, vigencia y respaldo', 'Origen OFICIAL o SINTETICO_UAT. Quien propone un valor no lo aprueba.'],
        ['int_mensaje_salida', 'Eventos CloudEvents pendientes, publicados o fallidos', 'Se insertan en la transacción del dato. El identificador del evento es único.'],
        ['rep_diario', 'Reporte diario de gestión y pérdida esperada, en JSON', 'Una fila por fecha. Lo genera PKG_CREDITO.'],
    ], [2300, 3300, 3760]),
    h3('Contenido de tb_feature_vector_local'),
    p('La columna variables guarda un JSON con la versión vars-pjl-v3. Reúne las variables internas, las del buró y las de control; no todas entran en un modelo. Si falta un dato, la columna Tratamiento indica qué se asume.'),
    D.pie_tabla('Tabla 10.2. Variables del vector consolidado y motor que las usa.'),
    D.tabla(['Variable', 'Fuente', 'Tipo', 'Tratamiento', 'Motor que la usa'], [
        ['monto, plazo, tasa, segmento, subsegmento', 'Solicitud y tarifario', 'Solicitud', 'La cuota se calcula con amortización francesa.', 'Todos. El GLM v15 usa plazo y segmento'],
        ['edad, estadoCivil', 'tb_socio', 'Interna, sensible', 'Sin estado civil se asume soltero y se cuenta como valor imputado.', 'GLM v15, scoring-ml y Nanocrédito. La edad es también filtro'],
        ['sexo, cargasFamiliares', 'tb_socio', 'Interna, sensible', 'Cargas: tamaño del hogar para el piso INEC.', 'Nanocrédito (mujer cabeza de hogar). Las cargas, también en la capacidad de pago'],
        ['provincia', 'tb_socio', 'Interna, sensible', '-', 'Solo scoring-ml'],
        ['perfil', 'tb_actividad_economica', 'Alternativa', 'Cinco perfiles según la condición laboral y la afiliación.', 'GLM v15, 5 C\'s, Nanocrédito y scoring-ml (dependiente o independiente)'],
        ['tiempoTrabajoMeses', 'tb_actividad_economica', 'Alternativa', 'Sin dato se asumen 12 meses y se cuenta como valor imputado.', 'GLM v15, 5 C\'s y Nanocrédito'],
        ['ingresos, ingresosFormales, ingresosNegocio', 'tb_situacion_financiera', 'Interna', 'Sin ingresos se asume el salario básico de referencia y se cuenta como valor imputado. Tener ambos tipos marca ingresos diversificados.', 'GLM v15 y capacidad de pago. Nanocrédito: ingresos'],
        ['egresos, activos, pasivos, fortaleceActivos', 'tb_situacion_financiera, tb_datos_internos', 'Interna', 'Egresos: el mayor entre el declarado y el piso INEC.', 'Capacidad y solvencia del KISS. Pasivos, también en el GLM v15'],
        ['opsCanceladas', 'tb_datos_internos', 'Alternativa', 'Máximo 5.', 'GLM v15 y Carácter'],
        ['moraHistorica, ahorro', 'tb_datos_internos', 'Alternativa', '-', 'Ninguno: se guardan y no puntúan'],
        ['antiguedadMeses', 'tb_datos_internos', 'Interna', '-', 'Filtro del Nanocrédito'],
        ['garantia, valorGarantia', 'tb_documento, tb_datos_internos, tb_bien', 'Interna', 'Depósito a plazo o encaje de ahorro, según el producto, o garantía con respaldo validado. Sin ellos se propone un tipo según el monto: garante personal, sin valor, sobre USD 3.000, o el bien declarado sobre USD 20.000, que siempre va al comité.', 'GLM v15, LGD y Colateral; scoring-ml usa el tipo'],
        ['scoreBuro, pdBuro', 'tb_consulta_externa', 'Buró', 'score_buro conserva el 0 recibido o NULL sin puntaje. El vector trata ambos como null. El motor deriva la PD de un score positivo (Sección 4.7).', '40 % con ambas PD, Carácter y puntaje del Nanocrédito. No entran en la PD interna del GLM v15 ni de scoring-ml'],
        ['deudaVencida, demandaJudicial, cuotaSfn', 'tb_consulta_externa', 'Buró', 'Sin cuota del buró se usan los gastos financieros declarados.', 'Filtro de mora y capacidad de pago'],
        ['moraBuro24m, peorCalificacion, consultasBuro30d', 'tb_consulta_externa', 'Buró', 'Sin dato de consultas no se penaliza.', 'Filtros y puntaje del Nanocrédito'],
        ['socioActivo, identidadValidada, consentimientoVigente, listasOk, moraVigenteInterna', 'tb_socio, tb_validacion_kyc, tb_consentimiento_lopdp, tb_credito', 'Control', '-', 'Filtros: los cinco en el Nanocrédito; listas y mora propia en el KISS'],
        ['capitalEconomico, costoCapital', 'par_valor', 'Parámetro', 'Vacíos mientras no haya valor oficial.', 'RAROC'],
    ], [2160, 2060, 1200, 2060, 1880]))

# ====================================================================== 11. Calidad
rep('(KISS GLM v15 / XGBoost)', '(KISS GLM v15, o XGBoost donde el modelo puede intervenir: Sección 4.5)', ambito=B[346])
D.antes(leyenda(347, '12. SEGURIDAD'),
    h2('11.3. Estrategia de Verificación y Conformidad'),
    p('La Sección 3 fija las metas. La Tabla 11.1 define cómo se mide cada una, para que el resultado no dependa de quien mide. Una medición local no acredita una meta que exige operación real.'),
    D.pie_tabla('Tabla 11.1. Método de medición de las metas (ASR).'),
    D.tabla(['Meta (sin cambios)', 'Cómo se mide', 'Situación al 15/12/2026'], [
        ['Inferencia < 300 ms', 'Percentil 95 del tiempo de inferencia de scoring-ml, sin la red.', 'Verificada en local: 8,0 ms en Docker y 12,4 ms en Kubernetes.'],
        ['−40 % en el tiempo de colocación', 'Mediana de horas entre solicitud y desembolso, frente a la línea base de la cooperativa, con período y fuente.', 'Pendiente: no hay línea base.'],
        ['Dictamen automático en el 80 % de las solicitudes viables', 'Dictámenes sin comité / solicitudes que superan los filtros de política, por mes y por producto.',
         'Pendiente. 33,3 % en 240 solicitudes sintéticas; la causa principal es la antigüedad mínima del Nanocrédito, sin definir. Con el GLM v15 como único motor, 35,0 %. No representa la demanda real.'],
        ['Disponibilidad del 99,9 %', 'Disponibilidad de /api/** en ventanas de 30 días.', 'Pendiente: exige operación. En Kubernetes, quitar una réplica no produjo cortes.'],
    ], [2300, 3760, 3300]),
    D.pie_tabla('Tabla 11.2. Niveles de verificación.'),
    D.tabla(['Nivel', 'Qué comprueba', 'Con qué'], [
        ['Unidad y contrato', 'Fórmulas contra los libros de la cooperativa, reglas, contratos OpenAPI y eventos', 'JUnit, pytest, pruebas de las interfaces y generador de contratos'],
        ['Base de datos', 'Esquema de la Sección 10, migraciones, reversión y auditoría inmutable', 'Scripts de validación en una base desechable'],
        ['Extremo a extremo', 'CU-01 a CU-06, roles, caídas, concurrencia e interfaz real', 'Pruebas contra la pila en contenedores y Playwright'],
        ['Seguridad', 'Código, dependencias, secretos, imágenes y aplicación en marcha', 'CodeQL, SpotBugs, Trivy sin exclusiones, gitleaks, OWASP ZAP y WAF'],
        ['Plataforma', 'Manifiestos, réplicas, recuperación, IaC y observabilidad', 'Kubernetes local (kind), Terraform, Ansible y promtool'],
    ], [1900, 4160, 3300]),
    p('Las metas anteriores miden rapidez y continuidad, no si el sistema rechaza menos a buenos pagadores ni si la cartera conserva su calidad. La Tabla 11.3 propone esos indicadores; las consultas están en '
      'iac/observabilidad/inclusion-y-cartera.sql. No fijan una meta: la línea base y los umbrales los aprueba Riesgos.'),
    D.pie_tabla('Tabla 11.3. Indicadores de inclusión y calidad de cartera, sin meta aprobada.'),
    D.tabla(['Indicador', 'Cómo se mide', 'Qué falta'], [
        ['INC-01 · Aprobación por segmento', 'Aprobadas entre resueltas por tipo de socio e historial. Prima la fuente explícita. En históricos, una consulta previa o simultánea con 0 o NULL indica ausencia de historial. Sin consulta o con consulta posterior se informa por separado.', 'Tasa de aprobación anterior al sistema.'],
        ['INC-01b · Llamadas fallidas', 'Conteo de filas de tb_auditoria por mes y acción para INTEGRACION, rutas /buro o /central-riesgos. Acciones INTEGRACION_FALLA, INTEGRACION_CIRCUITO_ABIERTO e INTEGRACION_RESPUESTA_INVALIDA.', 'Sin denominador ni meta. Cuenta llamadas, no socios. Un fallo impide evaluar. Un éxito sin historial pertenece a INC-01 si se resuelve.'],
        ['INC-02 · Rechazos automáticos por causa', 'Por elegibilidad, política, capacidad o riesgo, cada mes. Un rechazo automático cierra la solicitud, así que el comité no lo revierte: para detectar errores, Riesgos revisa una muestra.', 'Tamaño y frecuencia de la muestra.'],
        ['Mora por cosecha', 'Créditos que superaron 30 y 90 días de atraso, por trimestre de desembolso.', 'Mora histórica por cosecha y segmento.'],
        ['Calibración en operación', 'PD estimada frente al impago observado, por modelo y categoría A–E, excluyendo el modelo sin PD.', 'Al menos un año de operación.'],
        ['Evaluación retrospectiva', 'Aplicar el motor a solicitudes históricas aprobadas y rechazadas. De las rechazadas se sabe cuántas cambiarían de dictamen, no cuántas habrían pagado.', 'Solicitudes históricas con sus datos, incluidas las rechazadas.'],
    ], [2200, 4560, 2600]),
    p('La conformidad se informa con dos indicadores que no se mezclan. El primero es la conformidad con la versión oficial 2.1.0: requisitos verificados sobre el total de requisitos. El segundo es la coherencia de esta '
      'propuesta con el código. Proponer un cambio en este documento no convierte un requisito en cumplido. Al 15/12/2026 están verificados 82 de los 103 requisitos de la 2.1.0 (79,6 %); los otros 21 dependen '
      'de entregas, decisiones u operación de la cooperativa y, en dos casos, de ejecutar los flujos en GitHub. El detalle está en dev/pjl-credito/docs/compliance.'))

# ====================================================================== 12. Seguridad
D.despues(B[349],
    p('En producción, la aplicación no arranca con simuladores y bloquea la aprobación automática si falta un parámetro oficial. La Figura 12.1 muestra los controles en cada tramo.'),
    *D.figura('12.1', 'Seguridad e integraciones: controles por tramo y estado de cada uno.', png('seguridad-integraciones')))
T = B[351]
rep('[Objetivo] Cifrado TLS 1.3 extremo a extremo y TDE AES-256 en Oracle.',
    'TLS 1.3 en el Ingress, con certificado de prueba. [Preparado] Procedimiento de TDE y conexión JDBC sobre TLS, probados en bases desechables. [Objetivo] Certificado institucional, TLS entre todos los nodos y TDE AES-256 activo en Oracle.', ambito=T)
rep('[Objetivo] Federación SSO con LDAP/AD corporativo.', 'La App del Socio filtra cada consulta por el socio del token. [Preparado] Validación OIDC. [Objetivo] Federación SSO con LDAP/AD corporativo.', ambito=T)
rep('[Objetivo] Reglas OWASP en WAF perimetral.', '[Preparado] WAF ModSecurity con reglas OWASP CRS. [Objetivo] WAF perimetral institucional.', ambito=T)
rep('[Objetivo] Log Storage inmutable y SonarQube corporativo.',
    'Bitácora de auditoría de solo inserción. [Preparado] Recolección central de logs. [Objetivo] Almacén inmutable con retención legal y SonarQube corporativo.', ambito=T)
T = B[354]
rep('[Objetivo] Almacenamiento en iOS Keychain y Android Keystore en app nativa React Native.', '[Preparado] Keychain y Keystore en el código de la app React Native. [Objetivo] App compilada, firmada y publicada.', ambito=T)
rep('[Objetivo] TLS 1.3 estricto con Certificate Pinning en cliente móvil nativo.', '[Preparado] TLS 1.3 y Certificate Pinning en el código de la app nativa. [Objetivo] Huellas del certificado institucional.', ambito=T)
rep('[Objetivo] MFA / OTP institucional integrado con Identity Server.', '[Preparado] Exigencia de MFA en la validación OIDC. [Objetivo] MFA / OTP institucional integrado con Identity Server.', ambito=T)
D.antes(leyenda(356, '13. INFORMACIÓN DE CONTACTO'),
    h2('12.4. Protección de Datos Personales'),
    p('La LOPDP obliga a tratar solo los datos necesarios, con una base legal y con trazabilidad. La Tabla 12.1 resume los controles y lo que falta.'),
    D.pie_tabla('Tabla 12.1. Controles de protección de datos.'),
    D.tabla(['Principio', 'Control en el sistema', 'Estado'], [
        ['Consentimiento', 'Sin consentimiento vigente, la solicitud responde 403. Se guarda el tipo, la versión del texto, la vigencia y la huella de la firma. El socio puede revocarlo desde la app.', 'Implementado. El texto legal lo aprueba la cooperativa'],
        ['Minimización', 'scoring-ml recibe variables financieras, edad, estado civil y provincia; nunca nombres, cédula ni contactos. El GLM v15 usa edad y estado civil, y el Nanocrédito, también sexo y cargas familiares.',
         'Identificadores: Implementado. Variables sensibles: pendiente de ratificación de Riesgos y Legal'],
        ['Confidencialidad', 'Roles por endpoint y filtro por socio. Los identificadores se enmascaran en los registros de integración. Claves en BCrypt.', 'Implementado. Cifrado en reposo (TDE): Objetivo'],
        ['Integridad y trazabilidad', 'Auditoría de solo inserción y huella SHA-256 de cada documento.', 'Implementado. Almacén inmutable: Objetivo'],
        ['Datos para modelos', 'La cartera histórica se procesa en local, sin identificadores y sin guardarla en Git ni en las imágenes. Los informes solo llevan cifras agregadas.', 'Implementado'],
        ['Decisión automatizada', 'Cada dictamen guarda sus factores y su explicación, y los casos dudosos los resuelve el comité.', 'Implementado. Canal de impugnación: lo define la cooperativa'],
        ['Conservación y derechos del titular', 'El socio consulta sus solicitudes y consentimientos. El plazo de conservación y el trámite de eliminación no están definidos.', 'Pendiente de la cooperativa'],
    ], [1900, 4960, 2500]))

# ====================================================================== Formato
for i in (51, 57, 205, 213, 214, 215, 218, 224, 239, 240, 247, 252, 253, 254, 290, 307, 344, 345, 346, 359):
    D.formato_vineta(B[i])
for i in (137, 141, 143, 145):        # figuras 4.2, 4.4, 4.5 y 4.6: se conservan y reciben texto alternativo
    for x in B[i + 1].iter(qn('wp:docPr')):
        x.set('descr', D.texto(B[i]))
D.junto_al_siguiente(leyenda(162, 'Figura 6.0'))
D.junto_al_siguiente(B[286])          # en la Figura 8.1 el pie va debajo

quitadas = D.guardar(arg.salida)
print(f'{arg.salida}: {D.cambios} cambios, {quitadas} imágenes sustituidas retiradas')
