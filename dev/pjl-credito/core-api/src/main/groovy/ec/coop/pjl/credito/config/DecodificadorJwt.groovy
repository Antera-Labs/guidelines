package ec.coop.pjl.credito.config

import ec.coop.pjl.seguridad.Rol
import groovy.transform.CompileStatic
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidationException

/**
 * Decodificador JWT del core-api (SAD §12.1 y arquitectura objetivo §8: Identity Server con SSO/OIDC y MFA).
 *
 * Acepta siempre los tokens RS256 que emite el propio core-api. Si se configura un proveedor de identidad
 * institucional (pjl.seguridad.idp.*), acepta además sus tokens, y solo para el personal:
 *   · firma verificada con el JWKS del IdP y emisor (iss) exacto (lo valida el decodificador externo);
 *   · el rol sale del claim configurado y debe ser un rol del personal de shared-core-security. Si el IdP entrega
 *     grupos de LDAP / AD en lugar de roles, pjl.seguridad.idp.mapa-grupos los traduce («grupo=ROL;…»); esa tabla
 *     la define la cooperativa (no se inventa: vacía por defecto) y un usuario en grupos de dos roles se rechaza;
 *   · el rol SOCIO no se acepta por esta vía: /movil/** exige el idSocio que solo pone el core-api;
 *   · con exigirMfa, el claim amr debe incluir «mfa» (u «otp»/«hwk»), como exige el SAD para el personal.
 * El token externo se normaliza al esquema interno (claim «rol») para que el resto del sistema no cambie.
 * Sin pjl.seguridad.idp.jwk-set-uri el prototipo no depende de ningún IdP.
 */
@CompileStatic
class DecodificadorJwt implements JwtDecoder {

    static final Set<String> AMR_MFA = ['mfa', 'otp', 'hwk'] as Set

    private final JwtDecoder local
    private final JwtDecoder externo
    private final String claimRol
    private final boolean exigirMfa
    private final Map<String, String> mapaGrupos

    DecodificadorJwt(JwtDecoder local, JwtDecoder externo = null, String claimRol = 'rol', boolean exigirMfa = true,
                     Map<String, String> mapaGrupos = [:]) {
        this.local = local
        this.externo = externo
        this.claimRol = claimRol ?: 'rol'
        this.exigirMfa = exigirMfa
        this.mapaGrupos = mapaGrupos ?: [:]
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
        try {
            return local.decode(token)
        } catch (JwtValidationException e) {
            throw e   // la firma es del core-api, pero venció o su sesión se cerró: el IdP no tiene nada que decir
        } catch (JwtException e) {
            if (externo == null) throw e
        }
        normalizar(externo.decode(token))
    }

    private Jwt normalizar(Jwt jwt) {
        String rol = mapaGrupos ? rolPorGrupos(jwt.claims[claimRol]) : valorRol(jwt.claims[claimRol])
        Rol r = Rol.values().find { it.name() == rol }
        if (r == null || r == Rol.SOCIO) {
            throw new BadJwtException("Token del IdP sin un rol del personal válido en el claim «${claimRol}»")
        }
        if (exigirMfa) {
            List<String> amr = (jwt.getClaimAsStringList('amr') ?: []) as List<String>
            if (!amr.any { AMR_MFA.contains(it?.toLowerCase()) }) {
                throw new BadJwtException('El IdP no acredita un segundo factor (claim amr sin mfa/otp/hwk)')
            }
        }
        Jwt.withTokenValue(jwt.tokenValue)
                .headers { it.putAll(jwt.headers) }
                .claims { c -> c.putAll(jwt.claims); c.put('rol', r.name()); c.put('origen', 'IDP') }
                .build()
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
