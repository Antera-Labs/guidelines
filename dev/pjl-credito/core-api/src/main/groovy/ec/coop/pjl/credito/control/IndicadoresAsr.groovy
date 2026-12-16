package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.DistributionSummary
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component

/**
 * Métricas para medir los ASR del SAD §3 durante la operación (no los declara cumplidos):
 *
 *  - ASR-04 dictamen automático del 80 % de las solicitudes viables:
 *      pjl_dictamenes_total{instancia, dictamen, viable}. «Viable» = supera los filtros de política del motor.
 *      Automático = la matriz decide (APROBADO o RECHAZADO); SUJETO_VERIFICACION va al comité (manual).
 *      Proporción = Σ viable="si", dictamen≠SUJETO_VERIFICACION / Σ viable="si" (regla pjl:asr04 en Prometheus).
 *  - ASR-03 reducción del 40 % del tiempo de colocación: pjl_colocacion_horas (solicitud → desembolso).
 *      La meta es 0,6 × línea base; la línea base (proceso anterior) la entrega la cooperativa (17 §ASR).
 *  - ASR-02 disponibilidad 99,9 %: http_server_requests_seconds (Spring) y las sondas; reglas pjl:asr02_*.
 *  - ASR-01 inferencia < 300 ms: pjl_inferencia_ms en scoring-ml.
 * Desde Oracle también se puede reconstruir la serie histórica: iac/observabilidad/asr.sql.
 */
@Slf4j
@Component
class IndicadoresAsr {

    final MeterRegistry registro
    final Bd bd
    final DistributionSummary colocacion

    IndicadoresAsr(MeterRegistry registro, Bd bd) {
        this.registro = registro
        this.bd = bd
        this.colocacion = DistributionSummary.builder('pjl_colocacion_horas')
                .description('Horas desde el registro de la solicitud hasta el desembolso (ASR-03)')
                .baseUnit('horas').publishPercentiles(0.5d, 0.9d).publishPercentileHistogram()
                .serviceLevelObjectives(24d, 48d, 72d, 120d, 168d).register(registro)
    }

    void dictamen(String dictamen, String instancia, boolean viable) {
        Counter.builder('pjl_dictamenes_total').description('Dictámenes emitidos (ASR-04)')
                .tag('instancia', instancia).tag('dictamen', dictamen ?: 'DESCONOCIDO').tag('viable', viable ? 'si' : 'no')
                .register(registro).increment()
    }

    /** Registra las horas de colocación de la solicitud desembolsada. */
    void desembolso(Long idSolicitud) {
        try {
            Number horas = bd.valor('''SELECT (CAST(LOCALTIMESTAMP AS DATE) - CAST(fecha_solicitud AS DATE)) * 24
                                         FROM tb_solicitud_credito WHERE id_solicitud = :id''', [id: idSolicitud]) as Number
            if (horas != null) colocacion.record(horas.doubleValue())
        } catch (Exception e) {
            log.warn('No se pudo medir la colocación de la solicitud {}: {}', idSolicitud, e.message)
        }
    }
}
