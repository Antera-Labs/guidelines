package com.plataforma.credito

import com.plataforma.credito.comun.Cedula
import com.plataforma.credito.control.MotorScoring
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.*

class MotorScoringTest {

    MotorScoring motor = new MotorScoring(20000.0G, 'logit-credito-v1.2')

    MotorScoring.Entrada base(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(monto: 5000.0G, plazo: 24, tasa: 21.80G, ingresos: 1800.0G, egresos: 900.0G, cuotaSfn: 0.0G,
                activos: 40000.0G, pasivos: 6000.0G, scoreBuro: 780, deudaVencida: 0.0G, moraHistorica: 0, antiguedadMeses: 60,
                tiempoTrabajoMeses: 72, ahorro: 900.0G, peorCalificacion: 'A', listasOk: true, edad: 40)
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void cuotaFrancesaCoincideConLaFormula() {
        // 6.000 a 24 meses al 16,5 %: i = 0,01375 → cuota = 82,50 / (1 − 1,01375^−24) = 295,21
        assertEquals(295.21G, MotorScoring.cuotaFrancesa(6000.0G, 16.5G, 24))
    }

    @Test
    void perfilSanoSeApruebaAutomaticamente() {
        def r = motor.evaluar(base())
        assertEquals('APROBADO', r.dictamen)
        assertTrue(r.categoria in ['A', 'B'])
        assertTrue((r.score as int) >= 650)
    }

    @Test
    void moraVigenteEsKnockOut() {
        def r = motor.evaluar(base(deudaVencida: 350.0G))
        assertEquals('RECHAZADO', r.dictamen)
        assertFalse((r.filtros as Map).mora as boolean)
    }

    @Test
    void montoAltoVaAComite() {
        def r = motor.evaluar(base(monto: 30000.0G, plazo: 48, ingresos: 4200.0G, egresos: 1800.0G, activos: 120000.0G))
        assertEquals('SUJETO_VERIFICACION', r.dictamen)
        assertTrue((r.motivo as String).contains('monto superior'))
    }

    @Test
    void condicionesAjustanCupoALaCapacidad() {
        def e = base(monto: 15000.0G, ingresos: 1200.0G, egresos: 500.0G)
        def ev = motor.evaluar(e)
        def c = motor.condiciones(ev + [categoria: 'B'], e, [montoMinimo: 100.0G, requiereAhorro: false], [])
        assertTrue((c.cuota as BigDecimal) <= 1200.0G * 0.40G + 0.01G)
        assertTrue((c.monto as BigDecimal) < 15000.0G)
    }

    @Test
    void cupoPorCapacidadNuncaSuperaLoSolicitado() {
        // Con RCI sobre el 40 % y mucha capacidad, el valor presente de la cuota máxima supera lo pedido
        def e = base(monto: 5000.0G, ingresos: 5000.0G)
        def c = motor.condiciones(motor.evaluar(e) + [categoria: 'B', rci: 0.45G], e, [montoMinimo: 100.0G, requiereAhorro: false], [])
        assertEquals(5000.00G, c.monto)
    }

    // ---- T04: casos límite ----

    @Test
    void sinIngresosSeRechazaSinRomperElMotor() {
        def r = motor.evaluar(base(ingresos: 0.0G))
        assertEquals('RECHAZADO', r.dictamen)
        assertFalse((r.filtros as Map).capacidad as boolean)
        assertFalse((r.filtros as Map).sobreendeudamiento as boolean)
        assertEquals(0, (r.rci as BigDecimal).compareTo(99.0G), 'acotada como el endeudamiento')
        assertEquals('Sin ingresos', (r.factores as List<Map>).find { it.factor == 'Relación cuota / ingreso' }.valor)
    }

    @Test
    void ingresoPositivoMuyBajoAcotaLaRciParaOracle() {
        def r = motor.evaluar(base(ingresos: 0.01G))
        assertEquals(99.0000G, r.rci)
        assertEquals('RECHAZADO', r.dictamen)
    }

    @Test
    void tasaCeroRepartePorIgualYAjustaElCupo() {
        assertEquals(250.00G, MotorScoring.cuotaFrancesa(6000.0G, 0.0G, 24))
        assertEquals(6000.0G, MotorScoring.valorPresente(250.0G, 0.0G, 24).setScale(1))
        def e = base(monto: 15000.0G, tasa: 0.0G, ingresos: 1200.0G, egresos: 500.0G)
        // Categoría B: ajuste de tasa 0 → la tasa final sigue en 0; cuota 625 / ingreso 1.200 = 52 %
        def c = motor.condiciones(motor.evaluar(e) + [categoria: 'B', rci: 0.52G], e, [montoMinimo: 100.0G, requiereAhorro: false], [])
        assertEquals(0.00G, c.tasa as BigDecimal)
        assertEquals(11500.00G, c.monto, '480 × 24 = 11.520, redondeado hacia abajo a múltiplos de 50')
    }

    @Test
    void plazoDeUnMesEsCapitalMasUnMesDeInteres() {
        // 1.200 al 12 %: un mes de interés = 12
        assertEquals(1212.00G, MotorScoring.cuotaFrancesa(1200.0G, 12.0G, 1))
        def r = motor.evaluar(base(monto: 500.0G, plazo: 1))
        assertTrue((r.filtros as Map).edad as boolean)
    }

    @Test
    void laEdadAlTerminarElCreditoNoPasaDe75() {
        assertTrue((motor.evaluar(base(edad: 74, plazo: 12)).filtros as Map).edad as boolean, '74 + 1 año = 75')
        assertFalse((motor.evaluar(base(edad: 74, plazo: 24)).filtros as Map).edad as boolean, '74 + 2 años = 76')
        assertFalse((motor.evaluar(base(edad: 75, plazo: 1)).filtros as Map).edad as boolean, 'a los 75 ya no hay plazo')
        assertFalse((motor.evaluar(base(edad: 17)).filtros as Map).edad as boolean)
        assertEquals('RECHAZADO', motor.evaluar(base(edad: 75, plazo: 1)).dictamen)
    }

    @Test
    void validaCedulaEcuatoriana() {
        assertTrue(Cedula.valida('1710034065'))
        assertTrue(Cedula.valida('1710034065001'))
        assertFalse(Cedula.valida('1710034065002'))
        assertFalse(Cedula.valida('1710034066'))
        assertFalse(Cedula.valida('9910034065'))
        assertEquals('******4065', Cedula.enmascarar('1710034065'))
    }
}
