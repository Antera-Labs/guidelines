package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.AvisoServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.control.SesionServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.AuthController
import ec.coop.pjl.credito.frontera.MovilController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockServletContext
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

import java.security.KeyPair
import java.time.LocalDateTime

/**
 * Ingreso del socio: aviso de cada ingreso, ingreso anterior, cambio de clave con sesión, caducidad de la clave y
 * bandeja de avisos. Cadena de seguridad y JWT reales; solo Oracle está simulado.
 */
class SesionSocioTest {

    static final String NUEVA = 'Lorente-Segura-2026'

    static class BdFalsa extends Bd {
        Map cuenta = [:]
        final List<Map> avisos = []
        final List<String> bitacora = []
        final List<String> sentencias = []
        Closure alLeerUsuario

        BdFalsa() { super(null) }

        void reiniciar() {
            cuenta = [idUsuario: 9L, usuario: '1100000007', nombreCompleto: 'Eva', rol: 'SOCIO', agencia: null, idSocio: 4L,
                      claveHash: 'h:Anterior-2025', activo: true, versionSesion: 0L, ultimoAcceso: null, ingresoAnterior: null,
                      claveCambiada: LocalDateTime.now(), intentos: 0]
            avisos.clear(); bitacora.clear(); sentencias.clear()
        }

        @Override
        Map uno(String sql, Map p = [:]) { p.id == 9L ? cuenta : null }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('clave_cambiada <=')) return cuenta.claveCambiada <= LocalDateTime.now().minusDays(p.d as long) ? 1L : 0L
            null
        }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            sentencias << sql
            avisos.findAll { it.idSocio == p.s }.collect { new LinkedHashMap(it.findAll { k, v -> k != 'idSocio' }) }
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            sentencias << sql
            if (sql.contains('AND version_sesion = :v')) {
                if (!cuenta.activo || cuenta.versionSesion != p.v) return 0
            }
            if (sql.contains('INSERT INTO int_aviso')) {
                avisos << [idAviso: avisos.size() + 1L, idSocio: p.s, tipo: p.t, resultado: p.r, referencia: p.f, monto: p.m,
                           ocurrido: LocalDateTime.now(), leido: null]
            }
            if (sql.contains('UPDATE int_aviso SET leido')) avisos.findAll { it.idSocio == p.s }.each { it.leido = LocalDateTime.now() }
            if (sql.contains('ingreso_anterior = ultimo_acceso')) {
                cuenta.ingresoAnterior = cuenta.ultimoAcceso; cuenta.ultimoAcceso = LocalDateTime.now()
            }
            if (sql.contains('SET clave_hash')) {
                cuenta.claveHash = p.h
                if (sql.contains('clave_cambiada = LOCALTIMESTAMP')) cuenta.claveCambiada = LocalDateTime.now()
            }
            if (sql.contains('version_sesion = version_sesion + 1')) cuenta.versionSesion++
            if (sql.contains('intentos_fallidos + 1')) cuenta.intentos++
            if (sql.contains('intentos_fallidos = 0, bloqueado_hasta = NULL')) return cuenta.intentos >= 3 ? 0 : 1
            if (sql.contains('= :maximo + 1')) return cuenta.intentos == 3 ? 1 : 0
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { bitacora << accion }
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
                Map usuario(String u) {
                    BD.alLeerUsuario?.call()
                    u == BD.cuenta.usuario ? new HashMap(BD.cuenta) : null
                }

                @Override
                Map porId(Long id) { [:] }
            }
        }

        @org.springframework.context.annotation.Bean RecuperacionClaveServicio recuperacion(Bd bd) {
            new RecuperacionClaveServicio(bd, ENCODER, null, 'http://web.test', 'http://app.test', 'no-responder@pjl-credito.test', 30)
        }

        @org.springframework.context.annotation.Bean AutenticacionServicio autenticacion(SocioRepositorio s, JwtEncoder jwt, Bd bd, RecuperacionClaveServicio r) {
            new AutenticacionServicio(s, ENCODER, jwt, bd, new BloqueoAcceso(bd, 15, 30), r, 15L)
        }

        @org.springframework.context.annotation.Bean SesionServicio sesion(JwtEncoder jwt, Bd bd) { new SesionServicio(jwt, bd, 15L, 8L) }

        @org.springframework.context.annotation.Bean AvisoServicio avisos(Bd bd) { new AvisoServicio(bd) }

        @org.springframework.context.annotation.Bean ec.coop.pjl.credito.control.DerechosTitularServicio derechos(Bd bd) {
            new ec.coop.pjl.credito.control.DerechosTitularServicio(bd, null, null, null, null, null, new ValidacionesServidorTest.TxSinOp())
        }

        @org.springframework.context.annotation.Bean MovilController movil() { new MovilController(null, null, null, null, null, null, null, null) }
    }

    AnnotationConfigWebApplicationContext ctx
    MockMvc mvc

    @BeforeEach
    void iniciar() {
        BD.reiniciar()
        ctx = new AnnotationConfigWebApplicationContext(servletContext: new MockServletContext())
        ctx.environment = new MockEnvironment().withProperty('pjl.cors', 'http://localhost')
                .withProperty('pjl.jwt.clave-privada', Base64.encoder.encodeToString(CLAVES.private.encoded))
                .withProperty('pjl.jwt.clave-publica', Base64.encoder.encodeToString(CLAVES.public.encoded))
        ctx.register(Contexto)
        ctx.refresh()
        mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters(ctx.getBean('springSecurityFilterChain', jakarta.servlet.Filter)).build()
    }

    @AfterEach
    void cerrar() { ctx.close() }

    private List pedir(def peticion, String token = null, Map cuerpo = null) {
        if (token) peticion.header('Authorization', "Bearer ${token}")
        if (cuerpo != null) peticion.contentType('application/json').content(JsonOutput.toJson(cuerpo))
        def r = mvc.perform(peticion).andReturn().response
        [r.status, r.contentAsString ? new JsonSlurper().parseText(r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)) : null]
    }

    private Map ingresar(String clave = 'Anterior-2025') {
        def (estado, cuerpo) = pedir(post('/api/v1/auth/login'), null, [usuario: '1100000007', clave: clave, app: 'movil'])
        assertEquals(200, estado, "${cuerpo}")
        cuerpo as Map
    }

    private List cambiar(String token, String actual, String nueva) {
        pedir(post('/api/v1/auth/clave'), token, [claveActual: actual, claveNueva: nueva])
    }

    @Test
    void cadaIngresoDelSocioQuedaAvisadoYMuestraElAnterior() {
        String token = ingresar().token
        assertNull((pedir(get('/api/v1/auth/yo'), token)[1] as Map).ingresoAnterior)
        String otro = ingresar().token
        Map yo = pedir(get('/api/v1/auth/yo'), otro)[1] as Map
        assertNotNull(yo.ingresoAnterior)
        assertNotNull(yo.claveVence)
        assertEquals([['INGRESO', 'REALIZADO', 4L]] * 2, BD.avisos.collect { [it.tipo, it.resultado, it.idSocio] })
        assertEquals(2, BD.avisos*.referencia.toSet().size())
        assertEquals(200, pedir(post('/api/v1/auth/renovar'), otro)[0])
        assertEquals(2, BD.avisos.size(), 'renovar no es un ingreso')
    }

    @Test
    void cambiarLaClaveCierraLasDemasSesionesYAvisa() {
        String otra = ingresar().token
        String token = ingresar().token
        BD.cuenta.claveCambiada = LocalDateTime.now().minusDays(100)
        def (estado, cuerpo) = cambiar(token, 'Anterior-2025', NUEVA)
        assertEquals(200, estado, "${cuerpo}")
        assertEquals("h:${NUEVA}".toString(), BD.cuenta.claveHash)
        assertTrue(BD.cuenta.claveCambiada > LocalDateTime.now().minusMinutes(1))
        assertEquals(401, pedir(get('/api/v1/auth/yo'), otra)[0])
        assertEquals(401, pedir(get('/api/v1/auth/yo'), token)[0])
        assertEquals(200, pedir(get('/api/v1/auth/yo'), cuerpo.token as String)[0])
        assertEquals('CLAVE', BD.avisos.last().tipo)
        assertTrue(BD.bitacora.contains('CAMBIAR_CLAVE'))
    }

    @Test
    void unaSesionCerradaMientrasCambiaLaClaveNoLaCambia() {
        String token = ingresar().token
        BD.alLeerUsuario = { BD.cuenta.versionSesion++ }
        try {
            assertEquals(409, cambiar(token, 'Anterior-2025', NUEVA)[0])
        } finally {
            BD.alLeerUsuario = null
        }
        assertEquals('h:Anterior-2025', BD.cuenta.claveHash)
    }

    @Test
    void laClaveNuevaCumpleLaPoliticaYNoRepiteLaActual() {
        String token = ingresar().token
        ['corta1', 'solo-letras-largas', 'Anterior-2025', 'x-1100000007-ab', null].each {
            assertEquals(422, cambiar(token, 'Anterior-2025', it)[0], "${it}")
        }
        assertEquals('h:Anterior-2025', BD.cuenta.claveHash)
    }

    @Test
    void laClaveActualEquivocadaGastaLosMismosIntentosQueElIngreso() {
        String token = ingresar().token
        3.times { assertEquals(422, cambiar(token, 'mala', NUEVA)[0]) }
        assertEquals(3, BD.cuenta.intentos)
        assertTrue(BD.bitacora.contains('LOGIN_BLOQUEADO'))
        assertEquals(422, cambiar(token, 'Anterior-2025', NUEVA)[0], 'bloqueada, ni la clave correcta vale')
        assertEquals('h:Anterior-2025', BD.cuenta.claveHash)
        assertEquals(401, cambiar(null, 'Anterior-2025', NUEVA)[0])
    }

    @Test
    void conLaClaveVencidaSoloSePuedeVerLaSesionCambiarlaYSalir() {
        BD.cuenta.claveCambiada = LocalDateTime.now().minusDays(366)
        Map r = ingresar()
        assertEquals(true, r.debeCambiarClave)
        String token = r.token
        assertEquals(200, pedir(get('/api/v1/auth/yo'), token)[0])
        [get('/api/v1/movil/avisos'), put('/api/v1/movil/avisos/leidos'), post('/api/v1/auth/renovar'),
         get('/api/v1/auth/biometria/credenciales'), get('/api/v1/solicitudes')].each {
            def (estado, cuerpo) = pedir(it, token)
            assertEquals([403, 'CLAVE_VENCIDA'], [estado, cuerpo?.codigo])
        }
        def (estado, nuevo) = cambiar(token, 'Anterior-2025', NUEVA)
        assertEquals(200, estado, "${nuevo}")
        assertEquals(200, pedir(get('/api/v1/movil/avisos'), nuevo.token as String)[0])
        assertEquals(false, ingresar(NUEVA).debeCambiarClave)
        assertEquals(204, pedir(post('/api/v1/auth/salir'), nuevo.token as String)[0])
    }

    @Test
    void laBandejaSoloMuestraYMarcaLoDelSocioDelToken() {
        BD.avisos << [idAviso: 50L, idSocio: 5L, tipo: 'PAGO', resultado: 'REALIZADO', referencia: 'AJENO', monto: 1.0G,
                      ocurrido: LocalDateTime.now(), leido: null]
        String token = ingresar().token
        def (estado, lista) = pedir(get('/api/v1/movil/avisos?idSocio=5'), token)
        assertEquals(200, estado)
        assertEquals([['INGRESO', false]], lista.collect { [it.tipo, it.leido] })
        assertEquals(204, pedir(put('/api/v1/movil/avisos/leidos'), token)[0])
        assertEquals([true], pedir(get('/api/v1/movil/avisos'), token)[1]*.leido)
        assertNull(BD.avisos.find { it.idSocio == 5L }.leido)
        assertFalse(lista.toString().contains('AJENO'))
    }
}
