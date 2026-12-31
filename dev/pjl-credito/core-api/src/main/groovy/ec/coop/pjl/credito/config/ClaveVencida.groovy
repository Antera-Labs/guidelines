package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.entidad.Bd
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Con la clave vencida, la sesión solo sirve para verla, cambiar la clave y salir; el resto responde 403 CLAVE_VENCIDA.
 * Se comprueba en cada petición, así vale para cualquier forma de ingreso y para una clave que vence con la sesión abierta.
 * Las cuentas del proveedor de identidad no tienen clave aquí.
 */
class ClaveVencida extends OncePerRequestFilter {

    private static final Set<String> PERMITIDAS = ['/api/v1/auth/yo', '/api/v1/auth/clave', '/api/v1/auth/salir', '/api/v1/auth/login'] as Set

    private final Bd bd
    private final long dias

    ClaveVencida(Bd bd, long dias) { this.bd = bd; this.dias = dias }

    @Override
    protected void doFilterInternal(HttpServletRequest peticion, HttpServletResponse respuesta, FilterChain cadena) {
        String ruta = peticion.requestURI.substring(peticion.contextPath.length())
        Object principal = SecurityContextHolder.context.authentication?.principal
        if (principal instanceof Jwt && !(ruta in PERMITIDAS) && vencida((Jwt) principal)) {
            respuesta.status = HttpServletResponse.SC_FORBIDDEN
            respuesta.contentType = 'application/problem+json'
            respuesta.characterEncoding = 'UTF-8'
            respuesta.writer.write('{"title":"Forbidden","status":403,"codigo":"CLAVE_VENCIDA","detail":"Tu clave venció. Cámbiala para continuar."}')
            return
        }
        cadena.doFilter(peticion, respuesta)
    }

    private boolean vencida(Jwt jwt) {
        Object id = jwt.getClaim('idUsuario')
        if (jwt.getClaim('ver') == null || id == null) return false
        Object vencidas = bd.valor("SELECT COUNT(*) FROM tb_usuario WHERE id_usuario = :id AND clave_cambiada <= LOCALTIMESTAMP - NUMTODSINTERVAL(:d, 'DAY')",
                [id: id, d: dias])
        vencidas != null && (vencidas as long) > 0
    }
}
