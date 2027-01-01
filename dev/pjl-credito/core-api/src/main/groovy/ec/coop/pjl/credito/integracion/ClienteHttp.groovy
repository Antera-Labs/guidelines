package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.EnmascaradorLogs
import ec.coop.pjl.credito.config.ManejoErrores
import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

/**
 * Tiempos, reintentos e interruptor (circuit breaker) de las integraciones (SAD §8: el ESB y los sistemas
 * institucionales pueden fallar). Configurables por entorno para que el ESB real se active sin cambiar código:
 * PJL_INTEGRACIONES_TIEMPO_CONEXION_MS, …_TIEMPO_LECTURA_MS, …_REINTENTOS, …_ESPERA_MS, …_FALLAS_APERTURA
 * y …_APERTURA_MS (application.yml).
 */
@CompileStatic
@Component
class PoliticaIntegracion {

    final int tiempoConexionMs
    final int tiempoLecturaMs
    final int reintentos
    final long esperaMs
    /** Fallas seguidas (sin respuesta o 5xx) que abren el interruptor; 0 lo desactiva. */
    final int fallasApertura
    /** Tiempo que el interruptor queda abierto antes de dejar pasar una prueba (semiabierto). */
    final long aperturaMs

    PoliticaIntegracion(int tiempoConexionMs, int tiempoLecturaMs, int reintentos, long esperaMs) {
        this(tiempoConexionMs, tiempoLecturaMs, reintentos, esperaMs, 0, 30000L)
    }

    @Autowired
    PoliticaIntegracion(@Value('${pjl.integraciones.tiempo-conexion-ms:2000}') int tiempoConexionMs,
                        @Value('${pjl.integraciones.tiempo-lectura-ms:5000}') int tiempoLecturaMs,
                        @Value('${pjl.integraciones.reintentos:1}') int reintentos,
                        @Value('${pjl.integraciones.espera-ms:200}') long esperaMs,
                        @Value('${pjl.integraciones.fallas-apertura:5}') int fallasApertura,
                        @Value('${pjl.integraciones.apertura-ms:30000}') long aperturaMs) {
        if (tiempoConexionMs <= 0 || tiempoLecturaMs <= 0 || reintentos < 0 || reintentos > 5 || esperaMs < 0 ||
                fallasApertura < 0 || aperturaMs <= 0) {
            throw new IllegalArgumentException('pjl.integraciones: tiempos > 0, reintentos entre 0 y 5, espera ≥ 0, fallas-apertura ≥ 0 y apertura-ms > 0')
        }
        this.tiempoConexionMs = tiempoConexionMs
        this.tiempoLecturaMs = tiempoLecturaMs
        this.reintentos = reintentos
        this.esperaMs = esperaMs
        this.fallasApertura = fallasApertura
        this.aperturaMs = aperturaMs
    }

    /** Duración máxima (ms) de una consulta GET incluyendo todos sus reintentos y esperas exponenciales. */
    long duracionMaximaMs() {
        long intentos = reintentos + 1L
        long esperas = reintentos > 0 ? esperaMs * ((1L << reintentos) - 1L) : 0L
        intentos * (tiempoConexionMs + tiempoLecturaMs) + esperas
    }
}

/**
 * Interruptor por sistema externo: CERRADO → ABIERTO tras N fallas seguidas → SEMIABIERTO después de la espera
 * (deja pasar una sola llamada de prueba) → CERRADO si responde, ABIERTO de nuevo si falla. Abierto, la llamada
 * falla de inmediato (502) sin cargar al sistema caído ni retener hilos de core-api.
 */
@CompileStatic
class Interruptor {

    enum Estado { CERRADO, ABIERTO, SEMIABIERTO }

    private final int umbral
    private final long aperturaMs
    private final Closure<Long> reloj
    private int fallas
    private long abiertoDesde
    private boolean pruebaEnCurso
    private Estado estado = Estado.CERRADO

    Interruptor(int umbral, long aperturaMs, Closure<Long> reloj = { System.currentTimeMillis() }) {
        this.umbral = umbral; this.aperturaMs = aperturaMs; this.reloj = reloj
    }

    synchronized Estado getEstado() {
        if (estado == Estado.ABIERTO && reloj.call() - abiertoDesde >= aperturaMs) estado = Estado.SEMIABIERTO
        estado
    }

    /** true si la llamada puede salir. En SEMIABIERTO solo una a la vez. */
    synchronized boolean permite() {
        if (umbral <= 0) return true
        switch (getEstado()) {
            case Estado.CERRADO: return true
            case Estado.ABIERTO: return false
            default:
                if (pruebaEnCurso) return false
                pruebaEnCurso = true
                return true
        }
    }

    /** Suelta la llamada de prueba cuando terminó sin anotar éxito ni falla: la siguiente vuelve a probar. */
    synchronized void liberar() { pruebaEnCurso = false }

    synchronized void exito() {
        fallas = 0; pruebaEnCurso = false; estado = Estado.CERRADO
    }

    /** Registra una falla; devuelve true si con ella el interruptor se abre. */
    synchronized boolean falla() {
        if (umbral <= 0) return false
        pruebaEnCurso = false
        fallas++
        if (estado == Estado.SEMIABIERTO || fallas >= umbral) {
            boolean seAbre = estado != Estado.ABIERTO
            estado = Estado.ABIERTO
            abiertoDesde = reloj.call()
            return seAbre
        }
        false
    }
}

/** La petición no llegó a salir (interruptor abierto o conexión rechazada): el sistema externo no la recibió. */
@CompileStatic
class ErrorNoEnviado extends ErrorIntegracion {
    ErrorNoEnviado(String sistema, String mensaje, Throwable causa = null) { super(sistema, mensaje, causa) }
}

/**
 * Base de los clientes de integración: tiempos límite configurables, errores traducidos, reintentos, interruptor,
 * validación de la respuesta contra su contrato, correlación y auditoría con datos enmascarados.
 *
 * Solo se reintentan las consultas (GET), que son idempotentes, ante falta de respuesta o 502/503/504.
 * Las operaciones que cambian estado (acreditar, debitar, guardar) nunca se reintentan aquí: llevan una cabecera
 * Idempotency-Key (la referencia de la operación) para que el sistema externo descarte duplicados, pero el contrato
 * institucional de idempotencia del core no está publicado (10-dependencias-y-bloqueos.md) y un reintento ciego
 * podría acreditar dos veces. Esas fallas suben como ErrorIntegracion (502) y la operación queda en
 * INT_OPERACION_CORE: solo una persona la reintenta, con la misma clave (OperacionCoreServicio).
 */
@Slf4j
abstract class ClienteHttp {

    private static final Set<Integer> REINTENTABLES = [502, 503, 504] as Set

    protected final RestClient http
    protected final String sistema
    protected final PoliticaIntegracion politica
    final Interruptor interruptor
    /** Opcional: auditoría en tb_auditoria de operaciones que cambian estado, fallas y aperturas del interruptor. */
    AuditoriaIntegracion auditoria

    protected ClienteHttp(String baseUrl, String sistema, PoliticaIntegracion politica) {
        def fabrica = new SimpleClientHttpRequestFactory()
        fabrica.connectTimeout = politica.tiempoConexionMs
        fabrica.readTimeout = politica.tiempoLecturaMs
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(fabrica)
                .defaultHeader('Accept', MediaType.APPLICATION_JSON_VALUE)
                .requestInterceptor { req, cuerpo, ejecucion ->
                    // Correlación de extremo a extremo (APM / logs): la misma que recibió core-api o la de su traza
                    String corr = MDC.get('correlacion') ?: MDC.get('traceId')
                    if (corr) req.headers.set('X-Correlation-Id', corr)
                    ejecucion.execute(req, cuerpo)
                }.build()
        this.sistema = sistema
        this.politica = politica
        this.interruptor = nuevoInterruptor()
    }

    protected Interruptor nuevoInterruptor() { new Interruptor(politica.fallasApertura, politica.aperturaMs) }

    /** Interruptor de una llamada. Un cliente que atiende servicios independientes da uno a cada uno. */
    Interruptor interruptorDe(String ruta) { interruptor }

    /** Los interruptores del cliente, por el nombre con que se miden. */
    protected Map<String, Interruptor> interruptores() { [(sistema): interruptor] }

    @Autowired(required = false)
    void setAuditoria(AuditoriaIntegracion auditoria) { this.auditoria = auditoria }

    /** Métricas de integración (APM): pjl_integracion_seconds{sistema, resultado} y el estado del interruptor. */
    MeterRegistry registro

    @Autowired(required = false)
    void setRegistro(MeterRegistry registro) {
        this.registro = registro
        interruptores().each { String nombre, Interruptor circuito ->
            registro.gauge('pjl_integracion_interruptor_abierto', [io.micrometer.core.instrument.Tag.of('sistema', nombre)],
                    circuito) { Interruptor i -> i.getEstado() == Interruptor.Estado.CERRADO ? 0d : 1d }
        }
    }

    private void medir(long inicio, String resultado) {
        if (registro == null) return
        Timer.builder('pjl_integracion').description('Llamadas a sistemas externos por resultado')
                .tag('sistema', sistema).tag('resultado', resultado).register(registro)
                .record(System.nanoTime() - inicio, java.util.concurrent.TimeUnit.NANOSECONDS)
    }

    /** GET que devuelve null ante 404; se reintenta según la política y la respuesta se valida contra el contrato. */
    protected Map obtener(String ruta, Object... vars) {
        obtenerSegun(null, ruta, vars)
    }

    protected Map obtenerSegun(String contrato, String ruta, Object... vars) {
        Map r = llamar(ruta, vars) {
            conReintentos(ruta) {
                try {
                    http.get().uri(ruta, vars).retrieve().body(Map)
                } catch (HttpClientErrorException.NotFound ignored) {
                    null
                }
            }
        }
        validar(contrato, r, ruta, vars)
    }

    /** GET validado contra contrato cuya ejecución exitosa o sin historial (404) también queda auditada y enmascarada. */
    protected Map obtenerAuditado(String contrato, String accion, String ruta, Object... vars) {
        Map r = obtenerSegun(contrato, ruta, vars)
        auditoria?.registrar(sistema, accion, ruta, vars, r == null ? 'HTTP 404 (sin historial)' : 'HTTP 200')
        r
    }

    /**
     * POST de una operación de dinero: sin reintento, con clave de idempotencia y auditado. Solo vale si el sistema la
     * confirma (ver {@link #exigirConfirmacion}); cualquier otra respuesta es una falla de integración.
     */
    protected Map operarDinero(String contrato, String claveIdempotencia, String ruta, String cuenta, BigDecimal monto, String referencia) {
        Object[] vars = [cuenta] as Object[]
        Map r = llamar(ruta, vars) {
            ResponseEntity<Map> respuesta = http.post().uri(ruta, vars).contentType(MediaType.APPLICATION_JSON)
                    .header('Idempotency-Key', claveIdempotencia)
                    .body([monto: monto, referencia: referencia]).retrieve().toEntity(Map)
            String problema = exigirConfirmacion(contrato, respuesta, cuenta, monto, referencia)
            if (problema) throw new ErrorIntegracion(sistema, problema)
            respuesta.body
        }
        // El contrato institucional aún no obliga a devolver monto y referencia: si faltan, queda anotado
        List<String> sinInformar = ['monto', 'referencia'].findAll { r[it] == null }
        auditoria?.registrar(sistema, 'INTEGRACION_OPERACION', ruta, vars,
                "Idempotency-Key ${claveIdempotencia}${sinInformar ? ' · el sistema no informó ' + sinInformar.join(' ni ') : ''}")
        r
    }

    /** Motivo por el que la respuesta no confirma la operación pedida, o null si la confirma. Sin valores: va al log. */
    static String exigirConfirmacion(String contrato, ResponseEntity<Map> respuesta, String cuenta, BigDecimal monto, String referencia) {
        int codigo = respuesta.statusCode.value()
        if (!(codigo in [200, 201])) return "La operación no quedó confirmada: HTTP ${codigo}"
        Map cuerpo = respuesta.body
        if (!cuerpo) return "La operación no quedó confirmada: HTTP ${codigo} sin cuerpo"
        List<String> errores = ContratosIntegracion.validar(contrato, cuerpo)
        if (errores) return "Respuesta fuera del contrato ${contrato}: ${errores.join('; ')}"
        if (cuerpo.cuenta != cuenta) return 'La respuesta es de otra cuenta'
        if (cuerpo.referencia != null && cuerpo.referencia != referencia) return 'La respuesta es de otra referencia'
        if (cuerpo.monto != null && new BigDecimal(cuerpo.monto.toString()).compareTo(monto) != 0) return 'La respuesta trae otro monto'
        (cuerpo.comprobante as String).trim() ? null : 'La respuesta no trae comprobante'
    }

    private Map validar(String contrato, Map respuesta, String ruta, Object[] vars) {
        if (contrato == null || respuesta == null) return respuesta
        List<String> errores = ContratosIntegracion.validar(contrato, respuesta)
        if (errores) {
            auditoria?.registrar(sistema, 'INTEGRACION_RESPUESTA_INVALIDA', ruta, vars, errores.join('; '))
            throw new ErrorIntegracion(sistema, "Respuesta fuera del contrato ${contrato}: ${errores.join('; ')}")
        }
        respuesta
    }

    protected <T> T conReintentos(String ruta, Closure<T> accion) {
        int intento = 0
        while (true) {
            try {
                return accion.call()
            } catch (ResourceAccessException | HttpServerErrorException e) {
                boolean reintentable = e instanceof ResourceAccessException ||
                        REINTENTABLES.contains(((HttpServerErrorException) e).statusCode.value())
                if (!reintentable || intento >= politica.reintentos) throw e
                intento++
                long espera = politica.esperaMs * (1L << (intento - 1))
                log.warn('Integración {} {}: {} — reintento {}/{} en {} ms', sistema, AuditoriaIntegracion.enmascarar(ruta),
                        AuditoriaIntegracion.enmascarar(e.message), intento, politica.reintentos, espera)
                if (espera > 0) Thread.sleep(espera)
            }
        }
    }

    protected <T> T llamar(Closure<T> accion) { llamar('', null, accion) }

    protected <T> T llamar(String ruta, Closure<T> accion) { llamar(ruta, null, accion) }

    protected <T> T llamar(String ruta, Object[] vars, Closure<T> accion) {
        Interruptor circuito = interruptorDe(ruta)
        if (!circuito.permite()) {
            medir(System.nanoTime(), 'circuito_abierto')
            throw new ErrorNoEnviado(sistema, "Interruptor abierto: ${sistema} falló repetidamente; se reintentará en ${politica.aperturaMs} ms.")
        }
        long inicio = System.nanoTime()
        boolean anotada = false                          // el interruptor ya sabe cómo terminó la llamada
        try {
            T r = accion.call()
            anotada = true
            circuito.exito()
            medir(inicio, 'ok')
            return r
        } catch (HttpClientErrorException e) {
            anotada = true
            boolean es422 = e.statusCode.value() == 422
            String rechazo = es422 ? motivoRechazo(e) : null
            if (es422 && !rechazo) {
                // 422 ilegible: lo respondió un intermediario, no el sistema
                fallo(ruta, vars, 'HTTP 422 ilegible')
                medir(inicio, 'respuesta_invalida')
                throw new ErrorIntegracion(sistema, 'HTTP 422 ilegible', CausaExterna.de(e))
            }
            circuito.exito()                             // 4xx: el sistema está disponible
            medir(inicio, rechazo ? 'rechazo_negocio' : 'error_4xx')
            if (rechazo) {
                throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'RECHAZO_' + sistema.toUpperCase().replace(' ', '_'), rechazo)
            }
            throw new ErrorIntegracion(sistema, "HTTP ${e.statusCode.value()}", CausaExterna.de(e))
        } catch (Exception e) {
            // Sin respuesta, 5xx, HTML, cuerpo cortado o fuera de contrato: ninguna sirve y todas cuentan como falla
            anotada = true
            if (e instanceof InterruptedException) Thread.currentThread().interrupt()
            boolean sinRespuesta = e instanceof ResourceAccessException
            String causa = sinRespuesta ? 'Sin respuesta' : e instanceof RestClientResponseException ?
                    "HTTP ${((RestClientResponseException) e).statusCode.value()}" : 'Respuesta no válida'
            fallo(ruta, vars, causa)
            medir(inicio, sinRespuesta ? 'sin_respuesta' : e instanceof HttpServerErrorException ? 'error_5xx' : 'respuesta_invalida')
            if (e instanceof ErrorIntegracion) throw e
            // El detalle queda en la bitácora y en la cola de mensajes: sin los valores que repite el mensaje original
            String detalle = e instanceof RestClientResponseException ? causa :
                    "${causa}: ${AuditoriaIntegracion.enmascarar(EnmascaradorLogs.limpiar(ManejoErrores.recortar(e.message)))}"
            if (sinRespuesta && e.cause instanceof ConnectException) throw new ErrorNoEnviado(sistema, detalle, CausaExterna.de(e))
            throw new ErrorIntegracion(sistema, detalle, CausaExterna.de(e))
        } finally {
            if (!anotada) circuito.liberar()
        }
    }

    /** Motivo del rechazo de negocio (422), apto para el cliente; null si el cuerpo no es el JSON esperado. */
    private static String motivoRechazo(HttpClientErrorException e) {
        try {
            Map cuerpo = e.getResponseBodyAs(Map)
            if (cuerpo == null) return null
            AuditoriaIntegracion.enmascarar(cuerpo.detail?.toString()?.trim()) ?: 'El sistema no aceptó la operación.'
        } catch (RestClientException ignored) {
            null
        }
    }

    private void fallo(String ruta, Object[] vars, String causa) {
        boolean abierto = interruptorDe(ruta).falla()
        auditoria?.registrar(sistema, abierto ? 'INTEGRACION_CIRCUITO_ABIERTO' : 'INTEGRACION_FALLA', ruta, vars, causa)
        if (abierto) log.error('Integración {}: interruptor ABIERTO tras {} fallas seguidas', sistema, politica.fallasApertura)
    }
}
