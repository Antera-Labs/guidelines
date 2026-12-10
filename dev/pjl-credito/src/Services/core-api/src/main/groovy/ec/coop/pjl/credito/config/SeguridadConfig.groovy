package ec.coop.pjl.credito.config

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Seguridad: JWT RS256 sin estado (SAD §12.1), roles por claim "rol", CORS para las dos apps.
 * - /api/v1/movil/**  solo SOCIO
 * - /api/v1/info/**   público (información de la nube privada)
 * - resto de /api/v1  personal de la cooperativa
 * core-api firma con la clave privada y valida con la pública; otro servicio (API Manager, Identity
 * Server) puede validar los tokens solo con la pública.
 */
@Slf4j
@Configuration
@EnableMethodSecurity
class SeguridadConfig {

    static final List<String> ROLES_PERSONAL = ['ASESOR', 'ANALISTA', 'RIESGO', 'COMITE', 'OPERACIONES', 'CARTERA', 'COBRANZA', 'ADMIN']

    /**
     * Par de claves RSA del JWT. PJL_JWT_CLAVE_PRIVADA (PKCS#8) y PJL_JWT_CLAVE_PUBLICA (X.509) aceptan el
     * PEM, el DER en Base64 o la ruta de un archivo. Sin ellas solo arranca con el perfil simulador: genera
     * un par de 2048 bits y las sesiones se pierden al reiniciar.
     */
    @Bean
    KeyPair clavesJwt(@Value('${pjl.jwt.clave-privada:}') String privada, @Value('${pjl.jwt.clave-publica:}') String publica, Environment env) {
        if (privada?.trim() && publica?.trim()) {
            def kf = KeyFactory.getInstance('RSA')
            def pub = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(der(publica)))
            def priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(der(privada)))
            if (pub.modulus.bitLength() < 2048) throw new IllegalStateException('La clave RSA del JWT debe tener 2048 bits o más.')
            return new KeyPair(pub, priv)
        }
        if (!env.matchesProfiles('simulador')) {
            throw new IllegalStateException('Faltan PJL_JWT_CLAVE_PRIVADA y PJL_JWT_CLAVE_PUBLICA (RSA, 2048 bits o más).')
        }
        log.warn('JWT: sin claves RSA configuradas; se genera un par temporal (solo desarrollo).')
        def gen = KeyPairGenerator.getInstance('RSA')
        gen.initialize(2048)
        gen.generateKeyPair()
    }

    /** PEM, DER en Base64 o ruta de archivo → bytes DER. */
    static byte[] der(String valor) {
        String texto = valor.trim()
        if (!texto.contains('-----BEGIN') && texto.length() < 400 && Files.isRegularFile(Path.of(texto))) {
            texto = Files.readString(Path.of(texto))
        }
        Base64.mimeDecoder.decode(texto.replaceAll(/-----(BEGIN|END)[^-]*-----/, '').replaceAll(/\s/, ''))
    }

    @Bean
    JwtEncoder jwtEncoder(KeyPair claves) {
        def jwk = new RSAKey.Builder((RSAPublicKey) claves.public).privateKey((RSAPrivateKey) claves.private).keyID('pjl-core-api').build()
        new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)))
    }

    @Bean
    JwtDecoder jwtDecoder(KeyPair claves) {
        NimbusJwtDecoder.withPublicKey((RSAPublicKey) claves.public).signatureAlgorithm(SignatureAlgorithm.RS256).build()
    }

    @Bean
    PasswordEncoder passwordEncoder() { PasswordEncoderFactories.createDelegatingPasswordEncoder() }

    @Bean
    SecurityFilterChain cadena(HttpSecurity http, Environment env) {
        boolean simulador = env.matchesProfiles('simulador')
        http
            .csrf { it.disable() }
            .cors { }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .headers { h ->
                h.contentSecurityPolicy { it.policyDirectives("default-src 'none'; frame-ancestors 'none'") }
                h.referrerPolicy { it.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER) }
            }
            .authorizeHttpRequests { a ->
                a.requestMatchers(HttpMethod.OPTIONS, '/**').permitAll()
                a.requestMatchers('/actuator/health', '/actuator/info').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/login').permitAll()
                a.requestMatchers(HttpMethod.GET, '/api/v1/auth/demo').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/recuperar', '/api/v1/auth/recuperar/**').permitAll()
                a.requestMatchers('/api/v1/info/**').permitAll()
                if (simulador) a.requestMatchers('/sim/**').permitAll()
                a.requestMatchers('/api/v1/movil/**').hasRole('SOCIO')
                a.requestMatchers('/api/v1/auth/**').authenticated()
                a.requestMatchers('/api/v1/**').hasAnyRole(ROLES_PERSONAL as String[])
                a.anyRequest().denyAll()
            }
            .oauth2ResourceServer { o -> o.jwt { j -> j.jwtAuthenticationConverter(SeguridadConfig.&convertir) } }
        http.build()
    }

    static AbstractAuthenticationToken convertir(Jwt jwt) {
        String rol = jwt.getClaimAsString('rol')
        new JwtAuthenticationToken(jwt, rol ? [new SimpleGrantedAuthority("ROLE_${rol}")] : [], jwt.subject)
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value('${pjl.cors}') String origenes) {
        def config = new CorsConfiguration()
        config.allowedOrigins = origenes.split(',')*.trim().findAll()
        config.allowedMethods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS']
        config.allowedHeaders = ['Authorization', 'Content-Type']
        config.maxAge = 3600L
        def fuente = new UrlBasedCorsConfigurationSource()
        fuente.registerCorsConfiguration('/api/**', config)
        fuente
    }
}
