package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.ContratosIntegracion
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import jakarta.servlet.Filter
import org.aopalliance.intercept.MethodInterceptor
import org.aopalliance.intercept.MethodInvocation
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

/**
 * US-04 · CU-2.1 (AL-39): POST /api/v1/solicitudes/{id}/datos-internos.
 * Verifica la consulta al core mediante CoreBancarioCliente (con validación de contrato core-socio),
 * la persistencia de una fila por solicitud en tb_datos_internos, el control de roles (@PreAuthorize
 * solo ANALISTA y ADMIN → 403 al resto), las precondiciones de KYC/expediente y que ningún otro
 * componente consulte directamente al core bancario.
 */
class DatosInternosTest {

    static final String CEDULA = '1145525752'
    static final Long ID_SOLICITUD = 21L

    static class BdDatosInternos extends Bd {
        String subetapa = '1.3'
        String estadoSolicitud = 'EN_PROCESO'
        String resultadoKyc = 'APROBADO'
        List<String> tiposDocumento = ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS']
        final Map<Long, Map<String, Object>> datosInternosPorSolicitud = [:]
        final List<String> efectos = []
        final List<List<String>> etapasAvanzadas = []
        final List<String> auditorias = []
        boolean documentosValidados = false
        boolean socioInactivado = false
        String estadoSocio = 'ACTIVO'

        BdDatosInternos() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return p.id == ID_SOLICITUD ? [[
                    idSolicitud: ID_SOLICITUD, idSocio: 7L, idProducto: 1L, idEtapa: 1,
                    idSubetapa: subetapa, estado: estadoSolicitud, dictamen: null,
                    idConsentimiento: 3L, montoSolicitado: 5000.0G, plazoMeses: 24,
                ]] : []
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return resultadoKyc ? [[idSolicitud: ID_SOLICITUD, resultado: resultadoKyc, codigoDactilarValidado: 'S']] : []
            }
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: CEDULA, estado: estadoSocio, agencia: 'Loja Centro']]
            }
            if (sql.contains('FROM tb_documento')) {
                return tiposDocumento.collect { String t ->
                    [idDocumento: 1L, tipo: t, nombreArchivo: "${t}.pdf".toString(), estado: documentosValidados ? 'VALIDADO' : 'RECIBIDO']
                }
            }
            if (sql.contains('FROM tb_datos_internos')) {
                Map fila = datosInternosPorSolicitud[p.id as Long]
                return fila ? [fila] : []
            }
            if (sql.contains('FROM v_bandeja_solicitudes')) {
                return [[idSolicitud: ID_SOLICITUD, idSubetapa: subetapa, estado: estadoSolicitud]]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            efectos << sql
            if (sql.contains('DELETE FROM tb_datos_internos')) {
                datosInternosPorSolicitud.remove(p.id as Long)
            }
            if (sql.contains("UPDATE tb_documento SET estado = 'VALIDADO'")) {
                documentosValidados = true
            }
            if (sql.contains("UPDATE tb_socio SET estado = 'INACTIVO'")) {
                socioInactivado = true
            }
            def cambio = sql =~ /UPDATE tb_socio SET estado = '(\w+)'/
            if (cambio && p.previo == estadoSocio) estadoSocio = cambio[0][1]
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            efectos << "INSERT ${tabla}".toString()
            if (tabla == 'tb_datos_internos') {
                datosInternosPorSolicitud[fila.id_solicitud as Long] = [
                    idSolicitud         : fila.id_solicitud,
                    antiguedadMeses     : fila.antiguedad_meses,
                    saldoAhorros        : fila.saldo_ahorros,
                    saldoCertificados   : fila.saldo_certificados,
                    saldoPlazoFijo      : fila.saldo_plazo_fijo,
                    creditosAnteriores  : fila.creditos_anteriores,
                    creditosCancelados  : fila.creditos_cancelados,
                    maxDiasMoraHistorico: fila.max_dias_mora_historico,
                    promedioDiasMora    : fila.promedio_dias_mora,
                    comportamiento      : fila.comportamiento,
                ]
            }
            if (tabla == 'tb_auditoria') {
                auditorias << (fila.accion as String)
            }
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
            etapasAvanzadas << [sub, titulo]
        }
    }

    HttpServer servidorCore
    AtomicInteger llamadasCore = new AtomicInteger()
    volatile int estadoHttpCore = 200
    volatile String cuerpoCore
    BdDatosInternos bd
    MockMvc mvc

    private static Map respuestaCoreValida(Map cambios = [:]) {
        [
            cedula         : CEDULA,
            numeroSocio    : 'PJL-010207',
            nombres        : 'María Fernanda',
            apellidos      : 'Jiménez Ochoa',
            agencia        : 'Loja Centro',
            antiguedadMeses: 64,
            estado         : 'ACTIVO',
            cuentas        : [
                [numero: '4072944452', tipo: 'AHORRO_VISTA', estado: 'ACTIVA', saldo: 347.51],
                [numero: '4072944499', tipo: 'AHORRO_VISTA', estado: 'ACTIVA', saldo: null],
                [numero: '4072944500', tipo: 'AHORRO_VISTA', estado: 'ACTIVA', saldo: 52.49],
                [numero: '4119766809', tipo: 'CERTIFICADO_APORTACION', estado: 'ACTIVA', saldo: 110.83],
                [numero: '6051387232', tipo: 'PLAZO_FIJO', estado: 'ACTIVA', saldo: 2000.00],
            ],
            historial      : [
                creditosAnteriores  : 3,
                creditosCancelados  : 3,
                maxDiasMoraHistorico: 5,
                promedioDiasMora    : 1.25,
                comportamiento      : 'EXCELENTE',
            ],
        ] + cambios
    }

    @BeforeEach
    void iniciar() {
        cuerpoCore = JsonOutput.toJson(respuestaCoreValida())
        servidorCore = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidorCore.createContext("/socios/${CEDULA}") { ex ->
            llamadasCore.incrementAndGet()
            byte[] bytes = cuerpoCore.getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(estadoHttpCore, bytes.length)
            ex.responseBody.withCloseable { it.write(bytes) }
        }
        servidorCore.start()

        bd = new BdDatosInternos()
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def core = new CoreBancarioCliente("http://127.0.0.1:${servidorCore.address.port}", new PoliticaIntegracion(1000, 2000, 0, 0))
        def servicio = new SolicitudServicio(bd, repo, socios, null, null, core, null, null, null, null, null)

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

        Filter filtroJwt = { req, res, chain ->
            String rol = req.getHeader('X-Rol-Prueba')
            if (rol) {
                Jwt jwt = Jwt.withTokenValue('tok')
                        .header('alg', 'RS256')
                        .subject('analista.pjl')
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .claim('rol', rol)
                        .claim('nombre', 'Analista PJL')
                        .claim('idUsuario', 2L)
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
            }
        } as Filter

        mvc = MockMvcBuilders.standaloneSetup(controlador)
                .setControllerAdvice(new ManejoErrores())
                .addFilters(filtroJwt)
                .build()
    }

    @AfterEach
    void detener() {
        servidorCore?.stop(0)
        SecurityContextHolder.clearContext()
    }

    private List consultar(String rol, Long id = ID_SOLICITUD) {
        def peticion = post("/api/v1/solicitudes/${id}/datos-internos")
        if (rol) peticion.header('X-Rol-Prueba', rol)
        def resp = mvc.perform(peticion).andReturn().response
        String texto = resp.getContentAsString(StandardCharsets.UTF_8)
        [resp.status, texto ? new JsonSlurper().parseText(texto) : [:]]
    }

    @Test
    void consultaCorrectaConAnalistaResponde200YGuardaUnaFilaEnTbDatosInternos() {
        ['ANALISTA', 'ANALISTA'].each { String rol ->      // repetirla no agrega otra fila
            bd.subetapa = '1.3'
            def (int estado, Map cuerpo) = consultar(rol)
            assertEquals(200, estado, "Rol ${rol} debe poder consultar datos internos")
            assertEquals('2.2', cuerpo.solicitud.idSubetapa)

            Map guardado = bd.datosInternosPorSolicitud[ID_SOLICITUD]
            assertNotNull(guardado)
            assertEquals(1, bd.datosInternosPorSolicitud.size(), 'tb_datos_internos mantiene una sola fila por solicitud')
            assertEquals(64, guardado.antiguedadMeses)
            assertEquals(0, (guardado.saldoAhorros as BigDecimal) <=> 400.00G, 'Suma cuentas AHORRO_VISTA ignorando saldos nulos')
            assertEquals(0, (guardado.saldoCertificados as BigDecimal) <=> 110.83G)
            assertEquals(0, (guardado.saldoPlazoFijo as BigDecimal) <=> 2000.00G)
            assertEquals(3, guardado.creditosAnteriores)
            assertEquals(3, guardado.creditosCancelados)
            assertEquals(5, guardado.maxDiasMoraHistorico)
            assertEquals(0, (guardado.promedioDiasMora as BigDecimal) <=> 1.25G)
            assertEquals('EXCELENTE', guardado.comportamiento)
        }
        assertFalse(bd.documentosValidados, 'Consultar el core no valida documentos: lo hace una persona')
        assertTrue(bd.auditorias.contains('DATOS_INTERNOS'), 'La consulta queda registrada en tb_auditoria')
        assertEquals(2, llamadasCore.get())
    }

    @Test
    void rolSinPermisoResponde403YNoConsultaElCoreNiEscribeEnOracle() {
        ['ASESOR', 'OPERACIONES', 'RIESGO', 'COMITE', 'JEFE_AGENCIA', 'CARTERA', 'COBRANZA', 'SOCIO'].each { String rol ->
            def (int estado, Map cuerpo) = consultar(rol)
            assertEquals([403, 'PROHIBIDO'], [estado, cuerpo.codigo], "Rol ${rol} no debe acceder a datos-internos")
        }
        def (int sinSesion, Map cuerpoSinSesion) = consultar(null)
        assertEquals([403, 'PROHIBIDO'], [sinSesion, cuerpoSinSesion.codigo])
        assertEquals(0, llamadasCore.get(), 'Ningún intento sin permiso debe contactar al core bancario')
        assertEquals([:], bd.datosInternosPorSolicitud)
        assertEquals([], bd.efectos)
    }

    @Test
    void exigeKycAprobadoYExpedienteCompletoAntesDeConsultarElCore() {
        bd.subetapa = '1.2'
        def (int eSubetapa, Map cSubetapa) = consultar('ANALISTA')
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [eSubetapa, cSubetapa.codigo])
        assertTrue((cSubetapa.detail as String).contains('KYC'))

        bd.subetapa = '1.3'
        bd.resultadoKyc = 'OBSERVADO'
        def (int eKycObs, Map cKycObs) = consultar('ANALISTA')
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [eKycObs, cKycObs.codigo])

        bd.resultadoKyc = 'APROBADO'
        bd.tiposDocumento = ['CEDULA']
        def (int eDocs, Map cDocs) = consultar('ANALISTA')
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [eDocs, cDocs.codigo])
        assertTrue((cDocs.detail as String).contains('planilla de servicio básico'))
        assertTrue((cDocs.detail as String).contains('respaldo de ingresos'))

        assertEquals(0, llamadasCore.get(), 'Sin KYC aprobado o sin expediente completo no se consulta al core')
        assertEquals([:], bd.datosInternosPorSolicitud)
    }

    @Test
    void controlaSocioInactivoSocioDesconocidoEtapaCerradaYContratoDelCore() {
        // Socio inactivo en el core: persiste perfil y actualiza tb_socio a INACTIVO
        cuerpoCore = JsonOutput.toJson(respuestaCoreValida(
                estado: 'INACTIVO',
                historial: [creditosAnteriores: 0, creditosCancelados: 0, maxDiasMoraHistorico: 0, comportamiento: null]
        ))
        def (int okInactivo, Map cuerpoInactivo) = consultar('ANALISTA')
        assertEquals(200, okInactivo)
        assertEquals('SIN_HISTORIAL', cuerpoInactivo.datosInternos.comportamiento)
        assertTrue(bd.socioInactivado)

        // Etapa posterior a 2.2: 409 Conflicto sin reconsultar al core
        bd.subetapa = '3.1'
        int llamadasPrevias = llamadasCore.get()
        def (int eConflicto, Map cConflicto) = consultar('ANALISTA')
        assertEquals([409, 'ESTADO_INVALIDO'], [eConflicto, cConflicto.codigo])
        assertEquals(llamadasPrevias, llamadasCore.get())

        // Socio desconocido en el core (404): 422 Regla de negocio
        bd.subetapa = '2.1'
        estadoHttpCore = 404
        cuerpoCore = '{}'
        def (int eNoSocio, Map cNoSocio) = consultar('ANALISTA')
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [eNoSocio, cNoSocio.codigo])

        // Respuesta fuera del contrato core-socio (comportamiento inválido): 502 Bad Gateway
        estadoHttpCore = 200
        cuerpoCore = JsonOutput.toJson(respuestaCoreValida(
                historial: [creditosAnteriores: 1, creditosCancelados: 1, maxDiasMoraHistorico: 0, comportamiento: 'FUERA_DE_DOMINIO']
        ))
        def (int eContrato, Map cContrato) = consultar('ANALISTA')
        assertEquals([502, 'INTEGRACION'], [eContrato, cContrato.codigo])
    }

    @Test
    void elEstadoDelSocioSigueAlCoreEnAmbosSentidosYRespetaUnBloqueo() {
        def consultarCon = { String local, String delCore ->
            bd.subetapa = '1.3'
            bd.estadoSocio = local
            bd.auditorias.clear()
            cuerpoCore = JsonOutput.toJson(respuestaCoreValida(estado: delCore))
            assertEquals(200, consultar('ANALISTA')[0])
            [bd.estadoSocio, bd.auditorias.contains('SINCRONIZAR_ESTADO_SOCIO')]
        }
        assertEquals(['ACTIVO', true], consultarCon('INACTIVO', 'ACTIVO'))
        assertEquals(['INACTIVO', true], consultarCon('ACTIVO', 'INACTIVO'))
        assertEquals(['ACTIVO', false], consultarCon('ACTIVO', 'ACTIVO'))
        assertEquals(['INACTIVO', false], consultarCon('INACTIVO', 'INACTIVO'))
        ['ACTIVO', 'INACTIVO'].each { assertEquals(['BLOQUEADO', false], consultarCon('BLOQUEADO', it)) }
    }

    /** Un core que omite el comportamiento de un socio con créditos no lo convierte en un socio sin historial. */
    @Test
    void comportamientoNoInformadoSeDistingueDeUnSocioSinHistorial() {
        Map conCreditos = [creditosAnteriores: 2, creditosCancelados: 1, maxDiasMoraHistorico: 45]
        Map sinCreditos = [creditosAnteriores: 0, creditosCancelados: 0, maxDiasMoraHistorico: 0]
        [
            [conCreditos, 'NO_INFORMADO'], [conCreditos + [comportamiento: null], 'NO_INFORMADO'],
            [sinCreditos, 'SIN_HISTORIAL'], [sinCreditos + [comportamiento: null], 'SIN_HISTORIAL'],
            [conCreditos + [comportamiento: 'DEFICIENTE'], 'DEFICIENTE'],
        ].each { Map historial, String esperado ->
            bd.subetapa = '1.3'
            cuerpoCore = JsonOutput.toJson(respuestaCoreValida(historial: historial))
            def (int estado, Map cuerpo) = consultar('ANALISTA')
            assertEquals([200, esperado], [estado, cuerpo.datosInternos.comportamiento], "${historial}")
        }
    }

    /** El contrato admite null también para un validador estándar: `enum` se comprueba aparte de `type`. */
    @Test
    void elContratoDelCoreDeclaraNullEnElEnumDeComportamiento() {
        Map contrato = ContratosIntegracion.esquema('core-socio')
        // Con get(): en Groovy, mapa['properties'] devuelve las propiedades del objeto y no la clave
        Map historial = (contrato.get('properties') as Map).historial as Map
        Map comportamiento = (historial.get('properties') as Map).comportamiento as Map
        assertTrue('null' in (comportamiento['type'] as List))
        assertTrue((comportamiento['enum'] as List).contains(null))
    }

    /** Únicas direcciones absolutas que usan los demás componentes: el espacio de nombres de SVG y la propia core-api. */
    static final List<String> DIRECCIONES_PERMITIDAS = ['http://www.w3.org/', 'https://${cfg.dominios[0]}/api/v1']
    static final Pattern DIRECCION = ~/(?i)\b(?:https?|wss?):\/\/[^\s"'`<>]*/
    static final Pattern AJUSTE_DEL_CORE = ~/(?i)\/sim\/core|core[\w.-]*ur[il]\b/
    static final Pattern CLIENTE_HTTP_PYTHON = ~/(?m)^\s*(?:import|from)\s+(?:requests|httpx|aiohttp|urllib3?|http\.client|socket)\b/

    /** Lo que permitiría a un componente salir hacia el core sin pasar por core-api. */
    private static List<String> salidasNoPermitidas(String contenido) {
        contenido.findAll(DIRECCION).findAll { String url -> !DIRECCIONES_PERMITIDAS.any { url.startsWith(it) } } +
                contenido.findAll(AJUSTE_DEL_CORE) + contenido.findAll(CLIENTE_HTTP_PYTHON)
    }

    @Test
    void soloCoreApiConsultaDirectamenteAlCoreBancario() {
        // El detector reconoce otras direcciones y otras variables, no solo las que existen hoy
        ["fetch('https://core.pjl.coop/socios/1')", 'process.env.CORE_BANCARIO_URL', "leer('core-url')", 'http://localhost:8080/sim/core',
         'import httpx', 'from urllib.request import urlopen'].each { assertNotEquals([], salidasNoPermitidas(it), it) }
        ["api('/core/socios/1')", 'xmlns="http://www.w3.org/2000/svg"', 'import json'].each { assertEquals([], salidasNoPermitidas(it), it) }

        List<Path> otrosComponentes = ['../web-trx/src', '../app-socio/src', '../app-nativa/src', '../scoring-ml']
                .collect { Path.of(it) }
                .findAll { Files.exists(it) }
        assertNotEquals([], otrosComponentes, 'Deben existir los directorios de los demás componentes del monorepo')
        Map<String, List<String>> violaciones = [:]
        otrosComponentes.each { Path raiz ->
            Files.walk(raiz).withCloseable { stream ->
                stream.filter { Files.isRegularFile(it) }.forEach { Path archivo ->
                    String nombre = archivo.fileName
                    if (!(nombre ==~ /.*\.(ts|tsx|js|mjs|py|html)/) || nombre ==~ /.*\.(spec|test)\.tsx?/) return
                    List<String> salidas = salidasNoPermitidas(Files.readString(archivo, StandardCharsets.UTF_8))
                    if (salidas) violaciones[archivo as String] = salidas
                }
            }
        }
        assertEquals([:], violaciones, 'Solo core-api puede conectarse al core bancario')
    }
}
