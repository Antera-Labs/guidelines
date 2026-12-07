package com.plataforma.credito

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.http.Fault
import com.github.tomakehurst.wiremock.stubbing.Scenario
import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.control.CarteraServicio
import com.plataforma.credito.control.SolicitudServicio
import com.plataforma.credito.entidad.PagoIntentoRepositorio
import com.plataforma.credito.integracion.CoreBancarioCliente
import com.plataforma.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
import org.springframework.boot.test.web.server.LocalManagementPort
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.oracle.OracleContainer
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile

import java.time.Duration
import java.time.Instant

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static org.junit.jupiter.api.Assertions.*

/**
 * Bloque 1 (T01, T02) contra Oracle real: el core falla de las formas que un timeout no distingue
 * (500, conexión cortada, respuesta más lenta que el timeout de lectura, rechazo) y la conciliación
 * deja cada desembolso y cada pago en un estado final sin duplicar ni perder dinero.
 *
 * Oracle se inicializa con los mismos scripts del Compose de desarrollo (01…05). El core es WireMock.
 * Requiere Docker: `./gradlew integrationTest` o `./scripts/run-tests.sh integracion`.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ['management.server.port=0', 'management.tracing.sampling.probability=1', 'management.otlp.tracing.export.enabled=false'])
@AutoConfigureObservability
@AutoConfigureMockMvc
class FallasDelCoreTest {

    static final String RAIZ = System.getProperty('credito.raiz') ?: new File('../../..').canonicalPath
    static final String CUENTA = '4001234567'

    static final OracleContainer ORACLE = new OracleContainer(DockerImageName.parse('gvenzl/oracle-free:23-slim-faststart'))
            .withUsername('CREDITO_APP').withPassword('CreditoApp2026')
            .withEnv('NLS_LANG', 'AMERICAN_AMERICA.AL32UTF8').withEnv('TZ', 'America/Guayaquil')
            .withCopyFileToContainer(MountableFile.forHostPath("${RAIZ}/src/Database/oracle"), '/opt/credito/sql')
            .withCopyFileToContainer(MountableFile.forHostPath("${RAIZ}/deployments/configs/oracle/10_cargar_esquema.sql"),
                    '/container-entrypoint-initdb.d/10_cargar_esquema.sql')
            .withStartupTimeout(Duration.ofMinutes(10))
    static final WireMockServer CORE = new WireMockServer(options().dynamicPort())

    static {
        ORACLE.start()
        CORE.start()
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        r.add('spring.datasource.url') { ORACLE.jdbcUrl }
        r.add('spring.datasource.username') { 'CREDITO_APP' }
        r.add('spring.datasource.password') { 'CreditoApp2026' }
        r.add('credito.jwt.secreto') { 'prueba-integracion-fallas-del-core-hs256-32-bytes' }
        ['core-url', 'externos-url', 'nube-url'].each { String k -> r.add("credito.integraciones.${k}".toString()) { CORE.baseUrl() } }
        // La conciliación se invoca a mano en cada prueba
        r.add('credito.conciliacion.cada-ms') { '3600000' }
    }

    @LocalServerPort int puertoApi
    @LocalManagementPort int puertoGestion
    @Autowired MockMvc mvc
    @Autowired JwtEncoder jwt
    @Autowired JdbcTemplate jdbc
    @Autowired SolicitudServicio solicitudes
    @Autowired CarteraServicio cartera
    @Autowired PagoIntentoRepositorio intentos
    @Autowired com.plataforma.credito.entidad.SolicitudRepositorio bandejas
    @Autowired com.plataforma.credito.config.MetricasCartera metricas

    @Test
    void 'el puerto de gestión publica métricas y la API propaga la traza a la nube'() {
        CORE.stubFor(get(urlEqualTo('/informacion/avisos')).willReturn(okJson('{"avisos":[]}')))
        String traza = '0123456789abcdef0123456789abcdef'
        def peticion = new URI("http://localhost:${puertoApi}/api/v1/info/avisos").toURL().openConnection()
        peticion.setRequestProperty('traceparent', "00-${traza}-1234567890abcdef-01")
        assertEquals(200, peticion.responseCode)
        String id = peticion.getHeaderField('X-Correlation-Id')
        UUID.fromString(id)
        CORE.verify(getRequestedFor(urlEqualTo('/informacion/avisos')).withHeader('X-Correlation-Id', equalTo(id))
            .withHeader('traceparent', matching("00-${traza}-[0-9a-f]{16}-01")))
        String metricas = new URI("http://localhost:${puertoGestion}/actuator/prometheus").toURL().getText('UTF-8')
        ['http_server_requests_seconds', 'credito_integracion_latencia_seconds', 'hikaricp_connections_idle',
         'credito_integracion_circuito_abierto', 'credito_operaciones_demoradas'].each { assertTrue(metricas.contains(it), it) }
    }

    @Test
    void 'Oracle cuenta operaciones demoradas y trata los comodines de búsqueda como texto'() {
        def registro = new io.micrometer.core.instrument.simple.SimpleMeterRegistry()
        metricas.bindTo(registro)
        ['DESEMBOLSANDO', 'REVERSO_PENDIENTE'].each { estado ->
            assertTrue(registro.get('credito.operaciones.demoradas').tag('estado', estado).gauge().value() >= 0)
        }
        assertEquals(1, bandejas.bandeja([limite: 0]).size())
        ['%', '_', '!'].each { q -> assertTrue(bandejas.bandeja([q: q]).isEmpty()) }
    }

    @Test
    void 'Oracle calcula los vectores de cuota y liquida el saldo de la simulación'() {
        def vectores = new JsonSlurper().parse(new File(RAIZ, 'tests/vectores/cuotas.json'))
        vectores.casos.each { caso ->
            BigDecimal cuota = jdbc.queryForObject(
                'SELECT pkg_credito.cuota_francesa(?, ?, ?) FROM dual',
                BigDecimal, caso.monto, caso.tasaAnual, caso.plazo)
            assertEquals(0, cuota.compareTo(caso.cuota as BigDecimal), caso.toString())

            def filas = jdbc.queryForList(
                'SELECT numero, capital, cuota, saldo FROM TABLE(pkg_credito.tabla_simulada(?, ?, ?)) ORDER BY numero',
                caso.monto, caso.tasaAnual, caso.plazo)
            assertEquals(caso.plazo as int, filas.size())
            assertEquals(0, (filas.first().CUOTA as BigDecimal).compareTo(cuota))
            assertEquals(0, (filas.last().SALDO as BigDecimal).signum())
            BigDecimal capital = filas.sum { it.CAPITAL as BigDecimal } as BigDecimal
            assertEquals(0, capital.compareTo(caso.monto as BigDecimal))
        }
    }

    @Test
    void 'la simulación pública devuelve la tabla de Oracle y sus totales'() {
        CORE.stubFor(get(urlEqualTo('/informacion/productos')).willReturn(okJson(JsonOutput.toJson(
            [productos: [[id: 1, nombre: 'Prueba', montoMinimo: 100, montoMaximo: 2000,
                          plazoMaximoMeses: 24, tasaReferencial: 23.59]]]))))
        String correlacion = UUID.randomUUID().toString()
        def respuesta = mvc.perform(MockMvcRequestBuilders.post('/api/v1/info/simulacion')
            .header('X-Correlation-Id', correlacion)
            .contentType(MediaType.APPLICATION_JSON)
            .content(JsonOutput.toJson([idProducto: 1, monto: 1500, plazoMeses: 12])))
            .andReturn().response
        assertEquals(200, respuesta.status, respuesta.contentAsString)
        def resultado = new JsonSlurper().parseText(respuesta.contentAsString)
        assertEquals(correlacion, respuesta.getHeader('X-Correlation-Id'))
        CORE.verify(getRequestedFor(urlEqualTo('/informacion/productos')).withHeader('X-Correlation-Id', equalTo(correlacion)))
        assertEquals(141.54G, resultado.cuota)
        assertEquals(12, resultado.tabla.size())
        assertEquals(0, (resultado.tabla.last().saldo as BigDecimal).signum())
        assertEquals(resultado.tabla.sum { it.cuota }, resultado.totalPagar)
        assertEquals(resultado.totalPagar - resultado.monto, resultado.totalIntereses)
    }

    @BeforeEach
    void coreConCuentaDeAhorros() {
        CORE.resetAll()
        CORE.stubFor(get(urlPathMatching('/socios/.*')).willReturn(okJson(JsonOutput.toJson(
                [cuentas: [[tipo: 'AHORRO_VISTA', numero: CUENTA, saldo: 1000]]]))))
    }

    @Test
    void 'el contrato OpenAPI queda oculto fuera del simulador'() {
        def respuesta = mvc.perform(MockMvcRequestBuilders.get('/v3/api-docs')).andReturn().response
        assertTrue(respuesta.status in [401, 403, 404])
    }

    @Test
    void 'renueva una sesión una sola vez y revoca toda la familia al salir'() {
        def ingreso = auth('login', [usuario: 'dmaldonado', clave: 'Credito.2026', app: 'web'])
        assertEquals(200, ingreso[0], ingreso[1].toString())
        def sesion = ingreso[1]
        assertEquals(900, sesion.expiraEn)
        assertEquals(200, llamar(MockMvcRequestBuilders.get('/api/v1/auth/yo'), sesion.token as String)[0])
        def renovada = auth('renovar', [refreshToken: sesion.refreshToken])
        assertEquals(200, renovada[0])
        assertNotEquals(sesion.refreshToken, renovada[1].refreshToken)
        assertEquals(401, auth('renovar', [refreshToken: sesion.refreshToken])[0])
        assertEquals(204, auth('cerrar', [refreshToken: sesion.refreshToken])[0])
        assertEquals(401, auth('renovar', [refreshToken: renovada[1].refreshToken])[0])
        assertEquals(401, llamar(MockMvcRequestBuilders.get('/api/v1/auth/yo'), renovada[1].token as String)[0])
    }

    private List auth(String accion, Map datos) {
        def r = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/${accion}")
            .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(datos))).andReturn().response
        [r.status, r.contentAsString ? new JsonSlurper().parseText(r.contentAsString) : null]
    }

    @Test
    @Transactional
    void 'la desactivación y el cambio de clave revocan las sesiones emitidas'() {
        def credenciales = [usuario: 'dmaldonado', clave: 'Credito.2026', app: 'web']
        def sesion = auth('login', credenciales)[1]
        jdbc.update("UPDATE tb_usuario SET activo = 'N' WHERE usuario = 'dmaldonado'")
        jdbc.update("UPDATE tb_usuario SET activo = 'S' WHERE usuario = 'dmaldonado'")
        assertEquals(401, auth('renovar', [refreshToken: sesion.refreshToken])[0])

        def nueva = auth('login', credenciales)[1]
        jdbc.update("UPDATE tb_usuario SET clave_hash = '{noop}Nueva-clave-t09' WHERE usuario = 'dmaldonado'")
        assertEquals(401, auth('renovar', [refreshToken: nueva.refreshToken])[0])
        assertEquals(401, llamar(MockMvcRequestBuilders.get('/api/v1/auth/yo'), nueva.token as String)[0])
    }

    @Test
    @Transactional
    void 'registra el modelo activo y el resultado sombra sin cambiar el dictamen'() {
        String parametros = jdbc.queryForObject(
            "SELECT parametros FROM tb_modelo_scoring WHERE version = 'logit-credito-v1.2'", String)
        def candidato = new JsonSlurper().parseText(parametros)
        candidato.intercepto = 15
        String json = JsonOutput.toJson(candidato)
        jdbc.update('''INSERT INTO tb_modelo_scoring (version, estado, vigente_desde, parametros, hash)
            VALUES ('logit-prueba-sombra', 'SOMBRA', LOCALTIMESTAMP, ?, LOWER(RAWTOHEX(STANDARD_HASH(?, 'SHA256'))))''',
            json, json)
        def respuesta = llamar(MockMvcRequestBuilders.post('/api/v1/solicitudes/56/procesamiento'), token('ASESOR'))
        assertEquals(200, respuesta[0], respuesta[1].toString())
        def registro = jdbc.queryForMap(
            'SELECT modelo_version, modelo_sombra, score, resultado_sombra FROM tb_evaluacion WHERE id_solicitud = 56')
        def sombra = new JsonSlurper().parseText(registro.RESULTADO_SOMBRA as String)
        assertEquals('logit-credito-v1.2', registro.MODELO_VERSION)
        assertEquals('logit-prueba-sombra', registro.MODELO_SOMBRA)
        assertNotEquals((registro.SCORE as Number).intValue(), sombra.score)
        assertEquals(respuesta[1].resultado.dictamen, jdbc.queryForObject(
            "SELECT dictamen FROM tb_decision WHERE id_solicitud = 56 AND instancia = 'MATRIZ_AUTOMATICA'", String))
    }

    @Test
    void 'reintenta una lectura transitoria y conserva un solo intento por movimiento'() {
        String rutaSocio = '/socios/socio-reintento'
        CORE.stubFor(get(urlEqualTo(rutaSocio)).inScenario('lectura')
            .whenScenarioStateIs(Scenario.STARTED).willSetStateTo('recuperado')
            .willReturn(serverError()))
        CORE.stubFor(get(urlEqualTo(rutaSocio)).inScenario('lectura')
            .whenScenarioStateIs('recuperado').willReturn(okJson('{"cedula":"socio-reintento"}')))
        String rutaDebito = "/cuentas/${CUENTA}/debitos"
        CORE.stubFor(post(urlEqualTo(rutaDebito)).willReturn(serverError()))

        def cliente = new CoreBancarioCliente(CORE.baseUrl(), 1000, 1000)
        assertEquals('socio-reintento', cliente.socio('socio-reintento').cedula)
        CORE.verify(2, getRequestedFor(urlEqualTo(rutaSocio)))
        assertThrows(ErrorIntegracion) { cliente.debitar(CUENTA, 10.00G, 'referencia-t13') }
        CORE.verify(1, postRequestedFor(urlEqualTo(rutaDebito)))
    }

    @Test
    void 'un circuito abierto en el core permite consultar a los servicios externos'() {
        String rutaSocio = '/socios/socio-circuito'
        CORE.stubFor(get(urlEqualTo(rutaSocio)).willReturn(serverError()))
        CORE.stubFor(get(urlEqualTo('/socio-circuito/buro')).willReturn(okJson('{"score":720}')))
        def cliente = new CoreBancarioCliente(CORE.baseUrl(), 1000, 1000)
        def externos = new ServiciosExternosCliente(CORE.baseUrl(), 1000, 1000)

        5.times { assertThrows(ErrorIntegracion) { cliente.socio('socio-circuito') } }
        def error = assertThrows(ErrorIntegracion) { cliente.socio('socio-circuito') }
        assertEquals('Servicio temporalmente degradado.', error.message)
        CORE.verify(10, getRequestedFor(urlEqualTo(rutaSocio)))
        assertEquals(720, externos.buro('socio-circuito').score)
    }

    // ------------------------------------------------------------------ ayudas

    private String token(String rol, Long idSocio = null) {
        Instant ahora = Instant.now()
        def c = JwtClaimsSet.builder().subject("it-${rol}".toString()).issuedAt(ahora).expiresAt(ahora.plusSeconds(600))
                .claim('rol', rol).claim('nombre', "Prueba ${rol}".toString()).claim('idUsuario', 1)
        if (idSocio) c.claim('idSocio', idSocio)
        jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), c.build())).tokenValue
    }

    /** [estado HTTP, cuerpo JSON]. */
    private List llamar(MockHttpServletRequestBuilder p, String token) {
        def r = mvc.perform(p.header('Authorization', "Bearer ${token}")).andReturn().response
        [r.status, r.contentAsString ? new JsonSlurper().parseText(r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)) : null]
    }

    private List desembolsar(Long id) {
        llamar(MockMvcRequestBuilders.post("/api/v1/solicitudes/${id}/desembolso"), token('OPERACIONES'))
    }

    private List pagar(Map credito, String clave, BigDecimal monto = 10.00G) {
        llamar(MockMvcRequestBuilders.post("/api/v1/movil/creditos/${credito.id}/pagos").contentType(MediaType.APPLICATION_JSON)
                .header('Idempotency-Key', clave).content(JsonOutput.toJson([monto: monto])), token('SOCIO', credito.socio as Long))
    }

    /** Una solicitud aprobada y formalizada (aceptación, contrato, pagaré y garantías) de los datos de prueba. */
    private Long solicitudLista() {
        jdbc.queryForObject('''SELECT s.id_solicitud FROM tb_solicitud_credito s JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
                                WHERE s.estado = 'APROBADA' AND c.aceptada_socio = 'S' AND c.contrato_firmado = 'S'
                                  AND c.pagare_firmado = 'S' AND c.garantias_constituidas = 'S'
                                ORDER BY s.id_solicitud FETCH FIRST 1 ROWS ONLY''', Long)
    }

    private Map solicitud(Long id) {
        jdbc.queryForMap('SELECT estado, clave_desembolso, (SELECT COUNT(*) FROM tb_credito c WHERE c.id_solicitud = s.id_solicitud) AS creditos ' +
                'FROM tb_solicitud_credito s WHERE id_solicitud = ?', id)
    }

    /** Un crédito vigente con saldo de sobra para un pago de prueba. */
    private Map creditoVigente() {
        jdbc.queryForMap('''SELECT id_credito AS id, id_socio AS socio FROM tb_credito
                             WHERE estado = 'VIGENTE' AND pkg_credito.total_adeudado(id_credito) > 100
                             ORDER BY id_credito FETCH FIRST 1 ROWS ONLY''').collectEntries { k, v -> [(k.toLowerCase()): v] }
    }

    private int pagosConReferencia(String referencia) {
        jdbc.queryForObject('SELECT COUNT(*) FROM tb_pago WHERE referencia = ?', Integer, referencia)
    }

    private List<String> referenciasAcreditadas() {
        CORE.findAll(postRequestedFor(urlPathMatching('/cuentas/.*/acreditaciones'))).collect {
            new JsonSlurper().parseText(it.bodyAsString).referencia as String
        }
    }

    // ------------------------------------------------------------------ desembolso (T01)

    @Test
    void desembolsoConError500QuedaPendienteYLaConciliacionRegistraElCredito() {
        Long id = solicitudLista()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/acreditaciones')).willReturn(serverError()))

        def (estado, cuerpo) = desembolsar(id)
        assertEquals(504, estado)
        assertEquals('DESEMBOLSO_PENDIENTE', cuerpo.codigo)
        Map s = solicitud(id)
        assertEquals('DESEMBOLSANDO', s.ESTADO, 'ante la duda no se revierte')
        assertEquals(0, s.CREDITOS as int)

        // El core sí la había aplicado: la conciliación lo descubre y registra el crédito
        CORE.stubFor(get(urlPathEqualTo("/operaciones/${s.CLAVE_DESEMBOLSO}")).willReturn(okJson('{"comprobante":"CMP-500"}')))
        solicitudes.conciliarDesembolso(id)
        Map fin = solicitud(id)
        assertEquals('DESEMBOLSADA', fin.ESTADO)
        assertEquals(1, fin.CREDITOS as int)
        assertEquals(1, referenciasAcreditadas().size(), 'la conciliación no vuelve a acreditar')
    }

    @Test
    void desembolsoSinRespuestaYSinAcreditacionEnElCoreVuelveAAprobada() {
        Long id = solicitudLista()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/acreditaciones')).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)))

        assertEquals(504, desembolsar(id)[0])
        assertEquals('DESEMBOLSANDO', solicitud(id).ESTADO)

        CORE.stubFor(get(urlPathMatching('/operaciones/.*')).willReturn(notFound()))
        solicitudes.conciliarDesembolso(id)
        Map fin = solicitud(id)
        assertEquals('APROBADA', fin.ESTADO, 'el core no acreditó: la solicitud se puede desembolsar otra vez')
        assertNull(fin.CLAVE_DESEMBOLSO)
        assertEquals(0, fin.CREDITOS as int)
    }

    @Test
    void desembolsoLentoSeReintentaConLaMismaReferenciaYSeRegistraUnaVez() {
        Long id = solicitudLista()
        // Más lento que el timeout de lectura (8 s) de ClienteHttp
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/acreditaciones')).willReturn(okJson('{"comprobante":"CMP-LENTO"}').withFixedDelay(9000)))
        assertEquals(504, desembolsar(id)[0])

        CORE.stubFor(post(urlPathMatching('/cuentas/.*/acreditaciones')).willReturn(okJson('{"comprobante":"CMP-OK"}')))
        def (estado, cuerpo) = desembolsar(id)
        assertEquals(200, estado)
        assertNotNull(cuerpo.idCredito)

        List<String> refs = referenciasAcreditadas()
        assertEquals(2, refs.size())
        assertEquals(refs[0], refs[1], 'el reintento usa la misma referencia: el core no acredita dos veces')
        assertEquals(1, solicitud(id).CREDITOS as int)
        assertEquals(409, desembolsar(id)[0], 'una solicitud desembolsada no se vuelve a desembolsar')
    }

    @Test
    void rechazoDelCoreDevuelveLaSolicitudAAprobadaSinCredito() {
        Long id = solicitudLista()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/acreditaciones')).willReturn(
                aResponse().withStatus(422).withHeader('Content-Type', 'application/json').withBody('{"detail":"Cuenta bloqueada"}')))

        def (estado, cuerpo) = desembolsar(id)
        assertEquals(422, estado)
        assertTrue((cuerpo.detail as String).contains('Cuenta bloqueada'))
        Map s = solicitud(id)
        assertEquals('APROBADA', s.ESTADO)
        assertEquals(0, s.CREDITOS as int)
    }

    // ------------------------------------------------------------------ pago desde la app (T02)

    @Test
    void debitoConError500QuedaPendienteYLaConciliacionRegistraUnSoloPago() {
        Map cr = creditoVigente()
        String clave = UUID.randomUUID().toString()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/debitos')).willReturn(serverError()))

        def (estado, cuerpo) = pagar(cr, clave)
        assertEquals(504, estado)
        assertEquals('PAGO_PENDIENTE', cuerpo.codigo)
        assertEquals('PENDIENTE', intentos.porClave(clave).estado)
        assertEquals(409, pagar(cr, clave)[0], 'el reintento no debita mientras se confirma')
        assertEquals(1, CORE.findAll(postRequestedFor(urlPathMatching('/cuentas/.*/debitos'))).size())

        CORE.stubFor(get(urlPathEqualTo("/operaciones/APP-${clave}")).willReturn(okJson('{"comprobante":"DEB-500"}')))
        cartera.conciliarPago(intentos.porClave(clave))
        Map intento = intentos.porClave(clave)
        assertEquals('REGISTRADO', intento.estado)
        assertEquals(1, pagosConReferencia("APP-${clave}".toString()))

        def (estadoFinal, pago) = pagar(cr, clave)
        assertEquals(200, estadoFinal)
        assertEquals(intento.idPago as Long, pago.idPago as Long, 'el reintento devuelve el mismo pago')
    }

    @Test
    void debitoSinRespuestaQueElCoreNoTieneTerminaFallidoSinPago() {
        Map cr = creditoVigente()
        String clave = UUID.randomUUID().toString()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/debitos')).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)))
        assertEquals(504, pagar(cr, clave)[0])

        CORE.stubFor(get(urlPathMatching('/operaciones/.*')).willReturn(notFound()))
        cartera.conciliarPago(intentos.porClave(clave))
        assertEquals('FALLIDO', intentos.porClave(clave).estado)
        assertEquals(0, pagosConReferencia("APP-${clave}".toString()))
        assertEquals('PAGO_FALLIDO', pagar(cr, clave)[1].codigo)
    }

    @Test
    void debitoRechazadoNoRegistraPago() {
        Map cr = creditoVigente()
        String clave = UUID.randomUUID().toString()
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/debitos')).willReturn(
                aResponse().withStatus(422).withHeader('Content-Type', 'application/json').withBody('{"detail":"Saldo insuficiente"}')))

        assertEquals(422, pagar(cr, clave)[0])
        assertEquals('FALLIDO', intentos.porClave(clave).estado)
        assertEquals(0, pagosConReferencia("APP-${clave}".toString()))
    }

    @Test
    void debitoAceptadoRegistraElPagoEnOracle() {
        Map cr = creditoVigente()
        String clave = UUID.randomUUID().toString()
        BigDecimal antes = jdbc.queryForObject('SELECT pkg_credito.total_adeudado(?) FROM dual', BigDecimal, cr.id)
        CORE.stubFor(post(urlPathMatching('/cuentas/.*/debitos')).willReturn(okJson('{"comprobante":"DEB-OK"}')))

        def (estado, pago) = pagar(cr, clave, 25.00G)
        assertEquals(200, estado)
        assertNotNull(pago.idPago)
        BigDecimal despues = jdbc.queryForObject('SELECT pkg_credito.total_adeudado(?) FROM dual', BigDecimal, cr.id)
        assertEquals(0, (antes - despues).compareTo(25.00G), 'REGISTRAR_PAGO aplicó el monto completo')
    }
}
