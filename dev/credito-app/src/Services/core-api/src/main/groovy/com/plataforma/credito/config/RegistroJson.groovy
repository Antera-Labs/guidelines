package com.plataforma.credito.config

import ch.qos.logback.classic.spi.ILoggingEvent
import groovy.json.JsonOutput
import org.springframework.boot.logging.structured.StructuredLogFormatter

/** Solo campos operativos. Las plantillas de la aplicación se emiten sin argumentos de negocio. */
class RegistroJson implements StructuredLogFormatter<ILoggingEvent> {
    String format(ILoggingEvent evento) {
        def registro = [fecha: evento.instant.toString(), nivel: evento.level.toString(), logger: evento.loggerName]
        if (evento.loggerName.startsWith('com.plataforma.credito.control.') || evento.loggerName.startsWith('com.plataforma.credito.config.')) registro.evento = evento.message
        ['traceId','spanId','correlationId'].each { clave ->
            String valor = evento.MDCPropertyMap[clave]
            if (valor) registro[clave] = valor
        }
        if (evento.throwableProxy) registro.error = evento.throwableProxy.className
        JsonOutput.toJson(registro) + System.lineSeparator()
    }
}
