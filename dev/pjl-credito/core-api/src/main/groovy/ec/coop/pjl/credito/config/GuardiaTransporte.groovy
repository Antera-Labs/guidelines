package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.Entorno
import groovy.transform.CompileStatic
import org.springframework.core.env.Environment
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.stereotype.Component

/**
 * En producción nada sale en claro: core-api no arranca con un sistema externo o el colector de trazas por http ni con Oracle sin TCPS (salvo la propia
 * máquina), y el correo exige STARTTLS y comprueba el nombre del servidor. scoring-ml es interno del clúster y admite http solo
 * con el secreto compartido.
 */
@Component
@CompileStatic
class GuardiaTransporte {

    static final Map<String, String> SISTEMAS = [
        'pjl.integraciones.core-url'    : 'PJL_CORE_URL',
        'pjl.integraciones.externos-url': 'PJL_EXTERNOS_URL',
        'pjl.integraciones.nube-url'    : 'PJL_NUBE_URL',
        'pjl.mensajeria.url'            : 'PJL_MENSAJERIA_URL',
        // Los enlaces de recuperación y desbloqueo que se envían por correo
        'pjl.recuperacion.web-url'      : 'PJL_WEB_URL',
        'pjl.recuperacion.app-url'      : 'PJL_APP_URL',
    ]

    GuardiaTransporte(Entorno entorno, Environment env, List<JavaMailSender> correos) {
        if (!entorno.produccion) return
        List<String> fallos = []
        SISTEMAS.each { String propiedad, String variable ->
            String url = env.getProperty(propiedad)
            if (url && !cifrada(url)) fallos << "${variable} debe usar https".toString()
        }
        String base = env.getProperty('spring.datasource.url')
        if (base && !baseCifrada(base)) fallos << 'PJL_DB_URL debe conectar con Oracle por TCPS'
        if (env.getProperty('pjl.integraciones.scoring-ml-url') && !env.getProperty('pjl.integraciones.scoring-ml-secreto')?.trim()) {
            fallos << 'PJL_SCORING_ML_SECRETO es obligatorio con PJL_SCORING_ML_URL'
        }
        // Las trazas llevan rutas y tiempos de cada operación
        String trazas = env.getProperty('management.opentelemetry.tracing.export.otlp.endpoint')
        if (env.getProperty('management.tracing.export.enabled', Boolean, false) && trazas && !cifrada(trazas)) fallos << 'PJL_OTLP_ENDPOINT debe usar https'
        // El mensaje nombra la variable y no su valor: una URL puede llevar credenciales
        if (fallos) throw new IllegalStateException("core-api no arranca en producción: ${fallos.join('; ')}.".toString())
        correos.findAll { it instanceof JavaMailSenderImpl }.each { JavaMailSender correo ->
            Properties p = ((JavaMailSenderImpl) correo).javaMailProperties
            ['mail.smtp.starttls.enable', 'mail.smtp.starttls.required', 'mail.smtp.ssl.checkserveridentity', 'mail.smtps.ssl.checkserveridentity'].each { p.put(it, 'true') }
        }
    }

    static boolean cifrada(String url) {
        try {
            URI u = new URI(url.trim())
            u.scheme?.toLowerCase() == 'https' || (u.scheme?.toLowerCase() == 'http' && propiaMaquina(u.host))
        } catch (URISyntaxException ignored) {
            false
        }
    }

    /** TCPS hacia todos los destinos y comprobando el nombre del servidor, o una base en la propia máquina. Un alias de tnsnames no se puede comprobar y se rechaza. */
    static boolean baseCifrada(String url) {
        String destino = url.replaceAll(/\s/, '')
        destino = destino.substring(destino.lastIndexOf('@') + 1)
        if (destino =~ /(?i)ssl_server_dn_match=(false|no|off)/) return false
        if (destino.startsWith('(')) {
            List<String> protocolos = valores(destino, 'protocol'), hosts = valores(destino, 'host')
            return (protocolos && protocolos.every { it ==~ /(?i)tcps/ }) || (hosts && hosts.every { propiaMaquina(it) })
        }
        if (destino ==~ /(?i)tcps:.*/) return !(destino =~ /(?i)[,;]tcp:/)
        String resto = destino.replaceFirst(/(?i)^tcp:/, '').replaceFirst(/^\/\//, '')
        propiaMaquina(resto.startsWith('[') ? resto.substring(0, resto.indexOf(']') + 1) : resto.split('[:/?]')[0])
    }

    private static List<String> valores(String descriptor, String clave) {
        List<String> r = []
        def m = descriptor =~ ('(?i)\\(' + clave + '=([^)]*)\\)')
        while (m.find()) r << m.group(1)
        r
    }

    static boolean propiaMaquina(String host) {
        host != null && (host.toLowerCase() in ['localhost', '::1', '[::1]'] || host ==~ /127(\.\d{1,3}){3}/)
    }
}
