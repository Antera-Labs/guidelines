package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.InformacionServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.frontera.PanelController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.core.namedparam.SqlParameterSource
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.support.TransactionSynchronizationManager

/** Qué campos recibe cada canal y cada rol: el socio, solo los suyos; el personal, sin identificadores completos en los listados. */
class CamposPorCanalTest {

    static final String CEDULA = '1145525752', CUENTA = '2001004567'
    /** Nombres que nunca salen hacia la app, en ningún nivel de la respuesta. */
    static final List<String> INTERNOS = [
        'score', 'pdInterna', 'pdBuro', 'probabilidadDefault', 'categoriaRiesgo', 'tasaRaroc', 'scoreComportamiento', 'ratioCuotaIngreso',
        'asesor', 'definidoPor', 'legalizadoPor', 'actor', 'uriExpediente', 'revisadoPor', 'observacionRevision', 'registradoPor',
        'ipOrigen', 'firmaHash', 'huellaTexto', 'claveIdempotencia', 'listaUafe', 'listaOfac', 'listaOnu', 'motivoRevision', 'cuentaAcreditacion', 'notas'].asImmutable()

    static class BdCampos extends Bd {
        String revision

        BdCampos() { super(null) }

        private static Map internos() { INTERNOS.collectEntries { [(it): 'interno'] } }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            Map listas = [listaUafe: 'SATISFACTORIO', listaOfac: 'NO_SATISFACTORIO', listaOnu: 'SATISFACTORIO']
            if (sql.contains('FROM v_bandeja_solicitudes')) return [internos() + [idSolicitud: 9L, idSocio: 2L, numero: 'SOL-9', estado: 'EN_PROCESO', cedula: CEDULA, agencia: 'Loja Centro']]
            if (sql.contains('FROM v_expediente_solicitud')) return [[idSolicitud: 9L, idSocio: 2L, cedula: CEDULA, agencia: 'Loja Centro', filtroListas: false, revisionListas: revision] + listas]
            if (sql.contains('v_cartera') || sql.contains('lst_cartera_activa')) return [internos() + [idCredito: 5L, idSocio: 2L, cedula: CEDULA, cuentaAcreditacion: CUENTA, saldoCapital: 10]]
            if (sql.contains('FROM tb_validacion_kyc')) return [internos() + [resultado: 'RECHAZADO', datosValidados: true]]
            if (sql.contains('FROM tb_condicion_credito')) return [internos() + [montoAprobado: 900, version: 1]]
            if (sql.contains('FROM tb_documento')) return [internos() + [idDocumento: 1L, tipo: 'CEDULA', estado: 'VALIDADO']]
            if (sql.contains('FROM tb_pago')) return [internos() + [idPago: 1L, monto: 10]]
            if (sql.contains('FROM tb_consentimiento_lopdp')) return [internos() + [idConsentimiento: 3L, versionTexto: '2026.2']]
            if (sql.contains('FROM v_linea_tiempo')) {
                return [[evento: 'Validación de identidad (KYC)', detalle: 'Cédula vigente, listas UAFE/OFAC/ONU satisfactorias.', actor: 'Ana'],
                        [evento: 'Coincidencia descartada por Cumplimiento', detalle: null, actor: 'Oficial'],
                        [evento: 'Solicitud recibida', detalle: 'Canal app.', actor: 'Sistema']]
            }
            []
        }
    }

    final BdCampos bd = new BdCampos()
    final SolicitudRepositorio solicitudes = new SolicitudRepositorio(bd)
    final CarteraRepositorio cartera = new CarteraRepositorio(bd)
    final SocioRepositorio socios = new SocioRepositorio(bd) {
        @Override
        Map porId(Long id) { [cedula: CEDULA, nombres: 'María', apellidoPaterno: 'Ruiz'] }

        @Override
        Map porCedula(String cedula) { [idSocio: 2L, agencia: 'Loja Centro'] }
    }
    final CoreBancarioCliente core = new CoreBancarioCliente('http://core.test', new PoliticaIntegracion(1000, 1000, 0, 10)) {
        @Override
        Map socio(String cedula) { [cuentas: [[tipo: 'AHORRO_VISTA', numero: CUENTA, saldo: 10, estado: 'ACTIVA', notas: 'interno']]] }
    }
    boolean avisosCaidos
    final InformacionServicio info = new InformacionServicio(null) {
        @Override
        Map avisos() {
            if (avisosCaidos) throw new ErrorIntegracion('nube', 'Sin respuesta')
            [avisos: [[id: '1']]]
        }
    }
    final SolicitudServicio servicio = new SolicitudServicio(bd, solicitudes, socios, null, null, core, null, null, null, null, null) {
        @Override
        Map ofertaSocio(Long id) { solicitudes.condicion(id) }

        @Override
        Map procesar(Long id) { [:] }

        @Override
        Map conResultado(Long id) { [resultado: [dictamen: 'SUJETO_VERIFICACION', score: 700], solicitud: solicitudes.cabecera(id)] }

        @Override
        Map validarIdentidad(Long id, Map datos) { [bloqueada: true, resultado: 'RECHAZADO', listas: [ofac: 'NO_SATISFACTORIO']] }
    }
    final MovilController movil = new MovilController(servicio, solicitudes, new CarteraServicio(bd, cartera, null, socios, core) {
        @Override
        Map pagoPorConfirmar(Long idCredito) { null }

        @Override
        Map pagar(Long idCredito, BigDecimal monto, String canal, Long idSocioPropietario, String clave, boolean soloConfirmar, Map confirmacion) {
            [idPago: 1L, referencia: 'APP-1', monto: monto, credito: repo.credito(idCredito)]
        }
    }, cartera, socios, null, info, core)

    @AfterEach
    void limpiar() {
        SecurityContextHolder.clearContext()
        MDC.clear()
        TransactionSynchronizationManager.actualTransactionActive = false
    }

    private static void socio() {
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'none').claim('rol', 'SOCIO').claim('idSocio', 2L).build()
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(jwt, null)
    }

    private static Set<String> nombres(Object o) {
        o instanceof Map ? (o.keySet()*.toString() + o.values().collectMany { nombres(it) }) as Set :
                o instanceof Collection ? o.collectMany { nombres(it) } as Set : [] as Set
    }

    @Test
    void elSocioNoRecibeCamposInternosEnNingunaRespuesta() {
        socio()
        Map respuestas = [
            inicio  : movil.inicio(), lista: movil.misSolicitudes(), detalle: movil.solicitud(9L), envio: movil.enviar(9L),
            credito : movil.credito(5L), pago: movil.pagar(5L, [monto: 10], 'x' * 20), identidad: movil.identidad(9L, [:]).body]
        respuestas.each { String cual, Object r ->
            assertEquals([] as Set, nombres(r).intersect(INTERNOS), cual)
            assertFalse((JsonOutput.toJson(r) =~ /(?i)uafe|ofac|onu\b|coincidencia/).find(), cual)
        }
        assertEquals([900, 1L, 1L, 'APP-1'], [respuestas.detalle.condicion.montoAprobado, respuestas.detalle.documentos[0].idDocumento,
                                              respuestas.credito.pagos[0].idPago, respuestas.pago.referencia])
        assertEquals([dictamen: 'SUJETO_VERIFICACION'], respuestas.envio.resultado)
        assertEquals([CUENTA, 3L], [respuestas.inicio.cuentas[0].numero, respuestas.inicio.consentimiento.idConsentimiento])
    }

    @Test
    void unaCoincidenciaEnListasSeMuestraAlSocioComoEnRevision() {
        socio()
        assertEquals('EN_REVISION', movil.solicitud(9L).kyc.resultado)
        def r = movil.identidad(9L, [:])
        assertEquals([422, 'EN_REVISION'], [r.statusCode.value(), r.body.resultado])
    }

    @Test
    void elInicioSeMuestraAunqueFallenLosAvisos() {
        socio()
        assertEquals([true, 1], movil.inicio().with { [it.avisosDisponibles, it.avisos.size()] })
        avisosCaidos = true
        Map inicio = movil.inicio()
        assertEquals([false, [], 1], [inicio.avisosDisponibles, inicio.avisos, inicio.creditos.size()])
    }

    @Test
    void losListadosDelPersonalNoLlevanIdentificadoresCompletos() {
        AlcancePersonalTest.entrar('OPERACIONES', 'Loja Centro', 50L)
        List filas = solicitudes.bandeja([:]) + cartera.cartera([:])
        assertEquals(['******5752'] * 2, filas*.cedula)
        assertFalse((JsonOutput.toJson(filas) =~ /\d{10}/).find())
        assertEquals(CEDULA, solicitudes.expediente(9L).cedula, 'completa en el detalle, cuya lectura queda registrada')
    }

    @Test
    void elDetalleDeLasListasSoloLoLeeCumplimiento() {
        List listas = ['listaUafe', 'listaOfac', 'listaOnu', 'revisionListas']
        ['ASESOR', 'ANALISTA', 'COMITE', 'OPERACIONES', 'JEFE_AGENCIA', 'ADMIN'].each { String rol ->
            AlcancePersonalTest.entrar(rol, 'Loja Centro', 50L)
            Map e = solicitudes.expediente(9L)
            assertEquals([] as Set, e.keySet().intersect(listas), rol)
            assertEquals('EN_REVISION', e.controlListas, rol)
            List<Map> eventos = solicitudes.lineaTiempo(9L, false)
            assertFalse((JsonOutput.toJson(eventos) =~ /UAFE|Coincidencia/).find(), rol)
            assertEquals(['Validación de identidad (KYC)', 'Revisión de Cumplimiento resuelta', 'Solicitud recibida'], eventos*.evento)
            assertEquals('Canal app.', eventos[2].detalle)
        }
        AlcancePersonalTest.entrar('CUMPLIMIENTO', 'Matriz', 51L)
        assertTrue(solicitudes.expediente(9L).keySet().containsAll(listas))
        assertEquals('Coincidencia descartada por Cumplimiento', solicitudes.lineaTiempo(9L, false)[1].evento)
        bd.revision = 'DESCARTADA'
        assertEquals('SIN_NOVEDAD', solicitudes.expediente(9L).controlListas)
    }

    @Test
    void laFichaDelSocioNoLlevaLaIpNiLaHuellaDeSuFirma() {
        AlcancePersonalTest.entrar('ASESOR', 'Loja Centro', 50L)
        Map c = new PanelController(null, cartera, solicitudes, core, socios).socio(CEDULA).consentimiento as Map
        assertEquals(3L, c.idConsentimiento)
        assertEquals([] as Set, c.keySet().intersect(INTERNOS))
    }

    /** Anota las sentencias y las llamadas a PL/SQL en orden. */
    static class BdOrigen extends Bd {
        final List<List> orden = []

        BdOrigen(List<List> orden, NamedParameterJdbcTemplate jdbc) { super(jdbc); this.orden = orden }

        static BdOrigen nueva() {
            List<List> orden = []
            new BdOrigen(orden, new NamedParameterJdbcTemplate(new JdbcTemplate()) {
                @Override
                int update(String sql, SqlParameterSource p) { orden << [sql, p]; if (sql.contains('falla')) throw new IllegalStateException('ORA'); 1 }
            })
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { orden << [procedimiento, entrada]; [:] }
    }

    @Test
    void laBitacoraLlevaElIdentificadorDeLaPeticion() {
        BdOrigen b = BdOrigen.nueva()
        MDC.put('correlacion', 'peticion-1')
        b.auditar('ana', 'PAGO', 'CREDITO', 5L, null, '203.0.113.7')
        assertEquals('peticion-1', b.orden[0][1].getValue('id_correlacion'))
        MDC.clear()
        b.auditar('sistema', 'PAGO', 'CREDITO', 5L, null, null)
        assertNull(b.orden[1][1].getValue('id_correlacion'))
    }

    @Test
    void loQueAuditaUnDisparadorConoceLaPeticionSoloMientrasCorreLaSentencia() {
        BdOrigen b = BdOrigen.nueva()
        MDC.put('correlacion', 'peticion-1')
        String sql = "UPDATE par_valor SET estado = 'VIGENTE'"
        b.ejecutar(sql)
        assertEquals([sql], b.orden*.get(0), 'sin transacción no se marca la conexión')
        b.orden.clear()
        TransactionSynchronizationManager.actualTransactionActive = true
        b.ejecutar(sql)
        b.insertar('lop_pedido', [id_socio: 1L])
        b.ejecutar('UPDATE tb_socio SET correo = NULL')
        String marca = 'pkg_credito.marcar_origen'
        assertEquals([marca, sql, marca, marca, 'INSERT INTO lop_pedido (id_socio) VALUES (:id_socio)', marca, 'UPDATE tb_socio SET correo = NULL'], b.orden*.get(0))
        assertEquals([[null, 'peticion-1'], [null, null]], [b.orden[0][1], b.orden[2][1]])
        b.orden.clear()
        try { b.ejecutar('UPDATE par_valor SET falla = 1') } catch (IllegalStateException ignored) { b.orden << ['error', null] }
        assertEquals([null, null], b.orden[-2][1], 'se borra también si la sentencia falla')
    }
}
