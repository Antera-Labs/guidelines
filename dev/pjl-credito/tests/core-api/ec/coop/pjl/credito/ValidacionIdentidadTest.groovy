package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import jakarta.servlet.Filter
import org.aopalliance.intercept.MethodInterceptor
import org.aopalliance.intercept.MethodInvocation
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.aop.framework.ProxyFactory
import org.springframework.http.MediaType
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * US-02 · CU-1.2 · ADR 0009: POST /solicitudes/{id}/kyc y su par en /movil. Código dactilar con 5 intentos, 502 si el Registro
 * Civil no lo entrega, PLA/FT independiente del código y desbloqueo del Jefe de Agencia. Oracle y los servicios externos están
 * simulados; que los fallos queden en la bitácora con envíos simultáneos lo comprueba tests/e2e/riesgos_sad.py contra Oracle.
 */
class ValidacionIdentidadTest {

    static final String CODIGO = 'V1234E5678'
    static final String ERRADO = 'X9999Z0000'
    static final Long ID = 21L

    static class BdKyc extends Bd {
        String subetapa = '1.2'
        String estado = 'EN_PROCESO'
        Map kyc
        final List<Map> auditoria = []
        final List<List> eventos = []

        BdKyc() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_auditoria')) {
                int ultimo = auditoria.findLastIndexOf { it.accion == p.desbloqueo && it.id_entidad == p.id }
                return [[n: auditoria.drop(ultimo + 1).count { it.accion == p.fallo && it.id_entidad == p.id }]]
            }
            if (sql.contains('FROM tb_validacion_kyc')) return kyc ? [[resultado: kyc.resultado, codigoDactilarValidado: kyc.codigo_dactilar_validado]] : []
            if (sql.contains('FROM v_linea_tiempo')) {
                return eventos.findAll { !sql.contains("visible_socio = 'S'") || it[3] }.collect { [evento: it[1], detalle: it[2]] } as List<Map<String, Object>>
            }
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: '1145525752', nombres: 'María Fernanda', apellidoPaterno: 'Jiménez', apellidoMaterno: 'Ochoa',
                         fechaNacimiento: LocalDate.of(1990, 5, 4)]]
            }
            if (sql =~ /FROM (tb_solicitud_credito|v_bandeja_solicitudes|v_expediente_solicitud)/) {
                return [[idSolicitud: ID, idSocio: 7L, agencia: 'Loja Centro', idSubetapa: subetapa, estado: estado]]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains("estado = 'BLOQUEADA'")) estado = 'BLOQUEADA'
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_validacion_kyc') kyc = fila
            if (tabla == 'tb_auditoria') auditoria << fila
            1L
        }

        @Override
        void auditar(String u, String accion, String entidad, Object id, String detalle, String ip) {
            auditoria << [usuario: u, accion: accion, entidad: entidad, id_entidad: id?.toString(), detalle: detalle]
        }

        @Override
        void avanzarEtapa(Long id, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
            eventos << [sub, titulo, detalle, visibleSocio]
        }
    }

    static class Externos extends ServiciosExternosCliente {
        Map rc = [cedula: '1145525752', nombre: 'JIMENEZ OCHOA MARIA FERNANDA', fechaNacimiento: '1990-05-04', estadoCedula: 'VIGENTE', codigoDactilar: CODIGO]
        Map listas = [uafe: 'SATISFACTORIO', ofac: 'SATISFACTORIO', onu: 'SATISFACTORIO']
        int consultas = 0
        /** Lo que ocurre mientras responden los servicios externos. */
        Closure durante = { }

        Externos() { super('http://127.0.0.1:1', new PoliticaIntegracion(100, 100, 0, 0)) }

        @Override
        Map registroCivil(String cedula) { consultas++; rc }

        @Override
        Map listasRestrictivas(String cedula) { consultas++; durante(); listas }
    }

    /** Al revertir quita de la bitácora lo escrito en esa transacción, como Oracle. */
    static class Transacciones implements PlatformTransactionManager {
        final BdKyc bd
        final List<String> cierres = []
        boolean activa = false
        private int alAbrir = 0

        Transacciones(BdKyc bd) { this.bd = bd }

        @Override
        TransactionStatus getTransaction(TransactionDefinition definicion) {
            assertFalse(activa, 'El KYC no abre una transacción dentro de otra')
            activa = true
            alAbrir = bd.auditoria.size()
            new SimpleTransactionStatus()
        }

        @Override
        void commit(TransactionStatus estado) { activa = false; cierres << 'commit' }

        @Override
        void rollback(TransactionStatus estado) {
            activa = false
            cierres << 'rollback'
            while (bd.auditoria.size() > alAbrir) bd.auditoria.removeLast()
        }
    }

    BdKyc bd = new BdKyc()
    Externos externos = new Externos()
    Transacciones transacciones
    MockMvc mvc
    final ListAppender<ILoggingEvent> registro = new ListAppender<>()
    final Logger raiz = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)

    @BeforeEach
    void iniciar() {
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        transacciones = new Transacciones(bd)
        def servicio = servicio(bd, externos, transacciones)
        def preAuth = new PreAuthorizeAuthorizationManager()
        List controladores = [new SolicitudController(servicio, repo), new MovilController(servicio, repo, null, null, socios, null, null, null)].collect {
            def proxy = new ProxyFactory(it)
            proxy.proxyTargetClass = true
            proxy.addAdvice({ MethodInvocation inv ->
                def decision = preAuth.authorize({ SecurityContextHolder.context.authentication }, inv)
                if (decision != null && !decision.granted) throw new AuthorizationDeniedException('Access Denied', decision)
                inv.proceed()
            } as MethodInterceptor)
            proxy.proxy
        }
        Filter sesion = { req, res, chain ->
            String rol = req.getHeader('X-Rol-Prueba')
            def jwt = Jwt.withTokenValue('tok').header('alg', 'RS256').subject("${rol.toLowerCase()}.pjl".toString()).issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(300)).claim('rol', rol).claim('nombre', rol).claim('idUsuario', 2L).claim('agencia', 'Loja Centro')
            if (rol == 'SOCIO') jwt.claim('idSocio', 7L)
            SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt.build())
            try { chain.doFilter(req, res) } finally { SecurityContextHolder.clearContext() }
        } as Filter
        mvc = MockMvcBuilders.standaloneSetup(controladores as Object[]).setControllerAdvice(new ManejoErrores()).addFilters(sesion).build()
        registro.start()
        raiz.addAppender(registro)
    }

    private static SolicitudServicio servicio(BdKyc bd, Externos externos, PlatformTransactionManager tx) {
        def s = new SolicitudServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), null, null, null, externos, null, null, null, null)
        s.auditoriaSeguridad = new AuditoriaSeguridad(bd, null)
        s.txManager = tx
        s
    }

    @AfterEach
    void detener() {
        raiz.detachAppender(registro)
        SecurityContextHolder.clearContext()
    }

    private List pedir(String rol, String ruta, Map cuerpo) {
        def peticion = cuerpo == null ? get("/api/v1${ruta}") : post("/api/v1${ruta}").contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(cuerpo))
        def r = mvc.perform(peticion.header('X-Rol-Prueba', rol)).andReturn().response
        String texto = r.getContentAsString(StandardCharsets.UTF_8)
        assertFalse(texto.contains(CODIGO) || texto.contains(ERRADO), 'La respuesta no repite el código dactilar')
        [r.status, texto ? new JsonSlurper().parseText(texto) : [:]]
    }

    private List kyc(String codigo, String rol = 'ASESOR') {
        pedir(rol, "${rol == 'SOCIO' ? '/movil' : ''}/solicitudes/${ID}/kyc", codigo == null ? [:] : [codigoDactilar: codigo])
    }

    private List desbloquear(String motivo = 'Cédula revisada en ventanilla', String rol = 'JEFE_AGENCIA') {
        pedir(rol, "/solicitudes/${ID}/kyc/desbloqueo", [motivo: motivo])
    }

    private void reiniciar() { detener(); bd = new BdKyc(); externos = new Externos(); iniciar() }

    @Test
    void identidadValidaResponde200YHabilitaDocumentosEnLosDosCanales() {
        ['ASESOR', 'SOCIO'].each { String rol ->
            reiniciar()
            def (int estado, Map r) = kyc(CODIGO.toLowerCase(), rol)
            assertEquals([200, 'APROBADO', true], [estado, r.resultado, r.codigoDactilarValidado])
            assertEquals('1.3', bd.subetapa)
            assertEquals(true, bd.kyc.codigo_dactilar_validado)
        }
    }

    @Test
    void codigoErradoPermiteCincoIntentosSinBloquearNiAvanzar() {
        ['ASESOR', 'SOCIO'].each { String rol ->
            reiniciar()
            5.times { int i ->
                def (int estado, Map r) = kyc(ERRADO, rol)
                assertEquals([422, 'CODIGO_DACTILAR_INVALIDO'], [estado, r.codigo])
                assertEquals(i == 4, r.detail == SolicitudServicio.DACTILAR_AGOTADO, 'Solo el quinto fallo avisa que no quedan intentos')
            }
            assertEquals(['EN_PROCESO', '1.2', null], [bd.estado, bd.subetapa, bd.kyc])
            int antes = externos.consultas
            def (int sexto, Map r) = kyc(CODIGO, rol)
            assertEquals([422, 'CODIGO_DACTILAR_INVALIDO'], [sexto, r.codigo])
            assertEquals(antes, externos.consultas, 'Agotados los intentos no se consulta a los servicios externos')
            assertEquals([], bd.eventos)
        }
    }

    @Test
    void elQuintoIntentoTodaviaPuedeAcertar() {
        4.times { kyc(ERRADO) }
        assertEquals(200, kyc(CODIGO)[0])
    }

    @Test
    void unFormatoInvalidoNoConsultaNiGastaIntentos() {
        [null, '', '   ', 'V1234', 'V1234-5678', 'V1234E56789'].each { String codigo ->
            def (int estado, Map r) = kyc(codigo)
            assertEquals([422, 'CODIGO_DACTILAR_INVALIDO'], [estado, r.codigo])
        }
        assertEquals([0, 0], [externos.consultas, bd.auditoria.size()])
    }

    @Test
    void sinCodigoEnRegistroCivilResponde502YNoCuentaComoFallo() {
        externos.rc.codigoDactilar = null
        6.times {
            def (int estado, Map r) = kyc(CODIGO)
            assertEquals([502, 'SERVICIO_NO_DISPONIBLE'], [estado, r.codigo])
        }
        assertEquals(['EN_PROCESO', '1.2'], [bd.estado, bd.subetapa])
        assertEquals(['KYC_RC_SIN_DACTILAR'], bd.auditoria*.accion.unique())
    }

    @Test
    void laCoincidenciaPlaftBloqueaConCodigoCorrectoErradoOAusente() {
        [[CODIGO, CODIGO, true], [ERRADO, CODIGO, false], [CODIGO, null, false]].each { String enviado, String enRc, boolean validado ->
            reiniciar()
            externos.listas.ofac = 'NO_SATISFACTORIO'
            externos.rc.codigoDactilar = enRc
            def (int estado, Map r) = kyc(enviado)
            assertEquals([422, 'BLOQUEADA_PLA_FT', 'CUMPLIMIENTO'], [estado, r.codigo, r.derivadaA])
            assertEquals(['BLOQUEADA', validado, 'RECHAZADO'], [bd.estado, bd.kyc.codigo_dactilar_validado, bd.kyc.resultado])
            assertFalse(bd.auditoria*.accion.contains('KYC_DACTILAR_NO_COINCIDE'))
        }
    }

    @Test
    void elSocioBloqueadoVeQueEstaEnRevisionSinElDetalle() {
        externos.listas.uafe = 'NO_SATISFACTORIO'
        def (int estado, Map r) = kyc(CODIGO, 'SOCIO')
        assertEquals([422, 'REVISION_CUMPLIMIENTO'], [estado, r.codigo])
        assertEquals(['codigo', 'mensaje', 'resultado'] as Set, r.keySet())
        def (int lectura, Map detalle) = pedir('SOCIO', "/movil/solicitudes/${ID}", null)
        assertEquals([200, ['Solicitud en revisión']], [lectura, detalle.lineaTiempo*.evento])
        String visible = JsonOutput.toJson([r, detalle.lineaTiempo, detalle.kyc]).toUpperCase()
        ['UAFE', 'OFAC', 'ONU', 'PLA/FT', 'LISTA', 'BLOQUEAD'].each { assertFalse(visible.contains(it), "El socio no debe ver ${it}") }
    }

    @Test
    void unKycAprobadoNoSeRepite() {
        kyc(CODIGO)
        int antes = externos.consultas
        externos.listas.onu = 'NO_SATISFACTORIO'
        assertEquals([409, 'ESTADO_INVALIDO'], kyc(CODIGO).with { [it[0], it[1].codigo] })
        assertEquals([antes, 'EN_PROCESO', '1.3'], [externos.consultas, bd.estado, bd.subetapa])
    }

    @Test
    void losDatosCivilesDistintosDejanLaIdentidadObservadaSinHabilitarDocumentos() {
        externos.rc.fechaNacimiento = '1991-01-01'
        def (int estado, Map r) = kyc(CODIGO)
        assertEquals([200, 'OBSERVADO', '1.2'], [estado, r.resultado, bd.subetapa])
        ['ASESOR', 'SOCIO'].each { String rol ->
            def archivo = new MockMultipartFile('archivo', 'cedula.pdf', 'application/pdf', '%PDF-1.4 prueba'.bytes)
            def resp = mvc.perform(multipart("/api/v1${rol == 'SOCIO' ? '/movil' : ''}/solicitudes/${ID}/documentos").file(archivo).param('tipo', 'CEDULA')
                    .header('X-Rol-Prueba', rol)).andReturn().response
            assertEquals(409, resp.status)
        }
    }

    @Test
    void elJefeDeAgenciaAutorizaOtrosCincoIntentosYQuedaAuditado() {
        assertEquals(409, desbloquear()[0], 'Con intentos disponibles no hay nada que desbloquear')
        5.times { kyc(ERRADO) }
        assertTrue(pedir('ASESOR', "/solicitudes/${ID}", null)[1].kycIntentosAgotados as boolean)
        [null, '', 'corto'].each { assertEquals(422, desbloquear(it)[0]) }
        assertEquals([200, 5], desbloquear().with { [it[0], it[1].intentos] })
        Map marca = bd.auditoria.last()
        assertEquals(['jefe_agencia.pjl', 'KYC_DACTILAR_DESBLOQUEO', 'Cédula revisada en ventanilla'], [marca.usuario, marca.accion, marca.detalle])
        assertEquals(5, bd.auditoria.count { it.accion == 'KYC_DACTILAR_NO_COINCIDE' }, 'Los fallos anteriores siguen en la bitácora')
        assertNull(bd.kyc, 'El desbloqueo no valida la identidad')
        5.times { assertEquals(422, kyc(ERRADO)[0]) }
        assertEquals(422, kyc(CODIGO)[0], 'El nuevo cupo también se agota')
        desbloquear()
        assertEquals(200, kyc(CODIGO)[0])
        assertEquals(409, desbloquear()[0])
    }

    @Test
    void soloElJefeDeAgenciaDesbloquea() {
        5.times { kyc(ERRADO) }
        ['ASESOR', 'ANALISTA', 'ADMIN', 'CUMPLIMIENTO', 'OPERACIONES', 'SOCIO'].each { String rol ->
            assertEquals(403, desbloquear('Cédula revisada en ventanilla', rol)[0], rol)
        }
        assertFalse(bd.auditoria*.accion.contains('KYC_DACTILAR_DESBLOQUEO'))
    }

    @Test
    void elCodigoNoLlegaALaBaseNiALosLogs() {
        kyc(ERRADO)
        externos.rc.codigoDactilar = null
        kyc(CODIGO)
        externos.rc.codigoDactilar = CODIGO
        kyc(CODIGO)
        assertFalse(bd.kyc.keySet().any { it.contains('hash') })
        String guardado = [bd.kyc, bd.auditoria, bd.eventos, registro.list*.formattedMessage]
        [CODIGO, ERRADO].each { assertFalse(guardado.toUpperCase().contains(it)) }
    }

    @Test
    void losServiciosExternosSeConsultanSinTransaccionYElFalloQuedaConfirmado() {
        externos.durante = { assertFalse(transacciones.activa, 'No se retiene la conexión mientras responden') }
        assertEquals(422, kyc(ERRADO)[0])
        externos.rc.codigoDactilar = null
        assertEquals(502, kyc(CODIGO)[0])
        externos.rc.codigoDactilar = CODIGO
        assertEquals(200, kyc(CODIGO)[0])
        assertEquals(['commit'] * 6, transacciones.cierres)
        assertEquals(['KYC_DACTILAR_NO_COINCIDE', 'KYC_RC_SIN_DACTILAR', 'KYC'], bd.auditoria*.accion)
    }

    @Test
    void siLaSolicitudCambiaDuranteLaConsultaNoSeGuardaElResultado() {
        [{ bd.subetapa = '1.3' }, { bd.estado = 'DESISTIDA' }].each { Closure cambio ->
            reiniciar()
            externos.durante = cambio
            assertEquals([409, 'ESTADO_INVALIDO'], kyc(CODIGO).with { [it[0], it[1].codigo] })
            assertNull(bd.kyc)
            assertEquals([[], []], [bd.eventos, bd.auditoria])
        }
    }

    @Test
    void siOtroEnvioAgotaLosIntentosSoloSeRegistraLaCoincidenciaPlaft() {
        Closure agotar = { 5.times { bd.auditar('otro', AuditoriaSeguridad.DACTILAR_NO_COINCIDE, 'SOLICITUD', ID, null, null) } }
        externos.durante = agotar
        def (int estado, Map r) = kyc(CODIGO)
        assertEquals([422, SolicitudServicio.DACTILAR_AGOTADO, null, 5], [estado, r.detail, bd.kyc, bd.auditoria.size()])

        reiniciar()
        externos.durante = agotar
        externos.listas.ofac = 'NO_SATISFACTORIO'
        assertEquals('BLOQUEADA_PLA_FT', kyc(CODIGO)[1].codigo)
        assertEquals('BLOQUEADA', bd.estado)
    }

    @Test
    void diezValidacionesSimultaneasNoAgotanElPool() {
        def hikari = new HikariDataSource(new HikariConfig(dataSource: DatosExternosTest.fuenteSimulada(), maximumPoolSize: 10, connectionTimeout: 1000L))
        ExecutorService clientes = Executors.newFixedThreadPool(10)
        try {
            def tx = new DataSourceTransactionManager(hikari)
            // Las diez coinciden en la consulta y cada una audita la integración en su propia transacción (REQUIRES_NEW)
            CyclicBarrier todas = new CyclicBarrier(10)
            List<BdKyc> bases = (1..10).collect { new BdKyc() }
            def tareas = bases.collect { BdKyc base ->
                def ext = new Externos()
                def auditoria = new AuditoriaIntegracion(base, tx)
                ext.durante = { todas.await(5, TimeUnit.SECONDS); auditoria.registrar('Externos', 'INTEGRACION_FALLA', '/listas', null, 'Sin respuesta') }
                def s = servicio(base, ext, tx)
                clientes.submit({
                    try { s.validarIdentidad(ID, [codigoDactilar: ERRADO]); null } catch (ErrorNegocio e) { e.codigo }
                } as Callable)
            }
            assertEquals(['CODIGO_DACTILAR_INVALIDO'] * 10, tareas*.get(10, TimeUnit.SECONDS))
            bases.each { assertEquals(['INTEGRACION_FALLA', 'KYC_DACTILAR_NO_COINCIDE'], it.auditoria*.accion) }
        } finally {
            clientes.shutdownNow()
            hikari.close()
        }
    }
}
