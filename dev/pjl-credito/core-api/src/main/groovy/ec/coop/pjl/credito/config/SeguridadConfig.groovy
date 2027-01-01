package ec.coop.pjl.credito.config

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.control.AccesosDenegados
import ec.coop.pjl.credito.control.VigenciaSesion
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.seguridad.ClavesRsa
import ec.coop.pjl.seguridad.Rol
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import jakarta.servlet.DispatcherType
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey

/**
 * Seguridad: JWT RS256 (SAD §12.1) comparado con la cuenta en cada petición (VigenciaSesion), roles por claim "rol", CORS para las dos apps.
 * - /api/v1/movil/**  solo SOCIO
 * - /api/v1/info/**   público (información de la nube privada)
 * - /api/v1/textos/*  público (autorización y aviso de privacidad)
 * - resto de /api/v1  personal de la cooperativa
 * core-api firma con la clave privada y valida con la pública; otro servicio (API Manager, Identity
 * Server) puede validar los tokens solo con la pública.
 */
@Slf4j
@Configuration
@EnableMethodSecurity
class SeguridadConfig {

    static final List<String> ROLES_PERSONAL = Rol.PERSONAL

    /**
     * Par de claves RSA del JWT. PJL_JWT_CLAVE_PRIVADA (PKCS#8) y PJL_JWT_CLAVE_PUBLICA (X.509) aceptan el
     * PEM, el DER en Base64 o la ruta de un archivo. Sin ellas solo arranca con el perfil simulador: genera
     * un par de 2048 bits y las sesiones se pierden al reiniciar.
     */
    @Bean
    KeyPair clavesJwt(@Value('${pjl.jwt.clave-privada:}') String privada, @Value('${pjl.jwt.clave-publica:}') String publica, Environment env) {
        if (privada?.trim() && publica?.trim()) {
            return ClavesRsa.cargar(privada, publica)
        }
        if (!env.matchesProfiles('simulador')) {
            throw new IllegalStateException('Faltan PJL_JWT_CLAVE_PRIVADA y PJL_JWT_CLAVE_PUBLICA (RSA, 2048 bits o más).')
        }
        log.warn('JWT: sin claves RSA configuradas; se genera un par temporal (solo desarrollo).')
        def gen = KeyPairGenerator.getInstance('RSA')
        gen.initialize(2048)
        gen.generateKeyPair()
    }

    @Bean
    JwtEncoder jwtEncoder(KeyPair claves) {
        def jwk = new RSAKey.Builder((RSAPublicKey) claves.public).privateKey((RSAPrivateKey) claves.private).keyID('pjl-core-api').build()
        new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)))
    }

    /**
     * Tokens del core-api y, si se configura pjl.seguridad.idp.jwk-set-uri (arquitectura objetivo: Identity Server
     * con SSO/OIDC y MFA), también los del IdP institucional para el personal. Ver DecodificadorJwt.
     */
    @Bean
    JwtDecoder jwtDecoder(KeyPair claves,
                          @Value('${pjl.seguridad.idp.jwk-set-uri:}') String jwkSetUri,
                          @Value('${pjl.seguridad.idp.emisor:}') String emisor,
                          @Value('${pjl.seguridad.idp.audiencia:}') String audiencia,
                          @Value('${pjl.seguridad.idp.claim-rol:rol}') String claimRol,
                          @Value('${pjl.seguridad.idp.exigir-mfa:true}') boolean exigirMfa,
                          @Value('${pjl.seguridad.idp.mapa-grupos:}') String mapaGrupos,
                          Bd bd) {
        def local = NimbusJwtDecoder.withPublicKey((RSAPublicKey) claves.public).signatureAlgorithm(SignatureAlgorithm.RS256).build()
        local.jwtValidator = new DelegatingOAuth2TokenValidator<Jwt>(JwtValidators.createDefault(), new VigenciaSesion(bd))
        if (!jwkSetUri?.trim()) return new DecodificadorJwt(local)
        if (!emisor?.trim()) throw new IllegalStateException('pjl.seguridad.idp.emisor es obligatorio con jwk-set-uri')
        if (!audiencia?.trim()) throw new IllegalStateException('PJL_IDP_AUDIENCIA (pjl.seguridad.idp.audiencia) es obligatoria con jwk-set-uri')
        if (!jwkSetUri.startsWith('https://')) throw new IllegalStateException('pjl.seguridad.idp.jwk-set-uri debe usar HTTPS')
        def externo = DecodificadorJwt.remoto(jwkSetUri.trim(), emisor.trim(), audiencia.trim())
        log.info('JWT: se aceptan además tokens del IdP {} (claim de rol «{}», MFA exigido: {})', emisor, claimRol, exigirMfa)
        new DecodificadorJwt(local, externo, claimRol, exigirMfa, DecodificadorJwt.mapaDe(mapaGrupos), bd, emisor.trim())
    }

    @Bean
    PasswordEncoder passwordEncoder() { PasswordEncoderFactories.createDelegatingPasswordEncoder() }

    @Bean
    SecurityFilterChain cadena(HttpSecurity http, Environment env, Bd bd, @Value('${pjl.acceso.clave-dias:365}') long claveDias,
                               ObjectProvider<AccesosDenegados> denegados) {
        if (claveDias < 1) throw new IllegalArgumentException('PJL_ACCESO_CLAVE_DIAS debe ser 1 o más.')
        boolean simulador = env.matchesProfiles('simulador')
        // [Objetivo] APM: métricas Prometheus solo si se habilitan. El Ingress no enruta /actuator (solo /api) y la
        // NetworkPolicy limita quién llega al puerto 8080: el raspado es interno al clúster.
        boolean prometheus = env.getProperty('pjl.observabilidad.prometheus', Boolean, false)
        http
            .csrf { it.disable() }
            .cors { }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .headers { h ->
                h.contentSecurityPolicy { it.policyDirectives("default-src 'none'; frame-ancestors 'none'") }
                h.referrerPolicy { it.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER) }
            }
            .authorizeHttpRequests { a ->
                // El despacho de error conserva el código real (404/405) en lugar de convertirlo en 403
                a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                a.requestMatchers(HttpMethod.OPTIONS, '/**').permitAll()
                // Sondas de Kubernetes: /actuator/health/liveness y /actuator/health/readiness
                a.requestMatchers('/actuator/health', '/actuator/health/liveness', '/actuator/health/readiness', '/actuator/info').permitAll()
                if (prometheus) a.requestMatchers(HttpMethod.GET, '/actuator/prometheus').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/login').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/biometria/verificar/opciones', '/api/v1/auth/biometria/verificar/validar').permitAll()
                a.requestMatchers(HttpMethod.GET, '/api/v1/auth/demo').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/recuperar', '/api/v1/auth/recuperar/**').permitAll()
                a.requestMatchers('/api/v1/info/**').permitAll()
                a.requestMatchers(HttpMethod.GET, '/api/v1/textos/*').permitAll()
                if (simulador) a.requestMatchers('/sim/**').permitAll()
                a.requestMatchers('/api/v1/movil/**').hasRole('SOCIO')
                a.requestMatchers('/api/v1/auth/**').authenticated()
                a.requestMatchers('/api/v1/**').hasAnyRole(ROLES_PERSONAL as String[])
                a.anyRequest().denyAll()
            }
            .oauth2ResourceServer { o -> o.jwt { j -> j.jwtAuthenticationConverter(SeguridadConfig.&convertir) } }
        http.addFilterBefore(new BaseNoDisponible(), BearerTokenAuthenticationFilter)
        // Antes que ClaveVencida: así también ve sus rechazos
        AccesosDenegados accesos = denegados.ifAvailable
        if (accesos) http.addFilterAfter(new RegistroAccesosDenegados(accesos), BearerTokenAuthenticationFilter)
        http.addFilterAfter(new ClaveVencida(bd, claveDias), BearerTokenAuthenticationFilter)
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
        config.allowedHeaders = ['Authorization', 'Content-Type', 'Idempotency-Key']
        config.maxAge = 3600L
        def fuente = new UrlBasedCorsConfigurationSource()
        fuente.registerCorsConfiguration('/api/**', config)
        fuente
    }
}
