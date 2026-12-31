package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.integracion.BandejaSalida
import org.springframework.stereotype.Service

import java.time.LocalDate

/**
 * [Objetivo] Integración con Contabilidad (SAD §2, capa de integraciones; CU-5.3 y CU-6.3). Publica por la bandeja de
 * salida, en la misma transacción que el cambio de negocio, los movimientos de desembolso y pago con partida doble y la
 * pérdida esperada por categoría del período.
 *
 * Las partidas llevan un CONCEPTO del proceso de crédito, no una cuenta: el plan de cuentas y las reglas de asiento son
 * de la cooperativa y aún no se entregaron (INT-06). El consumidor contable homologa concepto → cuenta. Es la preparación
 * del contrato, no una integración operativa; sin mensajería habilitada no hace nada.
 */
@Service
class ContabilidadServicio {

    static final String PLAN = 'PENDIENTE_INSTITUCIONAL'
    final Bd bd
    final BandejaSalida bandeja

    ContabilidadServicio(Bd bd, BandejaSalida bandeja) { this.bd = bd; this.bandeja = bandeja }

    /** Total adeudado, a la fecha, de la operación que se nova, refinancia o reestructura; 0 en operaciones originales. */
    BigDecimal saldoOrigen(Long idSolicitud, LocalDate fecha = null) {
        if (!bandeja.habilitada) return 0.0G
        (bd.valor('''SELECT CASE WHEN tipo_operacion <> 'NUEVA' THEN pkg_credito.total_adeudado(id_credito_origen, :fecha) ELSE 0 END
                       FROM tb_solicitud_credito WHERE id_solicitud = :id''', [id: idSolicitud, fecha: fecha]) ?: 0) as BigDecimal
    }

    void desembolso(Long idCredito, String operacion, BigDecimal aprobado, BigDecimal acreditado, BigDecimal saldoOrigen) {
        if (!bandeja.habilitada) return
        BigDecimal desgravamen = (bd.valor('SELECT valor_desgravamen FROM tb_credito WHERE id_credito = :c', [c: idCredito]) ?: 0) as BigDecimal
        publicar('DESEMBOLSO', operacion, idCredito, partidasDesembolso(aprobado, acreditado, desgravamen, saldoOrigen))
    }

    void pago(Long idPago) {
        if (!bandeja.habilitada) return
        Map p = bd.uno('SELECT * FROM tb_pago WHERE id_pago = :p', [p: idPago])
        publicar('PAGO', "PAGO-${idPago}".toString(), p.idCredito as Long, partidasPago(p.canal as String, p.monto as BigDecimal,
                p.aplicadoCapital as BigDecimal, p.aplicadoInteres as BigDecimal, p.aplicadoMora as BigDecimal))
    }

    /** Saldo de pérdida esperada requerido por categoría: el consumidor registra la variación contra su propio saldo. */
    void provision(String periodo, List<Map> categorias) {
        if (!bandeja.habilitada) return
        bandeja.registrar('ProvisionCalculada', "PROV-${periodo}".toString(), [
            periodo: periodo, fecha: LocalDate.now().toString(), moneda: 'USD', planCuentas: PLAN,
            categorias: categorias.collect {
                [categoria: it.categoria as String, creditos: it.creditos, exposicion: it.ead, perdidaEsperada: it.perdidaEsperada]
            },
            total: (categorias.sum { it.perdidaEsperada ?: 0 } ?: 0) as BigDecimal])
    }

    private void publicar(String movimiento, String referencia, Long idCredito, List<Map> partidas) {
        bandeja.registrar('MovimientoContable', referencia, [movimiento: movimiento, referencia: referencia, idCredito: idCredito,
                fecha: LocalDate.now().toString(), moneda: 'USD', planCuentas: PLAN, partidas: partidas])
    }

    /** Cartera = acreditado al socio + desgravamen + operación de origen cancelada + otros débitos por liquidar. */
    static List<Map> partidasDesembolso(BigDecimal aprobado, BigDecimal acreditado, BigDecimal desgravamen, BigDecimal saldoOrigen) {
        cuadrar([debe('CARTERA_DE_CREDITO', aprobado), haber('DEPOSITO_DEL_SOCIO', acreditado), haber('DESGRAVAMEN_POR_PAGAR', desgravamen),
                 haber('OPERACION_DE_ORIGEN', saldoOrigen), haber('OTROS_DEBITOS', aprobado - acreditado - desgravamen - saldoOrigen)])
    }

    static List<Map> partidasPago(String canal, BigDecimal monto, BigDecimal capital, BigDecimal interes, BigDecimal mora) {
        cuadrar([debe(canal == 'MOVIL' ? 'DEPOSITO_DEL_SOCIO' : 'CAJA', monto), haber('CARTERA_DE_CREDITO', capital),
                 haber('INTERES', interes), haber('INTERES_DE_MORA', mora)])
    }

    private static Map debe(String concepto, BigDecimal valor) { [concepto: concepto, naturaleza: 'DEBE', valor: valor] }

    private static Map haber(String concepto, BigDecimal valor) { [concepto: concepto, naturaleza: 'HABER', valor: valor] }

    /** Partida doble: sin importes negativos y con DEBE = HABER; las partidas en cero se omiten. */
    private static List<Map> cuadrar(List<Map> partidas) {
        if (partidas.any { (it.valor as BigDecimal) < 0.0G }) throw new IllegalStateException("Movimiento contable con un importe negativo: ${partidas}")
        def suma = { String n -> (partidas.findAll { it.naturaleza == n }*.valor.sum() ?: 0.0G) as BigDecimal }
        if (suma('DEBE').compareTo(suma('HABER')) != 0) throw new IllegalStateException("Movimiento contable descuadrado: ${partidas}")
        partidas.findAll { (it.valor as BigDecimal) > 0.0G }
    }
}
