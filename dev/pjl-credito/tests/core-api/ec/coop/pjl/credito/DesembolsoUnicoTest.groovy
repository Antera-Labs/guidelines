package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.AvisoServicio
import ec.coop.pjl.credito.control.DesembolsoServicio
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.OperacionCoreServicio
import ec.coop.pjl.credito.control.Programador
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.annotation.Transactional

import java.sql.SQLException
import java.time.LocalDateTime
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * CU-5.3: el dinero de un desembolso se acredita una sola vez, responda el core como responda. El core es un servidor HTTP
 * real que descarta claves repetidas, como el simulador; Oracle es un doble que deshace lo escrito si la transacción falla.
 */
class DesembolsoUnicoTest {

    static final Long ID = 191L
    static final String CUENTA = '4072944452'

    class BdFalsa extends Bd {
        final OperacionesCoreFalsas operaciones = new OperacionesCoreFalsas()
        String estado = 'APROBADA'
        List<Map> creditos = []
        List<String> auditoria = []
        BigDecimal neto = 2000.00G
        BigDecimal tasa = 0.005G
        List<List> avisos = []
        boolean avisoCaido = false
        boolean fallarAlConfirmarRegistro = false

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (OperacionesCoreFalsas.es(sql)) return operaciones.lista(sql, p)
            if (sql.contains('FROM dual')) return [[ahora: LocalDateTime.now()]]
            if (sql.contains('FROM tb_condicion_credito')) return [[montoAprobado: 2000.00G]]
            sql.contains('solicitud') ? [[idSolicitud: ID, idSocio: 7L, idProducto: 1L, estado: estado, tipoOperacion: 'NUEVA']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (OperacionesCoreFalsas.es(sql)) return operaciones.ejecutar(sql, p)
            if (sql.contains('INTO int_aviso')) {
                assertTrue(tm.abierta(), 'el aviso se guarda con el resultado, en la misma transacción')
                if (avisoCaido) throw new IllegalStateException('No se pudo guardar el aviso')
                if (!avisos.any { it[0] == p.r && it[1] == p.f }) avisos = avisos + [[p.r, p.f, p.m]]
            }
            if (sql.contains("SET estado = 'ACREDITANDO'")) estado = 'ACREDITANDO'
            if (sql.contains("SET estado = 'APROBADA'") && estado == 'ACREDITANDO') estado = 'APROBADA'
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'int_operacion_core') operaciones.insertar(fila)
            if (tabla == 'tb_auditoria') auditoria << (fila.accion as String)
            1L
        }

        @Override
        Map<Integer, Object> llamarNombrado(String procedimiento, Map<String, Object> entrada, Map<String, Integer> salidas = [:]) {
            if (procedimiento == 'pkg_credito.calcular_neto') return [(0): neto, (1): tasa]
            assert procedimiento == 'pkg_credito.desembolsar'
            if (entrada.p_neto_operacion != neto) {
                throw new DataIntegrityViolationException('desembolso', new SQLException('ORA-20010: El neto no coincide.', '72000', 20010))
            }
            creditos << [id: creditos.size() + 1L, monto: neto, cuenta: entrada.p_cuenta]
            estado = 'DESEMBOLSADA'
            if (fallarAlConfirmarRegistro) { fallarAlConfirmarRegistro = false; tm.fallaAlConfirmar = true }
            [(0): creditos.size() as Long]
        }
    }

    final BdFalsa bd = new BdFalsa()
    final OperacionesCoreFalsas.Transacciones tm = new OperacionesCoreFalsas.Transacciones(
            { [bd.estado, bd.creditos.collect(), bd.auditoria.collect(), bd.operaciones.filas, bd.avisos] },
            { List f -> bd.estado = f[0]; bd.creditos = f[1]; bd.auditoria = f[2]; bd.operaciones.filas = f[3]; bd.avisos = f[4] })

    // -------------------------------------------------------------- core
    final ExecutorService hilos = Executors.newCachedThreadPool()
    final Map<String, Map> operadas = Collections.synchronizedMap([:])
    final List<String> claves = new CopyOnWriteArrayList<>()
    final List<Map> pedidos = new CopyOnWriteArrayList<>()
    volatile BigDecimal saldo = 0.0G
    volatile String modo = 'NORMAL'
    volatile CountDownLatch retener
    final CountDownLatch llego = new CountDownLatch(1)
    int esperaCoreMs = 2000
    HttpServer servidor
    CoreBancarioCliente core
    OperacionCoreServicio operaciones
    DesembolsoServicio servicio
    int comprobadas = 0
    Closure comprobar = { Map s -> comprobadas++ }

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext("/cuentas/${CUENTA}/acreditaciones") { HttpExchange ex -> acreditar(ex) }
        servidor.executor = hilos
        servidor.start()
        armar(servidor.address.port)
    }

    private void armar(int puerto) {
        core = new CoreBancarioCliente("http://127.0.0.1:${puerto}", new PoliticaIntegracion(1000, esperaCoreMs, 0, 0, 0, 60000)) {
            @Override
            Map socio(String cedula) {
                assertFalse(tm.abierta(), 'el core no se consulta con una transacción abierta')
                [cuentas: [[tipo: 'AHORRO_VISTA', numero: CUENTA, estado: 'ACTIVA']]]
            }

            @Override
            Map acreditar(String cuenta, BigDecimal monto, String referencia) {
                assertFalse(tm.abierta(), 'el core no se llama con una transacción abierta')
                super.acreditar(cuenta, monto, referencia)
            }
        }
        operaciones = OperacionesCoreFalsas.servicio(bd, tm)
        def evaluaciones = new EvaluacionServicio(null, null, null, null, null, null, null, null, null, null, new Entorno(new MockEnvironment()))
        def socios = new SocioRepositorio(bd) {
            @Override
            Map porId(Long id) { [cedula: '1104680132'] }
        }
        servicio = new DesembolsoServicio(bd, new SolicitudRepositorio(bd), socios, evaluaciones, core, operaciones)
        servicio.avisos = new AvisoServicio(bd)
    }

    @AfterEach
    void detener() {
        retener?.countDown()
        servidor.stop(0)
        hilos.shutdownNow()
    }

    private void conEsperaLarga() {
        esperaCoreMs = 5000
        armar(servidor.address.port)
    }

    private void acreditar(HttpExchange ex) {
        String clave = ex.requestHeaders.getFirst('Idempotency-Key')
        Map cuerpo = new JsonSlurper().parse(ex.requestBody) as Map
        claves << clave
        pedidos << cuerpo
        llego.countDown()
        String respuesta = null
        int codigo = 200
        switch (modo) {
            case 'RECHAZO': codigo = 422; respuesta = '{"detail":"La cuenta está bloqueada."}'; break
            case 'VACIA': codigo = 204; break
            case 'REDIRIGIDA': codigo = 302; ex.responseHeaders.add('Location', '/ingreso'); break
            case 'OTRA_CUENTA': respuesta = '{"cuenta":"999999999","comprobante":"CB-X"}'; break
            default:
                synchronized (operadas) {
                    if (!operadas[clave]) {
                        saldo += cuerpo.monto as BigDecimal
                        operadas[clave] = [cuenta: CUENTA, monto: cuerpo.monto, referencia: cuerpo.referencia, comprobante: "CB-${operadas.size() + 1}".toString()]
                    }
                }
                respuesta = JsonOutput.toJson(operadas[clave])
                if (modo == 'LENTA') Thread.sleep(2600)
                retener?.await(5, TimeUnit.SECONDS)
        }
        byte[] b = (respuesta ?: '').getBytes('UTF-8')
        try {
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(codigo, b.length ?: -1)
            if (b.length) ex.responseBody.write(b)
        } catch (IOException ignored) {
            // el cliente ya no esperaba la respuesta
        } finally {
            ex.close()
        }
    }

    // -------------------------------------------------------------- pruebas
    @Test
    void lasCondicionesSeCompruebanEnLaTransaccionQuePideElDineroYNoAlRetomarlo() {
        def impedido = { Map s ->
            assertTrue(tm.abierta(), 'se comprueba con la solicitud bloqueada')
            assertEquals('APROBADA', s.estado)
            throw ErrorNegocio.conflicto('Falta un documento.')
        }
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.desembolsar(ID, impedido) }.estado.value())
        assertEquals(['APROBADA', [], []], [bd.estado, claves, bd.operaciones.filas])
        modo = 'VACIA'
        assertThrows(ErrorIntegracion) { servicio.desembolsar(ID, comprobar) }
        assertEquals(['ACREDITANDO', 1], [bd.estado, comprobadas])
        modo = 'NORMAL'
        servicio.desembolsar(ID, impedido)
        assertEquals('DESEMBOLSADA', bd.estado)
    }

    @Test
    void unDesembolsoNormalAcreditaRegistraYConfirma() {
        Map r = servicio.desembolsar(ID, comprobar)
        assertEquals([1L, 'OP-00000001', 'CB-1', 2000.00G], [r.idCredito, r.numeroOperacion, r.comprobante, r.montoAcreditado])
        assertEquals(['DESEMBOLSADA', 'CONFIRMADA', 'CB-1'], [bd.estado, bd.operaciones.unica().estado, bd.operaciones.unica().comprobante])
        assertEquals([409, 1], [assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }.estado.value(), claves.size()])
    }

    @Test
    void siElCoreAcreditaPeroTardaTresIntentosAcreditanUnaSolaVez() {
        modo = 'LENTA'
        2.times {
            assertThrows(ErrorIntegracion) { servicio.desembolsar(ID, comprobar) }
            assertEquals(['ACREDITANDO', 'POR_CONFIRMAR', []], [bd.estado, bd.operaciones.unica().estado, bd.creditos])
        }
        modo = 'NORMAL'
        Map r = servicio.desembolsar(ID, comprobar)
        assertEquals(2000.00G, saldo)
        assertEquals(['ACR-SOL-191'] * 3, claves)
        assertEquals([[monto: 2000.00G, referencia: 'SOL-191']] * 3, pedidos)
        assertEquals([1, 'DESEMBOLSADA', 'CB-1'], [bd.creditos.size(), bd.estado, r.comprobante])
        assertEquals([3, 'CONFIRMADA'], [bd.operaciones.unica().intentos, bd.operaciones.unica().estado])
    }

    @Test
    void sinConfirmacionValidaNoSeRegistraElCredito() {
        ['VACIA', 'REDIRIGIDA', 'OTRA_CUENTA'].each { String m ->
            modo = m
            assertThrows(ErrorIntegracion, { servicio.desembolsar(ID, comprobar) }, m)
            assertEquals([[], 'ACREDITANDO', 'POR_CONFIRMAR'], [bd.creditos, bd.estado, bd.operaciones.unica().estado], m)
        }
    }

    @Test
    void siElCoreRechazaLaSolicitudVuelveAAprobadaYSePuedeRepetirConLaMismaClave() {
        modo = 'RECHAZO'
        def e = assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }
        assertEquals([422, 'La cuenta está bloqueada.'], [e.estado.value(), e.message])
        assertEquals(['APROBADA', 'RECHAZADA', 'La cuenta está bloqueada.', []],
                [bd.estado, bd.operaciones.unica().estado, bd.operaciones.unica().ultimoError, bd.creditos])
        modo = 'NORMAL'
        bd.neto = 1990.00G                      // otro día: el neto se vuelve a calcular porque no se movió dinero
        bd.tasa = 0.01G
        assertEquals(1990.00G, servicio.desembolsar(ID, comprobar).montoAcreditado)
        assertEquals([['ACR-SOL-191'] * 2, 1990.00G, 2, 0.01G],
                [claves, saldo, bd.operaciones.unica().intentos, bd.operaciones.unica().tasaDesgravamen], 'la tasa es la del neto pedido')
        assertEquals(['OPERACION_CORE_PEDIDA', 'OPERACION_CORE_RECHAZADA', 'OPERACION_CORE_PEDIDA', 'OPERACION_CORE_CONFIRMADA'],
                bd.auditoria.findAll { it.startsWith('OPERACION_CORE') }, 'el rechazo queda en la auditoría aunque se reabra')
    }

    /** El core puede haber acreditado en el intento sin respuesta: un rechazo posterior no permite desistir ni cambiar el monto. */
    @Test
    void unRechazoDespuesDeUnIntentoSinRespuestaNoLiberaLaSolicitud() {
        modo = 'LENTA'
        assertThrows(ErrorIntegracion) { servicio.desembolsar(ID, comprobar) }
        modo = 'RECHAZO'
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }.estado.value())
        assertEquals(['ACREDITANDO', 'POR_CONFIRMAR'], [bd.estado, bd.operaciones.unica().estado])
    }

    @Test
    void siElRegistroFallaDespuesDeAcreditarElReintentoLoTerminaSinVolverAlCore() {
        def original = bd.neto
        conEsperaLarga()
        retener = new CountDownLatch(1)
        def primero = hilos.submit({ servicio.desembolsar(ID, comprobar) } as Callable)
        assertTrue(llego.await(5, TimeUnit.SECONDS))
        bd.neto = 1.00G                         // el registro no cuadra con lo acreditado: PKG_CREDITO lo rechaza
        retener.countDown()
        def e = assertThrows(ExecutionException) { primero.get(5, TimeUnit.SECONDS) }.cause as ErrorNegocio
        assertEquals([409, 'PENDIENTE_REGISTRO'], [e.estado.value(), e.codigo], 'el dinero ya se movió: no es un rechazo')
        assertEquals([[], 'ACREDITANDO', 'POR_CONFIRMAR', 'CB-1'],
                [bd.creditos, bd.estado, bd.operaciones.unica().estado, bd.operaciones.unica().comprobante])
        bd.neto = original
        assertEquals('CB-1', servicio.desembolsar(ID, comprobar).comprobante)
        assertEquals([1, 2000.00G, 1], [claves.size(), saldo, bd.creditos.size()])
    }

    @Test
    void deDosPeticionesSimultaneasSoloUnaLlamaAlCore() {
        conEsperaLarga()
        retener = new CountDownLatch(1)
        def primera = hilos.submit({ servicio.desembolsar(ID, comprobar) } as Callable<Map>)
        assertTrue(llego.await(5, TimeUnit.SECONDS))
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }.estado.value())
        retener.countDown()
        assertEquals('CB-1', primera.get(5, TimeUnit.SECONDS).comprobante)
        assertEquals([1, 2000.00G, 1], [claves.size(), saldo, bd.creditos.size()])
    }

    @Test
    void siLaReplicaSeCaeEsperandoLaOperacionSeRetomaAlVencer() {
        bd.estado = 'ACREDITANDO'
        def fila = { LocalDateTime cuando ->
            [idOperacion: 1L, claveIdempotencia: 'ACR-SOL-191', tipo: 'ACREDITACION', idSolicitud: ID, cuenta: CUENTA, monto: 2000.00G, intentos: 1,
             estado: 'ABIERTA', comprobante: null, creada: cuando, actualizada: cuando]
        }
        bd.operaciones.filas = [fila(LocalDateTime.now())]
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }.estado.value())
        bd.operaciones.filas = [fila(LocalDateTime.now().minusMinutes(5))]
        assertEquals('CB-1', servicio.desembolsar(ID, comprobar).comprobante)
        assertEquals(['ACR-SOL-191'], claves)
    }

    @Test
    void sinLaOperacionRegistradaNoSePideOtraAcreditacion() {
        bd.estado = 'ACREDITANDO'
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }.estado.value())
        assertEquals([[], 'ACREDITANDO'], [claves, bd.estado])
    }

    /** El dinero ya se movió: un comprobante que no cabe en la operación no se rechaza y queda entero en la auditoría. */
    @Test
    void unComprobanteLargoQuedaEnteroEnLaAuditoria() {
        String largo = 'CB-' + '7' * 80
        def c = new OperacionesCoreFalsas.BdConAuditoria(bd)
        def op = OperacionesCoreFalsas.servicio(c, tm)
        Map intento = op.enTransaccion { op.abrir('ACR-SOL-9', 'ACREDITACION', [id_solicitud: 9L], CUENTA, 1.00G, LocalDateTime.now()) }
        assertEquals(largo.take(60), op.pedir(intento, { [comprobante: largo] }))
        assertTrue(c.detalles.any { it.contains(largo) }, c.detalles.toString())
    }

    @Test
    void elAvisoDelDesembolsoSeGuardaConElCreditoOSeDeshaceConEl() {
        bd.avisoCaido = true
        def e = assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) }
        assertEquals('PENDIENTE_REGISTRO', e.codigo)
        assertEquals([[], [], 'ACREDITANDO'], [bd.creditos, bd.avisos, bd.estado], 'sin aviso no queda el crédito a medias')
        bd.avisoCaido = false
        servicio.desembolsar(ID, comprobar)
        assertEquals([[['REALIZADO', 'SOL-191', 2000.00G]], 1, 1], [bd.avisos, bd.creditos.size(), claves.size()])
    }

    @Test
    void siElRegistroSeRevierteNoQuedaAviso() {
        conEsperaLarga()
        retener = new CountDownLatch(1)
        def primero = hilos.submit({ servicio.desembolsar(ID, comprobar) } as Callable)
        assertTrue(llego.await(5, TimeUnit.SECONDS))
        bd.fallarAlConfirmarRegistro = true
        retener.countDown()
        def e = assertThrows(ExecutionException) { primero.get(5, TimeUnit.SECONDS) }.cause as ErrorNegocio
        assertEquals('PENDIENTE_REGISTRO', e.codigo)
        assertEquals([[], []], [bd.creditos, bd.avisos])
    }

    @Test
    void elRechazoDelCoreAvisaUnaVezPorIntento() {
        modo = 'RECHAZO'
        2.times { assertThrows(ErrorNegocio) { servicio.desembolsar(ID, comprobar) } }
        assertEquals([['RECHAZADO', 'SOL-191-1', 2000.00G], ['RECHAZADO', 'SOL-191-2', 2000.00G]], bd.avisos)
    }

    @Test
    void unNetoCeroNoLlamaAlCore() {
        bd.neto = 0.0G
        Map r = servicio.desembolsar(ID, comprobar)
        assertEquals([0.0G, null, 'DESEMBOLSADA'], [r.montoAcreditado, r.comprobante, bd.estado])
        assertEquals([[], []], [claves, bd.operaciones.filas])
        assertEquals([['REALIZADO', 'SOL-191', null]], bd.avisos)
    }

    @Test
    void siLaPeticionNoSalioNadaQuedaPendiente() {
        servidor.stop(0)
        assertThrows(ErrorIntegracion) { servicio.desembolsar(ID, comprobar) }
        assertEquals(['APROBADA', 'RECHAZADA'], [bd.estado, bd.operaciones.unica().estado])
    }

    @Test
    void elDesembolsoNoAbreUnaTransaccionQueRetengaLaConexion() {
        [SolicitudServicio, DesembolsoServicio].each { Class c ->
            assertFalse(c.methods.any { it.name == 'desembolsar' && it.isAnnotationPresent(Transactional) } || c.isAnnotationPresent(Transactional), c.simpleName)
        }
    }

    /** Conciliar es mostrar lo abierto: el programador lo cuenta en la métrica y no llama al core. */
    @Test
    void loQueQuedaAbiertoSeVeEnLaMetricaYNoSeReintentaSolo() {
        def registro = new SimpleMeterRegistry()
        operaciones.registro = registro
        def abiertas = { String tipo -> registro.get('pjl_operaciones_core_abiertas').tag('tipo', tipo).gauge().value() }
        modo = 'LENTA'
        assertThrows(ErrorIntegracion) { servicio.desembolsar(ID, comprobar) }
        def programador = new Programador(null, null, null, null)
        programador.operaciones = operaciones
        programador.revisarOperacionesCore()
        assertEquals(0d, abiertas('ACREDITACION'), 'recién pedida')
        bd.operaciones.filas = bd.operaciones.filas.collect { it + [creada: LocalDateTime.now().minusMinutes(6)] }
        programador.revisarOperacionesCore()
        assertEquals([1d, 0d], [abiertas('ACREDITACION'), abiertas('DEBITO')])
        assertEquals(1, claves.size())
        modo = 'NORMAL'
        servicio.desembolsar(ID, comprobar)
        programador.revisarOperacionesCore()
        assertEquals(0d, abiertas('ACREDITACION'))
    }
}
