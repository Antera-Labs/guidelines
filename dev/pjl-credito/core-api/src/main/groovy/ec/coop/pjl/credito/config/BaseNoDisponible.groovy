package ec.coop.pjl.credito.config

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.dao.DataAccessException
import org.springframework.web.filter.OncePerRequestFilter

import java.nio.charset.StandardCharsets

/**
 * La vigencia de la sesión se consulta en Oracle antes de llegar a los controladores, donde ManejoErrores no actúa. Si la
 * base no responde, la petición recibe el mismo 503 que daría un controlador, sin el detalle del error.
 */
@Slf4j
@CompileStatic
class BaseNoDisponible extends OncePerRequestFilter {

    private static final byte[] RESPUESTA = ('{"type":"about:blank","title":"Service Unavailable","status":503,' +
            '"codigo":"BASE_DE_DATOS","detail":"La base de datos no respondió como se esperaba."}').getBytes(StandardCharsets.UTF_8)

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        try {
            cadena.doFilter(req, res)
        } catch (DataAccessException e) {
            if (res.committed) throw e
            int codigo = ManejoErrores.causaSql(e)?.errorCode ?: 0
            log.error('Error de base de datos al comprobar la sesión: {}, código {}', e.class.simpleName, codigo)
            res.resetBuffer()
            res.status = 503
            res.contentType = 'application/problem+json'
            res.outputStream.write(RESPUESTA)
        }
    }
}
