package ec.coop.pjl.credito.config

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.dao.DataAccessException
import org.springframework.security.authentication.AuthenticationServiceException
import org.springframework.web.filter.OncePerRequestFilter

import java.nio.charset.StandardCharsets

/**
 * La vigencia de la sesión se consulta en Oracle antes de llegar a los controladores, donde ManejoErrores no actúa. Si la
 * base no responde, la petición recibe el mismo 503 que daría un controlador, sin el detalle del error. Lo mismo si no se
 * puede comprobar un token del proveedor de identidad porque este no responde.
 */
@Slf4j
@CompileStatic
class BaseNoDisponible extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        try {
            cadena.doFilter(req, res)
        } catch (DataAccessException e) {
            if (res.committed) throw e
            int codigo = ManejoErrores.causaSql(e)?.errorCode ?: 0
            log.error('Error de base de datos al comprobar la sesión: {}, código {}', e.class.simpleName, codigo)
            responder(res, 'BASE_DE_DATOS', 'La base de datos no respondió como se esperaba.')
        } catch (AuthenticationServiceException e) {
            if (res.committed) throw e
            log.error('No se pudo comprobar un token con el proveedor de identidad: {}', (e.cause ?: e).class.simpleName)
            responder(res, 'IDENTIDAD_NO_DISPONIBLE', 'El proveedor de identidad no respondió. Intenta de nuevo en unos minutos.')
        }
    }

    private static void responder(HttpServletResponse res, String codigo, String detalle) {
        res.resetBuffer()
        res.status = 503
        res.contentType = 'application/problem+json'
        res.outputStream.write("""{"type":"about:blank","title":"Service Unavailable","status":503,"codigo":"${codigo}","detail":"${detalle}"}"""
                .toString().getBytes(StandardCharsets.UTF_8))
    }
}
