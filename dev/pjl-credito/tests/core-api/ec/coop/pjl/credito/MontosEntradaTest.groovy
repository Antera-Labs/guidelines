package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.InformacionServicio
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.CarteraController
import ec.coop.pjl.credito.frontera.FormalizacionController
import ec.coop.pjl.credito.frontera.InformacionController
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.frontera.SolicitudController
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.MediaType
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.multipart.MultipartFile

import java.nio.charset.StandardCharsets
import java.time.Duration

/** Un monto fuera de formato responde 422 con el nombre del campo, sin llegar al servicio ni a Oracle. Solo Oracle está simulado. */
class MontosEntradaTest {

    static class BdFalsa extends Bd {
        String estado = 'EN_COMITE'
        final List<String> escrituras = []

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_condicion_credito')) return [[montoAprobado: 5000.0G, aceptadaSocio: true]]
            if (sql.contains('FROM par_definicion')) return [[codigo: 'X', minimo: 0.0G, maximo: 1.0G]]
            if (sql.contains("evento = 'Expediente validado'")) return [[n: 1]]
            if (sql.contains('gestion_cobranza')) return [[idGestion: 1L, idCredito: 1L, estado: 'ASIGNADA', fase: 'PREVENTIVA']]
            sql.contains('solicitud') ? [[idSolicitud: 9L, idSocio: 7L, estado: estado, montoSolicitado: 5000.0G, plazoMeses: 12]] : []
        }

        @Override
        Object valor(String sql, Map p = [:]) { sql.contains('id_evaluacion') ? 3L : sql.contains('Expediente validado') ? 1 : null }

        @Override
        int ejecutar(String sql, Map p = [:]) { escrituras << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { escrituras << tabla; 1L }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { escrituras << procedimiento; [:] }
    }

    final BdFalsa bd = new BdFalsa()
    final List pagos = []
    final List documentos = []
    final CarteraServicio cartera = new CarteraServicio(bd, new CarteraRepositorio(bd), null, null, null) {
        @Override
        Map pagar(Long id, BigDecimal monto, String canal, Long socio = null, String clave = null, boolean soloConfirmar = false, Map confirmacion = null) { pagos << monto; [ok: true] }

        @Override
        Map pagarVentanilla(Long id, BigDecimal monto, String comprobante, String clave) { pagos << monto; [ok: true] }
    }
    final SolicitudServicio solicitudes = new SolicitudServicio(bd, new SolicitudRepositorio(bd), null, null, null, null, null, null, null, null, null) {
        @Override
        List<Map> registrarDocumento(Long id, String tipo, MultipartFile a, String garantia = null, BigDecimal valor = null) { documentos << valor; [] }
    }
    final InformacionServicio info = new InformacionServicio(null) {
        @Override
        Map productos() { [productos: [[id: 1, nombre: 'Consumo', montoMinimo: 100, montoMaximo: 20000, plazoMaximoMeses: 60, tasaReferencial: 15.6G]]] }
    }
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new InformacionController(info), new CarteraController(cartera, null),
            new MovilController(solicitudes, null, cartera, null, null, null, null, null), new FormalizacionController(solicitudes),
            new SolicitudController(solicitudes, null)).setControllerAdvice(new ManejoErrores()).build()

    private List enviar(AbstractMockHttpServletRequestBuilder peticion) {
        def r = assertTimeoutPreemptively(Duration.ofSeconds(5), { mvc.perform(peticion).andReturn().response } as ThrowingSupplier)
        [r.status, r.contentLength < 2000 ? r.getContentAsString(StandardCharsets.UTF_8) : '']
    }

    private List json(AbstractMockHttpServletRequestBuilder p, String cuerpo) { enviar(p.contentType(MediaType.APPLICATION_JSON).content(cuerpo)) }

    /** 422 y el campo en el mensaje. */
    private static void rechazado(List r, String campo) {
        assertEquals(422, r[0], r[1] as String)
        String detalle = new JsonSlurper().parseText(r[1] as String).detail
        assertTrue(detalle.contains(campo) && detalle.length() < 200, detalle)
    }

    @ParameterizedTest
    @ValueSource(strings = ['1e10000000', '"1e10000000"', '"1e-10000000"', '3000.999', '"3000.999"', '"1e3"', '1e300', '1e-300', '"NaN"', '-5', '"-5"',
            '"abc"', '""', 'true', '[]', '"300000000000000000000000"', '99999999999999999999999999'])
    void unMontoFueraDeFormatoSeRechazaEnCadaEntrada(String monto) {
        rechazado(json(post('/api/v1/info/simulacion'), """{"idProducto":1,"monto":${monto},"plazoMeses":12}"""), 'monto')
        rechazado(json(post('/api/v1/cartera/1/pagos'), """{"monto":${monto}}"""), 'monto')
        rechazado(json(post('/api/v1/movil/creditos/1/pagos'), """{"monto":${monto}}"""), 'monto')
        if (monto != '""') {
            rechazado(json(put('/api/v1/cobranzas/1'), """{"accion":"LLAMADA","resultado":"CONTACTADO","montoCompromiso":${monto}}"""), 'compromiso')
        }
        bd.estado = 'APROBADA'
        rechazado(json(post('/api/v1/formalizaciones'), """{"idSolicitud":9,"version":1,"tipoOperacion":"NUEVA","firmasValidadas":true,"montoEsperado":${monto}}"""), 'Monto Esperado')
        assertEquals([[], []], [pagos, bd.escrituras])
    }

    @ParameterizedTest
    @ValueSource(strings = ['1e10000000', '1e-10000000', '3000.999', 'abc', '-1'])
    void elFalloDelComiteLosParametrosYLaGarantiaTambien(String monto) {
        def fallo = [dictamen: 'APROBADO', motivo: 'Capacidad de pago suficiente', acta: 'A-1', montoAprobado: monto]
        rechaza('monto') { solicitudes.resolverComite(9L, fallo) }
        rechaza('plazo') { solicitudes.resolverComite(9L, fallo + [montoAprobado: 3000, plazo: '1e10000000']) }
        if (monto != '3000.999') {
            def parametros = new ParametroServicio(bd, new Entorno(new MockEnvironment()))
            rechaza('valor') { parametros.proponer('X', [origen: 'OFICIAL', documentoRespaldo: 'Acta 1', valor: monto]) }
        }
        rechazado(enviar(multipart('/api/v1/solicitudes/9/documentos').file(new MockMultipartFile('archivo', 'a.pdf', 'application/pdf', new byte[1]))
                .param('tipo', 'RESPALDO_GARANTIA').param('valorGarantia', monto)), 'garantía')
        assertEquals([[], []], [documentos, bd.escrituras])
    }

    @Test
    void loQueNoCabeEnLaColumnaTampocoLlegaAOracle() {
        rechazado(json(put('/api/v1/cobranzas/1'), '{"accion":"LLAMADA","resultado":"CONTACTADO","montoCompromiso":99999999999}'), 'compromiso')
        def fallo = [dictamen: 'APROBADO', motivo: 'Capacidad de pago suficiente', acta: 'A-1', montoAprobado: 3000, plazo: 12]
        rechaza('votos a favor') { solicitudes.resolverComite(9L, fallo + [votosFavor: 100]) }
        rechaza('votos en contra') { solicitudes.resolverComite(9L, fallo + [votosFavor: 3, votosContra: 100]) }
        assertEquals([], bd.escrituras)
    }

    private static void rechaza(String campo, Closure accion) {
        String m = assertTimeoutPreemptively(Duration.ofSeconds(5), {
            try { accion(); 'aceptado' } catch (ErrorNegocio e) { e.message }
        } as ThrowingSupplier)
        assertTrue(m.contains(campo) && m.length() < 200, m)
    }

    @Test
    void losMontosValidosPasanComoNumeroOTexto() {
        ['3000', '"3000"', '3000.5', '"3000.50"', '3000.10', '12345678.91', '" 3000 "'].each {
            assertEquals(200, json(post('/api/v1/cartera/1/pagos'), """{"monto":${it}}""")[0], it)
        }
        assertEquals([3000.0G, 3000.0G, 3000.5G, 3000.5G, 3000.1G, 12345678.91G, 3000.0G], pagos*.stripTrailingZeros()*.add(0.0G))
        assertEquals(200, json(post('/api/v1/info/simulacion'), '{"idProducto":1,"monto":3000,"plazoMeses":"12"}')[0])
        assertEquals(200, json(post('/api/v1/cartera/1/pagos'), '{}')[0])
        assertEquals(null, pagos.last(), 'Sin monto decide el servicio')
    }

    @Test
    void losEnterosFueraDeRangoSeRechazan() {
        ['"1e10000000"', '1e10000000', '12.5', '99999999999', '"doce"'].each {
            rechazado(json(post('/api/v1/info/simulacion'), """{"idProducto":1,"monto":3000,"plazoMeses":${it}}"""), 'plazo')
        }
        rechazado(json(post('/api/v1/info/simulacion'), '{"idProducto":"1e9999999","monto":3000,"plazoMeses":12}'), 'producto')
        rechazado(json(post('/api/v1/formalizaciones/validar'), '{"idSolicitud":"99999999999999999999999"}'), 'solicitud')
        rechazado(json(post('/api/v1/cobranzas'), '{"idCredito":1e10000000}'), 'crédito')
    }
}
