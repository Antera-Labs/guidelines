package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import org.junit.jupiter.api.Test

/**
 * US-24 · CU-3.3 / CU-4.3 (AL-50): verifica el ajuste de la contraoferta del Nanocrédito Digital v2
 * al mayor monto en dólares enteros que cumple 25 % cuota/ingreso y 60 % carga financiera al plazo del
 * nivel, el rechazo por capacidad cuando cae debajo del mínimo ($50), y que toda oferta emitida pasa
 * MotorNanocredito.validarOferta en un barrido de fronteras.
 */
class ContraofertaNanocreditoTest {

    MotorNanocredito nano = new MotorNanocredito()

    private MotorScoring.Entrada base(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 300.0G, plazo: 6, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 0, edad: 32,
            ingresos: 500.0G, egresos: 200.0G, cuotaSfn: 240.0G, scoreBuro: 760, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void ajustaContraofertaADolaresEnterosDentroDeTopesYPasaValidarOferta() {
        Map prod = MotorScoringTest.producto25()
        def e = base()

        Map ev = nano.evaluar(e, prod)
        assertEquals('APROBADO', ev.dictamen)
        assertEquals('CONTRAOFERTA AUTOMÁTICA', (ev.detalle as Map).veredicto)
        assertNotNull(ev.oferta)

        BigDecimal montoOferta = (ev.oferta as Map).monto as BigDecimal
        int plazoOferta = (ev.oferta as Map).plazo as int
        BigDecimal tasaOferta = (ev.oferta as Map).tasa as BigDecimal

        // Monto en dólares enteros y menor al pedido
        assertEquals(0, montoOferta.remainder(BigDecimal.ONE).compareTo(BigDecimal.ZERO))
        assertTrue(montoOferta >= 50.0G && montoOferta < e.monto)
        assertEquals(4, plazoOferta)

        // Cabe en el tope (min(25 % ingreso, 60 % ingreso - cuotaSfn) = 60.00) y monto + 1 ya lo excede
        BigDecimal tope = [e.ingresos * 0.25G, e.ingresos * 0.60G - e.cuotaSfn].min()
        assertTrue(MotorScoring.cuotaFrancesa(montoOferta, tasaOferta, plazoOferta) <= tope)
        assertTrue(MotorScoring.cuotaFrancesa(montoOferta + 1.0G, tasaOferta, plazoOferta) > tope)

        // validarOferta acepta el monto ofrecido y rechaza monto + 1
        def eOferta = base(monto: montoOferta, plazo: plazoOferta)
        MotorNanocredito.validarOferta(ev, eOferta, prod, tasaOferta)

        def eExcedido = base(monto: montoOferta + 1.0G, plazo: plazoOferta)
        assertThrows(ErrorNegocio) { MotorNanocredito.validarOferta(ev, eExcedido, prod, tasaOferta) }
    }

    @Test
    void rechazaPorCapacidadSiMontoAjustadoQuedaBajoElMinimo() {
        Map prod = MotorScoringTest.producto25()
        def e = base(monto: 80.0G, plazo: 6, ingresos: 500.0G, cuotaSfn: 286.0G, scoreBuro: 620)

        Map ev = nano.evaluar(e, prod)
        assertEquals('RECHAZADO', ev.dictamen)
        assertEquals('RECHAZO POR CAPACIDAD', (ev.detalle as Map).veredicto)
        assertNull(ev.oferta)
        assertTrue((ev.motivo as String).contains('plazo máximo del nivel'))
    }

    @Test
    void barridoDeFronterasTodaOfertaEmitidaEsEnteraYPasaValidarOferta() {
        Map prod = MotorScoringTest.producto25()
        int ofertasValidadas = 0

        [100.0G, 250.0G, 400.0G, 520.0G].each { BigDecimal monto ->
            [3, 4, 6].each { int plazo ->
                [350.0G, 600.0G, 900.0G].each { BigDecimal ingresos ->
                    [0.0G, 120.0G, 260.0G].each { BigDecimal cuotaSfn ->
                        [620, 760, 840].each { int score ->
                            def e = base(monto: monto, plazo: plazo, ingresos: ingresos, cuotaSfn: cuotaSfn, scoreBuro: score)
                            Map ev = nano.evaluar(e, prod)
                            if (ev.dictamen == 'APROBADO') {
                                assertNotNull(ev.oferta)
                                BigDecimal m = (ev.oferta as Map).monto as BigDecimal
                                int p = (ev.oferta as Map).plazo as int
                                BigDecimal t = (ev.oferta as Map).tasa as BigDecimal
                                assertTrue(m >= 50.0G, "Monto bajo mínimo: ${m}")
                                assertEquals(0, m.remainder(BigDecimal.ONE).compareTo(BigDecimal.ZERO), "Monto no entero: ${m}")
                                def eVal = base(monto: m, plazo: p, ingresos: ingresos, cuotaSfn: cuotaSfn, scoreBuro: score)
                                MotorNanocredito.validarOferta(ev, eVal, prod, t)
                                ofertasValidadas++
                            }
                        }
                    }
                }
            }
        }
        assertTrue(ofertasValidadas > 20, "Debe validar suficientes ofertas en el barrido: ${ofertasValidadas}")
    }
}
