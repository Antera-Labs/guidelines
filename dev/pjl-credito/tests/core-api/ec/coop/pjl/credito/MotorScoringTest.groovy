package ec.coop.pjl.credito

import ec.coop.pjl.seguridad.Cedula
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.EvaluacionServicio
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.*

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
        Map bienes = [inmueble: 90000.0G, vehiculo: 0.0G]
        Map producto = [requiereAhorro: false, descripcion: 'Consumo']
        assertEquals([codigo: 'A11', valor: 0.0G], motor.garantiaPropuesta(5000.0G, producto, 0.0G, 0.0G, bienes))
        assertEquals([codigo: 'A11', valor: 10000.0G], motor.garantiaPropuesta(5000.0G, producto, 0.0G, 0.0G, bienes, [codigo: 'A11', valor: 10000.0G]))
        assertEquals('A17', motor.garantiaPropuesta(5000.0G, producto + [requiereAhorro: true], 0.0G, 900.0G, bienes, [codigo: 'A11', valor: 1.0G]).codigo)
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
    void condicionesUsanElPricingYAjustanElCupo() {
        def e = consumo(monto: 9000.0G, plazo: 12)
        def ev = motor.evaluar(e)
        def c = motor.condiciones(ev, e, [montoMinimo: 100.0G, requiereAhorro: false], [])
        assertTrue((c.tasa as BigDecimal) >= 14.90G)
        assertTrue((c.cuota as BigDecimal) <= (ev.detalle as Map).capacidad.cuotaMaxima as BigDecimal)
        assertTrue((c.monto as BigDecimal) < 9000.0G)
        assertEquals('GARANTE_PERSONAL', c.garantia)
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
        [base(scoreBuro: null), consumo(scoreBuro: null), base(scoreBuro: null, garantia: 'A17', valorGarantia: 6000.0G),
         base(scoreBuro: null, garantia: 'A17', valorGarantia: 6000.0G, ingresos: 700.0G)].each { e ->   // back-to-back sin capacidad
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

    @Test
    void nanoSinHistorialNoSeApruebaSoloNiSeRechazaPorPuntaje() {
        Map producto = producto25(antiguedadMinimaMeses: 3)
        [nanoBase(scoreBuro: null), nanoBase(scoreBuro: null, perfil: 2, sexo: 'M', tiempoTrabajoMeses: 6)].each { e ->
            def r = nano.evaluar(e, producto)
            Map d = r.detalle as Map
            assertEquals('SUJETO_VERIFICACION', r.dictamen)
            assertNull(r.oferta)
            assertEquals(0, d.puntaje.buro)
            assertEquals('SIN_HISTORIAL', d.riesgo.fuentePdBuro)
            assertEquals(r.pdInterna, r.pd)
            assertFalse((r.factores as List<Map>).any { it.factor == 'Buró de crédito' })
        }
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(scoreBuro: null, antiguedadMeses: 1), producto).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(scoreBuro: null, listasOk: false), producto).dictamen)
    }

    // ------------------------------------------------------------------ nanocrédito digital v2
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
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(consentimientoVigente: false), producto25()).dictamen)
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

    @Test
    void nanoRechazaPorFiltroDuro() {
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(identidadValidada: false), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(moraBuro24m: 45), producto25()).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(ingresos: 400.0G, cuotaSfn: 200.0G), producto25()).dictamen)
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
