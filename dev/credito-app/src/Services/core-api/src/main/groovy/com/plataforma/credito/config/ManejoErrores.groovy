package com.plataforma.credito.config

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import groovy.util.logging.Slf4j
import jakarta.validation.ConstraintViolationException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.QueryTimeoutException
import org.springframework.dao.TransientDataAccessException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

import java.sql.SQLException

/** Traduce errores a RFC 7807 (application/problem+json) con mensajes en español. */
@Slf4j
@RestControllerAdvice
class ManejoErrores {

    @ExceptionHandler(ErrorNegocio)
    ProblemDetail negocio(ErrorNegocio e) {
        problema(e.estado, e.codigo, e.message)
    }

    @ExceptionHandler(ErrorIntegracion)
    ProblemDetail integracion(ErrorIntegracion e) {
        log.warn('Integración {} falló: {}', e.sistema, e.message)
        problema(HttpStatus.BAD_GATEWAY, 'INTEGRACION', "No se pudo contactar a ${e.sistema}. Intenta de nuevo en unos minutos.")
    }

    @ExceptionHandler(MethodArgumentNotValidException)
    ProblemDetail validacion(MethodArgumentNotValidException e) {
        camposInvalidos(e.bindingResult.fieldErrors.collectEntries { [(it.field): it.defaultMessage] })
    }

    @ExceptionHandler(ConstraintViolationException)
    ProblemDetail restricciones(ConstraintViolationException e) {
        camposInvalidos(e.constraintViolations.collectEntries { [(it.propertyPath.toString()): it.message] })
    }

    private static ProblemDetail camposInvalidos(Map campos) {
        def p = problema(HttpStatus.BAD_REQUEST, 'VALIDACION', 'Revisa los campos marcados.')
        p.setProperty('campos', campos)
        p
    }

    @ExceptionHandler(AccessDeniedException)
    ProblemDetail acceso(AccessDeniedException e) {
        problema(HttpStatus.FORBIDDEN, 'PROHIBIDO', 'Tu rol no permite esta acción.')
    }

    /** Errores de PKG_CREDITO cuyo significado es "el recurso cambió de estado" (como ErrorNegocio.conflicto). */
    static final Set<Integer> ORA_CONFLICTO = [20011, 20021] as Set

    /**
     * Errores de Oracle (M2):
     *  - ORA-20001 → 404; ORA-20011 y ORA-20021 → 409; el resto de ORA-20xxx de PKG_CREDITO → 422.
     *  - Restricciones violadas (ORA-00001, 01400, 02290, 02291) → 422 con un mensaje útil: son datos inválidos.
     *  - Sin conexión o sin respuesta de la base → 503. Cualquier otro error → 500 (y al log).
     */
    @ExceptionHandler(DataAccessException)
    ProblemDetail datos(DataAccessException e) {
        SQLException sql = causaSql(e)
        int codigo = sql?.errorCode ?: 0
        if (codigo >= 20000 && codigo < 20100) {
            String msg = (sql.message ?: '').readLines().first().replaceFirst(/^ORA-\d+:\s*/, '')
            def estado = codigo == 20001 ? HttpStatus.NOT_FOUND : codigo in ORA_CONFLICTO ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_ENTITY
            return problema(estado, "ORA-${codigo}", msg)
        }
        String restriccion = mensajeRestriccion(codigo, sql?.message)
        if (restriccion) {
            log.warn('Restricción de Oracle violada: {}', sql.message?.readLines()?.first())
            return problema(HttpStatus.UNPROCESSABLE_ENTITY, "ORA-${String.format('%05d', codigo)}", restriccion)
        }
        if (e instanceof DataAccessResourceFailureException || e instanceof QueryTimeoutException || e instanceof TransientDataAccessException) {
            log.error('La base de datos no respondió', e)
            return problema(HttpStatus.SERVICE_UNAVAILABLE, 'BASE_DE_DATOS', 'La base de datos no respondió. Intenta de nuevo en unos minutos.')
        }
        log.error('Error de base de datos', e)
        problema(HttpStatus.INTERNAL_SERVER_ERROR, 'ERROR_INTERNO', 'No se pudo completar la operación. Si se repite, avisa a soporte.')
    }

    /** Mensaje para el usuario cuando un dato viola una restricción de la base; null si no es una de ellas. */
    static String mensajeRestriccion(int codigo, String mensaje) {
        switch (codigo) {
            case 1:
                return 'Ya existe un registro con esos datos.'
            case 1400:
                // ORA-01400: cannot insert NULL into ("ESQUEMA"."TABLA"."COLUMNA")
                def m = mensaje =~ /"[^"]+"\."([^"]+)"\."([^"]+)"/
                return m.find() ? "Falta un dato obligatorio: ${m.group(2).toLowerCase().replace('_', ' ')}.".toString() : 'Falta un dato obligatorio.'
            case 2290:
                return 'Un dato no cumple las reglas de validación (por ejemplo, un valor negativo o fuera de la lista permitida).'
            case 2291:
                return 'El registro hace referencia a otro que no existe.'
            default:
                return null
        }
    }

    @ExceptionHandler(IllegalArgumentException)
    ProblemDetail argumento(IllegalArgumentException e) {
        problema(HttpStatus.BAD_REQUEST, 'SOLICITUD_INVALIDA', e.message)
    }

    private static SQLException causaSql(Throwable t) {
        while (t != null) {
            if (t instanceof SQLException) return (SQLException) t
            t = t.cause
        }
        null
    }

    private static ProblemDetail problema(HttpStatus estado, String codigo, String detalle) {
        def p = ProblemDetail.forStatusAndDetail(estado, detalle)
        p.title = estado.reasonPhrase
        p.setProperty('codigo', codigo)
        p
    }
}
