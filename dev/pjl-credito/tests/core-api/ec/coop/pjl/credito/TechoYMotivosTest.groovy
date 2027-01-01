package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import org.junit.jupiter.api.Test

/** La tasa respeta el techo legal después de redondear, el motivo dice lo que pasó y una PD imposible no decide. */
class TechoYMotivosTest {

    private final MotorScoring motor = new MotorScoring(new MotorScoring.Parametros())
    private final MotorNanocredito nano = new MotorNanocredito()
    private final MotorScoringTest casos = new MotorScoringTest()
    private static final Map PRODUCTO = [montoMinimo: 100.0G, requiereAhorro: false]

    /** La TNA óptima pasa el techo: score bajo y sin garantía. */
    private MotorScoring.Entrada enElTecho(String segmento, String subsegmento, BigDecimal tasa, Map cambios = [:]) {
        casos.base([segmento: segmento, subsegmento: subsegmento, tasa: tasa, monto: 1000.0G, garantia: 'NINGUNA', scoreBuro: 300] + cambios)
    }

    @Test
    void laTasaEnElTechoSeRedondeaHaciaAbajoEnCadaSegmento() {
        [['CONSUMO', 'Consumo', 15.60G], ['MICROCREDITO', 'Minorista', 22.92G],
         ['MICROCREDITO', 'Acumulación simple', 20.46G], ['MICROCREDITO', 'Acumulación ampliada', 18.79G]].each { String seg, String sub, BigDecimal esperada ->
            def e = enElTecho(seg, sub, 14.00G)
            Map ev = motor.evaluar(e)
            assertFalse(ev.detalle.pricing.cubreTnaOptima as boolean, sub)
            BigDecimal techo = BigDecimal.valueOf(motor.techoTna(seg, sub) * 100)
            BigDecimal oferta = motor.condiciones(ev, e, PRODUCTO, []).tasa as BigDecimal
            assertEquals([esperada, esperada], [oferta, ev.tasaRaroc], sub)
            assertTrue(oferta <= techo, sub)
        }
    }

    @Test
    void bajoElTechoLaTasaSigueRedondeandoseHaciaArriba() {
        def e = casos.consumo(monto: 1000.0G)
        Map ev = motor.evaluar(e)
        ev.detalle.pricing.tasaAplicable = 0.15031G
        assertEquals(15.04G, motor.condiciones(ev, e, PRODUCTO, []).tasa)
    }

    @Test
    void unaTasaDePricingSobreElTechoNuncaLlegaALaOferta() {
        def e = casos.consumo(monto: 1000.0G)
        Map ev = motor.evaluar(e)
        ev.detalle.pricing.tasaAplicable = 0.17000G
        assertEquals(15.60G, motor.condiciones(ev, e, PRODUCTO, []).tasa)
    }

    @Test
    void elTarifarioSobreElTechoSigueSiendoElPisoYQuedaSenalado() {
        def e = casos.consumo(monto: 1000.0G, tasa: 16.50G)
        Map ev = motor.evaluar(e)
        assertTrue(ev.detalle.pricing.tarifaSuperaTecho as boolean)
        assertEquals(16.50G, motor.condiciones(ev, e, PRODUCTO, []).tasa)
    }

    // ------------------------------------------------------------------ motivos
    private static Map decide(String estadistico, double indice, boolean cubre) {
        def filtros = [edad: true, mora: true, listas: true, capacidad: true, sobreendeudamiento: true]
        new MotorScoring(new MotorScoring.Parametros()).veredicto(filtros, false, false, estadistico, indice, cubre, false, 1000.0G)
    }

    @Test
    void elMotivoDelRechazoNombraSoloLoQueFallo() {
        Map dentro = decide('DENTRO_DE_APETITO', 50d, false)
        assertEquals(['RECHAZADO', MotorScoring.RECHAZO_RIESGO], [dentro.dictamen, dentro.veredicto])
        assertFalse((dentro.motivo as String).contains('excede'), dentro.motivo as String)
        ['50', 'mínimo de 65', 'techo legal'].each { assertTrue((dentro.motivo as String).contains(it), dentro.motivo as String) }

        Map conIndice = decide('EXCEDE_APETITO', 80d, false)
        assertTrue((conIndice.motivo as String).contains('PD maestra excede') && !(conIndice.motivo as String).contains('mínimo de 65'), conIndice.motivo as String)

        Map todo = decide('EXCEDE_APETITO', 50d, false)
        ['PD maestra excede', 'mínimo de 65', 'techo legal'].each { assertTrue((todo.motivo as String).contains(it), todo.motivo as String) }
    }

    @Test
    void elMotivoDeLaVerificacionDiceSiLaPdExcedeElApetito() {
        Map excede = decide('CONDICIONADO', 50d, true), dentro = decide('DENTRO_DE_APETITO', 50d, true)
        assertEquals(['SUJETO_VERIFICACION'] * 2, [excede.dictamen, dentro.dictamen])
        assertTrue((excede.motivo as String).contains('PD maestra excede'), excede.motivo as String)
        assertFalse((dentro.motivo as String).contains('excede'), dentro.motivo as String)
    }

    // ------------------------------------------------------------------ PD
    @Test
    void unaPdDelModeloFueraDeRangoONoNumericaNoDecide() {
        Map glm = motor.evaluar(casos.base())
        [-0.1d, 0d, 1d, 7d, Double.NaN, Double.POSITIVE_INFINITY, 'abc', '0.02', true, [0.02d]].each { Object pd ->
            Map ev = motor.evaluar(casos.base(), [pd: pd, modelo: 'xgb', factores: [[factor: 'ajeno', valor: 'x', aporte: 1, efecto: 'x']]])
            assertEquals([glm.pd, glm.dictamen, MotorScoring.MODELO_GLM, glm.factores], [ev.pd, ev.dictamen, ev.modelo, ev.factores], "pd=${pd}")
            assertEquals('GLM', ev.detalle.riesgo.fuentePdInterna)
            assertNull(ev.detalle.riesgo.modeloMl)
        }
    }

    @Test
    void unaPdDelBuroFueraDeRangoCuentaComoAusente() {
        [-0.2G, 0.0G, 1.0G, 9.0G].each { BigDecimal pd ->
            assertEquals(motor.evaluar(casos.base()).pd, motor.evaluar(casos.base(pdBuro: pd)).pd)
            Map sinScore = motor.evaluar(casos.base(pdBuro: pd, scoreBuro: null))
            assertEquals(['SUJETO_VERIFICACION', MotorScoring.VEREDICTO_SIN_BURO], [sinScore.dictamen, sinScore.detalle.veredicto])
        }
    }

    @Test
    void elNanocreditoNoDecideConUnaPdParametrizadaImposible() {
        [-0.1G, 0.0G, 1.5G, 'abc', null].each { Object pd ->
            Map producto = MotorScoringTest.producto25()
            producto.parametrosJson.niveles = (producto.parametrosJson.niveles as List<Map>).collect { it + [pd_nivel: pd] }
            assertThrows(IllegalStateException) { nano.evaluar(casos.nanoBase(), producto) }
            Map sinNivel = MotorScoringTest.producto25()
            sinNivel.parametrosJson.pd_sin_nivel = pd
            assertThrows(IllegalStateException) { nano.evaluar(casos.nanoBase(), sinNivel) }
        }
    }
}
