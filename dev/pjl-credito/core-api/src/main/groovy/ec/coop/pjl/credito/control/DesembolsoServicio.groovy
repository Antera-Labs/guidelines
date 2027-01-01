package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * CU-5.3 · Desembolso en tres pasos (ver {@link OperacionCoreServicio}): la solicitud pasa a ACREDITANDO con su operación
 * confirmada en Oracle, el core acredita y recién entonces PKG_CREDITO crea el crédito. Mientras esté en ACREDITANDO,
 * repetir el desembolso retoma la misma acreditación: misma clave, cuenta y monto.
 */
@Slf4j
@Service
class DesembolsoServicio {

    final Bd bd
    final SolicitudRepositorio repo
    final SocioRepositorio socios
    final EvaluacionServicio evaluaciones
    final CoreBancarioCliente core
    final OperacionCoreServicio operaciones
    @Autowired(required = false) BandejaSalida bandeja
    @Autowired(required = false) ContabilidadServicio contabilidad
    @Autowired(required = false) AvisoServicio avisos

    DesembolsoServicio(Bd bd, SolicitudRepositorio repo, SocioRepositorio socios, EvaluacionServicio evaluaciones,
                       CoreBancarioCliente core, OperacionCoreServicio operaciones) {
        this.bd = bd; this.repo = repo; this.socios = socios; this.evaluaciones = evaluaciones
        this.core = core; this.operaciones = operaciones
    }

    /**
     * Sin @Transactional: mientras responde el core no se retiene ninguna conexión a Oracle.
     * @param comprobar recibe la solicitud ya bloqueada y lanza el error que impide acreditar; no se llama si ya se pidió al core
     */
    Map desembolsar(Long id, Closure comprobar) {
        Map s = bd.uno('SELECT id_socio, estado FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])
        if (!s) throw ErrorNegocio.noEncontrado('La solicitud')
        exigirDesembolsable(s)
        String cuenta = s.estado == 'APROBADA' ? cuentaAhorros(s.idSocio as Long) : null
        Map paso = operaciones.enTransaccion { preparar(id, s.idSocio as Long, cuenta, comprobar) }
        Map r = paso.registrado ?: acreditarYRegistrar(id, s.idSocio as Long, paso)
        avisar(s.idSocio as Long, AvisoServicio.REALIZADO, "SOL-${id}".toString(), r.montoAcreditado as BigDecimal)
        evaluaciones.indicadores?.desembolso(id)
        r + [solicitud: repo.cabecera(id)]
    }

    private static void exigirDesembolsable(Map s) {
        if (s.estado == 'SUSPENDIDA') throw ErrorNegocio.suspendida()
        if (s.estado == 'DESEMBOLSADA') throw ErrorNegocio.conflicto('La solicitud ya fue desembolsada.')
        if (!(s.estado in ['APROBADA', 'ACREDITANDO'])) throw ErrorNegocio.conflicto('Solo se desembolsan solicitudes aprobadas.')
    }

    private String cuentaAhorros(Long idSocio) {
        Map ficha = core.socio(socios.porId(idSocio).cedula as String)
        String cuenta = ((ficha?.cuentas ?: []) as List<Map>).find { it.tipo == 'AHORRO_VISTA' && it.estado == 'ACTIVA' }?.numero
        if (!cuenta) throw ErrorNegocio.regla('El socio no tiene una cuenta de ahorros activa en el core para acreditar el crédito.')
        cuenta
    }

    /** Paso 1. Devuelve el intento por pedir al core o, si no hay nada que acreditar, el crédito ya registrado. */
    protected Map preparar(Long id, Long idSocio, String cuenta, Closure comprobar) {
        socios.bloquear(idSocio)                    // antes que la solicitud, como en la evaluación y la aceptación
        Map s = repo.bloquear(id)
        exigirDesembolsable(s)
        String clave = "ACR-SOL-${id}"
        if (s.estado == 'ACREDITANDO') return operaciones.retomar(operaciones.porClave(clave))
        if (!cuenta) throw ErrorNegocio.conflicto('El estado de la solicitud cambió. Actualiza la página e intenta de nuevo.')
        comprobar(s)
        // Desgravamen (parámetro versionado): en producción sin tasa OFICIAL vigente no se desembolsa (10 §A, A-02)
        if (evaluaciones.entorno.produccion &&
                evaluaciones.parametros.faltantesOficiales(s.idProducto as Long, false, true).contains(ParametroServicio.DESGRAVAMEN)) {
            throw ErrorNegocio.regla('Desembolso bloqueado: no hay una tasa de desgravamen OFICIAL vigente para el producto (parámetro institucional pendiente).')
        }
        LocalDateTime ahora = operaciones.ahora()
        def r = bd.llamarNombrado('pkg_credito.calcular_neto',
                [p_id_solicitud: id, p_fecha: ahora.toLocalDate(), p_admite_sintetico: evaluaciones.entorno.admiteSintetico()] as Map<String, Object>,
                [o_neto: Bd.NUMERO, o_tasa_desgravamen: Bd.NUMERO])
        BigDecimal neto = r[0] as BigDecimal
        // 0 es válido: novación que solo cancela la operación de origen; no hay nada que pedirle al core
        if (neto == 0.0G) return [registrado: registrar(id, cuenta, 0.0G, ahora.toLocalDate(), null)]
        // La tasa queda con la operación: si cambia antes de registrar, el neto acreditado sigue siendo el correcto
        Map intento = operaciones.abrir(clave, OperacionCoreServicio.ACREDITACION, [id_solicitud: id, tasa_desgravamen: r[1]], cuenta, neto, ahora)
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'ACREDITANDO' WHERE id_solicitud = :id", [id: id])
        intento
    }

    /** Pasos 2 y 3. */
    private Map acreditarYRegistrar(Long id, Long idSocio, Map intento) {
        String cuenta = intento.cuenta
        BigDecimal monto = intento.monto as BigDecimal
        String comprobante
        boolean rechazada = false
        try {
            comprobante = operaciones.pedir(intento, { core.acreditar(cuenta, monto, "SOL-${id}".toString()) }) {
                rechazada = true
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'APROBADA' WHERE id_solicitud = :id AND estado = 'ACREDITANDO'", [id: id])
            }
        } catch (ErrorNegocio e) {
            if (rechazada) avisar(idSocio, AvisoServicio.RECHAZADO, "SOL-${id}-${intento.intento}".toString(), monto)
            throw e
        }
        try {
            operaciones.enTransaccion {
                if (repo.bloquear(id).estado != 'ACREDITANDO') throw ErrorNegocio.conflicto('Otra petición ya terminó este desembolso.')
                Map r = registrar(id, cuenta, monto, SolicitudServicio.fechaLocal(intento.creada), comprobante)
                operaciones.confirmar(intento, comprobante)
                r
            }
        } catch (Exception e) {
            throw operaciones.pendienteDeRegistro(intento,
                    'El core ya acreditó el dinero, pero falta registrar el crédito. Reintenta el desembolso: no se acredita otra vez.', e)
        }
    }

    /** Aviso al socio después de resuelto el dinero: si falla, solo se registra en el log. */
    private void avisar(Long idSocio, String resultado, String referencia, BigDecimal monto) {
        try {
            avisos?.registrar(idSocio, AvisoServicio.DESEMBOLSO, resultado, referencia, monto != null && monto > 0.0G ? monto : null)
        } catch (Exception e) {
            log.warn('No se pudo registrar el aviso del desembolso {}', referencia, e)
        }
    }

    /**
     * PKG_CREDITO crea el crédito, debita el desgravamen y cancela la operación de origen en novaciones. El neto se recalcula
     * a la fecha en que se pidió y debe coincidir con lo acreditado. Eventos, contabilidad y auditoría van en la misma transacción.
     */
    private Map registrar(Long id, String cuenta, BigDecimal acreditado, LocalDate fechaNeto, String comprobante) {
        BigDecimal saldoOrigen = contabilidad?.saldoOrigen(id, fechaNeto) ?: 0.0G      // antes de que se cancele la operación de origen
        def r = bd.llamarNombrado('pkg_credito.desembolsar',
                [p_id_solicitud: id, p_cuenta: cuenta, p_actor: UsuarioActual.nombre(), p_admite_sintetico: evaluaciones.entorno.admiteSintetico(),
                 p_neto_operacion: acreditado, p_fecha_neto: fechaNeto] as Map<String, Object>,
                [o_id_credito: Bd.NUMERO])
        Long idCredito = (r[0] as Number).longValue()
        String operacion = 'OP-' + idCredito.toString().padLeft(8, '0')
        bandeja?.registrar('CreditoDesembolsado', id, [idSolicitud: id, idCredito: idCredito, numeroOperacion: operacion,
                                                       montoAcreditado: acreditado, tipoOperacion: repo.cabecera(id).tipoOperacion ?: 'NUEVA'])
        contabilidad?.desembolso(idCredito, operacion, repo.condicion(id).montoAprobado as BigDecimal, acreditado, saldoOrigen)
        bd.auditar(UsuarioActual.usuario(), 'DESEMBOLSO', 'CREDITO', idCredito,
                comprobante ? "Comprobante ${comprobante}" : 'Sin acreditación: el neto es cero', UsuarioActual.ip())
        [idCredito: idCredito, numeroOperacion: operacion, comprobante: comprobante, montoAcreditado: acreditado]
    }
}
