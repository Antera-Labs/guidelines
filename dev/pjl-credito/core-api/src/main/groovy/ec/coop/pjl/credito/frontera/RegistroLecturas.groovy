package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.MetricasSeguridad
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.MethodParameter
import org.springframework.http.MediaType
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target

/** Endpoint que entrega datos personales al personal. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface Lectura {
    /** Tipo para la métrica (MetricasSeguridad.TIPOS). */
    String tipo()
    /** Acción de la bitácora; vacía si el servicio ya la anota. */
    String accion() default ''
    String entidad() default ''
    /** Listas de la respuesta que traen filas con datos personales: si vienen vacías, no hubo lectura. */
    String[] listas() default []
}

/**
 * Una fila de bitácora y una cuenta por petición de lectura, con quién, qué registro, desde dónde y cuántas filas: nunca el dato
 * ni el texto buscado. Actúa cuando el controlador ya respondió, así que no queda otra conexión tomada mientras se escribe.
 */
@RestControllerAdvice
class RegistroLecturas implements ResponseBodyAdvice<Object> {

    final AuditoriaSeguridad auditoria
    @Autowired(required = false) MetricasSeguridad metricas

    RegistroLecturas(AuditoriaSeguridad auditoria) { this.auditoria = auditoria }

    @Override
    boolean supports(MethodParameter retorno, Class convertidor) { retorno.hasMethodAnnotation(Lectura) }

    @Override
    Object beforeBodyWrite(Object cuerpo, MethodParameter retorno, MediaType tipo, Class convertidor, ServerHttpRequest peticion,
                           ServerHttpResponse respuesta) {
        Lectura lectura = retorno.getMethodAnnotation(Lectura)
        int filas = cuerpo instanceof Collection ? cuerpo.size() :
                lectura.listas() ? lectura.listas().toList().sum { String l -> cuerpo[l]?.size() ?: 0 } as int : 1
        if (lectura.listas() && !filas) return cuerpo
        if (lectura.accion()) {
            Map variables = ((ServletServerHttpRequest) peticion).servletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as Map
            // La ficha se pide por cédula: en la bitácora va el id del socio
            Object id = lectura.entidad() == 'SOCIO' ? cuerpo.ficha?.idSocio : variables?.id
            // Un socio que solo está en el core aún no tiene id: se anota su cédula recortada
            String titular = lectura.entidad() == 'SOCIO' && !id ? "; sin ficha, cédula ${AuditoriaIntegracion.enmascarar(variables?.cedula as String)}" : ''
            // Sin constancia no se entrega el dato: si no se puede auditar, la lectura falla (la bitácora está en la misma base)
            auditoria.auditar(UsuarioActual.usuario(), lectura.accion(), lectura.entidad(), id, "filas=${filas}${titular}".toString(), UsuarioActual.ip())
        }
        metricas?.lectura(lectura.tipo())
        cuerpo
    }
}
