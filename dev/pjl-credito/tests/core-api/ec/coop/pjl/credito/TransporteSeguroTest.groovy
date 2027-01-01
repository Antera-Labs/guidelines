package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.config.GuardiaTransporte
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.integracion.ClamAv
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.mock.env.MockEnvironment

/** En producción nada sale en claro y los documentos no entran sin revisar. */
class TransporteSeguroTest {

    private static final Map<String, String> CIFRADO = [
            'pjl.integraciones.core-url'         : 'https://esb.test/core',
            'pjl.integraciones.externos-url'     : 'https://esb.test/externos',
            'pjl.integraciones.nube-url'         : 'http://127.0.0.1:8080/sim/nube',
            'pjl.mensajeria.url'                 : 'https://esb.test/eventos',
            'spring.datasource.url'              : 'jdbc:oracle:thin:@tcps://base.test:2484/PJL',
            'pjl.integraciones.scoring-ml-url'   : 'http://scoring-ml:8000',
            'pjl.integraciones.scoring-ml-secreto': 'secreto-de-prueba',
    ]

    private static GuardiaTransporte guardia(String entorno, Map<String, String> cambios, JavaMailSenderImpl correo = new JavaMailSenderImpl()) {
        def env = new MockEnvironment().withProperty('pjl.entorno', entorno)
        (CIFRADO + cambios).each { k, v -> env.setProperty(k, v) }
        new GuardiaTransporte(new Entorno(env), env, [correo])
    }

    @Test
    void conUnaUrlEnClaroProduccionNoArranca() {
        assertNotNull(guardia('produccion', [:]))
        ['pjl.integraciones.core-url': 'PJL_CORE_URL', 'pjl.integraciones.externos-url': 'PJL_EXTERNOS_URL',
         'pjl.integraciones.nube-url': 'PJL_NUBE_URL', 'pjl.mensajeria.url': 'PJL_MENSAJERIA_URL'].each { propiedad, variable ->
            ['http://buro.interno', 'http://127.0.0.1.interno.test', 'ftp://buro.interno', 'buro.interno'].each { String url ->
                def e = assertThrows(IllegalStateException) { guardia('produccion', [(propiedad): url]) }
                assertTrue(e.message.contains(variable) && !e.message.contains('interno'), e.message)
            }
        }
        assertThrows(IllegalStateException) { guardia('produccion', ['pjl.recuperacion.web-url': 'http://trx.test']) }
        assertThrows(IllegalStateException) { guardia('produccion', ['pjl.recuperacion.app-url': 'http://socio.test']) }
        assertNotNull(guardia('uat', ['pjl.integraciones.core-url': 'http://buro.interno']))
    }

    @Test
    void oracleSinTcpsOScoringSinSecretoTampoco() {
        ['jdbc:oracle:thin:@//oracle:1521/FREEPDB1', 'jdbc:oracle:thin:@oracle:1521:XE', 'jdbc:oracle:thin:@alias',
         'jdbc:oracle:thin:u/x@tcps:y@//base:1521/X', 'jdbc:oracle:thin:@tcps://a:2484,tcp://b:1521/X', 'jdbc:oracle:thin:@tcps://a:2484/X?ssl_server_dn_match=false',
         'jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS_LIST=(ADDRESS=(PROTOCOL=TCPS)(HOST=a)(PORT=2484))(ADDRESS=(PROTOCOL=TCP)(HOST=b)(PORT=1521)))(CONNECT_DATA=(SERVICE_NAME=X)))',
        ].each { String url -> assertFalse(GuardiaTransporte.baseCifrada(url), url) }
        ['jdbc:oracle:thin:@tcps://base:2484/X', 'jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST=a)(PORT=2484))(CONNECT_DATA=(SERVICE_NAME=X)))',
         'jdbc:oracle:thin:@//localhost:1521/FREEPDB1', 'jdbc:oracle:thin:@127.0.0.1:1521:XE'].each { String url -> assertTrue(GuardiaTransporte.baseCifrada(url), url) }
        assertThrows(IllegalStateException) { guardia('produccion', ['spring.datasource.url': 'jdbc:oracle:thin:@//oracle:1521/X']) }
        def e = assertThrows(IllegalStateException) { guardia('produccion', ['pjl.integraciones.scoring-ml-secreto': ' ']) }
        assertTrue(e.message.contains('PJL_SCORING_ML_SECRETO'), e.message)
        assertNotNull(guardia('produccion', ['pjl.integraciones.scoring-ml-url': '', 'pjl.integraciones.scoring-ml-secreto': '']))
    }

    @Test
    void lasTrazasActivasTampocoSalenEnClaro() {
        String activas = 'management.tracing.export.enabled', destino = 'management.opentelemetry.tracing.export.otlp.endpoint'
        def e = assertThrows(IllegalStateException) { guardia('produccion', [(activas): 'true', (destino): 'http://otel.interno:4318/v1/traces']) }
        assertTrue(e.message.contains('PJL_OTLP_ENDPOINT') && !e.message.contains('interno'), e.message)
        assertNotNull(guardia('produccion', [(activas): 'true', (destino): 'https://otel.test/v1/traces']))
        assertNotNull(guardia('produccion', [(activas): 'false', (destino): 'http://otel.interno:4318/v1/traces']))
        assertNotNull(guardia('uat', [(activas): 'true', (destino): 'http://otel.interno:4318/v1/traces']))
    }

    /** Contra un SMTP sin TLS, el envío de producción falla y queda registrado. */
    @Test
    void enProduccionElCorreoNoSaleSinTls() {
        def recibido = [].asSynchronized()
        def smtp = new ServerSocket(0, 5, InetAddress.loopbackAddress)
        Thread.ofVirtual().start {
            try {
                while (true) {
                    Socket s = smtp.accept()
                    def salida = s.outputStream
                    def responder = { String linea -> salida.write("${linea}\r\n".toString().bytes); salida.flush() }
                    responder('220 prueba')
                    s.inputStream.newReader().eachLine { String linea ->
                        recibido << linea
                        responder(linea.startsWith('DATA') ? '354 adelante' : linea.startsWith('QUIT') ? '221 adios' : '250 ok')
                        if (linea == '.') responder('250 ok')
                    }
                }
            } catch (IOException ignored) { }
        }
        def correo = new JavaMailSenderImpl(host: '127.0.0.1', port: smtp.localPort)
        correo.javaMailProperties.putAll(['mail.smtp.timeout': '3000', 'mail.smtp.connectiontimeout': '3000'])
        guardia('produccion', [:], correo)
        assertEquals('true', correo.javaMailProperties['mail.smtp.ssl.checkserveridentity'])
        def log = (Logger) LoggerFactory.getLogger(RecuperacionClaveServicio)
        def registro = new ListAppender<ILoggingEvent>()
        registro.start()
        log.addAppender(registro)
        try {
            def servicio = new RecuperacionClaveServicio(null, SesionTest.ENCODER, correo, 'https://web.test',
                    'https://app.test', 'no-responder@pjl-credito.test', 30)
            assertFalse(servicio.enviar('ana@correo.example', 'Asunto', 'enlace', '<p>enlace</p>'))
            assertTrue(registro.list.any { it.formattedMessage.startsWith('No se pudo enviar el correo') })
            assertFalse(recibido.any { it.startsWith('MAIL FROM') }, recibido.toString())
        } finally {
            log.detachAppender(registro)
            smtp.close()
        }
    }

    @Test
    void scoringMlRecibeElSecretoEnSuCabecera() {
        String cabecera = null
        def servidor = HttpServer.create(new InetSocketAddress(InetAddress.loopbackAddress, 0), 0)
        servidor.createContext('/v1/pd') { intercambio ->
            cabecera = intercambio.requestHeaders.getFirst('X-PJL-Secreto')
            byte[] cuerpo = '{"pd":0.1}'.bytes
            intercambio.responseHeaders.add('Content-Type', 'application/json')
            intercambio.sendResponseHeaders(200, cuerpo.length)
            intercambio.responseBody.withCloseable { it.write(cuerpo) }
        }
        servidor.start()
        try {
            assertNotNull(new ScoringMlCliente("http://127.0.0.1:${servidor.address.port}", 'secreto-de-prueba').pd([monto: 1]))
            assertEquals('secreto-de-prueba', cabecera)
        } finally {
            servidor.stop(0)
        }
    }

    @Test
    void enProduccionSinAntivirusNoArrancaSalvoRenunciaExplicita() {
        def entorno = { String nombre -> new Entorno(new MockEnvironment().withProperty('pjl.entorno', nombre)) }
        def e = assertThrows(IllegalStateException) { new ClamAv('', 3310, 500, entorno('produccion'), false) }
        assertTrue(e.message.contains('PJL_ANTIVIRUS_OPCIONAL'), e.message)
        assertNotNull(new ClamAv('', 3310, 500, entorno('produccion'), true))
        assertNotNull(new ClamAv('127.0.0.1', 3310, 500, entorno('produccion'), false))
        assertNotNull(new ClamAv('', 3310, 500, entorno('uat'), false))
    }
}
