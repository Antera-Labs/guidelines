package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.config.FiltroTamano
import ec.coop.pjl.credito.config.ManejoErrores
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.mock.http.MockHttpInputMessage
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.yaml.snakeyaml.Yaml
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.json.JsonMapper

import java.nio.file.Files
import java.nio.file.Path

/** Tamaño del cuerpo, cifras de los números y largo de los mensajes que se registran. */
class LimitesPeticionTest {

    /** Petición sin Content-Length, como la de un envío por partes. */
    static class PorPartes extends MockHttpServletRequest {
        PorPartes(String ruta) { super('POST', ruta); addHeader('Transfer-Encoding', 'chunked') }

        @Override
        int getContentLength() { -1 }

        @Override
        long getContentLengthLong() { -1L }
    }

    private static List pasar(MockHttpServletRequest req, int bytes) {
        req.content = new byte[bytes]
        def res = new MockHttpServletResponse()
        def cadena = new MockFilterChain()
        new FiltroTamano().doFilter(req, res, cadena)
        [res.status, cadena.request?.inputStream?.readAllBytes()?.length]
    }

    @Test
    void elCuerpoAdmiteHasta64KbSalvoLosDocumentos() {
        String ruta = '/api/v1/cartera/1/pagos'
        [new MockHttpServletRequest('POST', ruta), new PorPartes(ruta)].each { assertEquals([200, 65536], pasar(it, 65536)) }
        [new MockHttpServletRequest('POST', ruta), new PorPartes(ruta), new MockHttpServletRequest('PUT', '/api/v1/solicitudes/1/documentos'),
         new MockHttpServletRequest('POST', '/api/v1/auth/login')].each { assertEquals([413, null], pasar(it, 65537)) }
        ['/api/v1/solicitudes/12/documentos', '/api/v1/movil/solicitudes/12/documentos'].each {
            assertEquals([200, 2_000_000], pasar(new MockHttpServletRequest('POST', it), 2_000_000))
        }
    }

    @Test
    void unNumeroConMuchasCifrasSeRechazaAlLeerElJson() {
        Map yml = new Yaml().load(Files.readString(Path.of('src/main/resources/application.yml')))
        int maximo = yml.spring.jackson.factory.constraints.read['max-number-length'] as int
        def json = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNumberLength(maximo).build()).build()).build()
        assertEquals([monto: 12345678.91d], json.readValue('{"monto":12345678.91}', Map))
        long inicio = System.nanoTime()
        Exception e = null
        try { json.readValue('{"monto":' + '9' * 60_000 + '}', Map) } catch (StreamConstraintsException x) { e = x }
        assertTrue(e != null && System.nanoTime() - inicio < 1_000_000_000L)
        def p = new ManejoErrores().cuerpoIlegible(new HttpMessageNotReadableException('x', e, new MockHttpInputMessage(new byte[0])))
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [p.status, p.properties.codigo])
        assertEquals(400, new ManejoErrores().cuerpoIlegible(new HttpMessageNotReadableException('x', new MockHttpInputMessage(new byte[0]))).status)
    }

    @Test
    void losMensajesSeRecortanAntesDeRegistrarlos() {
        def log = (Logger) LoggerFactory.getLogger(ManejoErrores)
        def registro = new ListAppender<ILoggingEvent>()
        registro.start()
        log.addAppender(registro)
        try {
            def m = new ManejoErrores()
            String largo = '7' * 600_000
            m.datos(new DataIntegrityViolationException(largo, new IllegalStateException(largo)))
            m.integracion(new ErrorIntegracion('core', largo))
            assertTrue((m.argumento(new IllegalArgumentException(largo)).detail).length() <= 501)
            assertEquals(2, registro.list.size())
            registro.list.each {
                assertTrue(it.formattedMessage.length() < 700, "${it.formattedMessage.length()}")
                assertEquals(null, it.throwableProxy, 'La traza repetiría el mensaje completo')
            }
        } finally {
            log.detachAppender(registro)
        }
    }
}
