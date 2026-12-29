package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import com.sun.net.httpserver.HttpServer
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.config.EjecucionConfig
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.DatosConsolidados
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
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
import org.slf4j.MDC
import org.springframework.aop.framework.ProxyFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

import javax.sql.DataSource
import java.lang.reflect.Proxy
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * US-05 · CU-2.2 (AL-40, T-110): POST /api/v1/solicitudes/{id}/datos-externos.
 * Verifica consultas paralelas a AVAL y SB/SEPS con propagación de correlación y usuario,
 * guardián LOPDP (403 sin consentimiento sin llamar al buró), resiliencia ante caída/demora
 * (502 sin cambiar de etapa y reintento posterior), auditoría enmascarada de cada consulta y
 * diferenciación exacta entre score 0, score null, HTTP 404 (socio sin historial) y fallo externo.
 */
class DatosExternosTest {

    static final String CEDULA = '1145525752'
    static final String CEDULA_MASCARA = '11******52'
    static final Long ID_SOLICITUD = 35L

    static class GestorTxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class BdDatosExternos extends Bd {
        volatile String subetapa = '2.2'
        volatile String estadoSolicitud = 'EN_PROCESO'
        volatile boolean consentimientoVigente = true
        final List<Map<String, Object>> consultasExternas = new CopyOnWriteArrayList<>()
        final List<Map<String, Object>> auditorias = new CopyOnWriteArrayList<>()
        volatile Map<String, Object> vectorGuardado

        BdDatosExternos() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return p.id == ID_SOLICITUD ? [[
                    idSolicitud: ID_SOLICITUD, idSocio: 7L, idProducto: 1L, idEtapa: 2,
                    idSubetapa: subetapa, estado: estadoSolicitud, dictamen: null,
                    idConsentimiento: 9L, montoSolicitado: 4000.0G, plazoMeses: 24,
                ]] : []
            }
            if (sql.contains('FROM tb_socio')) {
                return [[
                    idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1990, 5, 14),
                    estadoCivil: 'CASADO', sexo: 'F', cargasFamiliares: 1, provincia: 'LOJA',
                ]]
            }
            if (sql.contains('tb_consentimiento_lopdp')) {
                return consentimientoVigente ? [[idConsentimiento: 9L]] : []
            }
            if (sql.contains('FROM tb_consulta_externa')) {
                return consultasExternas.collect { Map fila ->
                    [
                        idSolicitud       : fila.id_solicitud,
                        idConsentimiento  : fila.id_consentimiento,
                        fuente            : fila.fuente,
                        scoreBuro         : fila.score_buro,
                        operacionesActivas: fila.operaciones_activas,
                        deudaTotal        : fila.deuda_total,
                        deudaVencida      : fila.deuda_vencida,
                        cuotaMensualSfn   : fila.cuota_mensual_sfn,
                        peorCalificacion  : fila.peor_calificacion,
                        maxDiasMora24m    : fila.max_dias_mora_24m,
                        consultas30d      : fila.consultas_30d,
                        enDemandaJudicial : fila.en_demanda_judicial,
                    ]
                }
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[
                    totalIngresos: 1500.0G, sueldo: 1500.0G, sueldoConyuge: 0.0G, pensionJubilacion: 0.0G,
                    ingresoVentas: 0.0G, ingresoVentasConyuge: 0.0G, comisiones: 0.0G, otrosIngresos: 0.0G,
                    totalEgresos: 550.0G, gastosFinancieros: 100.0G, totalActivos: 12000.0G, totalPasivos: 2000.0G,
                    bienesInmuebles: 0.0G, vehiculos: 0.0G,
                ]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[
                    antiguedadMeses: 48, saldoAhorros: 500.0G, saldoCertificados: 120.0G, saldoPlazoFijo: 0.0G,
                    creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE',
                ]]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[
                    resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO',
                ]]
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[
                    idProducto: 1L, codigo: 'CONS-01', nombre: 'Consumo Ordinario', segmento: 'CONSUMO',
                    subsegmento: 'ORDINARIO', tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G,
                    plazoMaximoMeses: 60, encajeAhorroPct: 10.0G,
                ]]
            }
            if (sql.contains('FROM tb_actividad_economica')) {
                return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 36]]
            }
            if (sql.contains('FROM v_bandeja_solicitudes')) {
                return [[idSolicitud: ID_SOLICITUD, idSubetapa: subetapa, estado: estadoSolicitud]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 36
            if (sql.contains('FROM tb_credito')) return 0
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('DELETE FROM tb_consulta_externa')) consultasExternas.clear()
            if (sql.contains('DELETE FROM tb_feature_vector_local')) vectorGuardado = null
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_consulta_externa') consultasExternas << new LinkedHashMap<String, Object>(fila)
            if (tabla == 'tb_feature_vector_local') vectorGuardado = new LinkedHashMap<String, Object>(fila)
            if (tabla == 'tb_auditoria') auditorias << new LinkedHashMap<String, Object>(fila)
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
        }
    }

    HttpServer servidorExternos
    ExecutorService hilosHttp
    ThreadPoolTaskExecutor ejecutorIntegraciones
    AtomicInteger llamadasBuro = new AtomicInteger()
    AtomicInteger llamadasCentral = new AtomicInteger()
    Map<String, String> correlacionesRecibidas = new ConcurrentHashMap<>()
    volatile int estadoBuro = 200
    volatile int estadoCentral = 200
    volatile long demoraBuroMs = 0L
    volatile long demoraCentralMs = 0L
    volatile String cuerpoBuro
    volatile String cuerpoCentral

    BdDatosExternos bd
    ServiciosExternosCliente externos
    List<DatosConsolidados> eventosPublicados
    MockMvc mvc

    private static Map buroBase(Map cambios = [:]) {
        [
            score             : 745,
            operacionesActivas: 2,
            deudaTotal        : 3200.50,
            deudaVencida      : 0.0,
            cuotaMensual      : 165.00,
            peorCalificacion  : 'A1',
            maxDiasMora24m    : 0,
            demandaJudicial   : false,
            consultas30d      : 1,
        ] + cambios
    }

    private static Map centralBase(Map cambios = [:]) {
        [
            operacionesActivas: 2,
            deudaTotal        : 3200.50,
            deudaVencida      : 0.0,
            cuotaMensual      : 165.00,
            peorCalificacion  : 'A1',
            maxDiasMora24m    : 0,
            demandaJudicial   : false,
        ] + cambios
    }

    @BeforeEach
    void iniciar() {
        cuerpoBuro = JsonOutput.toJson(buroBase())
        cuerpoCentral = JsonOutput.toJson(centralBase())
        hilosHttp = Executors.newCachedThreadPool()
        servidorExternos = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidorExternos.createContext("/${CEDULA}/buro") { ex ->
            llamadasBuro.incrementAndGet()
            correlacionesRecibidas.buro = ex.requestHeaders.getFirst('X-Correlation-Id') ?: ''
            if (demoraBuroMs > 0) Thread.sleep(demoraBuroMs)
            byte[] bytes = cuerpoBuro.getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(estadoBuro, bytes.length)
            ex.responseBody.withCloseable { it.write(bytes) }
        }
        servidorExternos.createContext("/${CEDULA}/central-riesgos") { ex ->
            llamadasCentral.incrementAndGet()
            correlacionesRecibidas.central = ex.requestHeaders.getFirst('X-Correlation-Id') ?: ''
            if (demoraCentralMs > 0) Thread.sleep(demoraCentralMs)
            byte[] bytes = cuerpoCentral.getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(estadoCentral, bytes.length)
            ex.responseBody.withCloseable { it.write(bytes) }
        }
        servidorExternos.executor = hilosHttp
        servidorExternos.start()

        bd = new BdDatosExternos()
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def catalogo = new CatalogoRepositorio(bd)
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def gestorTx = new GestorTxSinOp()
        def parametros = new ParametroServicio(bd, entorno) {
            @Override
            Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

            @Override
            List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def evaluaciones = new EvaluacionServicio(bd, repo, socios, catalogo,
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(),
                null, null, gestorTx, parametros, entorno)

        externos = new ServiciosExternosCliente("http://127.0.0.1:${servidorExternos.address.port}",
                new PoliticaIntegracion(1000, 450, 0, 10))
        externos.auditoria = new AuditoriaIntegracion(bd, gestorTx)

        ejecutorIntegraciones = (ThreadPoolTaskExecutor) new EjecucionConfig().integraciones()
        eventosPublicados = new CopyOnWriteArrayList<>()
        ApplicationEventPublisher publicador = new ApplicationEventPublisher() {
            @Override
            void publishEvent(Object ev) {
                if (ev instanceof DatosConsolidados) eventosPublicados << (DatosConsolidados) ev
            }
        }

        def servicio = new SolicitudServicio(bd, repo, socios, catalogo, evaluaciones, null, externos, null, null,
                publicador, ejecutorIntegraciones)

        def proxy = new ProxyFactory(new SolicitudController(servicio, repo))
        proxy.proxyTargetClass = true
        def preAuth = new PreAuthorizeAuthorizationManager()
        proxy.addAdvice({ MethodInvocation inv ->
            def decision = preAuth.authorize({ SecurityContextHolder.context.authentication }, inv)
            if (decision != null && !decision.granted) {
                throw new AuthorizationDeniedException('Access Denied', decision)
            }
            inv.proceed()
        } as MethodInterceptor)
        SolicitudController controlador = (SolicitudController) proxy.proxy

        Filter filtroContexto = { req, res, chain ->
            MDC.put('correlacion', 'corr-cu22-test')
            String rol = req.getHeader('X-Rol-Prueba')
            if (rol) {
                Jwt jwt = Jwt.withTokenValue('tok')
                        .header('alg', 'RS256')
                        .subject('analista.datos')
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .claim('rol', rol)
                        .claim('nombre', 'Analista Datos')
                        .claim('idUsuario', 4L)
                        .build()
                SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt)
            } else {
                SecurityContextHolder.context.authentication = new AnonymousAuthenticationToken(
                        'anon', 'anon', [new SimpleGrantedAuthority('ROLE_ANONYMOUS')])
            }
            try {
                chain.doFilter(req, res)
            } finally {
                SecurityContextHolder.clearContext()
                MDC.clear()
            }
        } as Filter

        mvc = MockMvcBuilders.standaloneSetup(controlador)
                .setControllerAdvice(new ManejoErrores())
                .addFilters(filtroContexto)
                .build()
    }

    @AfterEach
    void detener() {
        servidorExternos?.stop(0)
        hilosHttp?.shutdownNow()
        ejecutorIntegraciones?.destroy()
        SecurityContextHolder.clearContext()
        MDC.clear()
    }

    private List consultarExternos(String rol = 'ANALISTA') {
        def peticion = post("/api/v1/solicitudes/${ID_SOLICITUD}/datos-externos")
        if (rol) peticion.header('X-Rol-Prueba', rol)
        def resp = mvc.perform(peticion).andReturn().response
        String texto = resp.getContentAsString(StandardCharsets.UTF_8)
        [resp.status, texto ? new JsonSlurper().parseText(texto) : [:]]
    }

    private Map variablesVector() {
        assertNotNull(bd.vectorGuardado, 'Debe existir el vector consolidado en tb_feature_vector_local')
        new JsonSlurper().parseText(bd.vectorGuardado.variables as String) as Map
    }

    @Test
    void consultaEnParaleloEsperaAmbasFuentesPropagaCorrelacionYAuditaEnmascarado() {
        demoraBuroMs = 220L
        demoraCentralMs = 220L
        long t0 = System.nanoTime()
        def (int estado, Map cuerpo) = consultarExternos('ANALISTA')
        long transcurridoMs = (System.nanoTime() - t0).intdiv(1_000_000L)

        assertEquals(200, estado)
        assertEquals('3.1', cuerpo.solicitud.idSubetapa)
        assertTrue(transcurridoMs < 420L, "Las dos consultas de 220 ms deben correr en paralelo (< 420 ms): ${transcurridoMs} ms")
        assertEquals([1, 1], [llamadasBuro.get(), llamadasCentral.get()])
        assertEquals('corr-cu22-test', correlacionesRecibidas.buro)
        assertEquals('corr-cu22-test', correlacionesRecibidas.central)
        assertEquals(1, eventosPublicados.size())

        List<Map> auditIntegracion = bd.auditorias.findAll { it.entidad == 'INTEGRACION' }
        assertEquals(2, auditIntegracion.size(), 'Cada consulta externa (AVAL y SB/SEPS) debe quedar auditada')
        assertEquals(['CONSULTA_BURO_AVAL', 'CONSULTA_CENTRAL_RIESGOS'] as Set, auditIntegracion*.accion as Set)
        auditIntegracion.each { Map a ->
            assertEquals('analista.datos', a.usuario, 'El hilo paralelo conserva el usuario autenticado')
            assertTrue((a.detalle as String).contains(CEDULA_MASCARA), "Detalle enmascarado esperado en: ${a.detalle}")
            assertFalse((a.detalle as String).contains(CEDULA), "La cédula completa nunca debe aparecer en tb_auditoria: ${a.detalle}")
        }
    }

    @Test
    void consentimientoRevocadoYRolesSinPermisoResponden403SinLlamarAlBuro() {
        bd.consentimientoVigente = false
        def (int eRevocado, Map cRevocado) = consultarExternos('ANALISTA')
        assertEquals([403, 'SIN_CONSENTIMIENTO_LOPDP'], [eRevocado, cRevocado.codigo])
        assertEquals([0, 0], [llamadasBuro.get(), llamadasCentral.get()])
        assertTrue(bd.consultasExternas.empty)

        bd.consentimientoVigente = true
        ['ASESOR', 'OPERACIONES', 'CARTERA', 'COBRANZA', 'SOCIO'].each { String rol ->
            def (int eRol, Map cRol) = consultarExternos(rol)
            assertEquals([403, 'PROHIBIDO'], [eRol, cRol.codigo])
        }
        assertEquals([0, 0], [llamadasBuro.get(), llamadasCentral.get()])
    }

    @Test
    void buroSinRespuestaOFallaExternaResponde502ConservaEtapaYPermiteRepetir() {
        // 1) Demora mayor al tiempo límite de lectura (450 ms) → 502, conserva etapa 2.2 y audita enmascarado
        demoraBuroMs = 700L
        def (int eTimeout, Map cTimeout) = consultarExternos('ANALISTA')
        assertEquals([502, 'INTEGRACION'], [eTimeout, cTimeout.codigo])
        assertEquals('2.2', bd.subetapa, 'Una falla externa no cambia la etapa de la solicitud')
        assertTrue(bd.consultasExternas.empty)
        assertNull(bd.vectorGuardado)
        assertTrue(eventosPublicados.empty)

        Map fallaAuditada = bd.auditorias.find { it.accion == 'INTEGRACION_FALLA' }
        assertNotNull(fallaAuditada)
        assertTrue((fallaAuditada.detalle as String).contains(CEDULA_MASCARA), fallaAuditada.detalle as String)
        assertFalse((fallaAuditada.detalle as String).contains(CEDULA), fallaAuditada.detalle as String)

        // 2) Restablecido el servicio, el analista repite la consulta y avanza normalmente
        demoraBuroMs = 0L
        def (int eReintento, Map cReintento) = consultarExternos('ADMIN')
        assertEquals(200, eReintento)
        assertEquals('3.1', cReintento.solicitud.idSubetapa)
        assertEquals(2, bd.consultasExternas.size())
    }

    @Test
    void diferenciaScoreValidoScoreCeroScoreNullSocioDesconocido404YFalloExterno503() {
        // Caso A: score válido (745) → se conserva en consulta y pasa al vector
        cuerpoBuro = JsonOutput.toJson(buroBase(score: 745))
        assertEquals(200, consultarExternos('ANALISTA')[0])
        assertEquals(745, bd.consultasExternas.find { it.fuente == 'BURO_CREDITO' }.score_buro)
        assertEquals(745, variablesVector().scoreBuro)

        // Caso B (T-110): score numérico 0 → conserva 0 en tb_consulta_externa, normaliza a null en el vector y no es error
        bd.subetapa = '2.2'
        cuerpoBuro = JsonOutput.toJson(buroBase(score: 0))
        def (int eCero, Map cCero) = consultarExternos('ANALISTA')
        assertEquals(200, eCero)
        assertEquals('3.1', cCero.solicitud.idSubetapa)
        Map filaCero = bd.consultasExternas.find { it.fuente == 'BURO_CREDITO' }
        assertNotNull(filaCero)
        assertEquals(0, filaCero.score_buro, 'tb_consulta_externa debe conservar el valor original 0')
        assertNotEquals(null, filaCero.score_buro)
        assertNull(variablesVector().scoreBuro, 'tb_feature_vector_local normaliza score 0 a null hasta confirmación de AVAL')

        // Caso C: score null → ausencia de historial tanto en tb_consulta_externa como en el vector
        bd.subetapa = '2.2'
        cuerpoBuro = JsonOutput.toJson(buroBase(score: null))
        assertEquals(200, consultarExternos('ANALISTA')[0])
        assertNull(bd.consultasExternas.find { it.fuente == 'BURO_CREDITO' }.score_buro)
        assertNull(variablesVector().scoreBuro)

        // Caso D: HTTP 404 de AVAL (socio desconocido) con endeudamiento en SB/SEPS → sin inventar score, conserva datos SB/SEPS
        bd.subetapa = '2.2'
        bd.auditorias.clear()
        estadoBuro = 404
        cuerpoBuro = '{}'
        cuerpoCentral = JsonOutput.toJson(centralBase(deudaVencida: 180.25, cuotaMensual: 210.00, maxDiasMora24m: 35, peorCalificacion: 'C2', demandaJudicial: true))
        assertEquals(200, consultarExternos('ANALISTA')[0])
        assertNull(bd.consultasExternas.find { it.fuente == 'BURO_CREDITO' }.score_buro)
        Map vec404 = variablesVector()
        assertNull(vec404.scoreBuro)
        assertEquals(0, (vec404.deudaVencida as BigDecimal) <=> 180.25G, 'Conserva deuda vencida reportada por SB/SEPS aunque AVAL dé 404')
        assertEquals(0, (vec404.cuotaSfn as BigDecimal) <=> 210.00G)
        assertEquals(35, vec404.moraBuro24m)
        assertEquals('C', vec404.peorCalificacion)
        assertEquals(true, vec404.demandaJudicial)
        assertTrue(bd.auditorias.any { it.accion == 'CONSULTA_BURO_AVAL' && (it.detalle as String).contains('404') })

        // Caso E: HTTP 503 de AVAL (fallo técnico) → 502 Bad Gateway, jamás se confunde con socio sin historial
        bd.subetapa = '2.2'
        bd.consultasExternas.clear()
        bd.vectorGuardado = null
        estadoBuro = 503
        def (int e503, Map c503) = consultarExternos('ANALISTA')
        assertEquals([502, 'INTEGRACION'], [e503, c503.codigo])
        assertEquals('2.2', bd.subetapa)
        assertTrue(bd.consultasExternas.empty)
        assertNull(bd.vectorGuardado)
    }

    private static DataSource fuenteSimulada() {
        (DataSource) Proxy.newProxyInstance(DataSource.classLoader, [DataSource] as Class[]) { Object p, method, Object[] args ->
            if (method.name == 'getConnection') {
                AtomicBoolean cerrada = new AtomicBoolean(false)
                AtomicBoolean autoCommit = new AtomicBoolean(true)
                return Proxy.newProxyInstance(Connection.classLoader, [Connection] as Class[]) { Object c, cm, Object[] ca ->
                    switch (cm.name) {
                        case 'isValid': return !cerrada.get()
                        case 'isClosed': return cerrada.get()
                        case 'close': cerrada.set(true); return null
                        case 'getAutoCommit': return autoCommit.get()
                        case 'setAutoCommit': autoCommit.set(ca[0] as boolean); return null
                        case 'getTransactionIsolation': return Connection.TRANSACTION_READ_COMMITTED
                        case 'isReadOnly': return false
                        case 'isWrapperFor': return false
                        case 'toString': return 'ConexionSimulada'
                        case 'hashCode': return System.identityHashCode(c)
                        case 'equals': return c.is(ca[0])
                        default: return null
                    }
                }
            }
            if (method.name == 'getLoginTimeout') return 0
            if (method.name == 'isWrapperFor') return false
            if (method.name == 'toString') return 'DataSourceSimulado'
            null
        }
    }

    @Test
    void diezConsultasSimultaneasNoAgotanPoolHikariYGuardanTodasLasAuditorias() {
        HikariConfig cfg = new HikariConfig()
        cfg.dataSource = fuenteSimulada()
        cfg.maximumPoolSize = 10
        cfg.connectionTimeout = 3000L
        HikariDataSource hikari = new HikariDataSource(cfg)
        ExecutorService clientes = Executors.newFixedThreadPool(10)
        try {
            def txManager = new DataSourceTransactionManager(hikari)
            Map<Long, String> subetapas = new ConcurrentHashMap<>()
            (101L..110L).each { Long id -> subetapas[id] = '2.2' }

            def bdMulti = new BdDatosExternos() {
                @Override
                List<Map<String, Object>> lista(String sql, Map p = [:]) {
                    if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                        Long id = p.id as Long
                        String sub = subetapas[id]
                        return sub ? [[
                            idSolicitud: id, idSocio: 7L, idProducto: 1L, idEtapa: 2,
                            idSubetapa: sub, estado: 'EN_PROCESO', dictamen: null,
                            idConsentimiento: 9L, montoSolicitado: 4000.0G, plazoMeses: 24,
                        ]] : []
                    }
                    if (sql.contains('FROM v_bandeja_solicitudes')) {
                        Long id = p.id as Long
                        return [[idSolicitud: id, idSubetapa: subetapas[id] ?: '2.2', estado: 'EN_PROCESO']]
                    }
                    super.lista(sql, p)
                }

                @Override
                void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
                    subetapas[idSolicitud] = sub
                }
            }

            def repo = new SolicitudRepositorio(bdMulti)
            def socios = new SocioRepositorio(bdMulti)
            def catalogo = new CatalogoRepositorio(bdMulti)
            def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
            def parametros = new ParametroServicio(bdMulti, entorno) {
                @Override
                Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

                @Override
                List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
            }
            def evaluaciones = new EvaluacionServicio(bdMulti, repo, socios, catalogo,
                    new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(),
                    null, null, txManager, parametros, entorno)
            def extMulti = new ServiciosExternosCliente("http://127.0.0.1:${servidorExternos.address.port}",
                    new PoliticaIntegracion(1000, 1500, 0, 10))
            extMulti.auditoria = new AuditoriaIntegracion(bdMulti, txManager)
            def srvMulti = new SolicitudServicio(bdMulti, repo, socios, catalogo, evaluaciones, null, extMulti, null, null,
                    new ApplicationEventPublisher() {
                        @Override
                        void publishEvent(Object ev) {}
                    }, ejecutorIntegraciones)
            srvMulti.txManager = txManager

            demoraBuroMs = 250L
            demoraCentralMs = 250L
            CountDownLatch salida = new CountDownLatch(1)
            long t0 = System.nanoTime()
            List<CompletableFuture<Map>> futuros = (101L..110L).collect { Long id ->
                CompletableFuture.supplyAsync({
                    salida.await(5, TimeUnit.SECONDS)
                    srvMulti.validarDatosExternos(id)
                }, clientes)
            }
            salida.countDown()
            List<Map> respuestas = futuros*.get(5, TimeUnit.SECONDS)
            long transcurridoMs = (System.nanoTime() - t0).intdiv(1_000_000L)

            assertEquals(10, respuestas.size())
            assertTrue((101L..110L).every { subetapas[it] == '3.1' }, "Todas deben avanzar a 3.1: ${subetapas}")
            assertTrue(transcurridoMs < 4000L, "10 solicitudes paralelas no deben bloquearse por el pool Hikari: ${transcurridoMs} ms")
            List<Map> auditInt = bdMulti.auditorias.findAll { it.entidad == 'INTEGRACION' }
            assertEquals(20, auditInt.size(), 'Deben guardarse las 20 auditorías de integración sin agotar el pool')
            assertEquals(10, auditInt.count { it.accion == 'CONSULTA_BURO_AVAL' })
            assertEquals(10, auditInt.count { it.accion == 'CONSULTA_CENTRAL_RIESGOS' })
        } finally {
            clientes.shutdownNow()
            hikari.close()
        }
    }

    @Test
    void auditoriaConservaIpCuandoPeticionHttpEsRecicladaYReintentosCabenEn20Segundos() {
        // 1) Reintentos por defecto caben dentro del límite TIEMPO_EXTERNOS_S (20 s)
        def politicaDefecto = new PoliticaIntegracion(2000, 5000, 1, 200)
        assertTrue(politicaDefecto.duracionMaximaMs() <= SolicitudServicio.TIEMPO_EXTERNOS_S * 1000L,
                "Los reintentos deben caber en 20 s: ${politicaDefecto.duracionMaximaMs()} ms")
        String yaml = new File('src/main/resources/application.yml').getText('UTF-8')
        assertTrue(yaml.contains('PJL_INTEGRACIONES_TIEMPO_CONEXION_MS:2000'))
        assertTrue(yaml.contains('PJL_INTEGRACIONES_TIEMPO_LECTURA_MS:5000'))
        assertTrue(yaml.contains('PJL_INTEGRACIONES_REINTENTOS:1'))

        // 2) Si Tomcat recicla el HttpServletRequest antes de terminar el hilo paralelo, la auditoría conserva la IP
        AtomicBoolean reciclada = new AtomicBoolean(false)
        MockHttpServletRequest reqSimulada = new MockHttpServletRequest() {
            @Override
            String getRemoteAddr() {
                if (reciclada.get()) {
                    throw new IllegalStateException('The request object has been recycled and is no longer associated with this facade')
                }
                '198.51.100.42'
            }
        }

        RequestContextHolder.requestAttributes = new ServletRequestAttributes(reqSimulada)
        CountDownLatch requestReciclada = new CountDownLatch(1)
        try {
            // Caso A: respuesta exitosa tras reciclar el request
            estadoBuro = 200
            CompletableFuture<Map> tareaOk = CompletableFuture.supplyAsync({
                requestReciclada.await(5, TimeUnit.SECONDS)
                externos.buro(CEDULA)
            }, ejecutorIntegraciones)

            // La petición HTTP termina y Tomcat recicla el objeto antes de que el hilo audite
            reciclada.set(true)
            RequestContextHolder.resetRequestAttributes()
            requestReciclada.countDown()

            assertNotNull(tareaOk.get(5, TimeUnit.SECONDS))

            // Caso B: fallo 503 tras reciclar el request
            reciclada.set(false)
            RequestContextHolder.requestAttributes = new ServletRequestAttributes(reqSimulada)
            CountDownLatch recicladaFallo = new CountDownLatch(1)
            estadoBuro = 503
            CompletableFuture<Throwable> tareaError = CompletableFuture.supplyAsync({
                recicladaFallo.await(5, TimeUnit.SECONDS)
                assertThrows(ErrorIntegracion) { externos.buro(CEDULA) }
            }, ejecutorIntegraciones)
            reciclada.set(true)
            RequestContextHolder.resetRequestAttributes()
            recicladaFallo.countDown()
            assertNotNull(tareaError.get(5, TimeUnit.SECONDS))

            Map audOk = bd.auditorias.find { it.accion == 'CONSULTA_BURO_AVAL' }
            Map audFallo = bd.auditorias.find { it.accion == 'INTEGRACION_FALLA' }
            assertNotNull(audOk, 'Debe guardarse la auditoría de consulta exitosa aunque el request se haya reciclado')
            assertNotNull(audFallo, 'Debe guardarse la auditoría de fallo aunque el request se haya reciclado')
            assertEquals('198.51.100.42', audOk.ip_origen)
            assertEquals('198.51.100.42', audFallo.ip_origen)
        } finally {
            RequestContextHolder.resetRequestAttributes()
        }
    }
}
