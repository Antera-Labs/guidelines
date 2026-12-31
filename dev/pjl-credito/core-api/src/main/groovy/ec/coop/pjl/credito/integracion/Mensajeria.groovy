package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import groovy.json.JsonOutput
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.HttpClientErrorException

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong

/**
 * [Objetivo] ESB / Message Queue (SAD §8). Patrón de bandeja de salida transaccional:
 *  1. el evento se escribe en INT_MENSAJE_SALIDA en la MISMA transacción que el cambio de negocio (si la operación
 *     se revierte, el evento también: no hay eventos fantasma ni perdidos);
 *  2. {@link RelevoBandejaSalida} lo publica al ESB (SKIP LOCKED: varias réplicas no publican el mismo mensaje a la
 *     vez). Con el ESB caído sigue PENDIENTE; si lo rechaza, tras el máximo de intentos queda FALLIDO (cola de errores);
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

/**
 * Relevo de la bandeja. Una caída del ESB (sin respuesta, 5xx o interruptor abierto) no gasta intentos: el mensaje sigue
 * PENDIENTE y se prueba más tarde. Solo un rechazo cuenta, con espera exponencial, y tras el máximo queda FALLIDO hasta que
 * Operaciones lo reenvíe. Ninguna transacción queda abierta mientras se llama al ESB.
 */
@Slf4j
@Component
class RelevoBandejaSalida {

    /** Tiempo que un mensaje tomado queda reservado para quien lo está publicando. */
    static final int RESERVA_S = 120
    static final List<String> ESTADOS = ['PENDIENTE', 'PUBLICADO', 'FALLIDO']

    final Bd bd
    final PublicadorMensajes publicador
    final TransactionTemplate tx
    final boolean habilitada
    final int maxIntentos
    final AuditoriaIntegracion auditoria
    /** Espera antes de volver a probar con el ESB caído. */
    @Value('${pjl.mensajeria.espera-caida-s:60}') long esperaCaidaS = 60
    private final AtomicLong fallidos = new AtomicLong()

    RelevoBandejaSalida(Bd bd, PublicadorMensajes publicador, PlatformTransactionManager tm, AuditoriaIntegracion auditoria,
                        @Value('${pjl.mensajeria.habilitada:false}') boolean habilitada,
                        @Value('${pjl.mensajeria.max-intentos:8}') int maxIntentos) {
        this.bd = bd; this.publicador = publicador; this.tx = new TransactionTemplate(tm); this.auditoria = auditoria
        this.habilitada = habilitada; this.maxIntentos = maxIntentos
    }

    /** Mensajes en la cola de errores (regla PjlMensajesFallidos). */
    @Autowired(required = false)
    void setRegistro(MeterRegistry registro) {
        Gauge.builder('pjl_mensajes_fallidos', fallidos, { AtomicLong v -> v.doubleValue() })
                .description('Mensajes hacia el ESB que quedaron FALLIDO y esperan reenvío').register(registro)
    }

    /** Espera antes del intento n (1, 2, 4… s, tope 5 min). */
    static long esperaSegundos(int intentos) { Math.min(300L, 1L << Math.min(intentos, 9)) }

    @Scheduled(fixedDelayString = '${pjl.mensajeria.intervalo-ms:2000}', initialDelayString = '${pjl.mensajeria.intervalo-ms:2000}')
    void programado() {
        if (!habilitada) return
        relevar(20)
        contarFallidos()
    }

    void contarFallidos() {
        fallidos.set((bd.valor("SELECT COUNT(*) AS n FROM int_mensaje_salida WHERE estado = 'FALLIDO'") ?: 0) as long)
    }

    /** Publica hasta {@code lote} mensajes pendientes; devuelve cuántos quedaron PUBLICADOS. */
    int relevar(int lote) {
        // El orden de entrega no está garantizado: el consumidor ordena por «time» y descarta duplicados por «id»
        List<Map> candidatos = bd.lista('''SELECT id_mensaje FROM (SELECT id_mensaje FROM int_mensaje_salida
                                             WHERE estado = 'PENDIENTE' AND proximo_intento <= SYS_EXTRACT_UTC(SYSTIMESTAMP)
                                             ORDER BY proximo_intento, id_mensaje) WHERE ROWNUM <= :n''', [n: lote])
        int publicados = 0
        for (Map candidato : candidatos) {
            Map m = reservar(candidato.idMensaje as Long)
            if (!m) continue                                    // lo tiene otra réplica
            int intentos = (m.intentos as int) + 1
            try {
                publicador.publicar(m.carga as Map)
                int anotados = tx.execute {
                    bd.ejecutar('''UPDATE int_mensaje_salida SET estado = 'PUBLICADO', intentos = :i, publicado = SYS_EXTRACT_UTC(SYSTIMESTAMP),
                                          ultimo_error = NULL WHERE id_mensaje = :id AND estado = 'PENDIENTE' ''', [i: intentos, id: m.idMensaje])
                } as int
                publicados += anotados
            } catch (ErrorIntegracion | RuntimeException e) {
                if (esCaida(e)) {
                    anotar(m, 'PENDIENTE', m.intentos as int, esperaCaidaS, e)
                    break                                       // el resto del lote no espera a un ESB caído
                }
                boolean agotado = intentos >= maxIntentos
                boolean anotado = anotar(m, agotado ? 'FALLIDO' : 'PENDIENTE', intentos, esperaSegundos(intentos), e)
                if (agotado && anotado) {
                    auditoria.registrar('el ESB', 'MENSAJE_FALLIDO', "/eventos/${m.idMensaje}", null, e.message)
                    log.error('Mensaje {} FALLIDO tras {} intentos: {}', m.idMensaje, intentos, AuditoriaIntegracion.enmascarar(e.message))
                }
            }
        }
        publicados
    }

    /** Lo toma en una transacción corta, dejándolo fuera del alcance de los demás mientras se publica. */
    private Map reservar(Long id) {
        tx.execute {
            Map m = bd.uno('''SELECT id_mensaje, carga, intentos FROM int_mensaje_salida
                               WHERE id_mensaje = :id AND estado = 'PENDIENTE' AND proximo_intento <= SYS_EXTRACT_UTC(SYSTIMESTAMP)
                                 FOR UPDATE SKIP LOCKED''', [id: id])
            if (m) {
                bd.ejecutar('''UPDATE int_mensaje_salida SET proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(:s, 'SECOND')
                                WHERE id_mensaje = :id''', [s: RESERVA_S, id: id])
                m.reserva = bd.uno('SELECT proximo_intento FROM int_mensaje_salida WHERE id_mensaje = :id', [id: id]).proximoIntento
            }
            m
        } as Map
    }

    /** Un fallo solo se anota si la reserva sigue vigente: no deshace lo que hizo otra réplica ni un reenvío posterior. */
    private boolean anotar(Map m, String estado, int intentos, long espera, Throwable error) {
        (tx.execute {
            bd.ejecutar('''UPDATE int_mensaje_salida SET estado = :e, intentos = :i, ultimo_error = :err,
                                  proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(:s, 'SECOND')
                            WHERE id_mensaje = :id AND estado = 'PENDIENTE' AND proximo_intento = :reserva''',
                    [reserva: m.reserva, e: estado, i: intentos, err: AuditoriaIntegracion.enmascarar(error.message)?.take(400), s: espera, id: m.idMensaje])
        } as int) == 1
    }

    /** true si el ESB no llegó a decidir sobre el mensaje. Un 408, 425, 429 o un 422 ilegible tampoco son un rechazo. */
    static boolean esCaida(Throwable e) {
        if (!(e instanceof ErrorIntegracion)) return false
        Throwable causa = e.cause
        if (!(causa instanceof HttpClientErrorException)) return true
        ((HttpClientErrorException) causa).statusCode.value() in [408, 422, 425, 429]
    }

    /** Mensajes en un estado, sin su carga. */
    List<Map> mensajes(String estado) {
        if (!(estado in ESTADOS)) throw ErrorNegocio.regla("Estado de mensaje no válido. Usa ${ESTADOS.join(', ')}.".toString())
        bd.lista('''SELECT id_mensaje, tipo, clave_agregado, intentos, ultimo_error, creado FROM int_mensaje_salida
                     WHERE estado = :e ORDER BY id_mensaje FETCH FIRST 200 ROWS ONLY''', [e: estado])
    }

    /** Devuelve a la cola un mensaje FALLIDO, con el motivo auditado. */
    void reenviar(Long id, String motivo) {
        String texto = motivo?.trim()
        if (!texto || texto.length() < 10 || texto.length() > 300) throw ErrorNegocio.regla('Indica el motivo del reenvío (entre 10 y 300 caracteres).')
        tx.execute {
            int n = bd.ejecutar('''UPDATE int_mensaje_salida SET estado = 'PENDIENTE', intentos = 0, ultimo_error = NULL,
                                          proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) WHERE id_mensaje = :id AND estado = 'FALLIDO' ''', [id: id])
            if (!n) {
                if (!bd.uno('SELECT id_mensaje FROM int_mensaje_salida WHERE id_mensaje = :id', [id: id])) throw ErrorNegocio.noEncontrado('El mensaje')
                throw ErrorNegocio.conflicto('Solo se reenvían mensajes en estado FALLIDO.')
            }
            bd.auditar(UsuarioActual.usuario(), 'MENSAJE_REENVIO', 'MENSAJE_SALIDA', id, texto, UsuarioActual.ip())
        }
        contarFallidos()
    }
}
