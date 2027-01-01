package ec.coop.pjl.credito.config

import groovy.transform.CompileStatic
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

import java.util.regex.Pattern

/**
 * Correlación de solicitudes (APM / logs, [Objetivo]): toma X-Correlation-Id del cliente o del gateway si es válido
 * (si no, el X-Request-Id que pone nginx, la traza W3C actual o un UUID), lo deja en el MDC «correlacion» para los logs, los eventos al ESB y las
 * llamadas a las integraciones, y lo devuelve en la respuesta: nginx lo anota desde ahí ($upstream_http_x_correlation_id)
 * y una línea de su registro se une con las de core-api. Un valor arbitrario no se acepta (inyección en logs).
 */
@CompileStatic
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class FiltroCorrelacion extends OncePerRequestFilter {

    static final String CABECERA = 'X-Correlation-Id'
    /** El identificador que nginx y ingress-nginx ponen a cada petición. */
    static final String CABECERA_NGINX = 'X-Request-Id'
    static final Pattern VALIDO = ~/^[A-Za-z0-9._-]{8,64}$/

    static String resolver(String recibido, String traza, String deNginx = null) {
        [recibido, deNginx].find { String id -> id && VALIDO.matcher(id).matches() } ?: (traza ?: UUID.randomUUID().toString())
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        String id = resolver(req.getHeader(CABECERA), MDC.get('traceId'), req.getHeader(CABECERA_NGINX))
        MDC.put('correlacion', id)
        res.setHeader(CABECERA, id)
        try {
            cadena.doFilter(req, res)
        } finally {
            MDC.remove('correlacion')
        }
    }
}
