package ec.coop.pjl.credito

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.config.DecodificadorJwt
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Instant

import static org.junit.jupiter.api.Assertions.*

/**
 * Preparación del Identity Server institucional (SSO/OIDC + MFA, arquitectura objetivo): el core-api acepta sus
 * propios tokens y, configurado, los del IdP solo para el personal, con emisor exacto, rol válido y MFA.
 * El IdP se representa con un segundo par RSA; no es una integración real con un IdP.
 */
class DecodificadorJwtTest {

    static final String EMISOR = 'https://idp.uat.pjl-credito.test/realms/pjl'
    static final KeyPair CORE = par(), IDP = par(), INTRUSO = par()

    static KeyPair par() {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048); g.generateKeyPair()
    }

    static String firmar(KeyPair k, Map claims) {
        def jwk = new RSAKey.Builder((RSAPublicKey) k.public).privateKey((RSAPrivateKey) k.private).keyID('k').build()
        def enc = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)))
        def c = JwtClaimsSet.builder().issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
        claims.each { n, v -> c.claim(n as String, v) }
        enc.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), c.build())).tokenValue
    }

    static NimbusJwtDecoder decodificador(KeyPair k, String emisor = null) {
        def d = NimbusJwtDecoder.withPublicKey((RSAPublicKey) k.public).signatureAlgorithm(SignatureAlgorithm.RS256).build()
        if (emisor) d.jwtValidator = JwtValidators.createDefaultWithIssuer(emisor)
        d
    }

    /** Cuentas enlazadas por su identificador del IdP. */
    static final Bd CUENTAS = new Bd(null) {
        @Override
        Map<String, Object> uno(String sql, Map p = [:]) {
            String rol = [jcastillo: 'COMITE', a: 'CARTERA'][p.sub as String]
            rol ? [idUsuario: 7L, usuario: p.sub, nombreCompleto: 'Prueba', rol: rol, agencia: 'Matriz', activo: true] as Map<String, Object> : null
        }
    }

    DecodificadorJwt conIdp = new DecodificadorJwt(decodificador(CORE), decodificador(IDP, EMISOR), 'rol', true, [:], CUENTAS, EMISOR)
    DecodificadorJwt sinIdp = new DecodificadorJwt(decodificador(CORE))

    @Test
    void aceptaLosTokensPropiosConOSinIdp() {
        String t = firmar(CORE, [sub: 'pespinosa', rol: 'ANALISTA'])
        assertEquals('ANALISTA', sinIdp.decode(t).getClaimAsString('rol'))
        assertEquals('ANALISTA', conIdp.decode(t).getClaimAsString('rol'))
        assertNull(conIdp.decode(t).getClaimAsString('origen'))
        assertFalse(sinIdp.idpConfigurado())
    }

    @Test
    void sinIdpConfiguradoRechazaTokensDeOtroEmisor() {
        assertThrows(JwtException) { sinIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'x', rol: 'ANALISTA', amr: ['pwd', 'mfa']])) }
    }

    @Test
    void aceptaPersonalDelIdpConMfaYNormalizaElRol() {
        def jwt = conIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'jcastillo', rol: 'COMITE', amr: ['pwd', 'otp']]))
        assertEquals('COMITE', jwt.getClaimAsString('rol'))
        assertEquals('IDP', jwt.getClaimAsString('origen'))
        assertEquals('jcastillo', jwt.subject)
    }

    @Test
    void claimDeRolConfigurable() {
        def d = new DecodificadorJwt(decodificador(CORE), decodificador(IDP, EMISOR), 'pjl_rol', true, [:], CUENTAS, EMISOR)
        assertEquals('CARTERA', d.decode(firmar(IDP, [iss: EMISOR, sub: 'a', pjl_rol: ['CARTERA'], amr: ['mfa']])).getClaimAsString('rol'))
        assertThrows(JwtException) { d.decode(firmar(IDP, [iss: EMISOR, sub: 'a', pjl_rol: ['CARTERA', 'ADMIN'], amr: ['mfa']])) }
    }

    @Test
    void rechazaSinSegundoFactor() {
        def e = assertThrows(JwtException) { conIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'a', rol: 'ANALISTA', amr: ['pwd']])) }
        assertTrue(e.message.contains('segundo factor'))
        assertThrows(JwtException) { conIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'a', rol: 'ANALISTA'])) }
    }

    @Test
    void rechazaSocioRolInventadoEmisorAjenoYFirmaDesconocida() {
        assertThrows(JwtException) { conIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'a', rol: 'SOCIO', amr: ['mfa']])) }
        assertThrows(JwtException) { conIdp.decode(firmar(IDP, [iss: EMISOR, sub: 'a', rol: 'SUPERUSUARIO', amr: ['mfa']])) }
        assertThrows(JwtException) { conIdp.decode(firmar(IDP, [iss: 'https://otro-idp.test', sub: 'a', rol: 'ADMIN', amr: ['mfa']])) }
        assertThrows(JwtException) { conIdp.decode(firmar(INTRUSO, [iss: EMISOR, sub: 'a', rol: 'ADMIN', amr: ['mfa']])) }
    }
}
