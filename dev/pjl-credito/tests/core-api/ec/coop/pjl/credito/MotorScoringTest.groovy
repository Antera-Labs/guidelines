package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.seguridad.Cedula
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.EvaluacionServicio
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test

/** Metodología KISS GLM v15.0 y nanocrédito digital v2: las cifras esperadas salen de los módulos Excel de la cooperativa. */
class MotorScoringTest {

    MotorScoring motor = new MotorScoring(new MotorScoring.Parametros())
    MotorNanocredito nano = new MotorNanocredito()

    /** Microempresario de acumulación simple, garante personal, buró 800. */
    MotorScoring.Entrada base(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(monto: 5000.0G, plazo: 24, tasa: 21.80G, segmento: 'MICROCREDITO', subsegmento: 'Acumulación simple',
                perfil: 3, estadoCivil: 'CASADO', cargasFamiliares: 2, edad: 40, ingresos: 1800.0G, ingresosNegocio: 1800.0G,
                egresos: 700.0G, cuotaSfn: 0.0G, activos: 40000.0G, pasivos: 6000.0G, garantia: 'A11', opsCanceladas: 2,
                scoreBuro: 800, deudaVencida: 0.0G, tiempoTrabajoMeses: 72, listasOk: true)
        cambios.each { k, v -> e[k] = v }
        e
    }

    MotorScoring.Entrada consumo(Map cambios = [:]) {
        base([segmento: 'CONSUMO', subsegmento: 'Consumo', tasa: 14.90G, perfil: 1, ingresosFormales: 1800.0G, ingresosNegocio: 0.0G] + cambios)
    }

    @Test
    void formulasFinancierasDelModulo() {
        // 6.000 a 24 meses al 16,5 %: i = 0,01375 → cuota = 82,50 / (1 − 1,01375^−24) = 295,21
        assertEquals(295.21G, MotorScoring.cuotaFrancesa(6000.0G, 16.5G, 24))
        // Tabla regulatoria: TEA 16,77 % de consumo → TNA 15,60 %
        assertEquals(0.1560d, MotorScoring.tnaDesdeTea(0.1677d), 0.00005d)
        // Hoja Simulación: buró 820 → PD 6,5 %; 710 → 18 %
        assertEquals(0.065d, MotorScoring.pdDesdeScoreBuro(820), 0.0005d)
        assertEquals(0.18d, MotorScoring.pdDesdeScoreBuro(710), 0.0005d)
        // Piso INEC: canasta 558,50 para 4 miembros; 0,40 para 1 miembro
        assertEquals(558.5d, motor.pisoInec(3), 0.001d)
        assertEquals(223.4d, motor.pisoInec(0), 0.001d)
        assertEquals(24, MotorScoring.plazoNecesario(5000.0G, 258.90G, 21.80G))
    }

    @Test
    void glmV15ReproduceLaHoja() {
        // z = −2,745 − 0,052·1,8 + 0,0038·6 + 0,0072·24 − 0,0065·40 − 0,048·6 − 0,185 (A11) − 0,11·2 = −3,5960
        Map g = motor.glm(base())
        assertEquals(-3.5960d, g.z as double, 0.00005d)
        assertEquals(0.02670d, g.pd as double, 0.00005d)
    }

    @Test
    void perfilSanoSeApruebaDeFormaAutonoma() {
        def r = motor.evaluar(base())
        assertEquals('APROBADO', r.dictamen)
        Map d = r.detalle as Map
        assertEquals('APROBACIÓN AUTÓNOMA / FÁBRICA DE CRÉDITO', d.veredicto)
        assertEquals('GLM', d.riesgo.fuentePdInterna)
        assertEquals(0.0476d, (r.pd as BigDecimal).doubleValue(), 0.0001d)       // 0,6 × 2,67 % + 0,4 × 7,89 %
        assertTrue((d.cincoC.indice as BigDecimal) >= 65)
        assertEquals(0.13942d, (d.pricing.tnaOptima as BigDecimal).doubleValue(), 0.00001d)
        assertEquals(0, 550.0G.compareTo(d.capacidad.cuotaMaxima as BigDecimal))                           // (1.800 − 700) × 50 %
        assertEquals(MotorScoring.MODELO_GLM, r.modelo)
    }

    @Test
    void usaLaPdDelModeloMlCuandoResponde() {
        def r = motor.evaluar(base(), [pd: 0.03d, modelo: 'xgb-pjl-real-20261210',
                                       factores: [[factor: 'Garantía', valor: 'A11', aporte: -0.2, efecto: 'reduce el riesgo']]])
        Map riesgo = (r.detalle as Map).riesgo as Map
        assertEquals('XGBOOST', riesgo.fuentePdInterna)
        assertEquals(0.03000G, riesgo.pdInterna)
        assertEquals(0.6d * 0.03d + 0.4d * (riesgo.pdBuro as double), (r.pd as BigDecimal).doubleValue(), 0.00001d)
        assertTrue((r.modelo as String).startsWith('xgb-pjl-real') && (r.modelo as String).length() <= 40)
        assertEquals('Garantía', (r.factores as List<Map>)[0].factor)
    }

    @Test
    void moraVigenteEsNegadoPorPolitica() {
        def r = motor.evaluar(base(deudaVencida: 350.0G))
        assertEquals('RECHAZADO', r.dictamen)
        assertFalse((r.filtros as Map).mora as boolean)
    }

    /** SAD CU-3.1: la mora vigente en la propia cooperativa también es filtro duro, aunque el buró esté limpio. */
    @Test
    void moraPropiaVigenteEsNegadaPorPolitica() {
        def r = motor.evaluar(base(moraVigenteInterna: true))
        assertEquals('RECHAZADO', r.dictamen)
        assertFalse((r.filtros as Map).mora as boolean)
        assertTrue((r.motivo as String).contains('mora'))
    }

    /** CU-1.3 «extend»: la garantía con respaldo validado entra al colateral; sin respaldo la cobertura sigue en 0. */
    @Test
    void laGarantiaRespaldadaEntraAlColateral() {
        Map producto = [requiereAhorro: false, descripcion: 'Consumo']
        [5000.0G, 25000.0G].each { BigDecimal monto ->
            assertEquals([codigo: 'NINGUNA', valor: 0.0G], motor.garantiaPropuesta(monto, producto, 0.0G, 0.0G))
        }
        assertEquals([codigo: 'A11', valor: 10000.0G], motor.garantiaPropuesta(5000.0G, producto, 0.0G, 0.0G, [codigo: 'A11', valor: 10000.0G]))
        // Ahorro a la vista: solo cuenta el encaje que se retiene (10 % del monto), y nunca como póliza o depósito
        Map conAhorro = producto + [requiereAhorro: true]
        assertEquals([codigo: 'NINGUNA', valor: 500.00G], motor.garantiaPropuesta(5000.0G, conAhorro, 0.0G, 900.0G, [codigo: 'A11', valor: 1.0G]))
        assertEquals([codigo: 'NINGUNA', valor: 90.0G], motor.garantiaPropuesta(5000.0G, conAhorro, 0.0G, 90.0G))
        double sin = (motor.evaluar(base()).detalle as Map).cincoC.colateral.puntos as double
        double con = (motor.evaluar(base(valorGarantia: 10000.0G)).detalle as Map).cincoC.colateral.puntos as double
        assertEquals(6d, sin, 0.001d)        // prelación A11: 1 × 6
        assertEquals(76d, con, 0.001d)       // hoja v15, E43: cobertura 2,0 ≥ 1,25 → 70 + 6
    }

    @Test
    void unaGarantiaPersonalEvaluadaSeExigeTambienEnMontosBajos() {
        Map producto = [montoMinimo: 100.0G, requiereAhorro: false]
        def e = consumo(monto: 2000.0G)
        e.garantia = 'NINGUNA'
        assertEquals('SOBRE_FIRMAS', motor.condiciones(motor.evaluar(e), e, producto, []).garantia)
        def g = consumo(monto: 2000.0G, valorGarantia: 4000.0G)
        assertEquals('GARANTE_PERSONAL', motor.condiciones(motor.evaluar(g), g, producto, []).garantia)
    }

    @Test
    void sinCapacidadSeNiegaYOfreceAlternativa() {
        def r = motor.evaluar(base(monto: 30000.0G, garantia: 'A13', valorGarantia: 60000.0G))
        assertEquals('RECHAZADO', r.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (r.detalle as Map).veredicto)
        assertTrue((r.motivo as String).contains('Alternativa: hasta $'))
    }

    @Test
    void endeudamientoProyectadoSobre70EsNegado() {
        def r = motor.evaluar(base(pasivos: 40000.0G))   // (40.000 + 5.000) / (40.000 + 5.000 fortalece) = 100 %
        assertEquals('RECHAZADO', r.dictamen)
        assertFalse((r.filtros as Map).sobreendeudamiento as boolean)
    }

    @Test
    void backToBackSeApruebaAunConBuroDebil() {
        def r = motor.evaluar(base(garantia: 'A17', valorGarantia: 6000.0G, scoreBuro: 560))
        assertEquals('APROBADO', r.dictamen)
        assertEquals(0d, (r.detalle as Map).pricing.lgd as double, 0d)
    }

    @Test
    void excesoDeApetitoSeCompensaConPricingSoloSiElTechoLoPermite() {
        // Microcrédito: la TNA óptima (18,2 %) cabe bajo el techo (20,4 %) → comité
        assertEquals('SUJETO_VERIFICACION', motor.evaluar(base(scoreBuro: 640)).dictamen)
        // Consumo: la TNA óptima supera el techo de 15,60 % → rechazado sin compensación
        def r = motor.evaluar(consumo(scoreBuro: 640))
        assertEquals('RECHAZADO', r.dictamen)
        assertTrue(((r.detalle as Map).veredicto as String).contains('SIN COMPENSACIÓN'))
    }

    @Test
    void montoAltoVaAComite() {
        def r = motor.evaluar(base(monto: 25000.0G, plazo: 60, ingresos: 4200.0G, ingresosNegocio: 4200.0G, egresos: 1500.0G,
                activos: 120000.0G, garantia: 'A13', valorGarantia: 80000.0G))
        assertEquals('SUJETO_VERIFICACION', r.dictamen)
        assertTrue((r.motivo as String).contains('El monto supera'))
    }

    @Test
    void condicionesUsanElPricingYRechazanLoQueExcedeLaCapacidad() {
        Map producto = [montoMinimo: 100.0G, requiereAhorro: false]
        def e = consumo(monto: 9000.0G, plazo: 12)
        def ev = motor.evaluar(e)
        BigDecimal cuotaMaxima = (ev.detalle as Map).capacidad.cuotaMaxima as BigDecimal

        // El monto no baja solo: el error dice el máximo y lo confirma el analista (AL-53)
        def error = assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
        assertEquals(422, error.estado.value())
        def maximo = new BigDecimal((error.message =~ /A 12 meses, el monto máximo es \$([\d,]+\.\d{2})/)[0][1].replace(',', ''))
        assertTrue(maximo > 0G && maximo < 9000.0G)

        e.monto = maximo
        def c = motor.condiciones(ev, e, producto, [])
        assertEquals(maximo, c.monto)
        assertTrue((c.tasa as BigDecimal) >= 14.90G)
        assertTrue((c.cuota as BigDecimal) <= cuotaMaxima)
        assertEquals('GARANTE_PERSONAL', c.garantia)
        e.monto = maximo + 100.0G
        assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }

        // Si ni el mínimo del producto cabe, no propone un monto que el producto no admite
        e.monto = 9000.0G
        def sinMinimo = assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto + [montoMinimo: maximo + 100.0G], []) }
        assertTrue(sinMinimo.message.contains('ni con el monto mínimo'))
    }

    @Test
    void perfilLaboralDelModulo() {
        assertEquals(1, EvaluacionServicio.perfilLaboral([[condicion: 'EMPLEADO_PUBLICO', afiliacion: 'IESS']]))
        assertEquals(2, EvaluacionServicio.perfilLaboral([[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'NINGUNO']]))
        assertEquals(3, EvaluacionServicio.perfilLaboral([[condicion: 'COMERCIANTE']]))
        assertEquals(4, EvaluacionServicio.perfilLaboral([[condicion: 'JUBILADO'], [condicion: 'NEGOCIO_PROPIO']]))
        assertEquals(5, EvaluacionServicio.perfilLaboral([[condicion: 'OTROS'], [condicion: 'NEGOCIO_PROPIO']]))
    }

    // ------------------------------------------------------------------ socio sin historial en el buró (ADR 0008)
    @Test
    void sinHistorialEnElBuroDecideUnaPersonaYNoSeInventaUnScore() {
        [base(scoreBuro: null), consumo(scoreBuro: null), base(scoreBuro: null, garantia: 'A17', valorGarantia: 6000.0G)].each { e ->
            def r = motor.evaluar(e)
            Map riesgo = (r.detalle as Map).riesgo as Map
            assertEquals('SUJETO_VERIFICACION', r.dictamen, e.garantia)
            assertEquals(MotorScoring.VEREDICTO_SIN_BURO, (r.detalle as Map).veredicto)
            assertEquals('SIN_HISTORIAL', riesgo.fuentePdBuro)
            assertEquals([interna: 1.0d, buro: 0.0d], riesgo.pesos)
            assertEquals(r.pdInterna, r.pd)                       // la PD maestra es la interna: el buró no aporta
        }
        def conBuro = (motor.evaluar(base()).detalle as Map).riesgo as Map
        assertEquals('BURO', conBuro.fuentePdBuro)
        assertEquals([interna: 0.6d, buro: 0.4d], conBuro.pesos)
    }

    @Test
    void sinHistorialLosFiltrosObjetivosSiguenRechazando() {
        assertEquals('RECHAZADO', motor.evaluar(base(scoreBuro: null, edad: 17)).dictamen)
        assertEquals('RECHAZADO', motor.evaluar(base(scoreBuro: null, moraVigenteInterna: true)).dictamen)
        assertEquals('RECHAZADO', motor.evaluar(base(scoreBuro: null, ingresos: 700.0G)).dictamen)
        assertEquals('RECHAZADO', motor.evaluar(base(scoreBuro: null, pasivos: 40000.0G)).dictamen)
    }

    /** Póliza sin historial en el buró: cada regla por separado (monto $5.000, póliza de $6.000 que lo cubre con el margen de 10 %). */
    Map polizaSinBuro(Map cambios = [:]) { motor.evaluar(base([scoreBuro: null, garantia: 'A17', valorGarantia: 6000.0G] + cambios)) }

    @Test
    void polizaSinHistorialYSinCapacidadSeRechaza() {
        def r = polizaSinBuro(ingresos: 700.0G)          // ingreso líquido 0: la cuota no cabe
        assertEquals([false, true], [r.filtros.capacidad, r.filtros.sobreendeudamiento])
        assertEquals('RECHAZADO', r.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (r.detalle as Map).veredicto)
    }

    @Test
    void polizaSinHistorialYConEndeudamientoExcesivoSeRechaza() {
        def r = polizaSinBuro(pasivos: 40000.0G)         // 45.000 / 45.000 = 100 % > 70 %
        assertEquals([true, false], [r.filtros.capacidad, r.filtros.sobreendeudamiento])
        assertEquals('RECHAZADO', r.dictamen)
        assertTrue((r.motivo as String).contains('endeudamiento proyectado supera el 70 %'))
    }

    @Test
    void polizaSinHistorialQueCumpleLosFiltrosVaAVerificacionCubraONoElMonto() {
        [6000.0G, 5000.0G].each { poliza ->              // 5.000 ≤ 90 % de 6.000 (back-to-back) · 5.000 > 90 % de 5.000 (cobertura insuficiente)
            def r = polizaSinBuro(valorGarantia: poliza)
            assertEquals('SUJETO_VERIFICACION', r.dictamen)
            assertEquals(MotorScoring.VEREDICTO_SIN_BURO, (r.detalle as Map).veredicto)
            assertEquals(poliza == 6000.0G, (r.detalle as Map).riesgo.dictamenEstadistico == 'BACK_TO_BACK')
        }
    }

    @Test
    void polizaConBuroConservaLaReglaBackToBack() {
        // Regla del módulo v15: con buró, la póliza que cubre el monto se aprueba sola. No cambia con el ADR 0008.
        assertEquals('APROBADO', motor.evaluar(base(garantia: 'A17', valorGarantia: 6000.0G)).dictamen)
        assertEquals('APROBADO', motor.evaluar(base(garantia: 'A17', valorGarantia: 6000.0G, ingresos: 700.0G)).dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD',
                (motor.evaluar(base(garantia: 'A17', valorGarantia: 5000.0G, ingresos: 700.0G)).detalle as Map).veredicto)
    }

    /** El caso de la revisión: 41 de 60 puntos sin buró, que no son «41 de 100» bajo el corte de 58. */
    @Test
    void nanoSinHistorialNoTieneIndicadoresDeRiesgoArtificiales() {
        Map producto = producto25(antiguedadMinimaMeses: 3)
        // capacidad 22 + formal con menos de un año 14 + identidad 5 = 41
        def r = nano.evaluar(nanoBase(scoreBuro: null, sexo: 'M', tiempoTrabajoMeses: 6, ingresos: 500.0G), producto)
        Map d = r.detalle as Map
        assertEquals([0, 41, 60, 'SIN_NIVEL'], [d.puntaje.buro, d.puntaje.total, d.puntaje.maximo, d.puntaje.nivel])
        assertEquals('SUJETO_VERIFICACION', r.dictamen)
        assertEquals(MotorNanocredito.MOTIVO_SIN_PD, r.motivo)
        ['pd', 'pdInterna', 'pdBuro', 'score', 'categoria', 'puntoCorte', 'oferta'].each { assertNull(r[it], it) }
        ['perdidaEsperada', 'tnaOptima', 'cubreTnaOptima', 'margenNeto', 'raroc'].each { assertNull(d.pricing[it], it) }
        ['pdNivel', 'pdInterna', 'pdBuro', 'pdMaestra', 'pesos'].each { assertNull(d.riesgo[it], it) }
        assertEquals(['NO_DETERMINADA', 'SIN_HISTORIAL'], [d.riesgo.fuentePdInterna, d.riesgo.fuentePdBuro])
        assertEquals(MotorNanocredito.MODELO_SIN_PD, r.modelo)
        assertEquals(0.156G, (d.pricing.tasaAplicable as BigDecimal).stripTrailingZeros())   // la tasa por perfil no depende de la PD
        assertFalse((r.factores as List<Map>).any { it.factor == 'Buró de crédito' })
        // Con buró y los mismos 41 puntos propios, el corte sigue decidiendo como antes
        def con = nano.evaluar(nanoBase(scoreBuro: 600, sexo: 'M', tiempoTrabajoMeses: 6, ingresos: 500.0G), producto)
        assertEquals(['RECHAZADO', 0.22000G, MotorNanocredito.MODELO], [con.dictamen, con.pdInterna, con.modelo])
        assertNull((con.detalle as Map).puntaje.maximo)
    }

    @Test
    void nanoSinHistorialNoSeApruebaNiConElPuntajePropioMaximo() {
        // 60 de 60: superaría el corte de 58, pero sin buró ningún puntaje asigna nivel
        def r = nano.evaluar(nanoBase(scoreBuro: null), producto25())
        assertEquals([60, 'SIN_NIVEL', 'SUJETO_VERIFICACION'], [r.detalle.puntaje.total, r.detalle.puntaje.nivel, r.dictamen])
        assertNull(r.pd)
        assertNull(r.oferta)
    }

    @Test
    void nanoSinHistorialLosFiltrosObjetivosSiguenRechazando() {
        Map producto = producto25(antiguedadMinimaMeses: 3)
        [antiguedadMeses: 1, listasOk: false, edad: 18, moraVigenteInterna: true, identidadValidada: false].each { k, v ->
            def r = nano.evaluar(nanoBase([scoreBuro: null, (k): v]), producto)
            assertEquals('RECHAZADO', r.dictamen, k)
            assertNull(r.pd, k)                                                  // tampoco el rechazo inventa una PD
        }
        assertEquals('FUERA DEL ALCANCE DEL NANOCRÉDITO', nano.evaluar(nanoBase(scoreBuro: null, monto: 600.0G), producto).detalle.veredicto)
        // Antigüedad sin parametrizar: sigue siendo verificación manual
        assertEquals('SUJETO_VERIFICACION', nano.evaluar(nanoBase(scoreBuro: null), producto25(antiguedadMinimaMeses: null)).dictamen)
    }

    /** $50 a 1 mes: el cupo por flujo es ingresos × factor × 1 / (1 + tasa/12), redondeado; el mínimo del producto es $50. */
    @Test
    void nanoSinHistorialValidaLaCapacidadEconomica() {
        def eval = { BigDecimal ingresos -> nano.evaluar(nanoBase(scoreBuro: null, monto: 50.0G, plazo: 1, ingresos: ingresos), producto25()) }
        // Bajo el mínimo: 220 × 0,20 / 1,013 = 43. Supera los filtros (cuota/ingreso 23 %), pero ni el mejor nivel le da $50
        def bajo = eval(220.0G)
        assertTrue(bajo.superaFiltros as boolean)
        assertEquals(['RECHAZADO', 'RECHAZO POR CAPACIDAD', 43], [bajo.dictamen, bajo.detalle.veredicto, bajo.detalle.cupo.flujo as int])
        assertEquals('RECHAZO POR CAPACIDAD', eval(250.0G).detalle.veredicto)            // 49,36 → 49
        // Exactamente el mínimo: 253 × 0,20 / 1,013 = 49,95 → 50. No es menor que 50: pasa
        def justo = eval(253.0G)
        assertEquals(['SUJETO_VERIFICACION', 50], [justo.dictamen, justo.detalle.cupo.flujo as int])
        // Con capacidad y sin nivel: el cupo del nivel no existe, pero no es incapacidad; el comité ve el del flujo
        def sobra = eval(900.0G)
        assertEquals(['SUJETO_VERIFICACION', 178], [sobra.dictamen, sobra.detalle.cupo.flujo as int])
        assertNull(sobra.detalle.cupo.final)
        assertNull(sobra.detalle.cupo.nivel)
        // Cuota mayor al 25 % del ingreso: el filtro de capacidad rechaza antes
        def filtro = eval(190.0G)
        assertEquals(['RECHAZO POR ELEGIBILIDAD', false], [filtro.detalle.veredicto, filtro.filtros.capacidad])
    }

    // ------------------------------------------------------------------ nanocrédito digital v2
    @Test
    void puntajeDelProveedorYVectorSonDistintos() {
        assertEquals(710, EvaluacionServicio.puntajeBuro([scoreBuro: 710]))
        [[scoreBuro: 0], [scoreBuro: null], [:], null].each { assertNull(EvaluacionServicio.puntajeBuro(it)) }
        assertNull(nano.evaluar(nanoBase(scoreBuro: EvaluacionServicio.puntajeBuro([scoreBuro: 0])), producto25()).pd)
    }

    @Test
    void limitesDelFlujoSinPdAlDefinirYModificarCondiciones() {
        // Solicitud sintética, los límites salen del motor y del catálogo.
        Map producto = producto25()
        def e = nanoBase(scoreBuro: null, ingresos: 350.0G)
        Map ev = nano.evaluar(e, producto)
        BigDecimal limite = ev.detalle.cupo.flujo as BigDecimal
        assertTrue(limite < e.monto)
        [limite - 0.01G, limite].each { monto ->
            e.monto = monto
            Map c = motor.condiciones(ev, e, producto, [])
            assertTrue(c.monto == monto && c.tasa == e.tasa)
        }
        e.monto = limite + 0.01G
        assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
        e.monto = limite
        e.plazo = 3
        assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
        e.plazo = 4
        [0, null].each { valor ->
            ev.detalle.cupo.flujo = valor
            assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
        }
    }

    @Test
    void conBuroRigenElNivelYElCupoSinConfundirlosConLaCategoria() {
        Map producto = producto25()
        def e = nanoBase(scoreBuro: 600)
        Map ev = nano.evaluar(e, producto)
        assertEquals('BRONCE', ev.detalle.puntaje.nivel)
        assertTrue(ev.categoria in ['A', 'B', 'C', 'D', 'E'])
        assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
        e.plazo = ev.detalle.cupo.plazo
        e.monto = ev.detalle.cupo.final
        assertTrue(motor.condiciones(ev, e, producto, []).monto == e.monto)
        e.monto += 0.01G
        assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }
    }

    @Test
    void tasaFinalEsLaMayorDelProductoYElPricing() {
        def e = consumo()
        Map ev = motor.evaluar(e)
        // Variaciones sintéticas para aislar la selección de tasa.
        [-1.0G, 1.0G].each { diferencia ->
            ev.detalle.pricing.tasaAplicable = (e.tasa + diferencia) / 100G
            Map c = motor.condiciones(ev, e, [montoMinimo: 100.0G], [])
            assertTrue(c.tasa == e.tasa + diferencia.max(0.0G))
        }
    }

    /** Producto 25 con los parámetros tal como los carga 02_catalogos.sql en Oracle (no se fijan en el código). */
    static Map producto25(Map cambios = [:]) {
        String sql = new File('../database/02_catalogos.sql').getText('UTF-8')
        def m = sql =~ /(?s)UPDATE tb_producto_credito SET parametros_json = '(\{.*?\})' WHERE id_producto = 25/
        assertTrue(m.find(), 'El Producto 25 debe tener parametros_json en 02_catalogos.sql')
        [idProducto: 25, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO, montoMinimo: 50.0G, montoMaximo: 520.0G,
         plazoMaximoMeses: 6, antiguedadMinimaMeses: 0, parametrosJson: new JsonSlurper().parseText(m.group(1))] + cambios
    }

    MotorScoring.Entrada nanoBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(monto: 300.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
                perfil: 1, estadoCivil: 'SOLTERO', sexo: 'F', cargasFamiliares: 1, edad: 30, ingresos: 900.0G, egresos: 400.0G,
                cuotaSfn: 0.0G, scoreBuro: 820, tiempoTrabajoMeses: 24, listasOk: true, identidadValidada: true, antiguedadMeses: 3)
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void nanoNivelOroApruebaAutomaticamente() {
        def r = nano.evaluar(nanoBase(), producto25())
        // buró 6,5 % → 30; cuota/ingreso 8,6 % → 30; formal ≥ 1 año → 20; identidad + mujer cabeza de hogar → 10
        assertEquals(90, (r.detalle as Map).puntaje.total)
        assertEquals('ORO', (r.detalle as Map).puntaje.nivel)
        assertEquals('APROBADO', r.dictamen)
        assertEquals([monto: 300.0G, plazo: 4, tasa: 15.60G], r.oferta)
        // SAD §4.3-§4.4: PD maestra = 0,60 · PD interna (nivel) + 0,40 · PD del buró
        BigDecimal esperado = 0.60G * (r.pdInterna as BigDecimal) + 0.40G * (r.pdBuro as BigDecimal)
        assertEquals(0, esperado.setScale(5, BigDecimal.ROUND_HALF_UP).compareTo((r.pd as BigDecimal).setScale(5, BigDecimal.ROUND_HALF_UP)))
        assertEquals(0, 0.032G.compareTo(r.pdInterna as BigDecimal))
    }

    @Test
    void nanoNivelPlataApruebaDentroDelCupoDelNivel() {
        def r = nano.evaluar(nanoBase(sexo: 'M', tiempoTrabajoMeses: 6), producto25())
        // buró 6,5 % → 30; cuota/ingreso 8,6 % → 30; formal < 1 año → 14; identidad → 5 = 79 → Plata (72–84)
        assertEquals(79, (r.detalle as Map).puntaje.total)
        assertEquals('PLATA', (r.detalle as Map).puntaje.nivel)
        assertEquals('APROBADO', r.dictamen)
        assertEquals(0, 300.0G.compareTo((r.oferta as Map).monto as BigDecimal))   // cupo del nivel Plata en Oracle: $300, 4 meses
        assertEquals(4, (r.oferta as Map).plazo)
        assertEquals(0, 0.065G.compareTo(r.pdInterna as BigDecimal))              // pd_nivel de Plata en parametros_json
    }

    @Test
    void nanoSinAntiguedadParametrizadaVaAZonaGris() {
        def r = nano.evaluar(nanoBase(), producto25(antiguedadMinimaMeses: null))
        assertEquals('SUJETO_VERIFICACION', r.dictamen)
        assertEquals('NO_PARAMETRIZADA', (r.detalle as Map).elegibilidad.antiguedadMinima)
    }

    @Test
    void nanoExigeElegibilidadDelSad() {
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(socioActivo: false), producto25()).dictamen)
        // Sin autorización vigente el caso espera: revocar no es un rechazo
        assertEquals('SUJETO_VERIFICACION', nano.evaluar(nanoBase(consentimientoVigente: false), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(moraVigenteInterna: true), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(antiguedadMeses: 1), producto25(antiguedadMinimaMeses: 2)).dictamen)
    }

    @Test
    void nanoSinParametrosEnOracleNoEvalua() {
        assertThrows(IllegalStateException) { nano.evaluar(nanoBase(), producto25(parametrosJson: null)) }
    }

    @Test
    void nanoContraofertaCuandoExcedeElCupoDelNivel() {
        def r = nano.evaluar(nanoBase(monto: 520.0G, plazo: 6, sexo: 'M', scoreBuro: 760, tiempoTrabajoMeses: 6, ingresos: 1500.0G), producto25())
        // buró 11,5 % → 18; capacidad → 30; formal < 1 año → 14; identidad → 5 = 67 → Bronce ($150, 3 meses)
        assertEquals('BRONCE', (r.detalle as Map).puntaje.nivel)
        assertEquals('APROBADO', r.dictamen)
        assertEquals('CONTRAOFERTA AUTOMÁTICA', (r.detalle as Map).veredicto)
        assertEquals(0, 150.0G.compareTo((r.oferta as Map).monto as BigDecimal))
        assertEquals(3, (r.oferta as Map).plazo)
    }

    /** Caso de la tercera revisión: ingreso $300, otras cuotas $135 (45 %), $150 a 6 meses, nivel Bronce (3 meses). Datos sintéticos. */
    MotorScoring.Entrada cargaAlta(Map cambios = [:]) {
        nanoBase([monto: 150.0G, plazo: 6, ingresos: 300.0G, cuotaSfn: 135.0G, sexo: 'M', scoreBuro: 760, tiempoTrabajoMeses: 6] + cambios)
    }

    /** Aplica la oferta como EvaluacionServicio.evaluar: lanza ErrorNegocio si validarOferta no la acepta. */
    Map aplicarOferta(Map ev, MotorScoring.Entrada e, Map producto) {
        Map o = ev.oferta as Map
        e.monto = o.monto as BigDecimal
        e.plazo = o.plazo as int
        motor.condiciones(ev, e, producto, [])
    }

    @Test
    void nanoContraofertaConPlazoReducidoRespetaLaCargaFinanciera() {
        def e = cargaAlta()
        Map ev = nano.evaluar(e, producto25())
        assertEquals(['BRONCE', 'APROBADO', 'CONTRAOFERTA AUTOMÁTICA'], [ev.detalle.puntaje.nivel, ev.dictamen, ev.detalle.veredicto])
        assertTrue(ev.filtros.sobreendeudamiento as boolean)                    // la solicitud original cumple: 161,15 / 300 = 53,7 %
        assertTrue(MotorScoring.cuotaFrancesa(150.0G, 15.60G, 3) > 45.0G)       // $150 a 3 meses no cabe: 300 × 0,60 − 135 = 45
        Map c = aplicarOferta(ev, e, producto25())
        // 45 × (1/1,013 + 1/1,013² + 1/1,013³) = 131,56 → $131; su cuota es 44,81 y la carga, 59,9 %
        assertEquals([131.00G, 3, 44.81G, 15.60G], [c.monto, c.plazo, c.cuota, c.tasa])
        assertEquals([131, 45.00G], [ev.detalle.cupo.cargaFinanciera as int, ev.detalle.cupo.cuotaMaxima])
        assertTrue((ev.motivo as String).contains('se ajustó a la capacidad de pago'))
        // Con la antigüedad sin parametrizar decide una persona, pero el cupo que ve ya respeta el límite
        Map manual = nano.evaluar(cargaAlta(), producto25(antiguedadMinimaMeses: null))
        assertEquals(['SUJETO_VERIFICACION', 131], [manual.dictamen, manual.detalle.cupo.final as int])
    }

    @Test
    void nanoContraofertaEnElMinimoDelProducto() {
        // $50 a 3 meses: cuota 17,10. Con esa cuota libre se ofrece el mínimo; con un centavo menos no hay oferta viable
        def justo = cargaAlta(monto: 90.0G, cuotaSfn: 162.90G)
        Map ev = nano.evaluar(justo, producto25())
        assertEquals(['APROBADO', 50, 3], [ev.dictamen, ev.oferta.monto as int, ev.oferta.plazo])
        assertEquals(17.10G, aplicarOferta(ev, justo, producto25()).cuota)
        Map no = nano.evaluar(cargaAlta(monto: 90.0G, cuotaSfn: 162.91G), producto25())
        assertTrue(no.superaFiltros as boolean)
        assertEquals(['RECHAZADO', 'RECHAZO POR CAPACIDAD', null], [no.dictamen, no.detalle.veredicto, no.oferta])
        assertEquals(49, no.detalle.cupo.final as int)
        assertTrue((no.motivo as String).contains('a 3 meses (plazo máximo del nivel BRONCE)'), no.motivo as String)
    }

    @Test
    void nanoLaCargaExactaEnElLimiteCumpleYUnCentavoMasNo() {
        // $150 a 6 meses: cuota 26,15. 153,85 + 26,15 = 180 = 60 % de 300
        assertTrue(nano.evaluar(cargaAlta(cuotaSfn: 153.85G), producto25()).filtros.sobreendeudamiento as boolean)
        [153.86G, 180.0G, 190.0G].each { otras ->       // sobre el límite, sin cuota libre y con cuota libre negativa
            Map r = nano.evaluar(cargaAlta(cuotaSfn: otras), producto25())
            assertEquals(['RECHAZO POR ELEGIBILIDAD', false, null], [r.detalle.veredicto, r.filtros.sobreendeudamiento, r.oferta], "${otras}")
        }
    }

    /** Todo lo que el motor emite lo acepta validarOferta, con cualquier nivel, perfil, plazo y deuda. */
    @Test
    void nanoTodaOfertaEmitidaPasaLaValidacion() {
        Map<String, Integer> ofertas = [:].withDefault { 0 }, ajustadas = [:].withDefault { 0 }
        Map sinInteres = producto25()
        sinInteres.parametrosJson = (sinInteres.parametrosJson as Map) + [tasa_dependiente_formal: 0, tasa_otros_perfiles: 0]
        [producto25(), sinInteres].each { Map producto ->
            [[1, 24], [2, 24], [3, 24], [1, 6]].each { perfil, tiempo ->
                [700, 760, 820, 900].each { score ->
                    [300.0G, 333.33G, 457.77G, 900.0G].each { ingresos ->
                        (1..6).each { plazo ->
                            [50.0G, 99.99G, 150.0G, 300.0G, 520.0G].each { monto ->
                                (0..59).each { pct ->
                                    def e = nanoBase(monto: monto, plazo: plazo, perfil: perfil, tasa: MotorNanocredito.tasaPara(producto, perfil), scoreBuro: score,
                                            tiempoTrabajoMeses: tiempo, ingresos: ingresos, cuotaSfn: (ingresos * pct / 100G).setScale(2, java.math.RoundingMode.HALF_UP))
                                    Map ev = nano.evaluar(e, producto)
                                    if (!ev.oferta) return
                                    Map c = aplicarOferta(ev, e, producto)
                                    String nivel = ev.detalle.puntaje.nivel
                                    Map n = (producto.parametrosJson.niveles as List<Map>).find { it.nivel == nivel }
                                    assertTrue(c.monto == ev.oferta.monto && c.monto >= 50.0G && c.monto <= monto && c.monto <= (n.monto_max as BigDecimal)
                                            && c.plazo <= Math.min(plazo, n.plazo_max as int) && c.cuota + e.cuotaSfn <= ingresos * 0.60G && c.cuota <= ingresos * 0.25G,
                                            "${nivel} ${c} ingresos ${ingresos} otras ${e.cuotaSfn}")
                                    ofertas[nivel]++
                                    if (ev.detalle.cupo.cargaFinanciera) ajustadas[nivel]++
                                }
                            }
                        }
                    }
                }
            }
        }
        ['ORO', 'PLATA', 'BRONCE'].each { assertTrue(ofertas[it] > 0, it) }
        assertTrue(ajustadas.PLATA > 0 && ajustadas.BRONCE > 0, "${ofertas} ${ajustadas}")
        println "Ofertas validadas: ${ofertas}; ajustadas por capacidad: ${ajustadas}"
    }

    @Test
    void nanoLaTasaDelProductoRigeLaContraoferta() {
        // La entrada trae una tasa menor que la del perfil: cupo, cuota y validación usan la del producto (25,12 %)
        def e = cargaAlta(perfil: 3, tasa: 10.0G, scoreBuro: 820)
        Map ev = nano.evaluar(e, producto25())
        Map c = aplicarOferta(ev, e, producto25())
        assertEquals(25.12G, c.tasa)
        assertTrue(c.cuota + 135.0G <= 180.0G)
    }

    @Test
    void validarOfertaSigueDeteniendoUnaOfertaInconsistente() {
        Map producto = producto25(), ev = nano.evaluar(cargaAlta(), producto25())
        ev.detalle.cupo.final = 150.0G                  // como si el motor no hubiera ajustado el monto
        def e = cargaAlta(plazo: 3)
        assertTrue(assertThrows(ErrorNegocio) { motor.condiciones(ev, e, producto, []) }.message.contains('carga financiera'))
        assertThrows(ErrorNegocio) { motor.condiciones(ev, cargaAlta(monto: 100.0G, plazo: 4), producto, []) }      // sobre el plazo del nivel
    }

    @Test
    void nanoUnRechazoPorPuntajeQueElComiteApruebaSeLimitaPorElFlujo() {
        Map producto = producto25(), ev = nano.evaluar(cargaAlta(), producto)
        ev.detalle.veredicto = MotorNanocredito.RECHAZO_PUNTAJE
        ev.detalle.cupo.final = 0.0G
        assertTrue(motor.condiciones(ev, cargaAlta(monto: 60.0G, plazo: 3), producto, []).cuota > 0)
        assertThrows(ErrorNegocio) { motor.condiciones(ev, cargaAlta(monto: 500.0G, plazo: 1), producto, []) }
        ev.detalle.veredicto = 'RECHAZO POR ELEGIBILIDAD'
        assertThrows(ErrorNegocio) { motor.condiciones(ev, cargaAlta(monto: 60.0G, plazo: 3), producto, []) }
    }

    @Test
    void soloLosFallosTransitoriosSeReintentanSinLimite() {
        [new org.springframework.dao.CannotAcquireLockException('bloqueo'), new org.springframework.dao.QueryTimeoutException('lento'),
         new org.springframework.dao.DataAccessResourceFailureException('Oracle caído'), new org.springframework.dao.RecoverableDataAccessException('reconectar'),
         new org.springframework.transaction.CannotCreateTransactionException('sin conexión'), new ErrorIntegracion('core', 'sin respuesta'),
         new RuntimeException('envuelto', new ErrorIntegracion('core', 'sin respuesta'))].each { assertTrue(EvaluacionServicio.esTransitorio(it), it.toString()) }
        [ErrorNegocio.regla('carga'), new IllegalStateException('sin parámetros'), new NullPointerException(),
         new org.springframework.dao.DataIntegrityViolationException('restricción')].each { assertFalse(EvaluacionServicio.esTransitorio(it), it.toString()) }
    }

    @Test
    void nanoRechazaPorFiltroDuro() {
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(identidadValidada: false), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(moraBuro24m: 45), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(ingresos: 400.0G, cuotaSfn: 200.0G), producto25()).dictamen)
    }

    static final List<String> CIVILES = ['SOLTERO', 'CASADO', 'DIVORCIADO', 'VIUDO', 'UNION_LIBRE']
    static final List<Integer> EDADES = [18, 30, 45, 60, 75]

    /** Sin el dato, la variable aporta el punto medio entre lo más favorable y lo más desfavorable que puede aportar. */
    @Test
    void unDatoPersonalAusenteNoFavoreceNiPerjudicaEnElGlm() {
        [this.&base, this.&consumo].each { Closure<MotorScoring.Entrada> caso ->
            def z = { Map c -> motor.glm(caso([tiempoTrabajoMeses: 12] + c)).z as double }
            def medio = { List<Double> v -> ((double) v.max() + (double) v.min()) / 2 }
            assertEquals(medio(CIVILES.collect { z(estadoCivil: it) }), z(estadoCivil: null), 1e-9d)
            assertEquals(medio(EDADES.collect { z(edad: it) }), z(edad: null), 1e-9d)
            assertEquals(z(sexo: 'F'), z(sexo: null), 1e-9d)                 // el GLM no usa el sexo ni la provincia
            assertEquals(z(provincia: 'LOJA'), z(provincia: null), 1e-9d)
            assertTrue((motor.glm(caso(estadoCivil: null, edad: null)).aportes as List<List>).findAll { it[0] in ['Edad', 'Estado civil'] }
                    .every { it[1] == 'Sin dato (valor neutro)' })
        }
    }

    @Test
    void elNanocreditoUsaElPuntajeNeutroSiNoSabeSiEsCabezaDeHogar() {
        def puntos = { Map c -> (nano.evaluar(nanoBase(c), producto25()).detalle as Map).puntaje.inclusion as int }
        assertEquals([10, 5], [puntos([:]), puntos(sexo: 'M')])
        [[sexo: null], [estadoCivil: null], [sexo: null, estadoCivil: null]].each { assertEquals(7.5d, puntos(it), 0.5d, it.toString()) }
        // Con lo que sí se sabe ya no puede ser cabeza de hogar: no hay nada que suponer
        [[sexo: 'M', estadoCivil: null], [sexo: null, estadoCivil: 'CASADO'], [sexo: null, cargasFamiliares: 0]].each { assertEquals(5, puntos(it), it.toString()) }
        assertEquals('APROBADO', nano.evaluar(nanoBase(edad: null), producto25()).dictamen)     // la edad la verifica una persona (EvaluacionServicio)
    }

    /**
     * Cambia una característica personal a la vez e informa la variación máxima de la PD. La tolerancia la aprueba la
     * cooperativa: PJL_SENSIBILIDAD_TOLERANCIA (en puntos de PD, 0 a 1). Sin ella, la prueba solo informa.
     */
    @Test
    void sensibilidadALasCaracteristicasPersonales() {
        Map<String, List> valores = [edad: EDADES, estadoCivil: CIVILES, sexo: ['F', 'M'], provincia: ['LOJA', 'ZAMORA CHINCHIPE', 'GUAYAS']]
        Map<String, Double> maximas = [:]
        valores.each { String campo, List opciones ->
            [glm: { Map c -> motor.glm(base(c)).pd }, 'glm consumo': { Map c -> motor.glm(consumo(c)).pd },
             nano: { Map c -> nano.evaluar(nanoBase(c), producto25()).pd }].each { String modelo, Closure pd ->
                List<Double> pds = opciones.collect { (pd((campo): it) as Number).doubleValue() }
                maximas["${modelo} · ${campo}".toString()] = (double) pds.max() - (double) pds.min()
            }
        }
        maximas.each { String k, Double v -> println String.format('Sensibilidad %s: variación máxima de la PD %.5f', k, v) }
        String tolerancia = System.getenv('PJL_SENSIBILIDAD_TOLERANCIA')
        if (tolerancia) assertTrue(maximas.values().max() <= tolerancia.toDouble(), maximas.toString())
    }

    @Test
    void validaCedulaEcuatoriana() {
        assertTrue(Cedula.valida('1710034065'))
        assertFalse(Cedula.valida('1710034066'))
        assertFalse(Cedula.valida('9910034065'))
        assertEquals('******4065', Cedula.enmascarar('1710034065'))
    }

    @Test
    void comparaNombresContraElRegistroCivil() {
        assertTrue(Cedula.mismoNombre('JIMÉNEZ OCHOA MARÍA FERNANDA', 'Jiménez Ochoa María Fernanda'))
        assertTrue(Cedula.mismoNombre('JIMENEZ OCHOA MARIA FERNANDA', 'María Fernanda Jiménez Ochoa'))
        assertFalse(Cedula.mismoNombre('JIMENEZ OCHOA MARIA', 'Jiménez Ochoa María Fernanda'))
        assertFalse(Cedula.mismoNombre(null, 'Jiménez Ochoa María Fernanda'))
        assertFalse(Cedula.mismoNombre('', ''))
    }
}
