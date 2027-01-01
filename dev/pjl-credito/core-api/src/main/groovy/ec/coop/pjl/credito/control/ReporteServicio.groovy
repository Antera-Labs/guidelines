package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.time.LocalDate
import java.time.YearMonth

/**
 * CU-6.3: reportes diarios de gestión y pérdida esperada, y backtesting del Nanocrédito. El reporte lo genera
 * PKG_CREDITO al cierre diario desde el programador (SD-06) y aquí solo se consulta: no hay endpoint que lo dispare.
 * El envío por un canal (correo, carpeta institucional) espera la definición de la cooperativa (17 §A).
 */
@Service
class ReporteServicio {

    final Bd bd
    final CatalogoRepositorio catalogo

    ReporteServicio(Bd bd, CatalogoRepositorio catalogo) { this.bd = bd; this.catalogo = catalogo }

    /** Genera (o rehace) el reporte del día de cierre con las provisiones del período indicado. */
    @Transactional
    void generarDiario(LocalDate cierre, YearMonth periodo) {
        bd.llamar('pkg_credito.generar_reporte_diario', [cierre, periodo.toString()])
        bd.auditar(UsuarioActual.usuario(), 'REPORTE_DIARIO', 'CARTERA', cierre, "Gestión y pérdida esperada, período ${periodo}", UsuarioActual.ip())
    }

    /** Días con reporte (los 90 más recientes) con sus totales. */
    List<Map> diarios() {
        bd.lista('''SELECT fecha, periodo, generado,
                           JSON_VALUE(contenido, '$.cartera.creditos' RETURNING NUMBER)        AS creditos,
                           JSON_VALUE(contenido, '$.cartera.saldoEnMora' RETURNING NUMBER)     AS saldo_en_mora,
                           JSON_VALUE(contenido, '$.gestion.ejecutadas' RETURNING NUMBER)      AS gestiones,
                           JSON_VALUE(contenido, '$.gestion.recaudado' RETURNING NUMBER)       AS recaudado,
                           JSON_VALUE(contenido, '$.perdidaEsperada.total' RETURNING NUMBER)   AS perdida_esperada
                      FROM rep_diario ORDER BY fecha DESC FETCH FIRST 90 ROWS ONLY''')
    }

    Map diario(LocalDate fecha) {
        Map r = bd.uno('SELECT fecha, periodo, generado, contenido FROM rep_diario WHERE fecha = :f', [f: fecha])
        if (!r) throw ErrorNegocio.noEncontrado("El reporte del ${fecha}")
        r
    }

    /**
     * Backtesting del Nanocrédito Digital: operaciones maduras (canceladas o con el plazo vencido). Mora real = alguna
     * cuota pagada o pendiente con más de 90 días de atraso (el umbral de mora crítica de PKG_CREDITO, SAD CU-6.2).
     * Las operaciones sin PD determinada no entran: no hay una estimación que contrastar.
     */
    Map backtestingNanocredito() {
        Map producto = catalogo.tarifario().find { MotorNanocredito.esNanocredito(it) }
        if (!producto) throw ErrorNegocio.noEncontrado('El producto Nanocrédito Digital')
        List<Map> ops = bd.lista('''
            SELECT c.monto, c.plazo_meses, c.tasa_nominal / 100 AS tna, e.pd_maestra AS pd,
                   JSON_VALUE(e.detalle, '$.puntaje.total' RETURNING NUMBER) AS puntaje,
                   JSON_VALUE(e.detalle, '$.pricing.lgd' RETURNING NUMBER)   AS lgd,
                   CASE WHEN JSON_VALUE(e.detalle, '$.puntaje.mujerCabezaHogar') = 'true' THEN 'S' ELSE 'N' END AS cabeza_hogar,
                   CASE WHEN EXISTS (SELECT 1 FROM tb_cuota q WHERE q.id_credito = c.id_credito
                                        AND TRUNC(CAST(NVL(q.fecha_pago, (SELECT pkg_credito.hoy FROM dual)) AS DATE)) - q.fecha_vencimiento > 90) THEN 1 ELSE 0 END AS mora
              FROM tb_credito c JOIN tb_evaluacion e ON e.id_solicitud = c.id_solicitud
             WHERE c.id_producto = :p AND (c.estado = 'CANCELADO' OR c.fecha_vencimiento < (SELECT pkg_credito.hoy FROM dual))
               AND JSON_VALUE(e.detalle, '$.puntaje.total' RETURNING NUMBER) IS NOT NULL
               AND e.modelo <> :sinPd''', [p: producto.idProducto, sinPd: MotorNanocredito.MODELO_SIN_PD])
        BacktestingNano.calcular(ops, producto)
    }
}
