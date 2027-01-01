package ec.coop.pjl.credito.config

import com.nimbusds.jwt.JWTParser
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.seguridad.Rol
import groovy.transform.CompileStatic
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.web.client.RestTemplate

import java.text.ParseException
import java.time.Duration
import java.time.Instant

/**
 * Decodificador JWT del core-api (SAD §12.1 y arquitectura objetivo §8: Identity Server con SSO/OIDC y MFA).
 *
 * Acepta siempre los tokens RS256 que emite el propio core-api. Si se configura un proveedor de identidad
 * institucional (pjl.seguridad.idp.*), acepta además sus tokens, y solo para el personal:
 *   · firma verificada con el JWKS del IdP, emisor (iss) exacto, audiencia (aud) de este sistema, vencimiento (exp) y
 *     una vida de 60 minutos como máximo;
 *   · la cuenta es la que tiene ese «sub» en tb_usuario.sub_idp, activa y del personal: de ella salen el usuario y la
 *     agencia. Sin cuenta enlazada no hay acceso;
 *   · el rol sale del claim configurado y debe ser un rol del personal de shared-core-security. Si el IdP entrega
 *     grupos de LDAP / AD en lugar de roles, pjl.seguridad.idp.mapa-grupos los traduce («grupo=ROL;…»); esa tabla
 *     la define la cooperativa (no se inventa: vacía por defecto) y un usuario en grupos de dos roles se rechaza;
 *   · ese rol debe ser el mismo de la cuenta: si no coinciden no hay acceso, y quitar el rol en cualquiera de los dos basta;
 *   · el rol SOCIO no se acepta por esta vía: /movil/** exige el idSocio que solo pone el core-api;
 *   · con exigirMfa, el claim amr debe incluir «mfa» o dos métodos de tipo distinto (algo que se sabe, se tiene o se es).
 * El token externo se normaliza al esquema interno para que el resto del sistema no cambie. Solo se le consulta al IdP por
 * los tokens que dicen ser suyos (iss): los del core-api no dependen de que el IdP responda.
 * Sin pjl.seguridad.idp.jwk-set-uri el prototipo no depende de ningún IdP.
 */
@CompileStatic
class DecodificadorJwt implements JwtDecoder {

    static final Duration VIDA_MAXIMA = Duration.ofMinutes(60)
    static final int CONEXION_MS = 2000
    static final int LECTURA_MS = 3000
    private static final Duration HOLGURA = Duration.ofSeconds(60)
    /** Métodos de autenticación (RFC 8176) por tipo de factor. Uno que no está aquí no cuenta: ni las preguntas (kba) ni el SMS o la llamada. */
    private static final Map<String, List<String>> FACTORES = [
            conocimiento: ['pwd', 'pin'],
            posesion    : ['otp', 'hwk', 'swk', 'sc'],
            inherencia  : ['fpt', 'face', 'iris', 'retina', 'vbm']]

    private final JwtDecoder local
    private final JwtDecoder externo
    private final String claimRol
    private final boolean exigirMfa
    private final Map<String, String> mapaGrupos
    private final Bd bd
    private final String emisor

    DecodificadorJwt(JwtDecoder local, JwtDecoder externo = null, String claimRol = 'rol', boolean exigirMfa = true,
                     Map<String, String> mapaGrupos = [:], Bd bd = null, String emisor = null) {
        if (externo != null && (bd == null || !emisor)) throw new IllegalArgumentException('El IdP necesita su emisor y las cuentas del personal')
        this.bd = bd
        this.emisor = emisor
        this.local = local
        this.externo = externo
        this.claimRol = claimRol ?: 'rol'
        this.exigirMfa = exigirMfa
        this.mapaGrupos = mapaGrupos ?: [:]
    }

    /** Decodificador de los tokens del IdP. El JWKS se descarga en el primer token: el arranque no depende del IdP. */
    static JwtDecoder remoto(String jwkSetUri, String emisor, String audiencia) {
        SimpleClientHttpRequestFactory conexion = new SimpleClientHttpRequestFactory()
        conexion.connectTimeout = CONEXION_MS
        conexion.readTimeout = LECTURA_MS
        NimbusJwtDecoder d = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).restOperations(new RestTemplate(conexion)).build()
        d.jwtValidator = validador(emisor, audiencia)
        d
    }

    static OAuth2TokenValidator<Jwt> validador(String emisor, String audiencia) {
        OAuth2TokenValidator<Jwt> propio = { Jwt jwt ->
            String falla = falla(jwt, audiencia)
            falla ? OAuth2TokenValidatorResult.failure(new OAuth2Error('invalid_token', falla, null)) : OAuth2TokenValidatorResult.success()
        } as OAuth2TokenValidator<Jwt>
        new DelegatingOAuth2TokenValidator<Jwt>([JwtValidators.createDefaultWithIssuer(emisor), propio])
    }

    private static String falla(Jwt jwt, String audiencia) {
        if (!jwt.audience?.contains(audiencia)) return 'El token no se emitio para este sistema'
        Instant emitido = jwt.issuedAt, vence = jwt.expiresAt
        if (emitido == null || vence == null) return 'El token no indica su vigencia'
        // Con la emisión en el futuro, la vida contada desde ella no diría nada
        if (emitido.isAfter(Instant.now() + HOLGURA) || Duration.between(emitido, vence) > VIDA_MAXIMA) return 'La vigencia del token supera el maximo'
        null
    }

    /** «CN=PJL-Analistas,OU=Credito=ANALISTA;pjl-riesgo=RIESGO» → mapa; el último «=» separa el rol (los DN llevan «=»). */
    static Map<String, String> mapaDe(String texto) {
        Map<String, String> m = [:]
        for (String par : (texto ?: '').split(';')) {
            String entrada = par.trim()
            if (!entrada) continue
            int i = entrada.lastIndexOf('=')
            if (i <= 0) {
                throw new IllegalArgumentException("pjl.seguridad.idp.mapa-grupos: entrada inválida «${entrada}», se esperaba grupo=ROL")
            }
            String grupo = entrada.substring(0, i).trim().toLowerCase()
            String rol = entrada.substring(i + 1).trim().toUpperCase()
            if (!grupo || !rol) {
                throw new IllegalArgumentException("pjl.seguridad.idp.mapa-grupos: entrada inválida «${entrada}», se esperaba grupo=ROL")
            }
            Rol r = Rol.values().find { it.name() == rol }
            if (r == null || r == Rol.SOCIO) {
                throw new IllegalArgumentException("pjl.seguridad.idp.mapa-grupos: rol inválido «${rol}»")
            }
            String existente = m[grupo]
            if (existente != null && existente != rol) {
                throw new IllegalArgumentException("pjl.seguridad.idp.mapa-grupos: grupo duplicado con roles distintos «${grupo}» (${existente} vs ${rol})")
            }
            m[grupo] = rol
        }
        m
    }

    boolean idpConfigurado() { externo != null }

    @Override
    Jwt decode(String token) throws JwtException {
        if (externo == null || emisorDe(token) != emisor) return local.decode(token)
        try {
            return normalizar(externo.decode(token))
        } catch (IllegalArgumentException e) {   // un claim con otra forma
            throw new BadJwtException('Token del IdP con datos no válidos', e)
        }
    }

    /** El emisor que declara el token, sin comprobarlo: solo decide quién lo valida. */
    private static String emisorDe(String token) {
        try {
            JWTParser.parse(token)?.JWTClaimsSet?.issuer
        } catch (ParseException | IllegalArgumentException ignored) {
            null
        }
    }

    private Jwt normalizar(Jwt jwt) {
        String rol = mapaGrupos ? rolPorGrupos(jwt.claims[claimRol]) : valorRol(jwt.claims[claimRol])
        if (!rolPersonal(rol)) throw new BadJwtException("Token del IdP sin un rol del personal válido en el claim «${claimRol}»")
        if (exigirMfa && !dosFactores(jwt)) {
            throw new BadJwtException('El IdP no acredita un segundo factor (claim amr sin mfa ni dos métodos de tipo distinto)')
        }
        Map<String, Object> cuenta = jwt.subject ? bd.uno('''SELECT id_usuario, usuario, nombre_completo, rol, agencia, activo
                                                              FROM tb_usuario WHERE sub_idp = :sub''', [sub: jwt.subject]) : null
        if (!cuenta || !(cuenta.activo in [true, 'S']) || !rolPersonal(cuenta.rol as String)) {
            throw new BadJwtException('La identidad del IdP no está enlazada a una cuenta activa del personal')
        }
        if (rol != cuenta.rol) throw new BadJwtException('El rol del IdP no coincide con el de la cuenta del personal')
        Jwt.withTokenValue(jwt.tokenValue)
                .headers { it.putAll(jwt.headers) }
                .issuer(emisor).subject(cuenta.usuario as String).issuedAt(jwt.issuedAt).expiresAt(jwt.expiresAt)
                .claim('rol', cuenta.rol).claim('nombre', cuenta.nombreCompleto).claim('idUsuario', cuenta.idUsuario)
                .claim('agencia', cuenta.agencia ?: '').claim('origen', 'IDP')
                .build()
    }

    private static boolean rolPersonal(String rol) { rol != Rol.SOCIO.name() && Rol.values().any { it.name() == rol } }

    private static boolean dosFactores(Jwt jwt) {
        List<String> amr = ((jwt.getClaimAsStringList('amr') ?: []) as List<String>).collect { it?.toLowerCase(Locale.ROOT) }
        amr.contains('mfa') || FACTORES.values().count { List<String> metodos -> amr.any { String m -> m in metodos } } >= 2
    }

    /** Grupos del directorio → un único rol del personal; grupos desconocidos se ignoran. */
    private String rolPorGrupos(Object valor) {
        Collection grupos = valor instanceof Collection ? (Collection) valor : (valor ? [valor] : [])
        Set<String> roles = grupos.collect { mapaGrupos[(it as String)?.toLowerCase()] }.findAll { it } as Set<String>
        roles.size() == 1 ? roles.first() : null
    }

    private static String valorRol(Object valor) {
        if (valor instanceof Collection) {
            List<String> roles = ((Collection) valor).collect { it as String }
            return roles.size() == 1 ? roles[0] : null   // varios roles en un token: ambiguo, se rechaza
        }
        valor as String
    }
}
