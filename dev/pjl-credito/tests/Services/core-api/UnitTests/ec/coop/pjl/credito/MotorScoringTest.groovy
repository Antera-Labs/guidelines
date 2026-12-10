package ec.coop.pjl.credito

import ec.coop.pjl.credito.comun.Cedula
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.SolicitudServicio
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
        assertEquals(1, SolicitudServicio.perfilLaboral([[condicion: 'EMPLEADO_PUBLICO', afiliacion: 'IESS']]))
        assertEquals(2, SolicitudServicio.perfilLaboral([[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'NINGUNO']]))
        assertEquals(3, SolicitudServicio.perfilLaboral([[condicion: 'COMERCIANTE']]))
        assertEquals(4, SolicitudServicio.perfilLaboral([[condicion: 'JUBILADO'], [condicion: 'NEGOCIO_PROPIO']]))
        assertEquals(5, SolicitudServicio.perfilLaboral([[condicion: 'OTROS'], [condicion: 'NEGOCIO_PROPIO']]))
    }

    // ------------------------------------------------------------------ nanocrédito digital v2
    MotorScoring.Entrada nanoBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(monto: 300.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
                perfil: 1, estadoCivil: 'SOLTERO', sexo: 'F', cargasFamiliares: 1, edad: 30, ingresos: 900.0G, egresos: 400.0G,
                cuotaSfn: 0.0G, scoreBuro: 820, tiempoTrabajoMeses: 24, listasOk: true, identidadValidada: true)
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void nanoNivelOroApruebaAutomaticamente() {
        def r = nano.evaluar(nanoBase())
        // buró 6,5 % → 30; cuota/ingreso 8,6 % → 30; formal ≥ 1 año → 20; identidad + mujer cabeza de hogar → 10
        assertEquals(90, (r.detalle as Map).puntaje.total)
        assertEquals('ORO', (r.detalle as Map).puntaje.nivel)
        assertEquals('APROBADO', r.dictamen)
        assertEquals([monto: 300.0G, plazo: 4, tasa: 15.60G], r.oferta)
    }

    @Test
    void nanoContraofertaCuandoExcedeElCupoDelNivel() {
        def r = nano.evaluar(nanoBase(monto: 520.0G, plazo: 6, sexo: 'M', scoreBuro: 760, tiempoTrabajoMeses: 6, ingresos: 1500.0G))
        // buró 11,5 % → 18; capacidad → 30; formal < 1 año → 14; identidad → 5 = 67 → Bronce ($150, 3 meses)
        assertEquals('BRONCE', (r.detalle as Map).puntaje.nivel)
        assertEquals('APROBADO', r.dictamen)
        assertEquals('CONTRAOFERTA AUTOMÁTICA', (r.detalle as Map).veredicto)
        assertEquals(150.0G, (r.oferta as Map).monto)
        assertEquals(3, (r.oferta as Map).plazo)
    }

    @Test
    void nanoRechazaPorFiltroDuro() {
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(identidadValidada: false)).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(moraBuro24m: 45)).dictamen)
        assertEquals('RECHAZADO', nano.evaluar(nanoBase(ingresos: 400.0G, cuotaSfn: 200.0G)).dictamen)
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
