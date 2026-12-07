package com.plataforma.credito.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
class Correlacion extends OncePerRequestFilter {
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        String id = req.getHeader('X-Correlation-Id')
        if (!(id ==~ /(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/)) id = UUID.randomUUID().toString()
        res.setHeader('X-Correlation-Id', id)
        MDC.putCloseable('correlationId', id).withCloseable { cadena.doFilter(req, res) }
    }
}
