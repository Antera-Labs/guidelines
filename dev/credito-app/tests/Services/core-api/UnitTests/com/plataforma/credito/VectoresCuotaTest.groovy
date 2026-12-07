package com.plataforma.credito

import com.plataforma.credito.control.MotorScoring
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

/**
 * T10 / ADR-007: la cuota del motor coincide al centavo con los vectores compartidos que también
 * verifican PKG_CREDITO (integración contra Oracle) y el generador de datos de prueba.
 */
class VectoresCuotaTest {

    /** Gradle corre las pruebas desde src/Services/core-api. */
    static List<Map> casos() {
        File f = new File('../../../tests/vectores/cuotas.json')
        assertTrue(f.exists(), "No se encontró ${f.canonicalPath}")
        (new JsonSlurper().parse(f) as Map).casos as List<Map>
    }

    @Test
    void laCuotaDelMotorCoincideConLosVectores() {
        List<Map> casos = casos()
        assertTrue(casos.size() >= 10)
        casos.each { Map c ->
            BigDecimal esperada = new BigDecimal(c.cuota.toString())
            BigDecimal cuota = MotorScoring.cuotaFrancesa(new BigDecimal(c.monto.toString()), new BigDecimal(c.tasaAnual.toString()), c.plazo as int)
            assertEquals(0, esperada.compareTo(cuota), "monto ${c.monto}, tasa ${c.tasaAnual}, plazo ${c.plazo}: ${cuota} ≠ ${esperada}")
        }
    }
}
