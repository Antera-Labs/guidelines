package ec.coop.pjl.credito.config

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.Appender
import ch.qos.logback.core.OutputStreamAppender
import ch.qos.logback.core.encoder.Encoder
import ch.qos.logback.core.encoder.EncoderBase
import ch.qos.logback.core.spi.AppenderAttachable
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import groovy.transform.CompileStatic
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent
import org.springframework.boot.context.logging.LoggingApplicationListener
import org.springframework.context.ApplicationListener
import org.springframework.core.Ordered
import org.springframework.stereotype.Component

import java.nio.charset.StandardCharsets
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Último paso antes de escribir un log, sea la consola o el archivo JSON: quita cédulas, RUC y los valores que repiten los
 * mensajes de error (claves únicas de Oracle, datos que no se pudieron convertir, cuerpos de respuesta), también en las trazas y
 * en lo que registran Spring y Tomcat. Un nombre no se reconoce por su forma: ningún mensaje propio debe llevarlo.
 */
@Component
@CompileStatic
class EnmascaradorLogs {

    /** Los identificadores de traza son hexadecimales largos, con alguna letra: se dejan como están. Un número largo es una cuenta o tarjeta. */
    private static final Pattern IDENTIFICACION = ~/((?=\d*[a-fA-F])[0-9a-fA-F]{16,})|(?<!\d)(\d{16,}|\d{13}|\d{10})(?!\d)/
    private static final List<List> VALORES = [
        [~/\b([A-Z][A-Z0-9_$#]+):'(?:[^'\r\n]|'(?![),]))*'(?=[),])/, '$1:\'***\''],
        [~/(from String |For input string: |Unrecognized token |String value |Text )(\\?["'])[^\r\n]*?\2/, '$1$2***$2'],
        [~/(Cannot cast object ')[^\r\n]*?(' with class)/, '$1***$2'],
        [~/values: \[[^\]\r\n]*\]/, 'values: [***]'],
        [~/(: \\?")[\{\[][^\r\n]*?[\}\]](\\?")/, '$1***$2'],
    ]

    static String limpiar(String texto) {
        if (texto == null) return null
        String limpio = texto
        VALORES.each { List regla -> limpio = ((Pattern) regla[0]).matcher(limpio).replaceAll((String) regla[1]) }
        Matcher m = IDENTIFICACION.matcher(limpio)
        StringBuilder r = new StringBuilder()
        while (m.find()) {
            m.appendReplacement(r, Matcher.quoteReplacement(m.group(1) ?: AuditoriaIntegracion.enmascarar(m.group(2))))
        }
        m.appendTail(r)
        r.toString()
    }

    EnmascaradorLogs() { instalar() }

    static void instalar() {
        Object contexto = LoggerFactory.ILoggerFactory
        if (!(contexto instanceof LoggerContext)) return
        ((LoggerContext) contexto).loggerList.each { logger ->
            logger.iteratorForAppenders().each { Appender<ILoggingEvent> a -> proteger(a) }
        }
    }

    /** Desde que existe el registro, antes del primer mensaje del arranque (META-INF/spring.factories). */
    static class DesdeElArranque implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {
        final int order = LoggingApplicationListener.DEFAULT_ORDER + 1

        @Override
        void onApplicationEvent(ApplicationEnvironmentPreparedEvent evento) { instalar() }
    }

    static void proteger(Appender<ILoggingEvent> appender) {
        // Un appender que reparte a otros (asíncrono, por ejemplo) no escribe: se protege a los que contiene
        if (appender instanceof AppenderAttachable) {
            ((AppenderAttachable<ILoggingEvent>) appender).iteratorForAppenders().each { Appender<ILoggingEvent> a -> proteger(a) }
        }
        if (!(appender instanceof OutputStreamAppender)) return
        OutputStreamAppender<ILoggingEvent> salida = (OutputStreamAppender<ILoggingEvent>) appender
        if (salida.encoder instanceof SinDatos) return
        SinDatos envuelto = new SinDatos(salida.encoder)
        envuelto.context = salida.context
        envuelto.start()
        salida.encoder = envuelto
    }

    /** Codifica como el original y limpia el resultado. ISO-8859-1 conserva cada byte que no se reemplaza. */
    static class SinDatos extends EncoderBase<ILoggingEvent> {
        private final Encoder<ILoggingEvent> original

        SinDatos(Encoder<ILoggingEvent> original) { this.original = original }

        @Override
        byte[] headerBytes() { original.headerBytes() }

        @Override
        byte[] encode(ILoggingEvent evento) {
            limpiar(new String(original.encode(evento), StandardCharsets.ISO_8859_1)).getBytes(StandardCharsets.ISO_8859_1)
        }

        @Override
        byte[] footerBytes() { original.footerBytes() }
    }
}
