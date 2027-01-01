package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

import ch.qos.logback.classic.AsyncAppender
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.core.OutputStreamAppender
import ec.coop.pjl.credito.config.EnmascaradorLogs
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/** Ningún log lleva la cédula ni el valor que repite un mensaje de error, tampoco dentro de una traza. */
class LogsSinDatosTest {

    private static final String CEDULA = '1145525752'

    private static String escrito(Closure registrar) {
        def contexto = (LoggerContext) LoggerFactory.ILoggerFactory
        def codificador = new PatternLayoutEncoder(context: contexto, pattern: '%msg%n%ex')
        codificador.start()
        def salida = new ByteArrayOutputStream()
        def appender = new OutputStreamAppender(context: contexto, encoder: codificador, outputStream: salida)
        appender.start()
        EnmascaradorLogs.proteger(appender)
        EnmascaradorLogs.proteger(appender)
        def log = contexto.getLogger('prueba.sin.datos')
        log.additive = false
        log.addAppender(appender)
        try {
            registrar(log)
        } finally {
            log.detachAppender(appender)
        }
        salida.toString('UTF-8')
    }

    @Test
    void laSalidaNoLlevaCedulasNiValoresDeLosErrores() {
        List<String> mensajes = [
                "ORA-03301: (ORA-00001 details) row with column values (IDENTIFICACION:'${CEDULA}', NOMBRES:'MARIA D'ALVA') already exists",
                'JSON parse error: Cannot deserialize value of type `java.lang.Long` from String "Jiménez": not a valid value',
                'Failed to convert value; For input string: "Jiménez"',
                "Cannot cast object 'MARIA JIMENEZ' with class 'java.lang.String' to class 'java.util.Map'",
                '404 Not Found: "{"detail":"MARIA JIMENEZ no consta"}"',
                "I/O error on GET request for \"https://esb.test/externos/${CEDULA}/buro\"",
        ]
        String texto = escrito { log -> mensajes.each { log.error('Falló', new IllegalStateException(it)) } }
        [CEDULA, 'MARIA', "D'ALVA", 'Jim'].each { assertTrue(!texto.contains(it), "${it}: ${texto}") }
        assertTrue(texto.contains('IDENTIFICACION:\'***\'') && texto.contains('11******52'))
        assertTrue(texto.contains('LogsSinDatosTest'), 'la pila se conserva')
    }

    @Test
    void unAppenderDentroDeOtroTambienSeProtege() {
        def contexto = (LoggerContext) LoggerFactory.ILoggerFactory
        def codificador = new PatternLayoutEncoder(context: contexto, pattern: '%msg%n')
        codificador.start()
        def salida = new ByteArrayOutputStream()
        def interno = new OutputStreamAppender(context: contexto, encoder: codificador, outputStream: salida)
        interno.start()
        def externo = new AsyncAppender(context: contexto)
        externo.addAppender(interno)
        externo.start()
        EnmascaradorLogs.proteger(externo)
        def log = contexto.getLogger('prueba.anidada')
        log.additive = false
        log.addAppender(externo)
        log.info('socio {}', CEDULA)
        externo.stop()   // vacía la cola
        log.detachAppender(externo)
        assertEquals('socio 11******52', salida.toString('UTF-8').trim())
    }

    @Test
    void unNumeroLargoNoPasaPorIdentificadorDeTraza() {
        ['1234567890123456', '12345678901234567890'].each { assertTrue(!EnmascaradorLogs.limpiar("cuenta ${it}").contains(it)) }
    }

    @Test
    void conservaLoQueNoEsUnDato() {
        String traza = '05c4e1ed1234567890b1a2c3d4e5f6cf'
        assertEquals("[${traza}] solicitud 15, año 2026, ñandú\n".toString().replace('\n', System.lineSeparator()),
                escrito { log -> log.info('[{}] solicitud 15, año 2026, ñandú', traza) })
        assertEquals('{"message":"socio\\n11******07"}', EnmascaradorLogs.limpiar('{"message":"socio\\n1100000007"}'))
    }

    /** La causa que viaja con la falla de una integración no lleva la dirección llamada ni el cuerpo de la respuesta. */
    @Test
    void laCausaDeUnaFallaDeIntegracionNoLlevaLaCedula() {
        def servidor = HttpServer.create(new InetSocketAddress(InetAddress.loopbackAddress, 0), 0)
        servidor.createContext('/') { intercambio ->
            byte[] cuerpo = '{"detail":"MARIA JIMENEZ"}'.bytes
            intercambio.sendResponseHeaders(500, cuerpo.length)
            intercambio.responseBody.withCloseable { it.write(cuerpo) }
        }
        servidor.start()
        def cerrado = new ServerSocket(0)
        int libre = cerrado.localPort
        cerrado.close()
        try {
            [servidor.address.port, libre].each { int puerto ->
                def core = new CoreBancarioCliente("http://127.0.0.1:${puerto}", new PoliticaIntegracion(500, 500, 0, 0))
                Throwable falla = null
                try { core.socio(CEDULA) } catch (Exception e) { falla = e }
                def pila = new StringWriter()
                falla.printStackTrace(new PrintWriter(pila))
                [CEDULA, 'MARIA'].each { assertTrue(!pila.toString().contains(it), pila.toString()) }
            }
        } finally {
            servidor.stop(0)
        }
    }
}
