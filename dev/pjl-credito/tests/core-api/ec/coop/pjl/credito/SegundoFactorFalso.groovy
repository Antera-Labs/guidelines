package ec.coop.pjl.credito

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.SegundoFactorServicio
import org.springframework.http.HttpStatus
import org.springframework.mock.env.MockEnvironment

/** Segundo factor de prueba: anota lo que se le pide confirmar y, con `rechaza`, responde como si faltara. */
class SegundoFactorFalso extends SegundoFactorServicio {
    final List<List> pedidos = []
    boolean rechaza
    /** Lo que ocurre mientras la persona confirma. */
    Closure alExigir

    SegundoFactorFalso() { super(null, null, new Entorno(new MockEnvironment()), '') }

    @Override
    void exigir(Long idSocio, String operacion, Long referencia, BigDecimal monto, Map segundoFactor) {
        pedidos << [idSocio, operacion, referencia, monto, segundoFactor]
        alExigir?.call()
        if (rechaza) throw new ErrorNegocio(HttpStatus.FORBIDDEN, 'SEGUNDO_FACTOR_REQUERIDO', 'Confirma la operación.')
    }
}
