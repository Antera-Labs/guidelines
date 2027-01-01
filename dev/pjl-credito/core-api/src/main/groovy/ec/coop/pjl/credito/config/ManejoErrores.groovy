package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorLimite
import ec.coop.pjl.credito.comun.ErrorNegocio
import groovy.util.logging.Slf4j
import org.springframework.beans.TypeMismatchException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.transaction.TransactionException
import org.springframework.transaction.TransactionSystemException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException

import tools.jackson.core.exc.StreamConstraintsException

import java.sql.SQLException
import java.time.DateTimeException

/** Traduce errores a RFC 7807 (application/problem+json) con mensajes en español. */
@Slf4j
@RestControllerAdvice
class ManejoErrores {

    static final int LARGO_MENSAJE = 500
    private static final String DATO = 'DATO_NO_VALIDO'
    /** Un valor que no cabe o no corresponde a la columna (longitud, cifras, número, fecha, obligatorio, regla o referencia). */
    private static final Set<Integer> ORACLE_DATO = [1400, 1407, 1438, 1461, 1722, 1830, 1839, 1841, 1843, 1847, 1858, 1861, 2290, 2291, 12899] as Set

    @ExceptionHandler(ErrorNegocio)
    ProblemDetail negocio(ErrorNegocio e) {
        problema(e.estado, e.codigo, e.message)
    }

    @ExceptionHandler(ErrorLimite)
    ResponseEntity<ProblemDetail> limite(ErrorLimite e) {
        ResponseEntity.status(e.estado).header(HttpHeaders.RETRY_AFTER, e.segundos.toString()).body(negocio(e))
    }

    @ExceptionHandler(ErrorIntegracion)
    ProblemDetail integracion(ErrorIntegracion e) {
        log.warn('Integración {} falló: {}', e.sistema, recortar(e.message))
        problema(HttpStatus.BAD_GATEWAY, 'INTEGRACION', "No se pudo contactar a ${e.sistema}. Intenta de nuevo en unos minutos.")
    }

    @ExceptionHandler(MethodArgumentNotValidException)
    ProblemDetail validacion(MethodArgumentNotValidException e) {
        def campos = e.bindingResult.fieldErrors.collectEntries { [(it.field): it.defaultMessage] }
        def p = problema(HttpStatus.BAD_REQUEST, 'VALIDACION', 'Revisa los campos marcados.')
        p.setProperty('campos', campos)
        p
    }

    @ExceptionHandler(AccessDeniedException)
    ProblemDetail acceso(AccessDeniedException e) {
        problema(HttpStatus.FORBIDDEN, 'PROHIBIDO', 'Tu rol no permite esta acción.')
    }

    /** Errores de negocio levantados por PKG_CREDITO (ORA-20001 … ORA-20099) y por TRG_PAR_VALOR (ORA-20710 … 20799). */
    @ExceptionHandler(DataAccessException)
    ProblemDetail datos(DataAccessException e) {
        SQLException sql = causaSql(e)
        if (sql && ((sql.errorCode >= 20000 && sql.errorCode < 20100) || (sql.errorCode >= 20700 && sql.errorCode < 20800))) {
            String msg = (sql.message ?: '').readLines().first().replaceFirst(/^ORA-\d+:\s*/, '')
            def estado = sql.errorCode == 20001 ? HttpStatus.NOT_FOUND : HttpStatus.UNPROCESSABLE_ENTITY
            return problema(estado, "ORA-${sql.errorCode}", msg)
        }
        // El código basta para buscarlo: el mensaje repite la sentencia y los valores
        log.error('Error de base de datos: {} [{}] en {}', e.class.simpleName, sql ? "ORA-${sql.errorCode}" : 'sin código', origen(e))
        if (e instanceof DuplicateKeyException) return problema(HttpStatus.CONFLICT, 'ESTADO_INVALIDO', 'Ese registro ya existe.')
        if (e instanceof DataIntegrityViolationException || sql?.errorCode in ORACLE_DATO) {
            return problema(HttpStatus.UNPROCESSABLE_ENTITY, DATO, 'Un dato no cumple el formato o el tamaño que se admite.')
        }
        problema(HttpStatus.SERVICE_UNAVAILABLE, 'BASE_DE_DATOS', 'La base de datos no respondió como se esperaba.')
    }

    /** Sin conexión con la base no hay transacción: es el mismo 503, no un error interno. */
    @ExceptionHandler([CannotCreateTransactionException, TransactionSystemException])
    ProblemDetail sinBase(TransactionException e) {
        log.error('Sin transacción con la base de datos: {} en {}', e.class.simpleName, origen(e))
        problema(HttpStatus.SERVICE_UNAVAILABLE, 'BASE_DE_DATOS', 'La base de datos no respondió como se esperaba.')
    }

    /**
     * Un dato que no se pudo leer o convertir: un parámetro que falta o con otro tipo, una fecha que no existe, un objeto donde va
     * un texto. El mensaje de la excepción no se devuelve ni se registra: nombra clases y repite el valor. Queda en el registro
     * dónde ocurrió, por si el error fuera del propio core-api.
     */
    @ExceptionHandler([IllegalArgumentException, DateTimeException, ClassCastException, MissingMethodException, MissingPropertyException,
            TypeMismatchException, ServletRequestBindingException, MissingServletRequestPartException, MultipartException])
    ProblemDetail malFormado(Exception e) {
        log.warn('Dato no válido: {} en {}', e.class.simpleName, origen(e))
        problema(HttpStatus.BAD_REQUEST, DATO, e instanceof MethodArgumentTypeMismatchException
                ? "El dato «${e.name}» no tiene el formato esperado." : 'Un dato de la solicitud no tiene el formato esperado.')
    }

    @ExceptionHandler(MaxUploadSizeExceededException)
    ProblemDetail archivoGrande(MaxUploadSizeExceededException e) {
        problema(HttpStatus.CONTENT_TOO_LARGE, 'CUERPO_DEMASIADO_GRANDE', 'El archivo supera el tamaño máximo.')
    }

    /** El límite de cifras de un número (spring.jackson.factory.constraints) es una regla de los datos; lo demás, un cuerpo mal formado. */
    @ExceptionHandler(HttpMessageNotReadableException)
    ProblemDetail cuerpoIlegible(HttpMessageNotReadableException e) {
        for (Throwable t = e; t != null; t = t.cause) {
            if (t instanceof StreamConstraintsException) {
                return problema(HttpStatus.UNPROCESSABLE_ENTITY, 'REGLA_DE_NEGOCIO', 'Un dato numérico tiene demasiadas cifras.')
            }
        }
        problema(HttpStatus.BAD_REQUEST, DATO, 'El cuerpo de la solicitud no es un JSON válido.')
    }

    /** Los mensajes de una excepción pueden repetir lo que envió el cliente: se recortan antes de registrarlos. */
    static String recortar(String mensaje) {
        mensaje == null || mensaje.length() <= LARGO_MENSAJE ? mensaje : mensaje.substring(0, LARGO_MENSAJE) + '…'
    }

    /** Línea del core-api donde se produjo: reemplaza a la traza completa, que repetía el mensaje entero. */
    private static String origen(Throwable t) {
        t.stackTrace.find { it.className.startsWith('ec.coop.pjl.credito.') && !it.className.startsWith('ec.coop.pjl.credito.entidad.Bd') } ?: 'origen desconocido'
    }

    static SQLException causaSql(Throwable t) {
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
