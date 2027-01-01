package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow
import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.AccesosDenegados
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.control.SesionServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.AuthController
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.CannotGetJdbcConnectionException
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockServletContext
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

import java.security.KeyPair
import java.sql.SQLException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * La sesión se comprueba con la cuenta en cada petición: salir, cambiar la clave, desactivar la cuenta o cambiar su
 * rol o su agencia responde 401 desde la petición siguiente. Cadena de seguridad y JWT reales; solo Oracle está simulado.
 */
class SesionTest {

    static class BdFalsa extends Bd {
        final Map cuenta = [idUsuario: 7L, usuario: 'ana', nombreCompleto: 'Ana', rol: 'ASESOR', agencia: 'Matriz', claveHash: 'h:correcta',
                            activo: true, versionSesion: 0L, ultimoAcceso: null]
        final List<String> bitacora = []
        int consultas = 0
        boolean caida = false

        BdFalsa() { super(null) }

        @Override
        Map uno(String sql, Map p = [:]) {
            if (caida) throw new CannotGetJdbcConnectionException('jdbc:oracle:thin:@//base-interna', new SQLException('ORA-12541 TB_USUARIO'))
            if (sql.contains('tb_recuperacion_clave')) return cuenta + [idRecuperacion: 1L]
            if (sql.contains('version_sesion')) consultas++
            p.id == 7L ? cuenta : null
        }

        @Override
        Object valor(String sql, Map p = [:]) { null }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('version_sesion = version_sesion + 1')) cuenta.versionSesion++
            if (sql.contains('SET ultimo_acceso')) cuenta.ultimoAcceso = LocalDateTime.now()
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { bitacora << "${usuario} ${accion}".toString() }
    }

    static final BdFalsa BD = new BdFalsa()
    static final PasswordEncoder ENCODER = new PasswordEncoder() {
        String encode(CharSequence c) { "h:${c}" }
        boolean matches(CharSequence c, String h) { h == "h:${c}" }
    }
    static final KeyPair CLAVES = DecodificadorJwtTest.par()

    @EnableWebMvc
    @org.springframework.context.annotation.Configuration
    @org.springframework.context.annotation.Import([SeguridadConfig, AuthController, ManejoErrores])
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class Contexto {
        @org.springframework.context.annotation.Bean Bd bd() { BD }

        @org.springframework.context.annotation.Bean SocioRepositorio socios(Bd bd) {
            new SocioRepositorio(bd) {
                @Override
                Map usuario(String u) { u == 'ana' ? new HashMap(BD.cuenta) : null }
            }
        }

        @org.springframework.context.annotation.Bean RecuperacionClaveServicio recuperacion(Bd bd) {
            new RecuperacionClaveServicio(bd, ENCODER, null, 'http://web.test', 'http://app.test', 'no-responder@pjl-credito.test', 30)
        }

        @org.springframework.context.annotation.Bean AutenticacionServicio autenticacion(SocioRepositorio s, JwtEncoder jwt, Bd bd, RecuperacionClaveServicio r) {
            new AutenticacionServicio(s, ENCODER, jwt, bd, new BloqueoAcceso(bd, 15, 30), r, 15L)
        }

        @org.springframework.context.annotation.Bean SesionServicio sesion(JwtEncoder jwt, Bd bd) { new SesionServicio(jwt, bd, 15L, 8L) }

        @org.springframework.context.annotation.Bean AccesosDenegados accesosDenegados(Bd bd) {
            new AccesosDenegados(new AuditoriaSeguridad(bd, null))
        }
    }

    AnnotationConfigWebApplicationContext ctx
    MockMvc mvc
    JwtEncoder jwt
    JwtDecoder decodificador
    SesionServicio sesion

    @BeforeEach
    void iniciar() {
        BD.cuenta.putAll([activo: true, versionSesion: 0L, rol: 'ASESOR', agencia: 'Matriz', ultimoAcceso: null, claveHash: 'h:correcta'])
        BD.bitacora.clear()
        ctx = new AnnotationConfigWebApplicationContext(servletContext: new MockServletContext())
        def env = new MockEnvironment().withProperty('pjl.cors', 'http://localhost')
                .withProperty('pjl.jwt.clave-privada', Base64.encoder.encodeToString(CLAVES.private.encoded))
                .withProperty('pjl.jwt.clave-publica', Base64.encoder.encodeToString(CLAVES.public.encoded))
        ctx.environment = env
        ctx.register(Contexto)
        ctx.refresh()
        mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters(ctx.getBean('springSecurityFilterChain', jakarta.servlet.Filter)).build()
        jwt = ctx.getBean(JwtEncoder)
        decodificador = ctx.getBean(JwtDecoder)
        sesion = ctx.getBean(SesionServicio)
    }

    @AfterEach
    void cerrar() { ctx.close() }

    private Map ingresar() {
        def r = mvc.perform(post('/api/v1/auth/login').contentType('application/json').content('{"usuario":"ana","clave":"correcta","app":"web"}')).andReturn().response
        assertEquals(200, r.status, r.contentAsString)
        new JsonSlurper().parseText(r.contentAsString) as Map
    }

    private int yo(String token) { mvc.perform(get('/api/v1/auth/yo').header('Authorization', "Bearer ${token}")).andReturn().response.status }

    private def enviar(String ruta, String token) { mvc.perform(post("/api/v1/auth/${ruta}").header('Authorization', "Bearer ${token}")).andReturn().response }

    @Test
    void cadaPeticionComparaLaSesionConLaCuenta() {
        String t = ingresar().token
        int antes = BD.consultas
        assertEquals([200, 200], [yo(t), yo(t)])
        assertEquals(antes + 2, BD.consultas, 'Una consulta por petición, sin caché')
        [[activo: false], [versionSesion: 1L], [rol: 'ANALISTA'], [agencia: 'Norte']].each { Map cambio ->
            Map previo = cambio.collectEntries { k, v -> [k, BD.cuenta[k]] }
            BD.cuenta.putAll(cambio)
            assertEquals(401, yo(t), "${cambio}")
            BD.cuenta.putAll(previo)
            assertEquals(200, yo(t))
        }
        BD.cuenta.activo = 'N'
        assertEquals(401, yo(t))
    }

    @Test
    void unRechazoDeLasReglasDeRutaQuedaAnotado() {
        String token = ingresar().token
        def r = mvc.perform(get('/api/v1/movil/avisos').header('Authorization', "Bearer ${token}")).andReturn().response
        assertEquals(403, r.status)
        assertEquals(1, BD.bitacora.count { it == 'ana ACCESO_DENEGADO' })
    }

    @Test
    void siOracleNoRespondeEs503SinElDetalle() {
        String token = ingresar().token
        BD.caida = true
        try {
            def r = mvc.perform(get('/api/v1/auth/yo').header('Authorization', "Bearer ${token}")).andReturn().response
            assertEquals([503, 'BASE_DE_DATOS'], [r.status, (new JsonSlurper().parseText(r.contentAsString) as Map).codigo])
            assertTrue(!r.contentAsString.contains('ORA-') && !r.contentAsString.contains('jdbc'))
        } finally {
            BD.caida = false
        }
        assertEquals(200, yo(token))
    }

    @Test
    void salirCierraTodasLasSesionesDeLaCuenta() {
        String uno = ingresar().token
        String dos = ingresar().token
        assertEquals(204, enviar('salir', uno).status)
        assertEquals([401, 401], [yo(uno), yo(dos)])
        assertEquals(401, enviar('renovar', uno).status)
        assertTrue(BD.bitacora.contains('ana SALIR'))
        assertEquals(200, yo(ingresar().token as String))
        assertEquals(401, mvc.perform(post('/api/v1/auth/salir')).andReturn().response.status)
    }

    @Test
    void laClaveNuevaCierraLasSesionesAbiertas() {
        String t = ingresar().token
        ctx.getBean(RecuperacionClaveServicio).restablecer('x' * 43, 'Lorente-Segura-2026')
        assertEquals(401, yo(t))
    }

    @Test
    void renovarConservaElIngresoYNoPasaDeLaDuracionMaxima() {
        Map r = ingresar()
        assertEquals(900, r.expiraEn)
        Jwt original = decodificador.decode(r.token as String)
        def respuesta = enviar('renovar', r.token as String)
        assertEquals(200, respuesta.status)
        Map nueva = new JsonSlurper().parseText(respuesta.contentAsString) as Map
        Jwt renovado = decodificador.decode(nueva.token as String)
        assertEquals(900, nueva.expiraEn)
        ['ingreso', 'ver', 'idUsuario', 'rol', 'agencia', 'nombre', 'sub'].each { assertEquals(original.claims[it] as String, renovado.claims[it] as String, it) }

        def conIngreso = { Duration hace ->
            Jwt.withTokenValue('t').header('alg', 'RS256').claims { c ->
                c.putAll(original.claims); c.put('ingreso', Instant.now().minus(hace).epochSecond)
            }.build()
        }
        long resta = sesion.renovar(conIngreso(Duration.ofMinutes(475))).expiraEn as long
        assertTrue(resta > 280 && resta <= 300, "${resta}")
        def e = assertThrows(ErrorNegocio) { sesion.renovar(conIngreso(Duration.ofMinutes(481))) }
        assertEquals([401, 'SESION_MAXIMA'], [e.estado.value(), e.codigo])
    }

    /** Si la cuenta sale mientras se renueva, el token nuevo nace con la versión anterior. */
    @Test
    void renovarNoRevivaUnaSesionCerrada() {
        Jwt t = decodificador.decode(ingresar().token as String)
        sesion.salir(t)
        String nuevo = sesion.renovar(t).token
        assertThrows(JwtException) { decodificador.decode(nuevo) }
    }

    @Test
    void losTokensDelProveedorDeIdentidadNoSeRenuevanNiTocanLaCuenta() {
        Jwt idp = Jwt.withTokenValue('t').header('alg', 'RS256').subject('jperez').claim('rol', 'ANALISTA').claim('origen', 'IDP').build()
        assertThrows(ErrorNegocio) { sesion.renovar(idp) }
        assertDoesNotThrow({ sesion.salir(idp) } as org.junit.jupiter.api.function.Executable)
        assertEquals(0L, BD.cuenta.versionSesion)
    }

    @Test
    void unTokenSinVersionNoVale() {
        String t = DecodificadorJwtTest.firmar(CLAVES, [sub: 'ana', rol: 'ASESOR', idUsuario: 7L, agencia: 'Matriz'])
        assertEquals(401, yo(t))
    }

    @Test
    void elIngresoInformaElAnteriorSiEsReciente() {
        assertNull(ingresar().ingresoAnterior)
        assertNotNull(ingresar().ingresoAnterior)
        BD.cuenta.ultimoAcceso = LocalDateTime.now().minusHours(9)
        assertNull(ingresar().ingresoAnterior)
    }

    @Test
    void elIngresoAnteriorSigueLaDuracionMaximaConfigurada() {
        ctx.getBean(AutenticacionServicio).maximoHoras = 2
        BD.cuenta.ultimoAcceso = LocalDateTime.now().minusHours(3)
        assertNull(ingresar().ingresoAnterior)
        BD.cuenta.ultimoAcceso = LocalDateTime.now().minusHours(1)
        assertNotNull(ingresar().ingresoAnterior)
    }
}
