package ec.coop.pjl.credito

import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

/**
 * Análisis de sensibilidad del dictamen automático (ASR-04, doc 30). Vuelve a evaluar con los motores reales los vectores
 * exportados por tests/rendimiento/sensibilidad_dictamen.py y cambia UNA condición por escenario.
 *
 *   ./gradlew sensibilidad -Pvectores=<vectores.json> -Psalida=<resultado.json>
 *
 * No cambia umbrales de crédito. Los valores marcados como EXPERIMENTAL solo existen aquí: no se cargan en Oracle ni en
 * la configuración. «Viable» conserva su definición: supera los filtros de política del caso base.
 */
class SensibilidadDictamen {

    static final MotorScoring MOTOR = new MotorScoring(new MotorScoring.Parametros())
    static final MotorNanocredito NANO = new MotorNanocredito()

    static MotorScoring.Entrada entrada(Map v) {
        def e = new MotorScoring.Entrada()
        v.each { k, x ->
            def campo = MotorScoring.Entrada.declaredFields.find { it.name == k && !it.synthetic }
            if (campo && x != null) e[k as String] = campo.type == BigDecimal ? new BigDecimal(x.toString()) : x
        }
        e
    }

    /** @param c [antiguedad: meses, glm: true (sin el modelo ML sintético), cobertura: veces el monto, sinMoraPropia, produccion] */
    static Map evaluar(Map caso, Map c) {
        def e = entrada(caso.vector as Map)
        if (c.sinMoraPropia) e.moraVigenteInterna = false
        boolean nano = caso.nano
        if (!nano && c.cobertura != null && e.garantia in ['NINGUNA', 'A11']) {
            e.garantia = 'A11'
            e.valorGarantia = e.monto * (c.cobertura as BigDecimal)
        }
        Map r
        if (nano) {
            r = NANO.evaluar(e, (caso.producto as Map) + [antiguedadMinimaMeses: c.antiguedad])
        } else {
            r = MOTOR.evaluar(e, c.glm || caso.pdMl == null ? null : [pd: caso.pdMl, modelo: 'ml'])
        }
        // Control de producción (EvaluacionServicio.aplicarParametros): sin los parámetros OFICIALES no hay aprobación automática
        String dictamen = c.produccion && r.dictamen == 'APROBADO' ? 'SUJETO_VERIFICACION' : r.dictamen
        [dictamen: dictamen, viable: r.superaFiltros, veredicto: (r.detalle as Map).veredicto, indice: (r.detalle as Map).cincoC?.indice]
    }

    static String segmento(Map caso) { caso.nano ? 'NANOCREDITO' : (caso.vector.segmento == 'MICROCREDITO' ? 'MICROCREDITO' : 'CONSUMO') }

    static String banda(Map caso) {
        BigDecimal m = new BigDecimal(caso.vector.monto.toString())
        m <= 3000 ? 'hasta_3000' : m <= 20000 ? '3000_20000' : 'mas_20000'
    }

    static void main(String[] args) {
        Map datos = new JsonSlurper().parse(new File(args[0])) as Map
        List<Map> casos = datos.casos as List<Map>
        Map<String, Map> escenarios = [
            'E0 · Base: código actual, sin antigüedad mínima definida'              : [:],
            'E1 · Sin el filtro de mora propia (comportamiento anterior)'           : [sinMoraPropia: true],
            'E2 · PD interna del GLM v15, sin el modelo ML sintético'               : [glm: true],
            'E3a · EXPERIMENTAL antigüedad mínima de 0 meses'                       : [antiguedad: 0],
            'E3b · EXPERIMENTAL antigüedad mínima de 6 meses'                       : [antiguedad: 6],
            'E3c · EXPERIMENTAL antigüedad mínima de 12 meses'                      : [antiguedad: 12],
            'E4a · Garante personal respaldado por el 100 % del monto'              : [cobertura: 1.0G],
            'E4b · Garante personal respaldado por el 125 % del monto'              : [cobertura: 1.25G],
            'E5 · E2 + E3b (GLM v15 y antigüedad de 6 meses)'                       : [glm: true, antiguedad: 6],
            'E6 · E2 + E3b + E4b (todo lo anterior y garante del 125 %)'            : [glm: true, antiguedad: 6, cobertura: 1.25G],
            'E7 · Producción sin parámetros OFICIALES'                              : [glm: true, produccion: true],
        ] as Map<String, Map>
        Map mezcla = datos.mezcla_real as Map
        Map salida = escenarios.collectEntries { String nombre, Map c ->
            List<Map> r = casos.collect { [caso: it, ev: evaluar(it, c)] }
            List<Map> viables = r.findAll { it.ev.viable }
            def tasa = { List<Map> l -> l ? (l.count { it.ev.dictamen != 'SUJETO_VERIFICACION' } / l.size() as BigDecimal).setScale(4, java.math.RoundingMode.HALF_UP) : null }
            // Ponderado: proporción automática por celda (segmento × monto) con la mezcla histórica de consumo y microcrédito
            Map celdas = viables.findAll { !it.caso.nano }.groupBy { "${segmento(it.caso as Map)}|${banda(it.caso as Map)}".toString() }
            Map usadas = mezcla.findAll { celdas[it.key] }
            double peso = (usadas.values().sum() ?: 0) as double
            [(nombre): [
                evaluadas: r.size(), viables: viables.size(), automaticas: viables.count { it.ev.dictamen != 'SUJETO_VERIFICACION' },
                al_comite: viables.count { it.ev.dictamen == 'SUJETO_VERIFICACION' }, aprobadas: viables.count { it.ev.dictamen == 'APROBADO' },
                proporcion_automatica: tasa(viables),
                por_segmento: viables.groupBy { segmento(it.caso as Map) }.collectEntries { k, l -> [(k): [viables: l.size(), proporcion: tasa(l)]] },
                ponderada_mezcla_historica_sin_nano: peso > 0 ? ((double) usadas.collect { k, w -> (w as double) * (tasa(celdas[k] as List) as double) }.sum() / peso).round(4) : null,
                peso_mezcla_cubierto: peso.round(4),
                causas_comite: viables.findAll { it.ev.dictamen == 'SUJETO_VERIFICACION' }.countBy { it.ev.veredicto }.sort { -it.value },
                comite_5c_60_a_65: viables.count { it.ev.dictamen == 'SUJETO_VERIFICACION' && it.ev.indice != null && it.ev.indice >= 60 && it.ev.indice < 65 },
            ]]
        }
        // Comprobación del arnés: el caso base debe reproducir el dictamen que core-api guardó en Oracle
        List<Map> distintos = casos.findAll { evaluar(it, [:]).dictamen != it.dictamen }
        new File(args[1]).setText(JsonOutput.prettyPrint(JsonOutput.toJson([
            datos: 'sintéticos (UAT local): no acredita el ASR-04', casos: casos.size(), discrepancias_con_oracle: distintos.size(),
            escenarios: salida])).replaceAll(/\\u([0-9a-f]{4})/) { _, h -> Character.toString(Integer.parseInt(h as String, 16)) } + '\n', 'UTF-8')
        salida.each { k, x -> println "${k}: ${x.automaticas}/${x.viables} = ${x.proporcion_automatica} · ponderada ${x.ponderada_mezcla_historica_sin_nano}" }
        println "casos ${casos.size()} · discrepancias con Oracle ${distintos.size()}"
        if (distintos) System.exit(1)
    }
}
