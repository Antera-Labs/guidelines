package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.AvisoServicio
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.ErrorNoEnviado
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.CannotAcquireLockException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.sql.SQLException
import java.time.LocalDateTime

/**
 * US-39: el pago desde la app se cobra y se registra una sola vez, aunque el socio lo reintente.
 * El core y Oracle son dobles: el core descarta un débito con la misma referencia, como el simulador, y lo escrito en
 * Oracle se deshace si su transacción termina en error (el E2E lo prueba contra Oracle).
 */
class PagoUnicoTest {

    static final String CLAVE = '3f0c2a4e-7b1d-4c58-9a36-0d5e8f7b2c11'
    static final String OTRA = '9b7e61d2-05c4-4f3a-8e90-c1a2b3d4e5f6'

    static class BdFalsa extends Bd {
        List<Map> pagos = []
        final List<String> orden = []
        boolean ocupado
        SQLException rechazo
        SQLException rechazoAlRegistrar
        LocalDateTime ahora = LocalDateTime.now()
        boolean registroCaido
        final OperacionesCoreFalsas operaciones = new OperacionesCoreFalsas()

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('UNION')) {
                return pagos.findAll { it.idCredito == p.id && it.canal == 'MOVIL' }.collect { [referencia: it.referencia, monto: it.monto] } +
                        operaciones.filas.findAll { it.idCredito == p.id && it.tipo == 'DEBITO' }.collect { [referencia: (it.claveIdempotencia as String).substring(4), monto: it.monto] }
            }
            if (OperacionesCoreFalsas.es(sql)) return operaciones.lista(sql, p)
            if (sql.contains('AS ahora')) return [[ahora: ahora]]
            if (sql.contains('FOR UPDATE')) {
                if (ocupado) throw new CannotAcquireLockException('ORA-30006')
                orden << 'bloqueo'
                return [[idCredito: p.id]]
            }
            if (sql.contains('FROM tb_pago')) return pagos.findAll { it.idCredito == p.id && it.referencia == p.referencia }
            if (sql.contains('FROM int_operacion_core')) return []
            sql.contains('FROM v_cartera') ? [[idCredito: p.id, idSocio: 2L, estado: 'VIGENTE']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { OperacionesCoreFalsas.es(sql) ? operaciones.ejecutar(sql, p) : 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'int_operacion_core') operaciones.insertar(fila)
            1L
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            if (rechazo) throw new DataIntegrityViolationException('pago', rechazo)
            if (procedimiento == 'pkg_credito.validar_pago') {
                orden << 'validacion'
                return [:]
            }
            if (rechazoAlRegistrar) throw new DataIntegrityViolationException('pago', rechazoAlRegistrar)
            if (registroCaido) throw new IllegalStateException('Se perdió la conexión con Oracle')
            orden << 'registro'
            pagos << [idPago: pagos.size() + 1L, idCredito: entrada[0], monto: entrada[1], canal: entrada[2], referencia: entrada[3].toString()]
            [(0): pagos.size() as Long]
        }
    }

    static class CoreFalso extends CoreBancarioCliente {
        final BdFalsa bd
        final Map<String, BigDecimal> cobros = [:]
        final List<BigDecimal> reversos = []
        boolean respuestaPerdida
        boolean sinSaldo
        boolean noSalio
        boolean consultaCaida
        Closure<Boolean> enTransaccion = { false }

        CoreFalso(BdFalsa bd) {
            super('http://core.test', new PoliticaIntegracion(1000, 1000, 0, 10))
            this.bd = bd
        }

        @Override
        Map socio(String cedula) {
            assert !enTransaccion(): 'el core no se consulta con una transacción abierta'
            if (consultaCaida) throw new ErrorIntegracion('core', 'Sin respuesta')
            [cuentas: [[tipo: 'AHORRO_VISTA', numero: '2001', estado: 'ACTIVA']]]
        }

        @Override
        Map debitar(String cuenta, BigDecimal monto, String referencia) {
            assert !enTransaccion(): 'el core no se llama con una transacción abierta'
            if (noSalio) throw new ErrorNoEnviado('core', 'Interruptor abierto')
            if (sinSaldo) throw ErrorNegocio.regla('Saldo insuficiente en la cuenta de ahorros.')
            bd.orden << 'debito'
            cobros.putIfAbsent(referencia.toString(), monto)
            if (respuestaPerdida) throw new ErrorIntegracion('core', 'Sin respuesta')
            [comprobante: 'CB-1']
        }

        @Override
        Map acreditar(String cuenta, BigDecimal monto, String referencia) { reversos << monto; [:] }
    }

    final BdFalsa bd = new BdFalsa()
    final CoreFalso core = new CoreFalso(bd)
    final CarteraRepositorio cartera = new CarteraRepositorio(bd)
    final SocioRepositorio socios = new SocioRepositorio(bd) {
        @Override
        Map porId(Long id) { [cedula: '1100000000'] }
    }
    final OperacionesCoreFalsas.Transacciones tm = new OperacionesCoreFalsas.Transacciones(
            { [bd.pagos.collect(), bd.operaciones.filas] }, { List f -> bd.pagos = f[0]; bd.operaciones.filas = f[1] })
    final CarteraServicio servicio = new CarteraServicio(bd, cartera, null, socios, core)
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new MovilController(null, null, servicio, cartera, socios, null, null, core))
            .setControllerAdvice(new ManejoErrores()).build()

    /** Lo escrito dentro de una transacción que termina en error se deshace, igual que los pagos. */
    static class AvisosFalsos extends AvisoServicio {
        final List<List> escritos = []
        Closure<Boolean> enTransaccion
        boolean caido

        AvisosFalsos() { super(null) }

        @Override
        void registrar(Long idSocio, String tipo, String resultado, String referencia, BigDecimal monto) {
            assert enTransaccion(): 'el aviso se escribe en una transacción'
            if (caido) throw new IllegalStateException('No se pudo escribir el aviso')
            escritos << [idSocio, tipo, resultado, referencia, monto]
        }
    }

    final AvisosFalsos avisos = new AvisosFalsos()
    final SegundoFactorFalso factor = new SegundoFactorFalso()

    private List<String> resultados() { avisos.escritos*.get(2) }

    @Test
    void cadaPagoRegistradoLlevaSuAvisoDesdeLaAppYEnVentanilla() {
        Map app = pagar(CLAVE)[1]
        pagar(CLAVE)                            // repetirlo no vuelve a avisar
        Map ventanilla = servicio.pagarVentanilla(5L, 10.00G, 'REC-0001', OTRA)
        assertEquals([[2L, 'PAGO', 'REALIZADO', app.referencia, 112.00G],
                      [2L, 'PAGO', 'REALIZADO', ventanilla.referencia, 10.00G]], avisos.escritos)
    }

    @Test
    void elRechazoDelCoreYElCobroSinConfirmarTambienSeAvisan() {
        core.sinSaldo = true
        assertEquals(422, pagar(CLAVE)[0])
        assertEquals(['RECHAZADO'], resultados())
        core.sinSaldo = false
        core.respuestaPerdida = true
        assertEquals(502, pagar(OTRA)[0])
        assertEquals(['RECHAZADO', 'POR_CONFIRMAR'], resultados())
        core.respuestaPerdida = false
        assertEquals(200, pagar(OTRA)[0])
        assertEquals(['RECHAZADO', 'POR_CONFIRMAR', 'REALIZADO'], resultados())
        assertEquals(avisos.escritos[1][3], avisos.escritos[2][3], 'la referencia es la del pago')
    }

    @Test
    void unCobroSinRegistrarSeAvisaPorConfirmarEnOtraTransaccion() {
        bd.registroCaido = true
        assertEquals(409, pagar(CLAVE)[0])
        assertEquals(['POR_CONFIRMAR'], resultados())
    }

    @Test
    void siElAvisoFallaElResultadoDelDineroNoCambia() {
        avisos.caido = true
        assertEquals(200, pagar(CLAVE)[0])
        core.sinSaldo = true
        assertEquals(422, pagar(OTRA)[0])
        core.sinSaldo = false
        core.respuestaPerdida = true
        assertEquals(502, pagar('a1b2c3d4-e5f6-4789-8012-3456789abcde', 50)[0])
        assertEquals(['CONFIRMADA', 'RECHAZADA', 'POR_CONFIRMAR'], bd.operaciones.filas*.estado)
        assertEquals(1, bd.pagos.size())
    }

    @BeforeEach
    void sesion() {
        servicio.avisos = avisos
        servicio.segundoFactor = factor
        avisos.enTransaccion = { tm.abierta() }
        servicio.operaciones = OperacionesCoreFalsas.servicio(bd, tm)
        core.enTransaccion = { tm.abierta() }
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'none').claim('rol', 'SOCIO').claim('idSocio', 2L).build()
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(jwt, null)
    }

    @AfterEach
    void cerrarSesion() { SecurityContextHolder.clearContext() }

    private List pagar(String clave, Object monto = 112, Long credito = 5L, Map extra = [:]) {
        def peticion = post("/api/v1/movil/creditos/${credito}/pagos").contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson([monto: monto] + extra))
        if (clave != null) peticion.header('Idempotency-Key', clave)
        def r = mvc.perform(peticion).andReturn().response
        r.characterEncoding = 'UTF-8'
        [r.status, new JsonSlurper().parseText(r.contentAsString)]
    }

    private List confirmar(String clave, Object monto = 112) { pagar(clave, monto, 5L, [soloConfirmar: true]) }

    @Test
    void unDebitoNuevoPideElSegundoFactorYSinElNoSeMueveNada() {
        factor.rechaza = true
        def (int estado, Map cuerpo) = pagar(CLAVE)
        assertEquals([403, 'SEGUNDO_FACTOR_REQUERIDO'], [estado, cuerpo.codigo])
        assertEquals([[], [:], []], [bd.pagos, core.cobros, bd.operaciones.filas])

        factor.rechaza = false
        Map confirmacion = [idReto: 'r', asercion: [credentialId: 'c']]
        assertEquals(200, pagar(CLAVE, 112, 5L, [segundoFactor: confirmacion])[0])
        assertEquals([2L, 'PAGO', 5L, 112.00G, confirmacion], factor.pedidos.last())
    }

    @Test
    void terminarUnPagoYaPedidoNoPideOtraConfirmacion() {
        core.respuestaPerdida = true
        assertEquals(502, pagar(CLAVE)[0])
        factor.rechaza = true
        core.respuestaPerdida = false
        assertEquals(200, confirmar(CLAVE)[0])
        assertEquals(200, pagar(CLAVE)[0], 'ya registrado')
        assertEquals(409, confirmar(OTRA)[0], 'sin nada por confirmar tampoco se cobra')
        assertEquals([1, 1], [factor.pedidos.size(), core.cobros.size()])
    }

    @Test
    void repetirElPagoDevuelveElMismoComprobanteSinCobrarOtraVez() {
        def (int estado, Map primero) = pagar(CLAVE)
        def (int otra, Map repetido) = pagar(CLAVE)
        assertEquals([200, 200], [estado, otra])
        assertEquals([primero.idPago, primero.referencia, primero.monto], [repetido.idPago, repetido.referencia, repetido.monto])
        assertEquals([1, 1], [core.cobros.size(), bd.pagos.size()])
    }

    @Test
    void siElCoreCobraPeroNoRespondeElReintentoRegistraEseCobro() {
        core.respuestaPerdida = true
        assertEquals(502, pagar(CLAVE)[0])
        assertEquals([[], 'POR_CONFIRMAR'], [bd.pagos, bd.operaciones.unica().estado])
        core.respuestaPerdida = false
        def (int estado, Map r) = pagar(CLAVE)
        assertEquals(200, estado)
        assertEquals([(r.referencia): 112.00G], core.cobros)
        assertEquals([r.referencia], bd.pagos*.referencia)
    }

    @Test
    void oracleValidaAntesDelDebitoYSiRechazaNoHayNadaQueReversar() {
        pagar(CLAVE)
        assertEquals(['bloqueo', 'validacion', 'debito', 'bloqueo', 'registro'], bd.orden)
        bd.rechazo = new SQLException('ORA-20011: El monto supera el total adeudado.', '72000', 20011)
        def (int estado, Map r) = pagar(OTRA, 9999)
        assertEquals([422, 'El monto supera el total adeudado.'], [estado, r.detail])
        assertEquals([1, []], [core.cobros.size(), core.reversos])
    }

    /** El cobro ya está hecho: aunque Oracle caiga al registrarlo, el reintento lo termina sin volver al core. */
    @Test
    void siElRegistroFallaDespuesDeCobrarElReintentoLoTerminaSinCobrarOtraVez() {
        bd.registroCaido = true
        def (int estado, Map r) = pagar(CLAVE)
        assertEquals([409, 'PENDIENTE_REGISTRO'], [estado, r.codigo])
        assertEquals([[], 'POR_CONFIRMAR', 'CB-1'], [bd.pagos, bd.operaciones.unica().estado, bd.operaciones.unica().comprobante])
        bd.registroCaido = false
        assertEquals(200, pagar(CLAVE)[0])
        assertEquals([1, 1, 1, 'CONFIRMADA'], [bd.orden.count('debito'), core.cobros.size(), bd.pagos.size(), bd.operaciones.unica().estado])
    }

    /** Un rechazo de Oracle (ORA-20xxx) después del cobro no puede parecer un pago no cobrado (422 o 404). */
    @Test
    void siOracleRechazaElRegistroDespuesDeCobrarNoRespondeComoUnRechazo() {
        [20011, 20001].each { int codigo ->
            bd.rechazoAlRegistrar = new SQLException("ORA-${codigo}: No se registró.", '72000', codigo)
            def (int estado, Map r) = pagar(CLAVE)
            assertEquals([409, 'PENDIENTE_REGISTRO', 'POR_CONFIRMAR'], [estado, r.codigo, bd.operaciones.unica().estado])
        }
        bd.rechazoAlRegistrar = null
        core.consultaCaida = true               // con el cobro ya hecho, terminarlo no depende del core
        assertEquals(200, pagar(CLAVE)[0])
        assertEquals([1, 1], [bd.orden.count('debito'), bd.pagos.size()])
    }

    @Test
    void siElReintentoNoSaleElCobroSiguePorConfirmar() {
        core.respuestaPerdida = true
        assertEquals(502, pagar(CLAVE)[0])
        core.noSalio = true
        assertEquals(502, pagar(CLAVE)[0])
        assertEquals(['POR_CONFIRMAR', 2], [bd.operaciones.unica().estado, bd.operaciones.unica().intentos])
        core.noSalio = core.respuestaPerdida = false
        assertEquals(200, pagar(CLAVE)[0])
        assertEquals([1, 1], [core.cobros.size(), bd.pagos.size()])
    }

    @Test
    void laOperacionSeFechaConLaHoraDeOracle() {
        bd.ahora = LocalDateTime.of(2026, 1, 2, 3, 4)
        pagar(CLAVE)
        assertEquals(bd.ahora, bd.operaciones.unica().creada)
    }

    @Test
    void elDetalleDelCreditoMuestraElCobroPorConfirmarSinLaCuenta() {
        def servicioMovil = new MovilController(null, null, servicio, cartera, socios, null, null, core)
        def ver = {
            def r = MockMvcBuilders.standaloneSetup(servicioMovil).build().perform(get('/api/v1/movil/creditos/5')).andReturn().response
            r.characterEncoding = 'UTF-8'
            new JsonSlurper().parseText(r.contentAsString) as Map
        }
        assertEquals([true, null], [ver().containsKey('pagoPorConfirmar'), ver().pagoPorConfirmar])
        core.respuestaPerdida = true
        pagar(CLAVE)
        assertEquals([monto: 112.00G, estado: 'POR_CONFIRMAR'], ver().pagoPorConfirmar)
    }

    /** La app perdió la clave (sesión nueva): mientras el cobro siga sin confirmar, otra clave no pide un segundo débito. */
    @Test
    void conUnCobroPorConfirmarOtraClaveNoCobraDosVeces() {
        core.respuestaPerdida = true
        assertEquals(502, pagar(CLAVE)[0])
        core.respuestaPerdida = false
        def (int estado, Map r) = pagar(OTRA, 50)
        assertEquals(409, estado)
        assertTrue((r.detail as String).contains('$112.00 por confirmar'), r.detail as String)
        assertEquals([409, 'PAGO_POR_CONFIRMAR'], [pagar(OTRA)[0], pagar(OTRA)[1].codigo], 'un pago nuevo por el mismo monto no se confunde con ese')
        assertEquals(200, confirmar(OTRA)[0])
        assertEquals([1, 1], [core.cobros.size(), bd.pagos.size()])
        assertEquals([409, 'PAGO_RESUELTO'], [confirmar(OTRA)[0], confirmar(OTRA)[1].codigo], 'confirmar otra vez nunca abre un cobro nuevo')
        assertEquals([1, 1], [core.cobros.size(), bd.pagos.size()])
        assertEquals(200, pagar(OTRA, 50)[0], 'confirmado el primero, se puede hacer otro pago')
        assertEquals([2, 2], [core.cobros.size(), bd.pagos.size()])
    }

    @Test
    void siElDebitoNoSalioOSeRechazoSePuedePagarOtroMonto() {
        core.noSalio = true
        assertEquals(502, pagar(CLAVE)[0])
        core.noSalio = false
        core.sinSaldo = true
        assertEquals(422, pagar(CLAVE)[0], 'la misma clave se puede volver a pedir')
        core.sinSaldo = false
        assertEquals(200, pagar(OTRA, 50)[0])
        assertEquals(['RECHAZADA', 'CONFIRMADA'], bd.operaciones.filas*.estado)
    }

    @Test
    void sinSaldoNoQuedaPagoNiReverso() {
        core.sinSaldo = true
        def (int estado, Map r) = pagar(CLAVE)
        assertEquals([422, 'Saldo insuficiente en la cuenta de ahorros.'], [estado, r.detail])
        assertEquals([[], []], [bd.pagos, core.reversos])
    }

    @Test
    void otraClaveUOtroCreditoSonPagosDistintos() {
        String base = pagar(CLAVE)[1].referencia
        [pagar(OTRA), pagar(CLAVE, 112, 6L)].each { List r ->
            assertEquals(200, r[0])
            assertNotEquals(base, r[1].referencia)
        }
        assertEquals([3, 3], [core.cobros.size(), bd.pagos.size()])
        assertEquals(base, pagar(CLAVE, '112.000')[1].referencia, 'el monto se compara en centavos')
    }

    @Test
    void laMismaClaveConOtroMontoNoCobraNada() {
        List reutilizada = [422, 'CLAVE_REUTILIZADA']
        pagar(CLAVE)
        int pedidos = factor.pedidos.size()
        assertEquals(reutilizada, pagar(CLAVE, 50).with { [it[0], it[1].codigo] }, 'ya registrada')
        assertEquals([pedidos, 1, 1], [factor.pedidos.size(), core.cobros.size(), bd.pagos.size()], 'ni siquiera pide el segundo factor')

        core.respuestaPerdida = true
        assertEquals(502, pagar(OTRA)[0])
        core.respuestaPerdida = false
        assertEquals(reutilizada, pagar(OTRA, 50).with { [it[0], it[1].codigo] }, 'por confirmar')
        assertEquals(200, pagar(OTRA)[0], 'con su monto se termina')
    }

    @Test
    void laClaveDeUnDebitoRechazadoTampocoSirveParaOtroMonto() {
        core.sinSaldo = true
        assertEquals(422, pagar(CLAVE)[0])
        core.sinSaldo = false
        assertEquals([422, 'CLAVE_REUTILIZADA'], pagar(CLAVE, 50).with { [it[0], it[1].codigo] })
        assertEquals([[:], []], [core.cobros, bd.pagos])
        assertEquals(200, pagar(CLAVE)[0])
    }

    /** Las dos peticiones pasaron la primera comprobación antes de que la otra dejara su débito. */
    @Test
    void siElOtroMontoEntroALaVezSeDetectaConElCreditoBloqueado() {
        factor.alExigir = { factor.alExigir = null; pagar(CLAVE) }
        assertEquals([422, 'CLAVE_REUTILIZADA'], pagar(CLAVE, 50).with { [it[0], it[1].codigo] })
        assertEquals([112.00G], core.cobros.values().toList())
    }

    @Test
    void sinClaveValidaNoSeCobra() {
        [null, '', 'corta', "${CLAVE} ' OR 1=1".toString(), 'x' * 65].each { String clave ->
            def (int estado, Map r) = pagar(clave)
            assertEquals(422, estado, String.valueOf(clave))
            assertTrue((r.detail as String).contains('Actualiza la app'), r.detail as String)
        }
        assertEquals([[:], [], []], [core.cobros, bd.pagos, bd.orden])
    }

    @Test
    void siOtroPagoDelCreditoEstaEnCursoResponde409SinCobrar() {
        bd.ocupado = true
        assertEquals(409, pagar(CLAVE)[0])
        assertEquals([[:], []], [core.cobros, bd.pagos])
    }
}
