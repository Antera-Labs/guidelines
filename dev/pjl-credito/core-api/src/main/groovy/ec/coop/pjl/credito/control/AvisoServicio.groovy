package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import org.springframework.stereotype.Service

/**
 * Avisos al socio de cada ingreso, pago, desembolso y cambio de clave (INT_AVISO). La fila se escribe con el resultado de la
 * operación; el mismo tipo, referencia y resultado se avisa una sola vez.
 */
@Service
class AvisoServicio {

    static final String INGRESO = 'INGRESO', PAGO = 'PAGO', DESEMBOLSO = 'DESEMBOLSO', CLAVE = 'CLAVE'
    static final String REALIZADO = 'REALIZADO', RECHAZADO = 'RECHAZADO', POR_CONFIRMAR = 'POR_CONFIRMAR'

    final Bd bd

    AvisoServicio(Bd bd) {
        this.bd = bd
    }

    void registrar(Long idSocio, String tipo, String resultado, String referencia, BigDecimal monto = null) {
        bd.ejecutar('''INSERT INTO int_aviso (id_socio, tipo, resultado, referencia, monto)
                       SELECT :s, :t, :r, :f, :m FROM dual
                        WHERE NOT EXISTS (SELECT 1 FROM int_aviso WHERE tipo = :t AND referencia = :f AND resultado = :r)''',
                [s: idSocio, t: tipo, r: resultado, f: referencia, m: monto])
    }
}
