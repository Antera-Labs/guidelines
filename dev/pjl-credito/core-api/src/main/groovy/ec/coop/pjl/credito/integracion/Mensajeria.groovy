package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.entidad.Bd
import groovy.json.JsonOutput
import groovy.util.logging.Slf4j
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * [Objetivo] ESB / Message Queue (SAD §8). Patrón de bandeja de salida transaccional:
 *  1. el evento se escribe en INT_MENSAJE_SALIDA en la MISMA transacción que el cambio de negocio (si la operación
 *     se revierte, el evento también: no hay eventos fantasma ni perdidos);
 *  2. {@link RelevoBandejaSalida} lo publica al ESB con reintentos y espera exponencial (SKIP LOCKED: varias
 *     réplicas no publican el mismo mensaje a la vez); tras el máximo de intentos queda FALLIDO (cola de errores);
 *  3. el id CloudEvents es la clave de idempotencia del consumidor (entrega «al menos una vez»).
 * Desactivado por defecto (pjl.mensajeria.habilitada=false): el prototipo no depende del ESB.
 */
@Slf4j
@Component
class BandejaSalida {

    static final String FUENTE = 'urn:pjl:core-api'
    static final Map<String, String> CONTRATO = [DatosConsolidados: 'evento-datos-consolidados',
                                                 DictamenEmitido: 'evento-dictamen-emitido',
                                                 CreditoDesembolsado: 'evento-credito-desembolsado',
                                                 MovimientoContable: 'evento-movimiento-contable',
                                                 ProvisionCalculada: 'evento-provision-calculada']
    final Bd bd
    final boolean habilitada

    BandejaSalida(Bd bd, @Value('${pjl.mensajeria.habilitada:false}') boolean habilitada) {
        this.bd = bd; this.habilitada = habilitada
    }

    /** Sobre CloudEvents 1.0 (modo estructurado) validado contra su contrato. */
    static Map sobre(String tipo, String clave, Map datos, String correlacion, String id = UUID.randomUUID().toString()) {
        String contrato = CONTRATO[tipo]
        if (!contrato) throw new IllegalArgumentException("Evento sin contrato: ${tipo}")
        Map e = [specversion: '1.0', id: id, source: FUENTE, type: "ec.coop.pjl.credito.${tipo}.v1".toString(),
                 time: OffsetDateTime.now(ZoneOffset.UTC).toString(), datacontenttype: 'application/json',
                 subject: clave, pjlcorrelacion: correlacion, data: datos]
        List<String> errores = ContratosIntegracion.validar('evento-sobre', e) + ContratosIntegracion.validar(contrato, datos)
        if (errores) throw new IllegalStateException("Evento ${tipo} fuera de contrato: ${errores.join('; ')}")
        e
    }

    static String correlacionActual() { MDC.get('correlacion') ?: MDC.get('traceId') ?: UUID.randomUUID().toString() }

    /** Registra el evento en la transacción en curso. No hace nada si la mensajería está desactivada. */
    String registrar(String tipo, Object claveAgregado, Map datos) {
        if (!habilitada) return null
        Map e = sobre(tipo, String.valueOf(claveAgregado), datos, correlacionActual())
        bd.insertar('int_mensaje_salida', [id_evento: e.id, tipo: e.type, version_contrato: '1', id_correlacion: (e.pjlcorrelacion as String).take(64),
                                           clave_agregado: String.valueOf(claveAgregado).take(40), carga: JsonOutput.toJson(e)])
        e.id as String
    }
}

/** Destino de los eventos (ESB / broker). */
interface PublicadorMensajes {
    /** Publica el sobre; lanza excepción si el destino no lo confirma. */
    void publicar(Map sobre)
}

/**
 * Publicador HTTP hacia el ESB (p. ej., el endpoint de entrada de un ESB o de un puente HTTP→MQ): CloudEvents en
 * modo estructurado, con Idempotency-Key = id del evento, tiempos límite e interruptor de ClienteHttp.
 */
@Component
class PublicadorHttpEsb extends ClienteHttp implements PublicadorMensajes {

    PublicadorHttpEsb(@Value('${pjl.mensajeria.url:http://localhost:8080/sim/esb}') String url, PoliticaIntegracion politica) {
        super(url, 'el ESB', politica)
    }

    @Override
    void publicar(Map sobre) {
        llamar('/eventos') {
            http.post().uri('/eventos').contentType(MediaType.parseMediaType('application/cloudevents+json'))
                    .header('Idempotency-Key', sobre.id as String)
                    .header('X-Correlation-Id', sobre.pjlcorrelacion as String)
                    .body(sobre).retrieve().toBodilessEntity()
        }
    }
}

/** Relevo de la bandeja: publica pendientes con reintentos exponenciales; FALLIDO tras el máximo (cola de errores). */
@Slf4j
@Component
class RelevoBandejaSalida {

    final Bd bd
    final PublicadorMensajes publicador
    final TransactionTemplate tx
    final boolean habilitada
    final int maxIntentos
    final AuditoriaIntegracion auditoria

    RelevoBandejaSalida(Bd bd, PublicadorMensajes publicador, PlatformTransactionManager tm, AuditoriaIntegracion auditoria,
                        @Value('${pjl.mensajeria.habilitada:false}') boolean habilitada,
                        @Value('${pjl.mensajeria.max-intentos:8}') int maxIntentos) {
        this.bd = bd; this.publicador = publicador; this.tx = new TransactionTemplate(tm); this.auditoria = auditoria
        this.habilitada = habilitada; this.maxIntentos = maxIntentos
    }

    /** Espera antes del intento n (1, 2, 4… s, tope 5 min). */
    static long esperaSegundos(int intentos) { Math.min(300L, 1L << Math.min(intentos, 9)) }

    @Scheduled(fixedDelayString = '${pjl.mensajeria.intervalo-ms:2000}', initialDelayString = '${pjl.mensajeria.intervalo-ms:2000}')
    void programado() {
        if (habilitada) relevar(20)
    }

    /** Publica hasta {@code lote} mensajes pendientes; devuelve cuántos quedaron PUBLICADOS. */
    int relevar(int lote) {
        tx.execute {
            List<Map> pendientes = bd.lista('''SELECT id_mensaje, carga, intentos FROM int_mensaje_salida
                                                WHERE estado = 'PENDIENTE' AND proximo_intento <= SYS_EXTRACT_UTC(SYSTIMESTAMP) AND ROWNUM <= :n
                                                FOR UPDATE SKIP LOCKED''', [n: lote])
            // Oracle no admite FOR UPDATE con ORDER BY/FETCH en la misma consulta: el orden de entrega no está garantizado;
            // el consumidor ordena por «time» y descarta duplicados por «id» (contrato evento-sobre).
            int publicados = 0
            pendientes.each { Map m ->
                int intentos = (m.intentos as int) + 1
                try {
                    publicador.publicar(m.carga as Map)
                    bd.ejecutar('''UPDATE int_mensaje_salida SET estado = 'PUBLICADO', intentos = :i, publicado = SYS_EXTRACT_UTC(SYSTIMESTAMP),
                                          ultimo_error = NULL WHERE id_mensaje = :id''', [i: intentos, id: m.idMensaje])
                    publicados++
                } catch (ErrorIntegracion | RuntimeException e) {
                    boolean agotado = intentos >= maxIntentos
                    bd.ejecutar('''UPDATE int_mensaje_salida SET estado = :e, intentos = :i, ultimo_error = :err,
                                          proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(:s, 'SECOND') WHERE id_mensaje = :id''',
                            [e: agotado ? 'FALLIDO' : 'PENDIENTE', i: intentos, err: AuditoriaIntegracion.enmascarar(e.message)?.take(400),
                             s: esperaSegundos(intentos), id: m.idMensaje])
                    if (agotado) {
                        auditoria.registrar('el ESB', 'MENSAJE_FALLIDO', "/eventos/${m.idMensaje}", null, e.message)
                        log.error('Mensaje {} FALLIDO tras {} intentos: {}', m.idMensaje, intentos, e.message)
                    }
                }
            }
            publicados
        } as int
    }
}
