package com.plataforma.credito.integracion

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.web.client.HttpClientErrorException
import org.springframework.stereotype.Component

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Core bancario de la institución (API). Fuente de verdad de socios, cuentas y
 * comportamiento interno (CU-2.1). Acredita desembolsos (CU-5.2) y debita pagos.
 *
 * Contrato de idempotencia (requisito del core): la referencia identifica la operación.
 * Repetir una acreditación o un débito con la misma referencia devuelve la operación
 * original sin mover dinero otra vez, y GET /operaciones/{referencia} dice si existe.
 */
@Component
class CoreBancarioCliente extends ClienteHttp {

    CoreBancarioCliente(@Value('${credito.integraciones.core-url}') String url,
                       @Value('${credito.integraciones.core-conexion-ms}') int conexion,
                       @Value('${credito.integraciones.core-lectura-ms}') int lectura) {
        super(url, 'el core bancario', conexion, lectura)
    }

    Map socio(String cedula) { obtener('/socios/{cedula}', cedula) }

    Map acreditar(String cuenta, BigDecimal monto, String referencia) {
        enviar('/cuentas/{numero}/acreditaciones', [monto: monto, referencia: referencia], cuenta)
    }

    Map debitar(String cuenta, BigDecimal monto, String referencia) {
        enviar('/cuentas/{numero}/debitos', [monto: monto, referencia: referencia], cuenta)
    }

    /** Operación registrada con esa referencia; null si el core no la tiene (conciliación). */
    Map operacion(String referencia) { obtener('/operaciones/{referencia}', referencia) }
}

/**
 * Servicios externos: Registro Civil y biometría (CU-1.2), listas PLA/FT (UAFE, OFAC, ONU),
 * buró de crédito y central de riesgos SB/SEPS (CU-2.2).
 */
@Component
class ServiciosExternosCliente extends ClienteHttp {

    ServiciosExternosCliente(@Value('${credito.integraciones.externos-url}') String url,
                            @Value('${credito.integraciones.externos-conexion-ms}') int conexion,
                            @Value('${credito.integraciones.externos-lectura-ms}') int lectura) {
        super(url, 'los servicios externos', conexion, lectura)
    }

    Map registroCivil(String cedula) { obtener('/{cedula}/registro-civil', cedula) }

    Map biometria(String cedula) { obtener('/{cedula}/biometria', cedula) }

    Map listasRestrictivas(String cedula) { obtener('/{cedula}/listas', cedula) }

    Map buro(String cedula) { obtener('/{cedula}/buro', cedula) }

    Map centralRiesgos(String cedula) { obtener('/{cedula}/central-riesgos', cedula) }
}

/**
 * Nube privada de la institución: información no transaccional (productos, tarifario
 * publicado, agencias, avisos) y repositorio del expediente digital (CU-1.3).
 * La información se cachea 5 minutos; las transacciones nunca pasan por aquí.
 */
@Component
class NubePrivadaCliente extends ClienteHttp {

    private static final Duration TTL = Duration.ofMinutes(5)
    private final Map<String, List> cache = new ConcurrentHashMap<>()

    NubePrivadaCliente(@Value('${credito.integraciones.nube-url}') String url,
                       @Value('${credito.integraciones.nube-conexion-ms}') int conexion,
                       @Value('${credito.integraciones.nube-lectura-ms}') int lectura) {
        super(url, 'la nube privada', conexion, lectura)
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
        Map r = llamar(false) {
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
        llamar(true) {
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
