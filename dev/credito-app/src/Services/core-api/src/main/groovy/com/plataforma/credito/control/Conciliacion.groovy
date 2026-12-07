package com.plataforma.credito.control

import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Conciliación con el core bancario (T01, T02). Resuelve lo que quedó sin confirmar:
 *  - desembolsos en DESEMBOLSANDO: registra el crédito si el core acreditó, o devuelve la solicitud a APROBADA;
 *  - intentos de pago PENDIENTE, DEBITADO o REVERSO_PENDIENTE: registra el pago o devuelve el débito.
 * Con varias instancias es seguro: cada transición bloquea la fila y el core es idempotente por referencia.
 */
@Slf4j
@Component
class Conciliacion {

    final SolicitudServicio solicitudes
    final CarteraServicio cartera
    final int minutos

    Conciliacion(SolicitudServicio solicitudes, CarteraServicio cartera, @Value('${credito.conciliacion.minutos:2}') int minutos) {
        this.solicitudes = solicitudes; this.cartera = cartera; this.minutos = minutos
    }

    @Scheduled(initialDelayString = '${credito.conciliacion.cada-ms:300000}', fixedDelayString = '${credito.conciliacion.cada-ms:300000}')
    void conciliar() {
        try {
            solicitudes.conciliarDesembolsos(minutos)
        } catch (Exception e) {
            log.error('Conciliación de desembolsos interrumpida', e)
        }
        try {
            cartera.conciliarPagos(minutos)
        } catch (Exception e) {
            log.error('Conciliación de pagos interrumpida', e)
        }
    }
}
