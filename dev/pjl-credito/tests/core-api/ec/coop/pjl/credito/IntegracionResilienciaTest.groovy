package ec.coop.pjl.credito

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.Interruptor
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import static org.junit.jupiter.api.Assertions.*

/**
 * Adaptadores de integración contra un servidor HTTP real en el puerto local (no un mock del cliente):
 * reintento de consultas idempotentes, ningún reintento en operaciones que cambian estado, tiempo límite
 * y traducción de errores (SAD §8; directiva §7).
 */
class IntegracionResilienciaTest {

    HttpServer servidor
    ExecutorService hilos = Executors.newCachedThreadPool()
    String base
    AtomicInteger llamadasBuro = new AtomicInteger()
    AtomicInteger llamadasAcreditar = new AtomicInteger()
    AtomicInteger llamadasLento = new AtomicInteger()

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        // Buró: falla dos veces con 503 y luego responde
        servidor.createContext('/1104680132/buro') { ex ->
            int n = llamadasBuro.incrementAndGet()
            responder(ex, n <= 2 ? 503 : 200, n <= 2 ? '{"error":"no disponible"}' : '{"score":812,"deudaVencida":0,"maxDiasMora24m":0,"demandaJudicial":false}')
        }
        // Registro Civil: 400 (error del cliente) no se reintenta
        servidor.createContext('/1104680132/registro-civil') { ex -> responder(ex, 400, '{"error":"cedula"}') }
        // Central de riesgos: tarda más que el tiempo de lectura
        servidor.createContext('/1104680132/central-riesgos') { ex ->
            llamadasLento.incrementAndGet()
            Thread.sleep(1500)
            responder(ex, 200, '{}')
        }
        // Core: rechazo de negocio (sin saldo)
        servidor.createContext('/cuentas/sin-saldo/debitos') { ex -> responder(ex, 422, '{"detail":"Saldo insuficiente en la cuenta de ahorros."}') }
        // Core: la acreditación responde 503; no debe repetirse
        servidor.createContext('/cuentas/') { ex ->
            llamadasAcreditar.incrementAndGet()
            responder(ex, 503, '{"error":"core"}')
        }
        servidor.executor = hilos   // concurrente: el reintento no espera detrás de la respuesta lenta
        servidor.start()
        base = "http://127.0.0.1:${servidor.address.port}"
    }

    @AfterEach
    void detener() {
        servidor.stop(0)
        hilos.shutdownNow()
    }

    private static void responder(def ex, int codigo, String cuerpo) {
        byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8)
        ex.responseHeaders.add('Content-Type', 'application/json')
        ex.sendResponseHeaders(codigo, b.length)
        ex.responseBody.withCloseable { it.write(b) }
    }

    private static PoliticaIntegracion politica(int reintentos, int lecturaMs = 3000) {
        new PoliticaIntegracion(1000, lecturaMs, reintentos, 10)
    }

    @Test
    void consultaIdempotenteSeReintentaAnte503YRecupera() {
        def cliente = new ServiciosExternosCliente(base, politica(2))
        assertEquals(812, cliente.buro('1104680132').score)
        assertEquals(3, llamadasBuro.get(), '2 fallas 503 + 1 respuesta correcta')
    }

    @Test
    void sinReintentosLaFallaSubeComoErrorIntegracion() {
        def cliente = new ServiciosExternosCliente(base, politica(0))
        def e = assertThrows(ErrorIntegracion) { cliente.buro('1104680132') }
        assertTrue(e.message.contains('503'), e.message)
        assertEquals(1, llamadasBuro.get())
    }

    @Test
    void operacionQueCambiaEstadoNoSeReintenta() {
        def core = new CoreBancarioCliente(base, politica(3))
        assertThrows(ErrorIntegracion) { core.acreditar('2001001001', 1500.00G, 'SOL-1') }
        assertEquals(1, llamadasAcreditar.get(), 'una acreditación fallida nunca se repite a ciegas')
    }

    @Test
    void unRechazoDelCoreLlegaComo422ConSuMotivoYNoComoCaida() {
        def core = new CoreBancarioCliente(base, new PoliticaIntegracion(1000, 3000, 0, 10, 1, 30000))
        def e = assertThrows(ErrorNegocio) { core.debitar('sin-saldo', 112.00G, 'APP-1') }
        assertEquals([422, 'Saldo insuficiente en la cuenta de ahorros.'], [e.estado.value(), e.message])
        assertEquals(Interruptor.Estado.CERRADO, core.interruptor.estado, 'el core respondió: no cuenta como falla')
    }

    @Test
    void errorDelClienteNoSeReintenta() {
        def cliente = new ServiciosExternosCliente(base, politica(3))
        assertThrows(ErrorIntegracion) { cliente.registroCivil('1104680132') }
    }

    @Test
    void tiempoLimiteDeLecturaCortaYSeReintentaHastaElMaximo() {
        def cliente = new ServiciosExternosCliente(base, politica(1, 300))
        long t0 = System.nanoTime()
        def e = assertThrows(ErrorIntegracion) { cliente.centralRiesgos('1104680132') }
        long ms = (System.nanoTime() - t0).intdiv(1_000_000L)
        assertTrue(e.message.startsWith('Sin respuesta') || e.message.contains('Sin respuesta'), e.message)
        assertEquals(2, llamadasLento.get(), '1 intento + 1 reintento')
        assertTrue(ms < 1500, "no espera la respuesta lenta completa: ${ms} ms")
    }

    @Test
    void laCaidaDelBuroYLaCentralNoImpideValidarLaIdentidad() {
        ['buro', 'central-riesgos'].each { servidor.createContext("/1100000009/${it}") { ex -> responder(ex, 503, '{}') } }
        servidor.createContext('/1100000009/registro-civil') { ex -> responder(ex, 404, '{}') }
        servidor.createContext('/1100000009/listas') { ex -> responder(ex, 404, '{}') }
        def c = new ServiciosExternosCliente(base, new PoliticaIntegracion(1000, 2000, 0, 0, 2, 30000))
        2.times {
            assertThrows(ErrorIntegracion) { c.buro('1100000009') }
            assertThrows(ErrorIntegracion) { c.centralRiesgos('1100000009') }
        }
        assertTrue(assertThrows(ErrorIntegracion) { c.buro('1100000009') }.message.startsWith('Interruptor abierto'))
        assertNull(c.registroCivil('1100000009'))
        assertNull(c.listasRestrictivas('1100000009'))
    }

    @Test
    void politicaRechazaValoresInvalidos() {
        assertThrows(IllegalArgumentException) { new PoliticaIntegracion(0, 1000, 1, 10) }
        assertThrows(IllegalArgumentException) { new PoliticaIntegracion(1000, 1000, 9, 10) }
    }
}
