package ec.coop.pjl.credito

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.control.BacktestingNano
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.*

/**
 * Equivalencia numérica con los módulos Excel de la cooperativa: las cifras esperadas son los valores que Excel dejó
 * calculados en las celdas citadas (docs/compliance/22-trazabilidad-fuentes-financieras.md). Los libros no están en Git;
 * los casos son los ilustrativos que traen los propios módulos, sin datos de socios.
 */
class EquivalenciaExcelTest {

    MotorScoring motor = new MotorScoring(new MotorScoring.Parametros())
    MotorNanocredito nano = new MotorNanocredito()

    static void igual(double esperado, Object obtenido, double tolerancia = 0.000006d) {
        assertEquals(esperado, obtenido as double, tolerancia)
    }

    /** Evaluador_Scoring_v15: $5.000 a 48 meses, TNA 20 %, garante A11, perfil 3, buró 710 (PD 18 %). */
    static MotorScoring.Entrada ejemploV15(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(monto: 5000.0G, plazo: 48, tasa: 20.0G, segmento: 'MICROCREDITO', subsegmento: 'Acumulación simple',
                perfil: 3, estadoCivil: 'CASADO', cargasFamiliares: 3, edad: 35, ingresos: 1513.333333G, ingresosFormales: 650.0G,
                ingresosNegocio: 863.333333G, egresos: 958.5G, cuotaSfn: 250.0G, activos: 45000.0G, pasivos: 12000.0G, fortaleceActivos: true,
                garantia: 'A11', valorGarantia: 10000.0G, opsCanceladas: 1, scoreBuro: 710, pdBuro: 0.18G, tiempoTrabajoMeses: 48)
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void evaluadorV15CapacidadYSolvencia() {
        def r = motor.evaluar(ejemploV15())
        Map d = r.detalle as Map
        igual(152.15, r.cuota)                                              // F5 152,15181
        igual(304.83, d.capacidad.ingresoLiquido)                           // F6 304,833
        igual(152.42, d.capacidad.cuotaMaxima)                              // F8 152,417
        igual(0.34, d.solvencia.endeudamientoProyectado)                    // F13
        igual(558.50, d.capacidad.pisoInec)                                 // B34
        assertEquals(0, 5000G.compareTo(d.oferta.montoMaximoAlPlazo as BigDecimal))       // B69
        assertEquals(0, 6300G.compareTo(d.oferta.montoMaximoAlPlazoTope as BigDecimal))   // F69
        assertEquals(48, d.oferta.plazoMinimoViable)                        // F68
    }

    @Test
    void evaluadorV15RiesgoYCincoC() {
        igual(-3.22199, motor.glm(ejemploV15()).z, 0.00001)                 // B57
        Map d = motor.evaluar(ejemploV15()).detalle as Map
        igual(0.03835, d.riesgo.pdInterna)                                  // F57 0,0383464
        igual(0.09501, d.riesgo.pdMaestra)                                  // B58 0,0950078
        igual(0.078, d.riesgo.corteApetito)                                 // F58
        assertEquals('CONDICIONADO', d.riesgo.dictamenEstadistico)          // B64
        igual(12.0, d.cincoC.caracter.puntos, 0.051)                        // E40
        igual(60.1738, d.cincoC.capacidad.puntos, 0.051)                    // E41
        igual(78.1429, d.cincoC.capital.puntos, 0.051)                      // E42
        igual(76.0, d.cincoC.colateral.puntos, 0.051)                       // E43
        igual(76.0, d.cincoC.condiciones.puntos, 0.051)                     // E44
        igual(55.6807, d.cincoC.indice, 0.0051)                             // E45
    }

    @Test
    void evaluadorV15PricingYVeredicto() {
        def r = motor.evaluar(ejemploV15())
        Map p = (r.detalle as Map).pricing as Map
        igual(0.45, p.lgd)                                                  // E49
        igual(0.04275, p.perdidaEsperada)                                   // E50 0,0427535
        igual(0.16075, p.tnaOptima)                                         // E51 0,160754
        igual(0.05425, p.margenNeto)                                        // E54 0,0542465
        assertEquals('SUJETO_VERIFICACION', r.dictamen)                     // B66: comité, riesgo compensado por pricing
        assertTrue(((r.detalle as Map).veredicto as String).startsWith('COMITÉ DE CRÉDITO: RIESGO COMPENSADO POR PRICING'))
    }

    @Test
    void simulacionDePerfilesPricing() {
        // Simulacion_Perfiles_Pricing: [segmento, perfil, −z, PD interna, PD maestra, EL, TNA*] con buró 6,5 % y sin garantía
        [['CONSUMO', 1, 2.968d, 0.0488926d, 0.0553356d, 0.0304346d, 0.148435d],
         ['CONSUMO', 2, 2.862d, 0.0540643d, 0.0584386d, 0.0321412d, 0.150141d],
         ['MICROCREDITO', 3, 2.895d, 0.0524013d, 0.0574408d, 0.0315924d, 0.149592d],
         ['CONSUMO', 4, 3.112d, 0.0426150d, 0.0515690d, 0.0283629d, 0.146363d],
         ['MICROCREDITO', 5, 2.948d, 0.0498311d, 0.0558987d, 0.0307443d, 0.148744d]].each { List c ->
            def e = ejemploV15(segmento: c[0], perfil: c[1], monto: 10000.0G, plazo: 36, garantia: 'NINGUNA', valorGarantia: 0.0G, pdBuro: 0.065G)
            Map d = motor.evaluar(e, [pd: 1 / (1 + Math.exp(c[2] as double)), modelo: 'excel']).detalle as Map
            igual(c[3] as double, d.riesgo.pdInterna)
            igual(c[4] as double, d.riesgo.pdMaestra)
            igual(c[5] as double, d.pricing.perdidaEsperada)
            igual(c[6] as double, d.pricing.tnaOptima)
            assertEquals('DENTRO_DE_APETITO', d.riesgo.dictamenEstadistico)
        }
    }

    @Test
    void matrizDeConversionTeaTna() {
        // Matriz_Compensacion_y_TNA: consumo, minorista, acumulación simple y ampliada
        [0.1677d: 0.156042d, 0.255d: 0.229299d, 0.225d: 0.204667d, 0.205d: 0.187936d].each { tea, tna -> igual(tna, MotorScoring.tnaDesdeTea(tea), 0.000001) }
    }

    @Test
    void nanocreditoEvaluador() {
        // Evaluador_Nanocredito: $150 a 1 mes, perfil 3, ingreso 300, cuotas 200, PD buró 2 %
        def e = new MotorScoring.Entrada(monto: 150.0G, plazo: 1, perfil: 3, edad: 18, sexo: 'F', estadoCivil: 'SOLTERO', cargasFamiliares: 1,
                ingresos: 300.0G, egresos: 0.0G, cuotaSfn: 200.0G, pdBuro: 0.02G, scoreBuro: 600, demandaJudicial: true, tiempoTrabajoMeses: 12)
        def r = nano.evaluar(e, MotorScoringTest.producto25())
        Map d = r.detalle as Map
        igual(153.14, r.cuota)                                              // E5
        igual(0.5105, r.rci)                                                // E7 0,510467
        igual(1.1771, r.endeudamiento)                                      // E8 1,17713
        assertEquals([40, 0, 12, 10], [d.puntaje.buro, d.puntaje.capacidad, d.puntaje.estabilidad, d.puntaje.inclusion])   // E25:E28
        assertEquals('RECHAZADO', r.dictamen)                               // E14: edad, buró y capacidad
        assertEquals([edad: false, capacidad: false, mora: false], (r.filtros as Map).subMap(['edad', 'capacidad', 'mora']))
        igual(0.75, d.pricing.lgd)                                          // E42
        // E43 combina 50/50 (0,12); prevalece el SAD §4.3 con 60/40. El resto de la cadena E44:E46 es la misma fórmula.
        double pdSad = 0.6d * 0.22d + 0.4d * 0.02d
        igual(pdSad, r.pd)
        igual(0.065d + 0.042d + pdSad * 0.75d + 0.025d, d.pricing.tnaOptima)
        igual(0.2512d - 0.065d - 0.042d - pdSad * 0.75d, d.pricing.margenNeto)
    }

    @Test
    void nanocreditoConsultasRecientesAlBuro() {
        // E25: −5 puntos con más de 3 consultas en 30 días; sin el dato del buró no se penaliza
        def puntos = { Integer c ->
            Map d = nano.evaluar(new MotorScoringTest().nanoBase(consultasBuro30d: c), MotorScoringTest.producto25()).detalle as Map
            [d.puntaje.buro, d.puntaje.consultasBuro30d]
        }
        assertEquals([30, 'NO_INFORMADO'], puntos(null))
        assertEquals([30, 3], puntos(3))
        assertEquals([25, 4], puntos(4))
    }

    @Test
    void nanocreditoCuotasDelSimulador() {
        // Simulador_Perfiles_Nano H5:H8
        igual(90.65, MotorScoring.cuotaFrancesa(520.0G, 15.60G, 6))
        igual(93.13, MotorScoring.cuotaFrancesa(520.0G, 25.12G, 6))
        igual(78.97, MotorScoring.cuotaFrancesa(300.0G, 25.12G, 4))
        igual(52.11, MotorScoring.cuotaFrancesa(150.0G, 25.12G, 3))
    }

    /** Las 12 operaciones ilustrativas de Backtesting_Nano (NANO-001 … NANO-012). */
    static List<Map> operacionesBacktesting() {
        [['F', 1, 520, 6, 91, 0.0285, 0], ['M', 1, 520, 6, 87, 0.0335, 0], ['I', 1, 300, 4, 76, 0.065, 0], ['M', 0, 300, 4, 73, 0.07, 0],
         ['I', 1, 150, 3, 64, 0.1025, 1], ['F', 1, 520, 6, 89, 0.031, 0], ['M', 1, 300, 4, 79, 0.06, 0], ['I', 0, 150, 3, 61, 0.11, 0],
         ['M', 1, 520, 6, 86, 0.0345, 0], ['F', 0, 300, 4, 75, 0.062, 0], ['I', 1, 150, 3, 60, 0.115, 0], ['M', 1, 300, 4, 74, 0.0675, 1]].collect { List o ->
            [monto: o[2], plazoMeses: o[3], tna: o[0] == 'F' ? 0.156 : 0.2512, pd: o[5], puntaje: o[4], lgd: o[0] == 'F' ? 0.65 : 0.75,
             cabezaHogar: o[1] == 1, mora: o[6]]
        }
    }

    @Test
    void backtestingNanocredito() {
        Map b = BacktestingNano.calcular(operacionesBacktesting(), MotorScoringTest.producto25())
        // B6:I8 por nivel: operaciones, monto, PD estimada, mora real, EL esperada, pérdida real, A/E
        [ORO   : [4, 2080, 0.031875d, 0d, 46.631d, 0d, 0d],
         PLATA : [5, 1500, 0.0649d, 0.2d, 71.1525d, 225d, 3.16222d],
         BRONCE: [3, 450, 0.109167d, 0.333333d, 36.8438d, 112.5d, 3.05344d]].each { nivel, v ->
            Map n = (b.niveles as List<Map>).find { it.nivel == nivel }
            assertEquals(v[0], n.operaciones)
            igual(v[1] as double, n.monto); igual(v[2] as double, n.pdEstimada); igual(v[3] as double, n.moraReal)
            igual(v[4] as double, n.perdidaEsperada, 0.0001); igual(v[5] as double, n.perdidaReal); igual(v[6] as double, n.razonAE, 0.00001)
        }
        Map t = b.total as Map
        assertEquals(12, t.operaciones)                                                                    // fila 9
        igual(4030, t.monto); igual(0.064958, t.pdEstimada); igual(0.166667, t.moraReal); igual(154.627, t.perdidaEsperada, 0.001)
        igual(337.5, t.perdidaReal); igual(2.18267, t.razonAE, 0.00001)
        Map si = (b.cabezaHogar as List<Map>)[0], no = (b.cabezaHogar as List<Map>)[1]                      // K6:N7
        assertEquals([9, 3], [si.operaciones, no.operaciones])
        igual(0.222222, si.moraReal); igual(-182.961, si.margenReal, 0.001); igual(24.7275, no.margenReal, 0.0001)
        assertEquals('SUBESTIMA_PERDIDA', b.diagnostico.codigo)                                            // B11
        assertEquals('SIN_DATOS', BacktestingNano.calcular([], MotorScoringTest.producto25()).diagnostico.codigo)
    }

    // ------------------------------------------------------------------ RAROC frente al margen del pricing
    @Test
    void elRarocUsaElCapitalEconomicoYNoSeConfundeConElMargen() {
        Map sin = (motor.evaluar(ejemploV15()).detalle as Map).pricing.raroc as Map
        assertNull(sin.raroc)                                               // sin parámetros institucionales no hay RAROC
        assertNull(sin.superaCostoCapital)
        // Valores sintéticos: capital 8 % y costo 15 % → RAROC = margen neto 0,0542465 / 0,08 = 67,8 %
        Map p = (motor.evaluar(ejemploV15(capitalEconomico: 0.08G, costoCapital: 0.15G)).detalle as Map).pricing as Map
        igual(0.67808, p.raroc.raroc, 0.00001)
        assertEquals(true, p.raroc.superaCostoCapital)
        igual(0.065d + 0.038d + 0.0427535d + 0.012d, p.tnaOptima, 0.00001)  // la TNA* carga capital × costo
        // «Supera el costo del capital» equivale a «la tasa cubre la TNA*» cuando el margen es el cargo de capital
        Map caro = (motor.evaluar(ejemploV15(capitalEconomico: 0.30G, costoCapital: 0.25G)).detalle as Map).pricing as Map
        assertEquals(caro.cubreTnaOptima, caro.raroc.superaCostoCapital)
    }

    // ------------------------------------------------------------------ modelos experimentales fuera de producción
    static EvaluacionServicio evaluacion(Entorno entorno, Map respuesta) {
        def ml = new ScoringMlCliente('') { @Override Map pd(Map solicitud) { respuesta } }
        new EvaluacionServicio(null, null, null, null, new MotorScoring(new MotorScoring.Parametros()), null, ml, null, null,
                new ParametrosInstitucionalesTest.ParametrosFijos(entorno, [:], []), entorno)
    }

    @Test
    void enProduccionUnModeloNoAprobadoNoInterviene() {
        def prod = ParametrosInstitucionalesTest.entorno('produccion'), uat = ParametrosInstitucionalesTest.entorno('uat-local')
        Map sint = [pd: 0.01d, modelo: 'xgb-pjl-sint', aptoProduccion: false]
        def fuente = { Entorno en, Map resp -> ((evaluacion(en, resp).evaluarMotor(ejemploV15(), [idProducto: 3L], false).detalle as Map).riesgo as Map).fuentePdInterna }
        assertEquals('GLM', fuente(prod, sint))
        assertEquals('GLM', fuente(prod, [pd: 0.01d, modelo: 'sin-metadatos']))
        assertEquals('XGBOOST', fuente(prod, sint + [aptoProduccion: true]))
        assertEquals('XGBOOST', fuente(uat, sint))
        assertEquals('GLM', fuente(prod, sint + [aptoProduccion: 'true']))  // solo vale el booleano
    }

    @Test
    void elModeloIgnoradoQuedaEnLaEvaluacionYNoCambiaElResultado() {
        def prod = ParametrosInstitucionalesTest.entorno('produccion')
        def evaluar = { Map resp -> evaluacion(prod, resp).evaluarMotor(ejemploV15(), [idProducto: 3L], false) }
        Map sint = [pd: 0.01d, modelo: 'xgb-pjl-sint', aptoProduccion: false]
        Map retirado = evaluar(null), ignorado = evaluar(sint), aprobado = evaluar(sint + [aptoProduccion: true])
        Map riesgo = (ignorado.detalle as Map).riesgo as Map
        assertEquals('xgb-pjl-sint', riesgo.modeloIgnorado)
        assertEquals([null, null], [riesgo.pdModeloMl, riesgo.modeloMl])
        // Con el modelo retirado o sin aprobar, la decisión es la misma: la del GLM v15
        ['pd', 'pdInterna', 'score', 'dictamen', 'modelo', 'factores'].each { assertEquals(retirado[it], ignorado[it], it) }
        assertEquals('glm-kiss-v15', retirado.modelo)
        assertFalse(((retirado.detalle as Map).riesgo as Map).containsKey('modeloIgnorado'))
        assertFalse(((aprobado.detalle as Map).riesgo as Map).containsKey('modeloIgnorado'))
    }
}
