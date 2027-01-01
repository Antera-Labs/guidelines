package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

import com.nimbusds.jose.jwk.JWKSet
import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.config.DecodificadorJwt
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.entidad.Bd
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockServletContext
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext

import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.time.Duration
import java.time.Instant

/**
 * Tokens del proveedor de identidad: audiencia, vencimiento, dos métodos de tipo distinto y enlace con la cuenta del
 * personal. El IdP es un servidor JWKS local con claves de prueba; no es una integración real.
 */
class IdpCuentaTest {

    static final String EMISOR = 'https://idp.uat.pjl-credito.test/realms/pjl'
    static final String AUDIENCIA = 'pjl-credito'
    static final KeyPair CORE = DecodificadorJwtTest.par(), IDP = DecodificadorJwtTest.par()

    /** Solo existen las cuentas enlazadas aquí, por su identificador del IdP. */
    static class BdCuentas extends Bd {
        Map<String, Map> cuentas = [
                'sub-ana'  : [idUsuario: 7L, usuario: 'ana', nombreCompleto: 'Ana Vega', rol: 'COBRANZA', agencia: 'Matriz', activo: true],
                'sub-baja' : [idUsuario: 8L, usuario: 'luis', nombreCompleto: 'Luis', rol: 'ANALISTA', agencia: 'Matriz', activo: 'N'],
                'sub-socio': [idUsuario: 9L, usuario: '1100000001', nombreCompleto: 'Eva', rol: 'SOCIO', agencia: 'Matriz', activo: true]]

        BdCuentas() { super(null) }

        @Override
        Map<String, Object> uno(String sql, Map p = [:]) {
            sql.contains('sub_idp = :sub') ? cuentas[p.sub as String] as Map<String, Object> : null
        }
    }

    HttpServer servidor
    final BdCuentas bd = new BdCuentas()
    DecodificadorJwt decodificador

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext('/certs') { ex ->
            byte[] b = new JWKSet([IdpFederadoTest.clave(IDP, 'k1')] as List).toString(true).getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(200, b.length)
            ex.responseBody.withCloseable { it.write(b) }
        }
        servidor.start()
        decodificador = con("http://127.0.0.1:${servidor.address.port}/certs")
    }

    private DecodificadorJwt con(String uri, boolean exigirMfa = true) {
        new DecodificadorJwt(DecodificadorJwtTest.decodificador(CORE), DecodificadorJwt.remoto(uri, EMISOR, AUDIENCIA),
                'rol', exigirMfa, [:], bd, EMISOR)
    }

    @AfterEach
    void detener() { servidor.stop(0) }

    private static String token(Map cambios = [:]) {
        Map claims = [sub: 'sub-ana', aud: [AUDIENCIA], rol: 'COBRANZA', amr: ['pwd', 'otp']] + cambios
        IdpFederadoTest.firmar(IDP, 'k1', claims.findAll { it.value != null })
    }

    private void rechazado(Map cambios) {
        assertThrows(BadJwtException, { decodificador.decode(token(cambios)) }, "${cambios}")
    }

    @Test
    void soloValeUnTokenEmitidoParaEsteSistema() {
        assertEquals('ana', decodificador.decode(token()).subject)
        rechazado(aud: ['otra-aplicacion'])
        rechazado(aud: [])
    }

    @Test
    void elTokenVenceYNoDuraMasDeUnaHora() {
        Instant ahora = Instant.now()
        assertEquals('ana', decodificador.decode(token(iat: ahora, exp: ahora.plusSeconds(3600))).subject)
        rechazado(exp: ahora.plus(Duration.ofDays(365)))
        rechazado(iat: ahora.minusSeconds(3600), exp: ahora.plusSeconds(600))
        rechazado(iat: ahora.minusSeconds(900), exp: ahora.minusSeconds(300))
        // Sin exp y sin iat: el codificador de Spring los pone por su cuenta, así que se arma el token a mano
        [[:], [exp: ahora.plus(Duration.ofDays(365)).epochSecond]].each { Map extra ->
            assertThrows(BadJwtException, { decodificador.decode(sinFechas(extra)) }, "${extra}")
        }
    }

    private static String sinFechas(Map extra) {
        def claims = new com.nimbusds.jwt.JWTClaimsSet.Builder().issuer(EMISOR).subject('sub-ana').audience(AUDIENCIA)
                .claim('rol', 'COBRANZA').claim('amr', ['mfa'])
        if (extra.exp) claims.expirationTime(new Date((extra.exp as long) * 1000))
        def jwt = new com.nimbusds.jwt.SignedJWT(new com.nimbusds.jose.JWSHeader.Builder(com.nimbusds.jose.JWSAlgorithm.RS256).keyID('k1').build(), claims.build())
        jwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(IDP.private))
        jwt.serialize()
    }

    @Test
    void dosFactoresSonDosMetodosDeTipoDistinto() {
        [['pwd', 'otp'], ['pwd', 'hwk'], ['PWD', 'OTP'], ['pin', 'face'], ['mfa']].each {
            assertEquals('ana', decodificador.decode(token(amr: it)).subject, "${it}")
        }
        [['otp'], ['hwk'], ['pwd'], ['otp', 'hwk'], ['pwd', 'pin'], ['pwd', 'sms'], ['pwd', 'tel'], ['kba', 'otp'], ['pwd', 'desconocido'], []].each { rechazado(amr: it) }
    }

    @Test
    void laIdentidadSaleDeLaCuentaEnlazadaYNoDelToken() {
        Jwt jwt = decodificador.decode(token(idUsuario: 99, nombre: 'Otra', agencia: 'Norte', idSocio: 5, ver: 0, ingreso: 1))
        assertEquals([7L, 'Ana Vega', 'Matriz', 'COBRANZA', 'ana', 'IDP'],
                [jwt.getClaim('idUsuario'), jwt.getClaim('nombre'), jwt.getClaim('agencia'), jwt.getClaim('rol'), jwt.subject, jwt.getClaim('origen')])
        ['idSocio', 'ver', 'ingreso'].each { assertNull(jwt.getClaim(it), it) }
        assertEquals(['ROLE_COBRANZA'], SeguridadConfig.convertir(jwt).authorities*.authority)
    }

    @Test
    void sinCuentaDelPersonalActivaYEnlazadaNoEntra() {
        ['sub-nadie', 'ana', 'sub-baja', 'sub-socio', 'x' * 300].each { rechazado(sub: it) }
        rechazado(sub: null)
    }

    @Test
    void unDatoConOtraFormaSeRechazaSinError() {
        rechazado(amr: [a: 1])
        rechazado(rol: [a: 1])
    }

    @Test
    void elRolDelIdpDebeSerElDeLaCuenta() {
        ['ADMIN', 'ANALISTA'].each { rechazado(rol: it) }
    }

    @Test
    void conElIdpCaidoUnTokenPropioSeResuelveSinConsultarlo() {
        JwtDecoder nunca = { String t -> throw new AssertionError('no se consulta al IdP') } as JwtDecoder
        def d = new DecodificadorJwt(DecodificadorJwtTest.decodificador(CORE), nunca, 'rol', true, [:], bd, EMISOR)
        [DecodificadorJwtTest.firmar(IDP, [iss: 'pjl-core-api', sub: 'x']), DecodificadorJwtTest.firmar(IDP, [iss: 'https://otro.test', sub: 'x']),
         'no-es-un-token', 'a.b.c', ''].each { String t -> assertThrows(BadJwtException, { d.decode(t) }, t) }
    }

    @Test
    void unIdpQueNoRespondeNoRetieneLaPeticion() {
        def mudo = new ServerSocket(0, 50, InetAddress.getByName('127.0.0.1'))   // acepta la conexión y no contesta
        try {
            def e = assertTimeoutPreemptively(Duration.ofSeconds(8), {
                assertThrows(JwtException) { con("http://127.0.0.1:${mudo.localPort}/certs").decode(token()) }
            } as ThrowingSupplier)
            assertFalse(e instanceof BadJwtException, 'no es culpa del token: responde 503 y no 401')
        } finally {
            mudo.close()
        }
    }

    @Test
    void sinAudienciaElServicioNoArranca() {
        ['', '  ', null].each { String aud ->
            def e = assertThrows(IllegalStateException) {
                new SeguridadConfig().jwtDecoder(CORE, 'https://idp.test/certs', EMISOR, aud, 'rol', true, '', bd, '')
            }
            assertTrue(e.message.contains('PJL_IDP_AUDIENCIA'), e.message)
        }
    }

    @Test
    void conElIdpCaidoLaApiResponde503Y401SinDetalle() {
        servidor.stop(0)
        def ctx = new AnnotationConfigWebApplicationContext(servletContext: new MockServletContext())
        ctx.environment = new MockEnvironment().withProperty('pjl.cors', 'http://localhost')
                .withProperty('pjl.jwt.clave-privada', Base64.encoder.encodeToString(SesionTest.CLAVES.private.encoded))
                .withProperty('pjl.jwt.clave-publica', Base64.encoder.encodeToString(SesionTest.CLAVES.public.encoded))
                .withProperty('pjl.seguridad.idp.jwk-set-uri', "https://127.0.0.1:${servidor.address.port}/certs")
                .withProperty('pjl.seguridad.idp.emisor', EMISOR).withProperty('pjl.seguridad.idp.audiencia', AUDIENCIA)
        ctx.register(SesionTest.Contexto)
        ctx.refresh()
        try {
            def mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters(ctx.getBean('springSecurityFilterChain', jakarta.servlet.Filter)).build()
            def pedir = { String t -> mvc.perform(get('/api/v1/auth/yo').header('Authorization', "Bearer ${t}")).andReturn().response }
            def caido = pedir(token())
            assertEquals([503, 'IDENTIDAD_NO_DISPONIBLE'], [caido.status, new JsonSlurper().parseText(caido.contentAsString).codigo])
            assertFalse(caido.contentAsString.contains('127.0.0.1'))
            assertEquals(401, pedir(DecodificadorJwtTest.firmar(IDP, [iss: 'pjl-core-api', sub: 'x'])).status)
        } finally {
            ctx.close()
        }
    }
}
