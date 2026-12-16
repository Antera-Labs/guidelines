package ec.coop.pjl.credito

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.config.FiltroCorrelacion
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.PublicadorHttpEsb
import ec.coop.pjl.credito.integracion.RelevoBandejaSalida
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

import static org.junit.jupiter.api.Assertions.*

/**
 * [Objetivo] ESB / Message Queue (directiva §3): contrato CloudEvents de los eventos, serialización, correlación,
 * clave de idempotencia, espera exponencial de los reintentos y correlación de solicitudes. La publicación y la
 * cola de errores con Oracle se verifican en tests/e2e/riesgos_sad.py (sección M).
 */
class MensajeriaTest {

    @Test
    void elSobreCumpleCloudEvents10YSuContrato() {
        Map e = BandejaSalida.sobre('DictamenEmitido', '42', [idSolicitud: 42, dictamen: 'APROBADO', instancia: 'MATRIZ_AUTOMATICA',
                                                            categoria: 'A', modelo: 'glm-kiss-v15'], 'corr-12345678')
        assertEquals('1.0', e.specversion)
        assertEquals('ec.coop.pjl.credito.DictamenEmitido.v1', e.type)
        assertEquals('urn:pjl:core-api', e.source)
        assertEquals('42', e.subject)
        assertEquals('corr-12345678', e.pjlcorrelacion)
        assertNotNull(UUID.fromString(e.id as String))
    }

    @Test
    void unEventoFueraDeContratoNoSeRegistra() {
        def x = assertThrows(IllegalStateException) {
            BandejaSalida.sobre('DictamenEmitido', '42', [idSolicitud: 42, dictamen: 'QUIZAS', instancia: 'MATRIZ_AUTOMATICA'], 'c')
        }
        assertTrue(x.message.contains('$.dictamen: valor fuera de'), x.message)
        assertThrows(IllegalStateException) { BandejaSalida.sobre('CreditoDesembolsado', '7', [idSolicitud: 7], 'c') }
        assertThrows(IllegalArgumentException) { BandejaSalida.sobre('EventoInventado', '7', [:], 'c') }
    }

    @Test
    void laBandejaDesactivadaNoEscribe() {
        assertNull(new BandejaSalida(null, false).registrar('DatosConsolidados', 1, [idSolicitud: 1]))
    }

    @Test
    void losReintentosEsperanExponencialmenteConTope() {
        assertEquals([2L, 4L, 8L, 16L, 300L], [1, 2, 3, 4, 20].collect { RelevoBandejaSalida.esperaSegundos(it) })
    }

    @Test
    void elPublicadorEnviaCloudEventEstructuradoConIdempotenciaYCorrelacion() {
        Map<String, String> recibido = new ConcurrentHashMap<>()
        def srv = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        int[] codigo = [202] as int[]
        srv.createContext('/eventos') { ex ->
            recibido.tipo = ex.requestHeaders.getFirst('Content-Type')
            recibido.clave = ex.requestHeaders.getFirst('Idempotency-Key')
            recibido.correlacion = ex.requestHeaders.getFirst('X-Correlation-Id')
            recibido.cuerpo = new String(ex.requestBody.readAllBytes(), StandardCharsets.UTF_8)
            ex.sendResponseHeaders(codigo[0], -1)
            ex.close()
        }
        srv.start()
        try {
            def pub = new PublicadorHttpEsb("http://127.0.0.1:${srv.address.port}", new PoliticaIntegracion(1000, 2000, 0, 0))
            Map e = BandejaSalida.sobre('DatosConsolidados', '9', [idSolicitud: 9], 'corr-abcdefgh')
            pub.publicar(e)
            assertTrue(recibido.tipo.startsWith('application/cloudevents+json'), recibido.tipo)
            assertEquals(e.id, recibido.clave)
            assertEquals('corr-abcdefgh', recibido.correlacion)
            Map cuerpo = new JsonSlurper().parseText(recibido.cuerpo) as Map
            assertEquals(9, cuerpo.data.idSolicitud)
            codigo[0] = 503
            assertThrows(ErrorIntegracion) { pub.publicar(e) }     // el relevo lo dejará PENDIENTE con espera
        } finally {
            srv.stop(0)
        }
    }

    @Test
    void laCorrelacionSoloAceptaIdentificadoresValidos() {
        assertEquals('abc-1234-XYZ', FiltroCorrelacion.resolver('abc-1234-XYZ', null))
        assertEquals('traza-0001', FiltroCorrelacion.resolver('<script>\nX', 'traza-0001'))   // inyección en logs: se descarta
        assertNotNull(UUID.fromString(FiltroCorrelacion.resolver(null, null)))
    }
}
