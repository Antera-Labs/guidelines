package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jwt.SignedJWT
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.SesionServicio
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.time.Instant

/** El token del core-api: emisor, destinatario y vencimiento obligatorios, par de claves comprobado y rotación sin cortar sesiones. */
class TokenPropioTest {

    static final KeyPair NUEVA = DecodificadorJwtTest.par(), ANTERIOR = DecodificadorJwtTest.par()
    static final Map CUENTA = [idUsuario: 7L, usuario: 'ana', nombreCompleto: 'Ana', rol: 'ASESOR', agencia: 'Matriz', activo: true, versionSesion: 0L]

    String rol = 'ASESOR'
    final Bd bd = new Bd(null) {
        @Override
        Map<String, Object> uno(String sql, Map p = [:]) { (CUENTA + [rol: rol]) as Map<String, Object> }
    }

    private static String b64(byte[] b) { Base64.encoder.encodeToString(b) }

    private JwtDecoder decodificador(KeyPair par, String anterior = '') {
        new SeguridadConfig().jwtDecoder(par, '', '', '', 'rol', true, '', bd, anterior)
    }

    private String emitir(KeyPair par) { SesionServicio.emitir(new SeguridadConfig().jwtEncoder(par), CUENTA + [rol: rol], 15L) }

    private String firmar(Map cambios) {
        def base = [iss: 'pjl-core-api', aud: ['pjl-credito-web'], sub: 'ana', iat: Instant.now(), exp: Instant.now().plusSeconds(300),
                    rol: rol, idUsuario: 7L, agencia: 'Matriz', ver: 0L]
        def c = JwtClaimsSet.builder()
        (base + cambios).each { k, v -> if (v != null) c.claim(k as String, v) }
        new SeguridadConfig().jwtEncoder(NUEVA).encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), c.build())).tokenValue
    }

    @Test
    void elTokenLlevaEmisorYElDestinatarioDeSuCanal() {
        assertEquals(['pjl-credito-web'], decodificador(NUEVA).decode(emitir(NUEVA)).audience)
        rol = 'SOCIO'
        assertEquals(['pjl-credito-movil'], decodificador(NUEVA).decode(emitir(NUEVA)).audience)
    }

    @Test
    void sinEmisorDestinatarioOVencimientoNoVale() {
        def d = decodificador(NUEVA)
        assertEquals('ana', d.decode(firmar([:])).subject)
        [[iss: 'otro'], [iss: null], [aud: ['otro']], [aud: null], [aud: ['pjl-credito-movil']], [exp: null],
         [iat: Instant.now().minusSeconds(900), exp: Instant.now().minusSeconds(600)]].each { Map cambio ->
            assertThrows(JwtException, { d.decode(firmar(cambio)) }, "${cambio}")
        }
    }

    @Test
    void alRotarElTokenAnteriorValeSoloSiSeConfiguraSuClave() {
        String viejo = emitir(ANTERIOR)
        assertThrows(JwtException) { decodificador(NUEVA).decode(viejo) }
        def d = decodificador(NUEVA, b64(ANTERIOR.public.encoded))
        assertEquals(['ana', 'ana'], [d.decode(viejo).subject, d.decode(emitir(NUEVA)).subject])
        assertThrows(JwtException) { d.decode(emitir(DecodificadorJwtTest.par())) }
        assertNotEquals(SignedJWT.parse(viejo).header.keyID, SignedJWT.parse(emitir(NUEVA)).header.keyID)
        assertEquals('ana', decodificador(NUEVA, b64(NUEVA.public.encoded)).decode(emitir(NUEVA)).subject, 'la misma clave repetida no estorba')
    }

    @Test
    void unParQueNoEsParejaNoArranca() {
        def cfg = new SeguridadConfig(), env = new MockEnvironment()
        assertEquals(NUEVA.public, cfg.clavesJwt(b64(NUEVA.private.encoded), b64(NUEVA.public.encoded), env).public)
        def e = assertThrows(IllegalStateException) { cfg.clavesJwt(b64(NUEVA.private.encoded), b64(ANTERIOR.public.encoded), env) }
        assertTrue(e.message.contains('PJL_JWT_CLAVE_PUBLICA'), e.message)
    }

    @Test
    void laClaveAnteriorTambienDebeTener2048Bits() {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(1024)
        assertThrows(IllegalStateException) { decodificador(NUEVA, b64(g.generateKeyPair().public.encoded)) }
    }
}
