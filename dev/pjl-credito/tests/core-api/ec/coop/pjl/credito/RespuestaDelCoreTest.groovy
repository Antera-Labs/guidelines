package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertThrows

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.Interruptor
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Una operación de dinero solo vale si el core la confirma: 200 o 201 con cuerpo, de la misma cuenta y, si los informa,
 * con el mismo monto y referencia. Y el interruptor se recupera solo, sea cual sea la falla de la llamada de prueba.
 */
class RespuestaDelCoreTest {

    static final String CUENTA = '4072944452'
    static final String BUENA = '{"cuenta":"4072944452","referencia":"SOL-7","monto":2000.0,"comprobante":"CB-1","saldo":10}'

    final ExecutorService hilos = Executors.newCachedThreadPool()
    final AtomicInteger llamadas = new AtomicInteger()
    final AtomicInteger redirigidas = new AtomicInteger()
    HttpServer servidor
    volatile Closure respuesta = { HttpExchange ex -> responder(ex, 200, BUENA) }

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext('/') { ex -> llamadas.incrementAndGet(); respuesta.call(ex) }
        servidor.createContext('/ingreso') { ex -> redirigidas.incrementAndGet(); responder(ex, 200, BUENA) }
        servidor.executor = hilos
        servidor.start()
    }

    @AfterEach
    void detener() {
        servidor.stop(0)
        hilos.shutdownNow()
    }

    private static void responder(HttpExchange ex, int codigo, String cuerpo, String tipo = 'application/json') {
        byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8)
        ex.responseHeaders.add('Content-Type', tipo)
        ex.sendResponseHeaders(codigo, b.length ?: -1)
        ex.responseBody.withCloseable { if (b.length) it.write(b) }
    }

    private CoreBancarioCliente core(int fallas = 0, long aperturaMs = 200, int lecturaMs = 2000) {
        new CoreBancarioCliente("http://127.0.0.1:${servidor.address.port}", new PoliticaIntegracion(1000, lecturaMs, 0, 0, fallas, aperturaMs))
    }

    @Test
    void sinConfirmacionValidaDelCoreNoHayOperacion() {
        Map<String, Closure> casos = [
            '204'              : { HttpExchange ex -> ex.sendResponseHeaders(204, -1); ex.close() },
            '200 sin cuerpo'   : { HttpExchange ex -> responder(ex, 200, '') },
            '202'              : { HttpExchange ex -> responder(ex, 202, BUENA) },
            '302'              : { HttpExchange ex -> ex.responseHeaders.add('Location', '/ingreso'); ex.sendResponseHeaders(302, -1); ex.close() },
            'HTML'             : { HttpExchange ex -> responder(ex, 200, '<html>Mantenimiento</html>', 'text/html') },
            'JSON roto'        : { HttpExchange ex -> responder(ex, 200, '{"cuenta":') },
            'otra cuenta'      : { HttpExchange ex -> responder(ex, 200, BUENA.replace(CUENTA, '999999999')) },
            'otra referencia'  : { HttpExchange ex -> responder(ex, 200, BUENA.replace('SOL-7', 'SOL-8')) },
            'otro monto'       : { HttpExchange ex -> responder(ex, 200, BUENA.replace('2000.0', '200.0')) },
            'sin comprobante'  : { HttpExchange ex -> responder(ex, 200, BUENA.replace('"CB-1"', '" "')) },
            '422 que no es JSON': { HttpExchange ex -> responder(ex, 422, '<html>Bloqueado</html>', 'text/html') },
        ]
        casos.each { String nombre, Closure r ->
            respuesta = r
            assertThrows(ErrorIntegracion, { core().acreditar(CUENTA, 2000.00G, 'SOL-7') }, "acreditar: ${nombre}")
            assertThrows(ErrorIntegracion, { core().debitar(CUENTA, 2000.00G, 'SOL-7') }, "debitar: ${nombre}")
        }
        assertEquals(casos.size() * 2, llamadas.get(), 'cada operación se pide una sola vez')
        assertEquals(0, redirigidas.get(), 'una operación de dinero no sigue redirecciones')
    }

    @Test
    void unaConfirmacionCompletaValeYElMontoYLaReferenciaSonOpcionales() {
        assertEquals('CB-1', core().acreditar(CUENTA, 2000.00G, 'SOL-7').comprobante)
        respuesta = { HttpExchange ex -> responder(ex, 201, '{"cuenta":"4072944452","comprobante":"CB-2"}') }
        assertEquals('CB-2', core().debitar(CUENTA, 2000.00G, 'SOL-7').comprobante)
    }

    @Test
    void unRechazoDelCoreSigueSiendoUnRechazo() {
        respuesta = { HttpExchange ex -> responder(ex, 422, '{"detail":"Cuenta inactiva."}') }
        assertEquals('Cuenta inactiva.', assertThrows(ErrorNegocio) { core().acreditar(CUENTA, 1.00G, 'SOL-7') }.message)
    }

    /** El motivo llega al cliente: sin números de cuenta ni cédula, y sin el texto técnico de la excepción. */
    @Test
    void elMotivoDelRechazoNoExponeDatosNiTextoTecnico() {
        respuesta = { HttpExchange ex -> responder(ex, 422, '{"detail":"La cuenta 4072944452 está inactiva."}') }
        assertEquals('La cuenta 40******52 está inactiva.', assertThrows(ErrorNegocio) { core().debitar(CUENTA, 1.00G, 'SOL-7') }.message)
        ['{"codigo":"X-4072944452"}', '{"detail":" "}'].each { String cuerpo ->
            respuesta = { HttpExchange ex -> responder(ex, 422, cuerpo) }
            assertEquals('El sistema no aceptó la operación.', assertThrows(ErrorNegocio) { core().debitar(CUENTA, 1.00G, 'SOL-7') }.message)
        }
    }

    /** La llamada de prueba puede recibir cualquier cosa: si falla, se vuelve a probar pasada la espera, sin reiniciar. */
    @Test
    void elInterruptorSeRecuperaAunqueLaPruebaRecibaUnaRespuestaInesperada() {
        Map<String, Closure> pruebas = [
            HTML      : { HttpExchange ex -> responder(ex, 200, '<html>Mantenimiento</html>', 'text/html') },
            'JSON roto': { HttpExchange ex -> responder(ex, 200, '{"cuentas":[') },
            '422 HTML': { HttpExchange ex -> responder(ex, 422, '<html/>', 'text/html') },
        ]
        pruebas.each { String nombre, Closure prueba ->
            def core = core(1)
            respuesta = { HttpExchange ex -> responder(ex, 503, '{}') }
            assertThrows(ErrorIntegracion) { core.socio('1104680132') }
            assertEquals(Interruptor.Estado.ABIERTO, core.interruptor.estado, nombre)
            Thread.sleep(250)
            respuesta = prueba
            assertThrows(ErrorIntegracion, { core.socio('1104680132') }, nombre)
            assertEquals(Interruptor.Estado.ABIERTO, core.interruptor.estado, "${nombre}: la prueba fallida lo mantiene abierto")
            Thread.sleep(250)
            respuesta = { HttpExchange ex -> responder(ex, 200, '{"cedula":"1104680132","estado":"ACTIVO","antiguedadMeses":3,"cuentas":[],"historial":{"creditosAnteriores":0,"creditosCancelados":0,"maxDiasMoraHistorico":0}}') }
            assertEquals('ACTIVO', core.socio('1104680132').estado, nombre)
            assertEquals(Interruptor.Estado.CERRADO, core.interruptor.estado, nombre)
        }
    }

    @Test
    void unaExcepcionQueNadieEsperaTampocoRetieneLaPrueba() {
        def core = core(1)
        respuesta = { HttpExchange ex -> responder(ex, 503, '{}') }
        assertThrows(ErrorIntegracion) { core.socio('1104680132') }
        Thread.sleep(250)
        assertThrows(StackOverflowError) { core.llamar { throw new StackOverflowError() } }
        assertEquals('ok', core.llamar { 'ok' })
    }

    /** Un sistema que corta a medio cuerpo o devuelve HTML cuenta como falla: el interruptor se abre y la métrica lo muestra. */
    @Test
    void unaRespuestaIlegibleCuentaComoFallaYSeVeEnLaMetrica() {
        def registro = new SimpleMeterRegistry()
        def core = core(2, 60000)
        core.registro = registro
        def abierto = { registro.get('pjl_integracion_interruptor_abierto').tag('sistema', 'el core bancario').gauge().value() }
        assertEquals(0d, abierto())
        respuesta = { HttpExchange ex -> responder(ex, 200, '<html/>', 'text/html') }
        2.times { assertThrows(ErrorIntegracion) { core.acreditar(CUENTA, 2000.00G, 'SOL-7') } }
        assertEquals(Interruptor.Estado.ABIERTO, core.interruptor.estado)
        assertEquals(1d, abierto())
    }
}
