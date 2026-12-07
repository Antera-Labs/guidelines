package com.plataforma.credito.config

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.binder.MeterBinder
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

@Component
class MetricasCartera implements MeterBinder {
    final JdbcTemplate jdbc
    final int minutos

    MetricasCartera(JdbcTemplate jdbc, @Value('${credito.alertas.minutos-sin-confirmar:15}') int minutos) {
        this.jdbc = jdbc
        this.minutos = minutos
    }

    void bindTo(MeterRegistry registro) {
        [
            DESEMBOLSANDO: "SELECT COUNT(*) FROM tb_solicitud_credito WHERE estado = 'DESEMBOLSANDO' AND inicio_desembolso",
            REVERSO_PENDIENTE: "SELECT COUNT(*) FROM tb_pago_intento WHERE estado = 'REVERSO_PENDIENTE' AND fecha_actualizacion"
        ].each { estado, consulta ->
            registro.gauge('credito.operaciones.demoradas', [Tag.of('estado', estado)], this,
                { fuente -> fuente.jdbc.queryForObject(consulta + " < LOCALTIMESTAMP - NUMTODSINTERVAL(?, 'MINUTE')", Long, fuente.minutos).doubleValue() })
        }
    }
}
