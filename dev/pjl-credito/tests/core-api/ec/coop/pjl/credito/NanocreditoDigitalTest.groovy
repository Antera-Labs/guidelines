package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import org.junit.jupiter.api.Test

/**
 * US-22 · CU-3.3 (AL-48): verifica la evaluación del Nanocrédito Digital v2 (Producto 25):
 * asignación de niveles Oro, Plata y Bronce con cupos/plazos y oferta automática, penalización por
 * consultas al buró y bono mujer cabeza de hogar, tasa por perfil laboral (no por categoría A–E),
 * PD híbrida 60/40, derivación a verificación sin antigüedad parametrizada y bloqueo sin parámetros
 * en Oracle.
 */
class NanocreditoDigitalTest {

    MotorNanocredito nano = new MotorNanocredito()

    private MotorScoring.Entrada base(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 300.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'SOLTERO', sexo: 'F', cargasFamiliares: 1, edad: 30,
            ingresos: 900.0G, egresos: 400.0G, cuotaSfn: 0.0G, scoreBuro: 820, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void asignaLosTresNivelesConCuposPlazosYOfertaAutomatica() {
        Map prod = MotorScoringTest.producto25()

        // ORO (90 pts): buró 30 + capacidad 30 + estabilidad 20 + inclusión 10 (identidad + mujer cabeza de hogar)
        Map oro = nano.evaluar(base(monto: 500.0G, plazo: 6), prod)
        assertEquals('APROBADO', oro.dictamen)
        assertEquals('ORO', ((oro.detalle as Map).puntaje as Map).nivel)
        assertTrue(((oro.detalle as Map).puntaje as Map).mujerCabezaHogar as boolean)
        assertNotNull(oro.oferta)
        assertEquals(6, (oro.oferta as Map).plazo)

        // PLATA (79 pts): hombre formal < 1 año → 30 + 30 + 14 + 5 = 79
        Map plata = nano.evaluar(base(sexo: 'M', estadoCivil: 'CASADO', cargasFamiliares: 0, tiempoTrabajoMeses: 6), prod)
        assertEquals('APROBADO', plata.dictamen)
        assertEquals('PLATA', ((plata.detalle as Map).puntaje as Map).nivel)
        assertEquals(0, 300.0G.compareTo((plata.oferta as Map).monto as BigDecimal))
        assertEquals(4, (plata.oferta as Map).plazo)

        // BRONCE (65 pts): buró 620 (10 pts) + capacidad 30 + estabilidad 20 + identidad 5 = 65
        Map bronce = nano.evaluar(base(monto: 120.0G, plazo: 3, sexo: 'M', estadoCivil: 'CASADO', cargasFamiliares: 0, scoreBuro: 620), prod)
        assertEquals('APROBADO', bronce.dictamen)
        assertEquals('BRONCE', ((bronce.detalle as Map).puntaje as Map).nivel)
        assertNotNull(bronce.oferta)
        assertTrue(((bronce.oferta as Map).plazo as int) <= 3)

        // Penalización -5 por > 3 consultas en 30 días (null o <= 3 no penaliza)
        Map sinPenal = nano.evaluar(base(consultasBuro30d: 3), prod)
        Map conPenal = nano.evaluar(base(consultasBuro30d: 4), prod)
        assertEquals((((sinPenal.detalle as Map).puntaje as Map).total as int) - 5,
                ((conPenal.detalle as Map).puntaje as Map).total as int)

        // Bajo puntaje de corte → RECHAZO POR PUNTAJE sin oferta
        Map bajoCorte = nano.evaluar(base(monto: 150.0G, plazo: 2, ingresos: 400.0G, sexo: 'M', estadoCivil: 'CASADO',
                cargasFamiliares: 0, perfil: 2, tiempoTrabajoMeses: 6, scoreBuro: 600, consultasBuro30d: 5), prod)
        assertEquals('RECHAZADO', bajoCorte.dictamen)
        assertEquals('RECHAZO POR PUNTAJE', (bajoCorte.detalle as Map).veredicto)
        assertNull(bajoCorte.oferta)
    }

    @Test
    void tasaDependeDelPerfilLaboralYNoDeLaCategoria() {
        Map prod = MotorScoringTest.producto25()
        Map params = MotorNanocredito.parametros(prod)
        BigDecimal tasaFormal = new BigDecimal(params.tasa_dependiente_formal.toString()).setScale(2, java.math.RoundingMode.HALF_UP)
        BigDecimal tasaOtros = new BigDecimal(params.tasa_otros_perfiles.toString()).setScale(2, java.math.RoundingMode.HALF_UP)

        assertEquals(tasaFormal, MotorNanocredito.tasaPara(prod, 1))
        [2, 3, 4, 5].each { int perfil ->
            assertEquals(tasaOtros, MotorNanocredito.tasaPara(prod, perfil))
        }

        Map evFormal = nano.evaluar(base(perfil: 1), prod)
        Map evMicro = nano.evaluar(base(perfil: 3), prod)
        assertEquals(tasaFormal, evFormal.tasaRaroc)
        assertEquals(tasaOtros, evMicro.tasaRaroc)
        assertEquals(tasaFormal, (evFormal.oferta as Map).tasa)
        assertEquals(tasaOtros, (evMicro.oferta as Map).tasa)
    }

    @Test
    void aplicaPdHibrida6040CuandoExistenAmbasFuentes() {
        Map ev = nano.evaluar(base(), MotorScoringTest.producto25())
        assertEquals(MotorNanocredito.MODELO, ev.modelo)
        double esperada = 0.60d * (ev.pdInterna as BigDecimal).doubleValue() + 0.40d * (ev.pdBuro as BigDecimal).doubleValue()
        assertEquals(esperada, (ev.pd as BigDecimal).doubleValue(), 2e-5d)
        assertEquals([interna: 0.60d, buro: 0.40d], ((ev.detalle as Map).riesgo as Map).pesos)
    }

    @Test
    void sinAntiguedadParametrizadaDerivaAVerificacion() {
        Map prodSinAnt = MotorScoringTest.producto25(antiguedadMinimaMeses: null)
        Map ev = nano.evaluar(base(), prodSinAnt)
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertEquals('ZONA GRIS: PARÁMETRO INSTITUCIONAL PENDIENTE', (ev.detalle as Map).veredicto)
        assertEquals('NO_PARAMETRIZADA', ((ev.detalle as Map).elegibilidad as Map).antiguedadMinima)
        assertNull(ev.oferta)
    }

    @Test
    void sinParametrosEnOracleElMotorNoEvalua() {
        Map prodSinJson = MotorScoringTest.producto25(parametrosJson: null)
        Map prodSinNiveles = MotorScoringTest.producto25(parametrosJson: [puntaje_corte: 60])

        assertThrows(IllegalStateException) { MotorNanocredito.parametros(prodSinJson) }
        assertThrows(IllegalStateException) { nano.evaluar(base(), prodSinJson) }
        assertThrows(IllegalStateException) { nano.evaluar(base(), prodSinNiveles) }
    }
}
