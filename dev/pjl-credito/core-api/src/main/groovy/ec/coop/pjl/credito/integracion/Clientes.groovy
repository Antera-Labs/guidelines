package ec.coop.pjl.credito.integracion

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.web.client.HttpClientErrorException
import org.springframework.stereotype.Component

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Core bancario de la cooperativa (API). Fuente de verdad de socios, cuentas y
 * comportamiento interno (CU-2.1). Acredita desembolsos (CU-5.2) y debita pagos.
 */
@Component
class CoreBancarioCliente extends ClienteHttp {

    CoreBancarioCliente(@Value('${pjl.integraciones.core-url}') String url, PoliticaIntegracion politica) {
        super(url, 'el core bancario', politica)
    }

    Map socio(String cedula) { obtenerSegun('core-socio', '/socios/{cedula}', cedula) }

    Map acreditar(String cuenta, BigDecimal monto, String referencia) {
        operarDinero('core-movimiento', "ACR-${referencia}".toString(), '/cuentas/{numero}/acreditaciones', cuenta, monto, referencia)
    }

    Map debitar(String cuenta, BigDecimal monto, String referencia) {
        operarDinero('core-movimiento', "DEB-${referencia}".toString(), '/cuentas/{numero}/debitos', cuenta, monto, referencia)
    }
}

/**
 * Servicios externos: Registro Civil (cédula y datos del solicitante, CU-1.2), listas PLA/FT (UAFE, OFAC, ONU),
 * buró de crédito y central de riesgos SB/SEPS (CU-2.2).
 */
@Component
class ServiciosExternosCliente extends ClienteHttp {

    ServiciosExternosCliente(@Value('${pjl.integraciones.externos-url}') String url, PoliticaIntegracion politica) {
        super(url, 'los servicios externos', politica)
    }

    // Cada servicio tiene su interruptor: la caída de uno no detiene las consultas a los demás
    private final Map<String, Interruptor> porServicio =
            ['registro-civil', 'listas', 'buro', 'central-riesgos'].collectEntries { [it, nuevoInterruptor()] }

    @Override
    Interruptor interruptorDe(String ruta) { porServicio[ruta.substring(ruta.lastIndexOf('/') + 1)] ?: super.interruptorDe(ruta) }

    @Override
    protected Map<String, Interruptor> interruptores() {
        porServicio.collectEntries { servicio, circuito -> ["los servicios externos: ${servicio}".toString(), circuito] }
    }

    Map registroCivil(String cedula) { obtenerSegun('registro-civil', '/{cedula}/registro-civil', cedula) }

    Map listasRestrictivas(String cedula) { obtenerSegun('listas-plaft', '/{cedula}/listas', cedula) }

    Map buro(String cedula) { obtenerAuditado('buro', 'CONSULTA_BURO_AVAL', '/{cedula}/buro', cedula) }

    Map centralRiesgos(String cedula) { obtenerAuditado('central-riesgos', 'CONSULTA_CENTRAL_RIESGOS', '/{cedula}/central-riesgos', cedula) }
}

/**
 * Nube privada de la cooperativa: información no transaccional (productos, tarifario
 * publicado, agencias, avisos) y repositorio del expediente digital (CU-1.3).
 * La información se cachea 5 minutos; las transacciones nunca pasan por aquí.
 */
@Component
class NubePrivadaCliente extends ClienteHttp {

    private static final Duration TTL = Duration.ofMinutes(5)
    private final Map<String, List> cache = new ConcurrentHashMap<>()

    NubePrivadaCliente(@Value('${pjl.integraciones.nube-url}') String url, PoliticaIntegracion politica) {
        super(url, 'la nube privada', politica)
    }

    Map informacion(String recurso) {
        def guardado = cache[recurso]
        if (guardado && Instant.now().isBefore((Instant) guardado[0])) return (Map) guardado[1]
        Map datos = obtener('/informacion/{recurso}', recurso)
        if (datos != null) cache[recurso] = [Instant.now().plus(TTL), datos]
        datos
    }

    /** Guarda el archivo en el expediente digital y devuelve su URI. */
    String guardarDocumento(String cedula, Long idSolicitud, String nombre, byte[] contenido, String mime) {
        Map r = llamar {
            http.put().uri('/expediente/{cedula}/{sol}/{nombre}', cedula, idSolicitud, nombre)
                    .contentType(MediaType.parseMediaType(mime ?: 'application/octet-stream'))
                    .body(contenido).retrieve().body(Map)
        }
        r.uri as String
    }

    /** Lee un archivo del expediente digital a partir de su URI; null si la nube no lo tiene. */
    Map leerDocumento(String uri) {
        def m = (uri ?: '') =~ /^nube-privada:\/\/expediente\/(\d{10,13})\/(\d+)\/([\w\-][\w.\-]{0,119})$/
        if (!m.matches()) return null
        String cedula = m.group(1), sol = m.group(2), nombre = m.group(3)
        llamar {
            conReintentos('/expediente') {
                try {
                    def r = http.get().uri('/expediente/{cedula}/{sol}/{nombre}', cedula, sol, nombre)
                            .accept(MediaType.ALL).retrieve().toEntity(byte[].class)
                    [contenido: r.body, mime: r.headers.contentType?.toString()]
                } catch (HttpClientErrorException.NotFound ignored) {
                    null
                }
            }
        }
    }
}
