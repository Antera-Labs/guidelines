package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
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

/**
 * US-39: el pago desde la app se cobra y se registra una sola vez, aunque el socio lo reintente.
 * El core y Oracle son dobles: el core descarta un débito con la misma referencia, como el simulador, y lo escrito en
 * Oracle se deshace si la petición termina en error, como la transacción real (el E2E lo prueba contra Oracle).
 */
class PagoUnicoTest {

    static final String CLAVE = '3f0c2a4e-7b1d-4c58-9a36-0d5e8f7b2c11'
    static final String OTRA = '9b7e61d2-05c4-4f3a-8e90-c1a2b3d4e5f6'

    static class BdFalsa extends Bd {
        List<Map> pagos = []
        final List<String> orden = []
        boolean ocupado
        SQLException rechazo

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FOR UPDATE')) {
                if (ocupado) throw new CannotAcquireLockException('ORA-30006')
                orden << 'bloqueo'
                return [[idCredito: p.id]]
            }
            if (sql.contains('FROM tb_pago')) return pagos.findAll { it.idCredito == p.id && it.referencia == p.referencia }
            sql.contains('FROM v_cartera') ? [[idCredito: p.id, idSocio: 2L, estado: 'VIGENTE']] : []
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { 1L }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            if (rechazo) throw new DataIntegrityViolationException('pago', rechazo)
            orden << 'registro'
            pagos << [idPago: pagos.size() + 1L, idCredito: entrada[0], monto: entrada[1], referencia: entrada[3].toString()]
            [(0): pagos.size() as Long]
        }
    }

    static class CoreFalso extends CoreBancarioCliente {
        final BdFalsa bd
        final Map<String, BigDecimal> cobros = [:]
        final List<BigDecimal> reversos = []
        boolean respuestaPerdida
        boolean sinSaldo

        CoreFalso(BdFalsa bd) {
            super('http://core.test', new PoliticaIntegracion(1000, 1000, 0, 10))
            this.bd = bd
        }

        @Override
        Map socio(String cedula) { [cuentas: [[tipo: 'AHORRO_VISTA', numero: '2001']]] }

        @Override
        Map debitar(String cuenta, BigDecimal monto, String referencia) {
            if (sinSaldo) throw ErrorNegocio.regla('Saldo insuficiente en la cuenta de ahorros.')
            bd.orden << 'debito'
            cobros.putIfAbsent(referencia.toString(), monto)
            if (respuestaPerdida) throw new ErrorIntegracion('core', 'Sin respuesta')
            [:]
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
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new MovilController(null, null, new CarteraServicio(bd, cartera, null, socios, core), cartera, socios, null, null, core))
            .setControllerAdvice(new ManejoErrores()).build()

    @BeforeEach
    void sesion() {
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'none').claim('rol', 'SOCIO').claim('idSocio', 2L).build()
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(jwt, null)
    }

    @AfterEach
    void cerrarSesion() { SecurityContextHolder.clearContext() }

    private List pagar(String clave, Object monto = 112, Long credito = 5L) {
        List<Map> antes = bd.pagos.collect()
        def peticion = post("/api/v1/movil/creditos/${credito}/pagos").contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson([monto: monto]))
        if (clave != null) peticion.header('Idempotency-Key', clave)
        def r = mvc.perform(peticion).andReturn().response
        r.characterEncoding = 'UTF-8'
        if (r.status >= 400) bd.pagos = antes
        [r.status, new JsonSlurper().parseText(r.contentAsString)]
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
        assertEquals([], bd.pagos)
        core.respuestaPerdida = false
        def (int estado, Map r) = pagar(CLAVE)
        assertEquals(200, estado)
        assertEquals([(r.referencia): 112.00G], core.cobros)
        assertEquals([r.referencia], bd.pagos*.referencia)
    }

    @Test
    void elDebitoVaAlFinalYSiOracleRechazaNoHayNadaQueReversar() {
        pagar(CLAVE)
        assertEquals(['bloqueo', 'registro', 'debito'], bd.orden)
        bd.rechazo = new SQLException('ORA-20011: El monto supera el total adeudado.', '72000', 20011)
        def (int estado, Map r) = pagar(OTRA, 9999)
        assertEquals([422, 'El monto supera el total adeudado.'], [estado, r.detail])
        assertEquals([1, []], [core.cobros.size(), core.reversos])
    }

    @Test
    void sinSaldoNoQuedaPagoNiReverso() {
        core.sinSaldo = true
        def (int estado, Map r) = pagar(CLAVE)
        assertEquals([422, 'Saldo insuficiente en la cuenta de ahorros.'], [estado, r.detail])
        assertEquals([[], []], [bd.pagos, core.reversos])
    }

    @Test
    void otraClaveOtroMontoUOtroCreditoSonPagosDistintos() {
        String base = pagar(CLAVE)[1].referencia
        [pagar(OTRA), pagar(CLAVE, 50), pagar(CLAVE, 112, 6L)].each { List r ->
            assertEquals(200, r[0])
            assertNotEquals(base, r[1].referencia)
        }
        assertEquals([4, 4], [core.cobros.size(), bd.pagos.size()])
        assertEquals(base, pagar(CLAVE, '112.000')[1].referencia, 'el monto se compara en centavos')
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
