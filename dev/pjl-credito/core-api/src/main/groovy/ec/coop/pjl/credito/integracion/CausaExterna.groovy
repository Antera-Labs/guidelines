package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.config.EnmascaradorLogs
import ec.coop.pjl.credito.config.ManejoErrores
import groovy.transform.CompileStatic
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClientResponseException

/**
 * La causa de una falla de integración tal como puede viajar y registrarse: el mensaje original lleva la dirección llamada (con
 * la cédula o la cuenta) y a veces el cuerpo de la respuesta. Se conservan el tipo de la falla, la pila y, en los errores HTTP,
 * el código.
 */
@CompileStatic
class CausaExterna extends RuntimeException {

    private CausaExterna(String mensaje, Throwable causa) { super(mensaje, causa) }

    static Throwable de(Throwable original, int profundidad = 0) {
        if (original == null || profundidad > 5) return null
        Throwable limpia
        if (original instanceof HttpClientErrorException) {
            limpia = new HttpClientErrorException(((HttpClientErrorException) original).statusCode)
        } else if (original instanceof HttpServerErrorException) {
            limpia = new HttpServerErrorException(((HttpServerErrorException) original).statusCode)
        } else if (original instanceof RestClientResponseException) {
            limpia = new CausaExterna("${original.class.name}: HTTP ${((RestClientResponseException) original).statusCode.value()}".toString(), null)
        } else {
            String mensaje = AuditoriaIntegracion.enmascarar(EnmascaradorLogs.limpiar(ManejoErrores.recortar(original.message)))
            limpia = new CausaExterna("${original.class.name}: ${mensaje}".toString(), de(original.cause, profundidad + 1))
        }
        limpia.stackTrace = original.stackTrace
        limpia
    }
}
