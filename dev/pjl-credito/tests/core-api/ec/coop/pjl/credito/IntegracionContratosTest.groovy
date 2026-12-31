package ec.coop.pjl.credito

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.ContratosIntegracion
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.Interruptor
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.MDC

import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import static org.junit.jupiter.api.Assertions.*

/**
 * Adaptadores de integración (directiva §5): contrato de respuesta, interruptor (circuit breaker), clave de
 * idempotencia y correlación en las cabeceras, y enmascaramiento de identificadores. Contra un servidor HTTP real
 * en el puerto local. Además, los datos de los simuladores UAT cumplen los mismos contratos.
 */
class IntegracionContratosTest {

    HttpServer servidor
    String base
    AtomicInteger llamadasCaido = new AtomicInteger()
    Map<String, String> cabeceras = new ConcurrentHashMap<>()
    volatile boolean centralRecuperada

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext('/1104680132/buro') { ex -> responder(ex, 200, '{"score":"alto","deudaVencida":0}') }   // fuera de contrato
        servidor.createContext('/1104680132/listas') { ex -> responder(ex, 200, '{"uafe":"SATISFACTORIO","ofac":"SATISFACTORIO","onu":"SATISFACTORIO"}') }
        servidor.createContext('/1104680132/central-riesgos') { ex ->
            llamadasCaido.incrementAndGet()
            if (centralRecuperada) responder(ex, 200, '{"deudaTotal":0,"deudaVencida":0,"maxDiasMora24m":0}')
            else responder(ex, 503, '{}')
        }
        servidor.createContext('/cuentas/') { ex ->
            cabeceras.idempotencia = ex.requestHeaders.getFirst('Idempotency-Key') ?: ''
            cabeceras.correlacion = ex.requestHeaders.getFirst('X-Correlation-Id') ?: ''
            responder(ex, 200, '{"cuenta":"4072944452","referencia":"OP-00000007","comprobante":"CB-1","saldo":10}')
        }
        servidor.executor = Executors.newCachedThreadPool()
        servidor.start()
        base = "http://127.0.0.1:${servidor.address.port}"
    }

    @AfterEach
    void detener() { servidor.stop(0); MDC.clear() }

    private static void responder(def ex, int codigo, String cuerpo) {
        byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8)
        ex.responseHeaders.add('Content-Type', 'application/json')
        ex.sendResponseHeaders(codigo, b.length)
        ex.responseBody.withCloseable { it.write(b) }
    }

    @Test
    void unaRespuestaFueraDeContratoNoEntraAlProcesoDeCredito() {
        def c = new ServiciosExternosCliente(base, new PoliticaIntegracion(1000, 2000, 0, 0))
        def e = assertThrows(ErrorIntegracion) { c.buro('1104680132') }
        assertTrue(e.message.contains('fuera del contrato buro'), e.message)
        assertTrue(e.message.contains('$.score: se esperaba integer'), e.message)
        assertEquals('SATISFACTORIO', c.listasRestrictivas('1104680132').uafe)     // la que cumple pasa
    }

    @Test
    void elInterruptorSeAbreTrasFallasSeguidasYSeCierraAlRecuperarse() {
        def c = new ServiciosExternosCliente(base, new PoliticaIntegracion(1000, 2000, 0, 0, 2, 300))
        def circuito = c.interruptorDe('/{cedula}/central-riesgos')
        2.times { assertThrows(ErrorIntegracion) { c.centralRiesgos('1104680132') } }
        assertEquals(Interruptor.Estado.ABIERTO, circuito.estado)
        def abierto = assertThrows(ErrorIntegracion) { c.centralRiesgos('1104680132') }
        assertTrue(abierto.message.startsWith('Interruptor abierto'), abierto.message)
        assertEquals(2, llamadasCaido.get(), 'abierto, no se llama al sistema caído')
        Thread.sleep(350)
        centralRecuperada = true
        assertEquals(Interruptor.Estado.SEMIABIERTO, circuito.estado)
        assertEquals(0, c.centralRiesgos('1104680132').deudaTotal)              // llamada de prueba
        assertEquals(Interruptor.Estado.CERRADO, circuito.estado)
        assertEquals(3, llamadasCaido.get())
    }

    @Test
    void enSemiabiertoUnaFallaVuelveAAbrirYSoloPasaUnaPrueba() {
        long[] ahora = [0L] as long[]
        def i = new Interruptor(3, 1000, { ahora[0] })
        3.times { i.falla() }
        assertFalse(i.permite())
        ahora[0] = 1000
        assertTrue(i.permite())          // prueba
        assertFalse(i.permite())         // solo una a la vez
        assertTrue(i.falla(), 'la prueba fallida reabre')
        assertEquals(Interruptor.Estado.ABIERTO, i.estado)
        assertTrue(new Interruptor(0, 1000).permite(), 'umbral 0 = desactivado')
    }

    @Test
    void laAcreditacionLlevaClaveDeIdempotenciaYCorrelacionSinReintentarse() {
        MDC.put('correlacion', 'corr-e2e-123')
        def core = new CoreBancarioCliente(base, new PoliticaIntegracion(1000, 2000, 2, 0))
        Map r = core.acreditar('4072944452', 10.0G, 'OP-00000007')
        assertEquals('CB-1', r.comprobante)
        assertEquals('ACR-OP-00000007', cabeceras.idempotencia)
        assertEquals('corr-e2e-123', cabeceras.correlacion)
    }

    @Test
    void lasCedulasYCuentasSeEnmascaranEnLaAuditoria() {
        assertEquals('/socios/11******32 · cuenta 40******52', AuditoriaIntegracion.enmascarar('/socios/1104680132 · cuenta 4072944452'))
        assertEquals('HTTP 503', AuditoriaIntegracion.enmascarar('HTTP 503'))
    }

    @Test
    void elBuroPuedeResponderSinScoreCuandoNoTieneHistorial() {
        Map r = [score: null, deudaVencida: 0, maxDiasMora24m: 0, demandaJudicial: false]
        assertTrue(ContratosIntegracion.validar('buro', r).empty)
        assertFalse(ContratosIntegracion.validar('buro', r.findAll { it.key != 'score' }).empty, 'omitir el campo no equivale a «sin historial»')
    }

    /** Un 404 es «el buró no conoce al socio»; un 503 es una falla y nunca se confunde con la falta de historial. */
    @Test
    void unErrorTecnicoDelBuroNoEsFaltaDeHistorial() {
        servidor.createContext('/1100000001/buro') { ex -> responder(ex, 404, '{}') }
        servidor.createContext('/1100000002/buro') { ex -> responder(ex, 503, '{}') }
        def c = new ServiciosExternosCliente(base, new PoliticaIntegracion(1000, 2000, 0, 0))
        assertNull(c.buro('1100000001'))
        assertThrows(ErrorIntegracion) { c.buro('1100000002') }
    }

    /** Contrato ↔ simulador: los 60 socios del core y todos los registros externos de UAT cumplen los contratos. */
    @Test
    void losDatosDelSimuladorUatCumplenLosContratos() {
        def leer = { String r -> new JsonSlurper().parse(getClass().classLoader.getResourceAsStream("simulador/${r}"), 'UTF-8') as Map }
        Map core = leer('core-bancario.json'), ext = leer('externos.json')
        List<String> errores = []
        core.each { String ced, Map s ->
            Map conSaldos = s + [cuentas: (s.cuentas as List<Map>).collect { it + [saldo: it.saldo ?: 0] }]
            errores += ContratosIntegracion.validar('core-socio', conSaldos).collect { "${ced} core: ${it}" }
        }
        ext.each { String ced, Map x ->
            errores += ContratosIntegracion.validar('registro-civil', x.registroCivil).collect { "${ced} rc: ${it}" }
            errores += ContratosIntegracion.validar('listas-plaft', x.listas).collect { "${ced} listas: ${it}" }
            errores += ContratosIntegracion.validar('buro', x.buro).collect { "${ced} buro: ${it}" }
            Map b = x.buro as Map
            errores += ContratosIntegracion.validar('central-riesgos', [operacionesActivas: b.operacionesActivas, deudaTotal: b.deudaTotal,
                    deudaVencida: b.deudaVencida, cuotaMensual: b.cuotaMensual, peorCalificacion: b.peorCalificacion,
                    maxDiasMora24m: b.maxDiasMora24m, demandaJudicial: b.demandaJudicial]).collect { "${ced} sb: ${it}" }
        }
        assertEquals(60, core.size())
        assertTrue(errores.isEmpty(), errores.take(10).join('\n'))
        assertEquals(ContratosIntegracion.NOMBRES.size(), ContratosIntegracion.NOMBRES.count { ContratosIntegracion.esquema(it).title })
    }
}
