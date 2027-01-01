package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component

import java.nio.charset.StandardCharsets

/** Revisión de los archivos que se cargan al expediente. */
interface Antivirus {
    /** Nombre de la amenaza, o null si el archivo está limpio. Si no se pudo revisar, 503: nunca se da por limpio. */
    String amenaza(byte[] contenido)
}

/**
 * ClamAV por su protocolo INSTREAM. Sin PJL_ANTIVIRUS_HOST queda apagado y se anota al arrancar. El protocolo no cifra: solo se
 * admite la propia máquina (127.0.0.1; en Kubernetes, un contenedor del mismo pod), para que el documento no salga a la red.
 */
@Slf4j
@Component
@CompileStatic
class ClamAv implements Antivirus {

    private static final int BLOQUE = 64 * 1024, MAXIMO_RESPUESTA = 1024

    final String host
    final int puerto, tiempoMs
    private final InetAddress direccion      // la comprobada al arrancar: no se vuelve a resolver el nombre

    /** En producción los documentos no entran sin revisar, salvo renuncia explícita (pjl.antivirus.opcional). */
    @Autowired
    ClamAv(@Value('${pjl.antivirus.host:}') String host, @Value('${pjl.antivirus.puerto:3310}') int puerto,
           @Value('${pjl.antivirus.tiempo-ms:5000}') int tiempoMs, Entorno entorno,
           @Value('${pjl.antivirus.opcional:false}') boolean opcional) {
        this(host, puerto, tiempoMs)
        if (this.host || !entorno.produccion) return
        if (!opcional) {
            throw new IllegalStateException('Falta PJL_ANTIVIRUS_HOST: en producción core-api no arranca sin antivirus. Para aceptar ese riesgo, PJL_ANTIVIRUS_OPCIONAL=true.')
        }
        log.warn('Antivirus opcional en producción: los documentos se guardan sin revisar.')
    }

    ClamAv(String host, int puerto, int tiempoMs) {
        this.host = host?.trim(); this.puerto = puerto; this.tiempoMs = tiempoMs
        this.direccion = this.host ? InetAddress.getByName(this.host) : null
        if (direccion != null && !direccion.loopbackAddress) {
            throw new IllegalStateException('PJL_ANTIVIRUS_HOST debe ser la propia máquina (127.0.0.1): el protocolo del antivirus no cifra los documentos.')
        }
        if (!this.host) log.warn('Antivirus apagado: los documentos se guardan sin revisar (falta PJL_ANTIVIRUS_HOST).')
    }

    @Override
    String amenaza(byte[] contenido) {
        if (!host) return null
        String respuesta
        try {
            respuesta = consultar(contenido)
        } catch (IOException e) {
            log.error('El antivirus no respondió', e)
            throw noDisponible()
        }
        if (respuesta == 'stream: OK') return null
        if (respuesta.startsWith('stream: ') && respuesta.endsWith(' FOUND')) {
            return respuesta.substring('stream: '.length(), respuesta.length() - ' FOUND'.length()).replaceAll(/[^\w.\-]/, '_')
        }
        log.error('El antivirus no terminó la revisión: contestó un error o nada')
        throw noDisponible()
    }

    private String consultar(byte[] contenido) {
        Socket s = new Socket()
        try {
            s.connect(new InetSocketAddress(direccion, puerto), tiempoMs)
            s.soTimeout = tiempoMs
            def salida = new DataOutputStream(new BufferedOutputStream(s.outputStream))
            salida.write('zINSTREAM\0'.getBytes(StandardCharsets.US_ASCII))
            for (int i = 0; i < contenido.length; i += BLOQUE) {
                int n = Math.min(BLOQUE, contenido.length - i)
                salida.writeInt(n)
                salida.write(contenido, i, n)
            }
            salida.writeInt(0)
            salida.flush()
            new String(s.inputStream.readNBytes(MAXIMO_RESPUESTA), StandardCharsets.US_ASCII).replace('\0', '').trim()
        } finally {
            s.close()
        }
    }

    private static ErrorNegocio noDisponible() {
        new ErrorNegocio(HttpStatus.SERVICE_UNAVAILABLE, 'ANTIVIRUS_NO_DISPONIBLE', 'No pudimos revisar el archivo. Intenta de nuevo en unos minutos.')
    }
}
