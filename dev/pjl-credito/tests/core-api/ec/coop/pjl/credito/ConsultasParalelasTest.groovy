package ec.coop.pjl.credito

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.config.EjecucionConfig
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import org.junit.jupiter.api.Test

import java.util.concurrent.ConcurrentHashMap

import static org.junit.jupiter.api.Assertions.*

/**
 * CU-2.2 (SD-02): el buró y la central de riesgos SB/SEPS se consultan a la vez con el ejecutor «integraciones»,
 * y una falla de cualquiera de los dos se propaga sin quedar oculta. Cada consulta simulada tarda 400 ms:
 * en serie serían ≥ 800 ms.
 */
class ConsultasParalelasTest {

    static class ExternosLentos extends ServiciosExternosCliente {
        final Map<String, String> hilos = new ConcurrentHashMap<>()
        final Map<String, Long> inicios = new ConcurrentHashMap<>()
        boolean falla

        ExternosLentos() { super('http://127.0.0.1:9', new PoliticaIntegracion(100, 100, 0, 0)) }

        private Map consulta(String fuente) {
            hilos[fuente] = Thread.currentThread().name
            inicios[fuente] = System.nanoTime()
            Thread.sleep(400)
            if (falla && fuente == 'sbSeps') throw new ErrorIntegracion('SB/SEPS', 'Sin respuesta (prueba)')
            [fuente: fuente, score: 800]
        }

        @Override Map buro(String cedula) { consulta('buro') }
        @Override Map centralRiesgos(String cedula) { consulta('sbSeps') }
    }

    static SolicitudServicio servicio(ExternosLentos externos) {
        new SolicitudServicio(null, null, null, null, null, null, externos, null, null, null, new EjecucionConfig().integraciones())
    }

    @Test
    void buroYCentralDeRiesgosConcurren() {
        def externos = new ExternosLentos()
        def srv = servicio(externos)
        srv.consultarExternosEnParalelo('1104680132')   // calentamiento: carga de clases y JIT fuera de la medición
        long t0 = System.nanoTime()
        Map r = srv.consultarExternosEnParalelo('1104680132')
        long ms = (System.nanoTime() - t0).intdiv(1_000_000L)
        assertEquals('buro', r.buro.fuente)
        assertEquals('sbSeps', r.sbSeps.fuente)
        assertTrue(ms < 700, "en paralelo deben tardar ~400 ms, no ≥ 800: ${ms} ms")
        assertNotEquals(externos.hilos.buro, externos.hilos.sbSeps)
        assertTrue(externos.hilos.values().every { it.startsWith('integracion-') }, externos.hilos.toString())
        long separacion = Math.abs(externos.inicios.buro - externos.inicios.sbSeps).intdiv(1_000_000L)
        assertTrue(separacion < 200, "ambas arrancan a la vez: ${separacion} ms")
    }

    @Test
    void laFallaDeUnaFuenteSePropagaComoErrorIntegracion() {
        def externos = new ExternosLentos(falla: true)
        def e = assertThrows(ErrorIntegracion) { servicio(externos).consultarExternosEnParalelo('1104680132') }
        assertTrue(e.message.contains('Sin respuesta'), e.message)
    }
}
