package ec.coop.pjl.credito.comun

import groovy.transform.CompileStatic
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** Datos del usuario autenticado tomados del JWT. */
@CompileStatic
final class UsuarioActual {

    private static final ThreadLocal<String> IP_PROPAGADA = new ThreadLocal<>()

    private UsuarioActual() {}

    static void fijarIp(String ip) {
        if (ip != null) IP_PROPAGADA.set(ip) else IP_PROPAGADA.remove()
    }

    static void limpiarIp() { IP_PROPAGADA.remove() }

    static Jwt jwt() {
        def auth = SecurityContextHolder.context.authentication
        auth?.principal instanceof Jwt ? (Jwt) auth.principal : null
    }

    static String usuario() { jwt()?.subject ?: 'sistema' }

    static String nombre() { jwt()?.getClaimAsString('nombre') ?: usuario() }

    static String rol() { jwt()?.getClaimAsString('rol') }

    static Long idUsuario() { (jwt()?.getClaim('idUsuario') as Number)?.longValue() }

    /** Agencia de la cuenta; null si la sesión no la trae. */
    static String agencia() { jwt()?.getClaimAsString('agencia')?.trim() ?: null }

    static Long idSocio() {
        def v = jwt()?.getClaim('idSocio')
        v == null ? null : ((Number) v).longValue()
    }

    /**
     * IP del cliente para la auditoría. No se lee X-Forwarded-For a mano: su primer valor lo
     * escribe el cliente y se puede falsificar. Con server.forward-headers-strategy=native,
     * Tomcat lo procesa solo si viene de un proxy interno (nginx, ingress) y deja en
     * remoteAddr la IP real del cliente.
     */
    static String ip() {
        String propagada = IP_PROPAGADA.get()
        if (propagada != null) return propagada
        def attrs = RequestContextHolder.requestAttributes
        if (!(attrs instanceof ServletRequestAttributes)) return null
        ((ServletRequestAttributes) attrs).request.remoteAddr
    }
}
