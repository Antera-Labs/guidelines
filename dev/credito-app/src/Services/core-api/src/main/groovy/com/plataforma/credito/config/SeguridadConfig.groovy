package com.plataforma.credito.config

import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.plataforma.credito.entidad.Bd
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
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import java.nio.charset.StandardCharsets

/**
 * Seguridad: JWT HS256 sin estado, roles por claim "rol", CORS para las dos apps.
 * - /api/v1/movil/**  solo SOCIO
 * - /api/v1/info/**   público (información de la nube privada)
 * - resto de /api/v1  personal de la institución
 */
@Configuration
@EnableMethodSecurity
class SeguridadConfig {

    static final List<String> ROLES_PERSONAL = ['ASESOR', 'ANALISTA', 'RIESGO', 'COMITE', 'OPERACIONES', 'CARTERA', 'COBRANZA', 'ADMIN']
    /** Secreto público de application-simulador.yml: con él cualquiera firma un token de ADMIN. */
    static final String SECRETO_DESARROLLO = 'desarrollo-credito-app-clave-jwt-hs256-solo-local-2026'

    @Bean
    SecretKey claveJwt(@Value('${credito.jwt.secreto}') String secreto, Environment env) {
        byte[] bytes = secreto.getBytes(StandardCharsets.UTF_8)
        if (bytes.length < 32) throw new IllegalStateException('CREDITO_JWT_SECRET debe tener al menos 32 bytes.')
        if (secreto == SECRETO_DESARROLLO && !env.matchesProfiles('simulador')) {
            throw new IllegalStateException('CREDITO_JWT_SECRET es el secreto público de desarrollo: define uno propio fuera del perfil simulador.')
        }
        new SecretKeySpec(bytes, 'HmacSHA256')
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey clave) { new NimbusJwtEncoder(new ImmutableSecret<>(clave)) }

    @Bean
    JwtDecoder jwtDecoder(SecretKey clave, Bd bd) {
        def decoder = NimbusJwtDecoder.withSecretKey(clave).macAlgorithm(MacAlgorithm.HS256).build()
        OAuth2TokenValidator<Jwt> sesionActiva = { Jwt token ->
            String familia = token.getClaimAsString('sid')
            // Los JWT emitidos antes de la migración conservan su vencimiento original.
            if (!familia || bd.valor('''SELECT 1 FROM tb_refresh_token
                WHERE familia = :familia AND id_usuario = :id AND expira > LOCALTIMESTAMP
                  AND revocado IS NULL AND rotado IS NULL FETCH FIRST 1 ROW ONLY''',
                [familia: familia, id: token.getClaim('idUsuario')])) {
                return OAuth2TokenValidatorResult.success()
            }
            OAuth2TokenValidatorResult.failure(new OAuth2Error('invalid_token', 'Sesión revocada o vencida.', null))
        } as OAuth2TokenValidator<Jwt>
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(JwtValidators.createDefault(), sesionActiva))
        decoder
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
                a.requestMatchers('/actuator/health', '/actuator/info', '/actuator/prometheus').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/login', '/api/v1/auth/renovar', '/api/v1/auth/cerrar').permitAll()
                a.requestMatchers(HttpMethod.GET, '/api/v1/auth/demo').permitAll()
                a.requestMatchers(HttpMethod.POST, '/api/v1/auth/recuperar', '/api/v1/auth/recuperar/**').permitAll()
                a.requestMatchers('/api/v1/info/**').permitAll()
                if (simulador) a.requestMatchers('/v3/api-docs', '/v3/api-docs/**', '/v3/api-docs.yaml').permitAll()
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
    CorsConfigurationSource corsConfigurationSource(@Value('${credito.cors}') String origenes) {
        def config = new CorsConfiguration()
        config.allowedOrigins = origenes.split(',')*.trim().findAll()
        config.allowedMethods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS']
        config.allowedHeaders = ['Authorization', 'Content-Type', 'Idempotency-Key', 'X-Correlation-Id']
        config.exposedHeaders = ['X-Correlation-Id']
        config.maxAge = 3600L
        def fuente = new UrlBasedCorsConfigurationSource()
        fuente.registerCorsConfiguration('/api/**', config)
        fuente
    }
}
