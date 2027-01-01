package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.AccesosDenegados
import groovy.transform.CompileStatic
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter

/** Un solo punto para todo 403: el de las reglas de ruta, el de @PreAuthorize, el de una regla de negocio y el de otro filtro. */
@CompileStatic
class RegistroAccesosDenegados extends OncePerRequestFilter {

    private final AccesosDenegados accesos

    RegistroAccesosDenegados(AccesosDenegados accesos) { this.accesos = accesos }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        cadena.doFilter(req, res)
        if (res.status == HttpServletResponse.SC_FORBIDDEN) {
            accesos.registrar(UsuarioActual.jwt()?.subject ?: '-', req.method, req.requestURI, req.remoteAddr)
        }
    }
}
