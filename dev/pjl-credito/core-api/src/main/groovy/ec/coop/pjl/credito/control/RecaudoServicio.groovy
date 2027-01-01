package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service

/**
 * Dinero que el gestor de cobranza recibe en el campo (COB_RECAUDO): él lo propone con su comprobante y el crédito no cambia
 * hasta que otra persona, de Operaciones, lo confirma. Solo entonces se registra el pago.
 */
@Service
class RecaudoServicio {

    static final List<String> ESTADOS = ['PROPUESTO', 'CONFIRMADO', 'RECHAZADO']

    final Bd bd
    final CarteraRepositorio repo
    final CarteraServicio cartera
    final OperacionCoreServicio operaciones
    private final SeparacionFunciones separacion

    RecaudoServicio(Bd bd, CarteraRepositorio repo, CarteraServicio cartera, OperacionCoreServicio operaciones) {
        this.bd = bd; this.repo = repo; this.cartera = cartera; this.operaciones = operaciones
        this.separacion = new SeparacionFunciones(bd)
    }

    Map proponer(Long idCredito, BigDecimal monto, String comprobante) {
        repo.credito(idCredito)                       // fuera de su gestión asignada: 404
        Long gestor = cuenta()
        BigDecimal valor = CarteraServicio.montoPositivo(monto)
        String recibo = CarteraServicio.comprobanteValido(comprobante)
        separacion.exigirSinInteresEnCredito(idCredito)
        operaciones.enTransaccion {
            cartera.comprobantesDeUnoEnUno()
            repo.bloquear(idCredito)
            cartera.exigirComprobanteLibre(recibo)
            // Las mismas comprobaciones del pago: crédito vigente y monto que no supera lo adeudado
            bd.llamar('pkg_credito.validar_pago', [idCredito, valor, null])
            Long id
            try {
                id = bd.insertar('cob_recaudo', [id_credito: idCredito, monto: valor, comprobante: recibo, propuesto_por: gestor], 'ID_RECAUDO')
            } catch (DuplicateKeyException ignored) {
                throw CarteraServicio.comprobanteRepetido()
            }
            bd.auditar(UsuarioActual.usuario(), 'PROPONER_RECAUDO', 'CREDITO', idCredito, "Recaudo ${id} por ${valor}".toString(), UsuarioActual.ip())
            leer(id)
        }
    }

    /** Cobranza ve los que propuso; Operaciones y Cartera, todos. */
    List<Map> listar(String estado) {
        if (estado && !(estado in ESTADOS)) throw ErrorNegocio.regla("El estado debe ser uno de: ${ESTADOS.join(', ')}.")
        Long propios = UsuarioActual.rol() == 'COBRANZA' ? cuenta() : null
        bd.lista('''SELECT r.id_recaudo, r.id_credito, r.monto, r.comprobante, r.estado, u.nombre_completo AS propuesto_por, r.fecha, r.motivo
                      FROM cob_recaudo r JOIN tb_usuario u ON u.id_usuario = r.propuesto_por
                     WHERE (:estado IS NULL OR r.estado = :estado) AND (:propios IS NULL OR r.propuesto_por = :propios)
                     ORDER BY r.fecha DESC, r.id_recaudo DESC FETCH FIRST 300 ROWS ONLY''', [estado: estado ?: null, propios: propios])
    }

    Map confirmar(Long id) {
        resolver(id) { Map r ->
            Map pago = cartera.registrarConComprobante(r.idCredito as Long, r.monto as BigDecimal, r.comprobante as String, "REC-${id}".toString(), id)
            [e: 'CONFIRMADO', p: pago.idPago, m: null]
        }
    }

    Map rechazar(Long id, String motivo) {
        String porque = motivo?.trim()
        if (!porque || porque.length() < 10 || porque.length() > 300) throw ErrorNegocio.regla('Escribe el motivo del rechazo (entre 10 y 300 caracteres).')
        resolver(id) { Map r -> [e: 'RECHAZADO', p: null, m: porque] }
    }

    private Map resolver(Long id, Closure<Map> decidir) {
        Long quien = cuenta()
        Long idCredito = bd.uno('SELECT id_credito FROM cob_recaudo WHERE id_recaudo = :id', [id: id])?.idCredito as Long
        if (idCredito == null) throw ErrorNegocio.noEncontrado('El recaudo')
        separacion.exigirSinInteresEnCredito(idCredito)
        operaciones.enTransaccion {
            cartera.comprobantesDeUnoEnUno()
            repo.bloquear(idCredito)                  // el crédito antes que el recaudo, como en los pagos
            Map r = bd.uno('SELECT id_recaudo, id_credito, monto, comprobante, estado, propuesto_por FROM cob_recaudo WHERE id_recaudo = :id FOR UPDATE', [id: id])
            if (r.estado != 'PROPUESTO') throw ErrorNegocio.conflicto("El recaudo ya fue ${(r.estado as String).toLowerCase()}.")
            if ((r.propuestoPor as Long) == quien) throw SeparacionFunciones.mismaPersona('Otra persona debe resolver el recaudo que propusiste.')
            Map resultado = decidir.call(r)
            bd.ejecutar('''UPDATE cob_recaudo SET estado = :e, resuelto_por = :u, fecha_resolucion = LOCALTIMESTAMP, motivo = :m, id_pago = :p
                            WHERE id_recaudo = :id AND estado = 'PROPUESTO' ''', resultado + [u: quien, id: id])
            bd.auditar(UsuarioActual.usuario(), resultado.e == 'CONFIRMADO' ? 'CONFIRMAR_RECAUDO' : 'RECHAZAR_RECAUDO', 'CREDITO', idCredito,
                    "Recaudo ${id}".toString(), UsuarioActual.ip())
            leer(id)
        }
    }

    private Map leer(Long id) {
        bd.uno('''SELECT r.id_recaudo, r.id_credito, r.monto, r.comprobante, r.estado, u.nombre_completo AS propuesto_por, r.fecha, r.motivo
                    FROM cob_recaudo r JOIN tb_usuario u ON u.id_usuario = r.propuesto_por WHERE r.id_recaudo = :id''', [id: id])
    }

    private static Long cuenta() {
        Long id = UsuarioActual.idUsuario()
        if (id == null) throw ErrorNegocio.prohibido('Tu sesión no está enlazada a una cuenta de la cooperativa.')
        id
    }
}
