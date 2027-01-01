package ec.coop.pjl.credito

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.config.DecodificadorJwt
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Instant

import static org.junit.jupiter.api.Assertions.*

/**
 * [Objetivo] Identity Server / SSO / LDAP-AD / MFA (directiva §3) con un proveedor local: un servidor JWKS real en el
 * puerto local hace de IdP UAT (las claves y los grupos son de prueba, no institucionales). Verifica la federación
 * OIDC por JWKS (incluida la rotación de claves), el emisor, la traducción de grupos del directorio a roles, el
 * rechazo de ambigüedades y del rol SOCIO, y la exigencia del segundo factor (amr).
 */
class IdpFederadoTest {

    static final String EMISOR = 'https://idp.uat.pjl-credito.test/realms/pjl'
    static final KeyPair CORE = par(), IDP_1 = par(), IDP_2 = par()
    // Tabla de equivalencias de PRUEBA (la real la define la cooperativa en el IdP / directorio)
    static final String MAPA = 'CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test=ANALISTA;CN=PJL-Riesgos,OU=Credito,DC=pjl,DC=test=RIESGO'

    /** El «jperez» del IdP está enlazado a una cuenta con el rol que da cada prueba. */
    static class BdCuenta extends Bd {
        String rol = 'ANALISTA'

        BdCuenta() { super(null) }

        @Override
        Map<String, Object> uno(String sql, Map p = [:]) {
            p.sub == 'jperez' ? [idUsuario: 7L, usuario: 'jperez', nombreCompleto: 'Juan', rol: rol, agencia: 'Matriz', activo: true] as Map<String, Object> : null
        }
    }

    final BdCuenta bd = new BdCuenta()
    HttpServer servidor
    volatile List<RSAKey> publicadas = [clave(IDP_1, 'idp-2026-1')]
    DecodificadorJwt decodificador

    static KeyPair par() { def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048); g.generateKeyPair() }

    static RSAKey clave(KeyPair k, String kid, boolean privada = false) {
        def b = new RSAKey.Builder((RSAPublicKey) k.public).keyID(kid)
        (privada ? b.privateKey((RSAPrivateKey) k.private) : b).build()
    }

    static String firmar(KeyPair k, String kid, Map claims, String emisor = EMISOR) {
        def enc = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(clave(k, kid, true))))
        def c = JwtClaimsSet.builder().issuer(emisor).subject('jperez').audience(['pjl-credito']).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
        claims.each { kk, v -> c.claim(kk as String, v) }
        enc.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).keyId(kid).build(), c.build())).tokenValue
    }

    @BeforeEach
    void iniciar() {
        servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext('/realms/pjl/protocol/openid-connect/certs') { ex ->
            byte[] b = new JWKSet(publicadas as List).toString(true).getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(200, b.length)
            ex.responseBody.withCloseable { it.write(b) }
        }
        servidor.start()
        def externo = DecodificadorJwt.remoto("http://127.0.0.1:${servidor.address.port}/realms/pjl/protocol/openid-connect/certs", EMISOR, 'pjl-credito')
        def local = NimbusJwtDecoder.withPublicKey((RSAPublicKey) CORE.public).signatureAlgorithm(SignatureAlgorithm.RS256).build()
        decodificador = new DecodificadorJwt(local, externo, 'groups', true, DecodificadorJwt.mapaDe(MAPA), bd, EMISOR)
    }

    @AfterEach
    void detener() { servidor.stop(0) }

    @Test
    void unGrupoDelDirectorioSeTraduceAlRolDelPersonalConMfa() {
        String t = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test', 'CN=Todos,DC=pjl,DC=test'], amr: ['pwd', 'otp']])
        def jwt = decodificador.decode(t)
        assertEquals('ANALISTA', jwt.getClaimAsString('rol'))
        assertEquals('IDP', jwt.getClaimAsString('origen'))
        assertEquals('ANALISTA', SeguridadConfig.convertir(jwt).authorities*.authority.first() - 'ROLE_')
    }

    @Test
    void sinSegundoFactorElTokenDelIdpSeRechaza() {
        String t = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Riesgos,OU=Credito,DC=pjl,DC=test'], amr: ['pwd']])
        def e = assertThrows(JwtException) { decodificador.decode(t) }
        assertTrue(e.message.contains('segundo factor'), e.message)
    }

    @Test
    void gruposDeDosRolesOSinCorrespondenciaSeRechazan() {
        String ambos = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test', 'CN=PJL-Riesgos,OU=Credito,DC=pjl,DC=test'], amr: ['mfa']])
        assertThrows(JwtException) { decodificador.decode(ambos) }
        String ninguno = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=Visitantes,DC=pjl,DC=test'], amr: ['mfa']])
        assertThrows(JwtException) { decodificador.decode(ninguno) }
        assertThrows(IllegalArgumentException) { DecodificadorJwt.mapaDe('CN=Socios,DC=pjl=SOCIO') }
    }

    @Test
    void otroEmisorOFirmaNoPublicadaSeRechazan() {
        assertThrows(JwtException) {
            decodificador.decode(firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test'], amr: ['mfa']], 'https://otro.idp/realms/x'))
        }
        assertThrows(JwtException) {
            decodificador.decode(firmar(IDP_2, 'idp-2026-2', [groups: ['CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test'], amr: ['mfa']]))
        }
    }

    @Test
    void laRotacionDeClavesDelIdpSeAplicaSinReiniciar() {
        publicadas = [clave(IDP_1, 'idp-2026-1'), clave(IDP_2, 'idp-2026-2')]   // el IdP publica la clave nueva
        String t = firmar(IDP_2, 'idp-2026-2', [groups: ['CN=PJL-Riesgos,OU=Credito,DC=pjl,DC=test'], amr: ['pwd', 'hwk']])
        bd.rol = 'RIESGO'
        assertEquals('RIESGO', decodificador.decode(t).getClaimAsString('rol'))
    }

    @Test
    void laConfiguracionExigeHttpsYEmisor() {
        def cfg = new SeguridadConfig()
        def ex = assertThrows(IllegalStateException) {
            cfg.jwtDecoder(CORE, "http://127.0.0.1:${servidor.address.port}/certs", EMISOR, 'pjl-credito', 'rol', true, '', null, '')
        }
        assertTrue(ex.message.contains('HTTPS'), ex.message)
    }

    @Test
    void grupoAsignadoAAsesorConMfaEntraConAutoridadRoleAsesor() {
        def externo = DecodificadorJwt.remoto("http://127.0.0.1:${servidor.address.port}/realms/pjl/protocol/openid-connect/certs", EMISOR, 'pjl-credito')
        def local = NimbusJwtDecoder.withPublicKey((RSAPublicKey) CORE.public).signatureAlgorithm(SignatureAlgorithm.RS256).build()
        bd.rol = 'ASESOR'
        def mapa = DecodificadorJwt.mapaDe('CN=PJL-Asesores,OU=Credito,DC=pjl,DC=test=ASESOR')
        def dec = new DecodificadorJwt(local, externo, 'groups', true, mapa, bd, EMISOR)

        String t = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Asesores,OU=Credito,DC=pjl,DC=test'], amr: ['mfa']])
        def jwt = dec.decode(t)
        assertEquals('ASESOR', jwt.getClaimAsString('rol'))
        assertEquals('IDP', jwt.getClaimAsString('origen'))
        assertEquals(['ROLE_ASESOR'], SeguridadConfig.convertir(jwt).authorities*.authority)
    }

    @Test
    void tokenSinClaimAmrSeRechaza() {
        String t = firmar(IDP_1, 'idp-2026-1', [groups: ['CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test']])
        def e = assertThrows(JwtException) { decodificador.decode(t) }
        assertTrue(e.message.contains('segundo factor'), e.message)
    }

    @Test
    void mapaDeAceptaVacioSegmentosEnBlancoYDuplicadoConMismoRol() {
        assertEquals([:], DecodificadorJwt.mapaDe(null))
        assertEquals([:], DecodificadorJwt.mapaDe(''))
        assertEquals([:], DecodificadorJwt.mapaDe('   '))
        assertEquals([:], DecodificadorJwt.mapaDe(';;;'))

        def conSemicolon = DecodificadorJwt.mapaDe('CN=PJL-Analistas,OU=Credito,DC=pjl,DC=test=ANALISTA; ; ')
        assertEquals(['cn=pjl-analistas,ou=credito,dc=pjl,dc=test': 'ANALISTA'], conSemicolon)

        def duplicadoIgual = DecodificadorJwt.mapaDe('pjl-analistas=ANALISTA;PJL-ANALISTAS=analista;')
        assertEquals(['pjl-analistas': 'ANALISTA'], duplicadoIgual)
    }

    @Test
    void mapaDeRechazaEntradasMalFormadasYGruposConRolesDistintos() {
        def invalidas = [
                'grupo-sin-igual',
                '=ANALISTA',
                'CN=PJL-Analistas,DC=pjl,DC=test=',
                'pjl-analistas=ANALISTA;entrada-rota',
                'pjl-analistas=ANALISTA;PJL-ANALISTAS=RIESGO'
        ]
        invalidas.each { String entrada ->
            def ex = assertThrows(IllegalArgumentException) { DecodificadorJwt.mapaDe(entrada) }
            assertTrue(ex.message.contains('pjl.seguridad.idp.mapa-grupos'), ex.message)
        }
    }
}
