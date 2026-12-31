package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.math.RoundingMode

/**
 * Segundo factor de las operaciones del socio que mueven dinero o lo obligan: pagar desde su cuenta y aceptar una oferta.
 * La sesión es el primero; el segundo es la credencial biométrica de su dispositivo, que firma un reto de un solo uso ligado
 * al socio, la operación, su referencia y el monto. Con una credencial activa se exige siempre. Sin ella decide
 * pjl.seguridad.segundo-factor-obligatorio, que por defecto es true en producción y false en desarrollo y UAT.
 */
@Slf4j
@Service
@CompileStatic
class SegundoFactorServicio {

    static final String PAGO = 'PAGO'
    static final String ACEPTACION = 'ACEPTACION'

    private final Bd bd
    private final BiometriaWebAuthnServicio biometria
    private final boolean obligatorio

    SegundoFactorServicio(Bd bd, BiometriaWebAuthnServicio biometria, Entorno entorno,
                          @Value('${pjl.seguridad.segundo-factor-obligatorio:}') String obligatorio) {
        this.bd = bd
        this.biometria = biometria
        String valor = obligatorio?.trim()?.toLowerCase(Locale.ROOT)
        if (valor && !(valor in ['true', 'false'])) {
            throw new IllegalStateException('PJL_SEGUNDO_FACTOR_OBLIGATORIO debe ser true, false o vacío.')
        }
        this.obligatorio = valor ? valor == 'true' : entorno.produccion
        if (entorno.produccion && !this.obligatorio) {
            log.warn('Segundo factor opcional en producción: los socios sin credencial biométrica pagan y aceptan solo con su sesión.')
        }
    }

    /** Reto para confirmar una operación. El monto es el del pago o el aprobado de la oferta. */
    Map<String, Object> opciones(Long idSocio, Map datos) {
        String operacion = datos?.operacion as String
        if (!(operacion in [PAGO, ACEPTACION])) throw ErrorNegocio.regla('Indica la operación: PAGO o ACEPTACION.')
        Long referencia = Montos.identificador(datos.referencia, 'referencia')
        BigDecimal monto = Montos.leer(datos.monto, 'monto')
        if (referencia == null || monto == null || monto.signum() == 0) throw ErrorNegocio.regla('Indica la referencia y el monto de la operación.')
        Map<String, Object> opciones = biometria.opcionesTransaccion(idSocio, clave(operacion, referencia, monto))
        [idReto: opciones.challenge, opciones: opciones] as Map<String, Object>
    }

    /** Se llama antes de mover dinero o de aceptar; si no hay una confirmación válida responde 403 y nada cambia. */
    @Transactional
    void exigir(Long idSocio, String operacion, Long referencia, BigDecimal monto, Map segundoFactor) {
        if (!segundoFactor) {
            boolean conCredencial = !biometria.listarCredenciales(idSocio).empty
            if (!conCredencial && !obligatorio) return
            throw requerido(conCredencial ? 'Confirma esta operación con la biometría de tu dispositivo.'
                    : 'Para esta operación, activa primero la biometría de tu dispositivo.')
        }
        String detalle = clave(operacion, referencia, monto)
        try {
            biometria.verificarTransaccion(idSocio, detalle, segundoFactor)
        } catch (ErrorNegocio ignored) {   // el motivo queda en la bitácora
            throw requerido('No pudimos confirmar esta operación. Vuelve a intentarlo con la biometría de tu dispositivo.')
        }
        bd.auditar(UsuarioActual.usuario(), 'SEGUNDO_FACTOR', 'SOCIO', idSocio, detalle, UsuarioActual.ip())
    }

    private static String clave(String operacion, Long referencia, BigDecimal monto) {
        "${operacion}|${referencia}|${monto.setScale(2, RoundingMode.HALF_UP).toPlainString()}".toString()
    }

    private static ErrorNegocio requerido(String mensaje) {
        new ErrorNegocio(HttpStatus.FORBIDDEN, 'SEGUNDO_FACTOR_REQUERIDO', mensaje)
    }
}
