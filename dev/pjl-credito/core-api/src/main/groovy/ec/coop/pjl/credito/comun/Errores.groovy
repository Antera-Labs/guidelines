package ec.coop.pjl.credito.comun

import ec.coop.pjl.seguridad.CodigoError
import groovy.transform.CompileStatic
import org.springframework.http.HttpStatus

/** Error de negocio con estado HTTP explícito. */
@CompileStatic
class ErrorNegocio extends RuntimeException {
    final HttpStatus estado
    final String codigo

    ErrorNegocio(HttpStatus estado, String codigo, String mensaje) {
        super(mensaje)
        this.estado = estado
        this.codigo = codigo
    }

    static ErrorNegocio noEncontrado(String que) {
        new ErrorNegocio(HttpStatus.NOT_FOUND, 'NO_ENCONTRADO', "${que} no existe." as String)
    }

    static ErrorNegocio regla(String mensaje) {
        new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'REGLA_DE_NEGOCIO', mensaje)
    }

    static ErrorNegocio conflicto(String mensaje) {
        new ErrorNegocio(HttpStatus.CONFLICT, 'ESTADO_INVALIDO', mensaje)
    }

    static ErrorNegocio sinConsentimiento() {
        // SAD SD-01 / Tabla 7.3: sin consentimiento LOPDP vigente → 403
        new ErrorNegocio(HttpStatus.FORBIDDEN, CodigoError.SIN_CONSENTIMIENTO_LOPDP,
                'El socio no tiene una autorización LOPDP vigente para el tratamiento y la consulta de sus datos.')
    }

    /** El socio revocó su autorización: la solicitud espera, sin evaluarse ni rechazarse, hasta que la firme de nuevo. */
    static ErrorNegocio suspendida() {
        new ErrorNegocio(HttpStatus.CONFLICT, 'SOLICITUD_SUSPENDIDA',
                'La solicitud está suspendida: el socio revocó su autorización de datos y debe firmarla de nuevo desde la app.')
    }

    static ErrorNegocio prohibido(String mensaje) {
        new ErrorNegocio(HttpStatus.FORBIDDEN, CodigoError.PROHIBIDO, mensaje)
    }
}

/**
 * CU-5.1: inconsistencia en la validación del expediente. Extiende ErrorNegocio (409) para que la transacción
 * pueda conservar el historial de devolución al asesor y su auditoría sin revertirlos (noRollbackFor).
 */
@CompileStatic
class ErrorDevolucionExpediente extends ErrorNegocio {
    ErrorDevolucionExpediente(String mensaje) {
        super(HttpStatus.CONFLICT, 'EXPEDIENTE_DEVUELTO', mensaje)
    }
}

/** Demasiadas peticiones o fallos: 429 con los segundos que faltan (Retry-After). */
@CompileStatic
class ErrorLimite extends ErrorNegocio {
    final long segundos

    ErrorLimite(long segundos) {
        super(HttpStatus.TOO_MANY_REQUESTS, 'DEMASIADOS_INTENTOS',
                "Demasiados intentos fallidos desde tu conexión. Espera ${Math.max(1L, (segundos + 59L).intdiv(60L) as long)} minutos.".toString())
        this.segundos = segundos
    }
}

/** Falla al comunicarse con un sistema externo (core, buró, nube privada). */
@CompileStatic
class ErrorIntegracion extends RuntimeException {
    final String sistema

    ErrorIntegracion(String sistema, String mensaje, Throwable causa = null) {
        super(mensaje, causa)
        this.sistema = sistema
    }
}
