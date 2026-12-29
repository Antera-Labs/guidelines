package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.MotorScoring
import org.junit.jupiter.api.Test

/**
 * US-20 · CU-3.3 (AL-46): verifica el cálculo del índice técnico de las 5 C's (pesos 25/30/20/15/10 % e
 * independencia frente a PD y tasa), LGD por prelación de garantía y back-to-back = 0, techos TEA → TNA,
 * fórmula de tasa KISS máx(tarifario, mín(TNA*, techo)), señalización tarifaSuperaTecho y separación del
 * RAROC respecto del pricing.
 */
class CincoCsPricingRarocTest {

    MotorScoring motor = new MotorScoring(new MotorScoring.Parametros())

    private MotorScoring.Entrada base(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 5000.0G, plazo: 24, tasa: 14.90G, segmento: 'CONSUMO', subsegmento: 'Consumo',
            perfil: 1, estadoCivil: 'CASADO', cargasFamiliares: 1, edad: 38,
            ingresos: 1800.0G, ingresosFormales: 1800.0G, egresos: 600.0G, cuotaSfn: 0.0G,
            activos: 30000.0G, pasivos: 4000.0G, garantia: 'A11', valorGarantia: 0.0G, opsCanceladas: 2,
            scoreBuro: 800, deudaVencida: 0.0G, tiempoTrabajoMeses: 60, listasOk: true,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void indiceCincoCsUsaPesosOficialesYNoAlteraPdNiTasa() {
        Map evSinColateral = motor.evaluar(base(garantia: 'A11', valorGarantia: 0.0G))
        Map evConColateral = motor.evaluar(base(garantia: 'A11', valorGarantia: 10000.0G))

        Map c5 = (evConColateral.detalle as Map).cincoC as Map
        assertEquals(0.25d, (c5.caracter as Map).peso as double, 1e-6d)
        assertEquals(0.30d, (c5.capacidad as Map).peso as double, 1e-6d)
        assertEquals(0.20d, (c5.capital as Map).peso as double, 1e-6d)
        assertEquals(0.15d, (c5.colateral as Map).peso as double, 1e-6d)
        assertEquals(0.10d, (c5.condiciones as Map).peso as double, 1e-6d)

        double sumaPonderada = ['caracter', 'capacidad', 'capital', 'colateral', 'condiciones'].sum { String k ->
            ((c5[k] as Map).puntos as double) * ((c5[k] as Map).peso as double)
        } as double
        assertEquals(sumaPonderada, (c5.indice as BigDecimal).doubleValue(), 0.1d)
        assertTrue((c5.indice as BigDecimal) >= 0.0G && (c5.indice as BigDecimal) <= 100.0G)
        assertEquals('A (solvente)', c5.perfil)

        // Cambiar valorGarantia eleva las 5 C's pero no modifica PD ni tasaAplicable
        BigDecimal indiceSin = ((evSinColateral.detalle as Map).cincoC as Map).indice as BigDecimal
        BigDecimal indiceCon = c5.indice as BigDecimal
        assertTrue(indiceCon > indiceSin)
        assertEquals(evSinColateral.pd, evConColateral.pd)
        assertEquals(
            ((evSinColateral.detalle as Map).pricing as Map).tasaAplicable,
            ((evConColateral.detalle as Map).pricing as Map).tasaAplicable,
        )
    }

    @Test
    void lgdDependeDeLaPrelacionDeGarantiaYEsCeroEnBackToBack() {
        Map<String, Double> esperados = [
            NINGUNA: 0.55d,
            A11    : 0.45d,
            A12    : 0.35d,
            A13    : 0.20d,
            A16    : 0.20d,
            A17    : 0.10d,
        ]
        esperados.each { String gar, double lgdEsperado ->
            Map pr = (motor.evaluar(base(garantia: gar, valorGarantia: 0.0G)).detalle as Map).pricing as Map
            assertEquals(lgdEsperado, pr.lgd as double, 1e-6d, "LGD esperado para ${gar}")
        }

        // Back-to-back (A17 cubriendo monto <= 90 % de valorGarantia): LGD = 0 y pérdida esperada = 0
        Map prB2b = (motor.evaluar(base(garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G)).detalle as Map).pricing as Map
        assertEquals(0.0d, prB2b.lgd as double, 1e-6d)
        assertEquals(0, 0.0G.compareTo(prB2b.perdidaEsperada as BigDecimal))
    }

    @Test
    void techosTeaATnaYFormulaDeTasaKissEnLosTresRegimenes() {
        assertEquals(MotorScoring.tnaDesdeTea(0.1677d), motor.techoTna('CONSUMO', 'Consumo'), 1e-6d)
        assertEquals(MotorScoring.tnaDesdeTea(0.255d), motor.techoTna('MICROCREDITO', 'Minorista'), 1e-6d)
        assertEquals(MotorScoring.tnaDesdeTea(0.225d), motor.techoTna('MICROCREDITO', 'Acumulación simple'), 1e-6d)
        assertEquals(MotorScoring.tnaDesdeTea(0.205d), motor.techoTna('MICROCREDITO', 'Acumulación ampliada'), 1e-6d)

        // 1) Tarifario domina cuando TNA* < tarifa
        Map prTarifa = (motor.evaluar(base(tasa: 15.20G, scoreBuro: 850)).detalle as Map).pricing as Map
        assertTrue((prTarifa.tnaOptima as BigDecimal) < (prTarifa.tarifa as BigDecimal))
        assertEquals(prTarifa.tarifa, prTarifa.tasaAplicable)
        assertTrue(prTarifa.cubreTnaOptima as boolean)

        // 2) TNA* entre tarifario y techo → tasaAplicable = TNA*
        Map prOptima = (motor.evaluar(base(tasa: 12.00G, garantia: 'A11', scoreBuro: 760)).detalle as Map).pricing as Map
        assertTrue((prOptima.tnaOptima as BigDecimal) > (prOptima.tarifa as BigDecimal))
        assertTrue((prOptima.tnaOptima as BigDecimal) < (prOptima.techoLegal as BigDecimal))
        assertEquals(prOptima.tnaOptima, prOptima.tasaAplicable)
        assertTrue(prOptima.cubreTnaOptima as boolean)

        // 3) TNA* supera el techo legal → tasaAplicable = techoLegal y cubreTnaOptima = false
        Map prTecho = (motor.evaluar(base(tasa: 14.00G, garantia: 'NINGUNA', scoreBuro: 620)).detalle as Map).pricing as Map
        assertTrue((prTecho.tnaOptima as BigDecimal) > (prTecho.techoLegal as BigDecimal))
        assertEquals(prTecho.techoLegal, prTecho.tasaAplicable)
        assertFalse(prTecho.cubreTnaOptima as boolean)
    }

    @Test
    void tarifarioSobreTechoMarcaBanderaYConservaElPiso() {
        // Techo TNA consumo ≈ 15.60 %; tarifario 16.50 % supera el techo
        Map pr = (motor.evaluar(base(tasa: 16.50G)).detalle as Map).pricing as Map
        assertTrue(pr.tarifaSuperaTecho as boolean)
        assertEquals(0, 0.16500G.compareTo(pr.tasaAplicable as BigDecimal))
    }

    @Test
    void rarocQuedaNuloSinParametrosOficialesYSeCalculaConEllos() {
        // Sin capitalEconomico ni costoCapital → proxy v15 y RAROC nulo
        Map prProxy = (motor.evaluar(base(capitalEconomico: null, costoCapital: null)).detalle as Map).pricing as Map
        assertEquals('PROXY_V15', prProxy.fuenteMargen)
        Map rarocNulo = prProxy.raroc as Map
        assertNull(rarocNulo.raroc)
        assertNull(rarocNulo.superaCostoCapital)

        // Con capitalEconomico = 0.12 y costoCapital = 0.15 → RAROC completo
        Map prCompleto = (motor.evaluar(base(capitalEconomico: 0.12G, costoCapital: 0.15G)).detalle as Map).pricing as Map
        assertEquals('RAROC_COMPLETO', prCompleto.fuenteMargen)
        assertEquals(0.018d, (prCompleto.margenRaroc as BigDecimal).doubleValue(), 0.00001d)
        Map rarocOficial = prCompleto.raroc as Map
        double esperado = (prCompleto.margenNeto as BigDecimal).doubleValue() / 0.12d
        assertEquals(esperado, (rarocOficial.raroc as BigDecimal).doubleValue(), 0.0001d)
        assertEquals(esperado + 0.000005d >= 0.15d, rarocOficial.superaCostoCapital as boolean)
    }
}
