package ec.coop.pjl.credito

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment

import static org.junit.jupiter.api.Assertions.*

/**
 * Parámetros institucionales (10 §A): el RAROC completo solo se usa con valores vigentes; en producción la falta de un
 * parámetro OFICIAL obligatorio impide la aprobación automática; fuera de producción se admiten valores SINTETICO_UAT.
 * Los valores numéricos de estas pruebas son sintéticos (no institucionales).
 */
class ParametrosInstitucionalesTest {

    static Entorno entorno(String entornoProp, String... perfiles) {
        def env = new MockEnvironment()
        if (entornoProp) env.setProperty('pjl.entorno', entornoProp)
        env.setActiveProfiles(perfiles)
        new Entorno(env)
    }

    /** ParametroServicio sin Oracle: valores y faltantes fijados por la prueba. */
    static class ParametrosFijos extends ParametroServicio {
        Map<String, Object> valores
        List<String> faltantes
        ParametrosFijos(Entorno e, Map<String, Object> valores, List<String> faltantes) {
            super(null, e); this.valores = valores; this.faltantes = faltantes
        }
        @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean nanocredito) { valores }
        @Override List<String> faltantesOficiales(Long idProducto, boolean nanocredito, boolean desgravamen) { faltantes }
    }

    static EvaluacionServicio evaluacion(ParametroServicio p, Entorno e) {
        new EvaluacionServicio(null, null, null, null, null, null, null, null, null, p, e)
    }

    static Map aprobado() { [dictamen: 'APROBADO', motivo: 'Supera la matriz.', detalle: [pricing: [:]]] }

    @Test
    void elEntornoProductivoSeDetectaPorPropiedadOPerfil() {
        assertTrue(entorno('produccion').produccion)
        assertTrue(entorno(null, 'prod').produccion)
        assertFalse(entorno('uat-local', 'simulador').produccion)
        assertEquals('N', entorno('produccion').admiteSintetico())
        assertEquals('S', entorno('desarrollo').admiteSintetico())
    }

    @Test
    void sinParametrosElMargenEsElProxyDelModuloV15() {
        Map m = MotorScoring.margenRaroc(new MotorScoring.Entrada(), 0.015d)
        assertEquals('PROXY_V15', m.fuente)
        assertEquals(0.015d, m.margen as double, 1e-12)
    }

    @Test
    void conCapitalYCostoDelCapitalElMargenEsElRarocCompleto() {
        def e = new MotorScoring.Entrada(capitalEconomico: 0.08G, costoCapital: 0.15G)   // sintéticos
        Map m = MotorScoring.margenRaroc(e, 0.015d)
        assertEquals('RAROC_COMPLETO', m.fuente)
        assertEquals(0.012d, m.margen as double, 1e-12)
        // Con uno solo de los dos no se mezcla: sigue el proxy
        assertEquals('PROXY_V15', MotorScoring.margenRaroc(new MotorScoring.Entrada(capitalEconomico: 0.08G), 0.015d).fuente)
    }

    @Test
    void enProduccionFaltaUnParametroOficialYLaAprobacionNoEsAutomatica() {
        def prod = entorno('produccion')
        def srv = evaluacion(new ParametrosFijos(prod, [:], ['RAROC_CAPITAL_ECONOMICO', 'RAROC_COSTO_CAPITAL']), prod)
        Map ev = srv.aplicarParametros(aprobado(), [idProducto: 3L])
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertTrue((ev.motivo as String).startsWith('Aprobación automática bloqueada'), ev.motivo as String)
        assertTrue(ev.detalle.parametrosInstitucionales.bloqueoProduccion as boolean)
        assertEquals(['RAROC_CAPITAL_ECONOMICO', 'RAROC_COSTO_CAPITAL'], ev.detalle.parametrosInstitucionales.faltantesOficiales)
    }

    @Test
    void enProduccionUnRechazoNoCambiaYConTodoOficialLaAprobacionSigue() {
        def prod = entorno('produccion')
        Map rechazo = evaluacion(new ParametrosFijos(prod, [:], ['TASA_DESGRAVAMEN']), prod)
                .aplicarParametros([dictamen: 'RECHAZADO', motivo: 'Excede el apetito.', detalle: [:]], [idProducto: 3L])
        assertEquals('RECHAZADO', rechazo.dictamen)
        Map completo = evaluacion(new ParametrosFijos(prod, [RAROC_CAPITAL_ECONOMICO: 0.08G], []), prod)
                .aplicarParametros(aprobado(), [idProducto: 3L])
        assertEquals('APROBADO', completo.dictamen)
        assertFalse(completo.detalle.parametrosInstitucionales.bloqueoProduccion as boolean)
    }

    @Test
    void fueraDeProduccionLaFaltaSeInformaPeroNoBloquea() {
        def uat = entorno('uat-local', 'simulador')
        Map ev = evaluacion(new ParametrosFijos(uat, [RAROC_CAPITAL_ECONOMICO: 0.08G, RAROC_CAPITAL_ECONOMICO_ORIGEN: 'SINTETICO_UAT v1'],
                ['RAROC_CAPITAL_ECONOMICO', 'RAROC_COSTO_CAPITAL']), uat).aplicarParametros(aprobado(), [idProducto: 3L])
        assertEquals('APROBADO', ev.dictamen)
        Map pi = ev.detalle.parametrosInstitucionales as Map
        assertEquals('SINTETICO_UAT v1', pi.valores.RAROC_CAPITAL_ECONOMICO_ORIGEN)
        assertEquals(2, (pi.faltantesOficiales as List).size())
        assertFalse(pi.bloqueoProduccion as boolean)
    }
}
