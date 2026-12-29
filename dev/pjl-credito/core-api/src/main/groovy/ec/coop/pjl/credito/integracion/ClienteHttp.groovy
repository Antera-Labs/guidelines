package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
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

/**
 * Base de los clientes de integración: tiempos límite configurables, errores traducidos, reintentos, interruptor,
 * validación de la respuesta contra su contrato, correlación y auditoría con datos enmascarados.
 *
 * Solo se reintentan las consultas (GET), que son idempotentes, ante falta de respuesta o 502/503/504.
 * Las operaciones que cambian estado (acreditar, debitar, guardar) nunca se reintentan aquí: llevan una cabecera
 * Idempotency-Key (la referencia de la operación) para que el sistema externo descarte duplicados, pero el contrato
 * institucional de idempotencia del core no está publicado (10-dependencias-y-bloqueos.md) y un reintento ciego
 * podría acreditar dos veces. Esas fallas suben como ErrorIntegracion (502) y la operación se repite desde el
 * proceso de negocio, que sí es idempotente (desembolso con 409 ante duplicado; pago desde la app con la misma referencia).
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
        this.interruptor = new Interruptor(politica.fallasApertura, politica.aperturaMs)
    }

    @Autowired(required = false)
    void setAuditoria(AuditoriaIntegracion auditoria) { this.auditoria = auditoria }

    /** Métricas de integración (APM): pjl_integracion_seconds{sistema, resultado} y el estado del interruptor. */
    MeterRegistry registro

    @Autowired(required = false)
    void setRegistro(MeterRegistry registro) {
        this.registro = registro
        registro.gauge('pjl_integracion_interruptor_abierto', [io.micrometer.core.instrument.Tag.of('sistema', sistema)],
                interruptor) { Interruptor i -> i.getEstado() == Interruptor.Estado.CERRADO ? 0d : 1d }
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

    /** POST sin reintento (cambia estado en el sistema externo), con clave de idempotencia y auditado. */
    protected Map enviar(String ruta, Object cuerpo, Object... vars) {
        enviarSegun(null, null, ruta, cuerpo, vars)
    }

    protected Map enviarSegun(String contrato, String claveIdempotencia, String ruta, Object cuerpo, Object... vars) {
        Map r = llamar(ruta, vars) {
            def peticion = http.post().uri(ruta, vars).contentType(MediaType.APPLICATION_JSON)
            if (claveIdempotencia) peticion = peticion.header('Idempotency-Key', claveIdempotencia)
            peticion.body(cuerpo).retrieve().body(Map)
        }
        auditoria?.registrar(sistema, 'INTEGRACION_OPERACION', ruta, vars, "Idempotency-Key ${claveIdempotencia ?: '—'}")
        validar(contrato, r, ruta, vars)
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
        if (!interruptor.permite()) {
            medir(System.nanoTime(), 'circuito_abierto')
            throw new ErrorIntegracion(sistema, "Interruptor abierto: ${sistema} falló repetidamente; se reintentará en ${politica.aperturaMs} ms.")
        }
        long inicio = System.nanoTime()
        try {
            T r = accion.call()
            interruptor.exito()
            medir(inicio, 'ok')
            return r
        } catch (HttpClientErrorException.UnprocessableContent e) {
            interruptor.exito()                          // el sistema respondió: es un rechazo de negocio
            medir(inicio, 'rechazo_negocio')
            def detalle = e.getResponseBodyAs(Map)?.detail ?: e.message
            throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'RECHAZO_' + sistema.toUpperCase().replace(' ', '_'), detalle as String)
        } catch (ResourceAccessException e) {
            fallo(ruta, vars, 'Sin respuesta')
            medir(inicio, 'sin_respuesta')
            throw new ErrorIntegracion(sistema, 'Sin respuesta: ' + AuditoriaIntegracion.enmascarar(e.message), e)
        } catch (HttpServerErrorException e) {
            fallo(ruta, vars, "HTTP ${e.statusCode.value()}")
            medir(inicio, 'error_5xx')
            throw new ErrorIntegracion(sistema, "HTTP ${e.statusCode.value()}", e)
        } catch (RestClientResponseException e) {
            interruptor.exito()                          // 4xx: el sistema está disponible
            medir(inicio, 'error_4xx')
            throw new ErrorIntegracion(sistema, "HTTP ${e.statusCode.value()}", e)
        }
    }

    private void fallo(String ruta, Object[] vars, String causa) {
        boolean abierto = interruptor.falla()
        auditoria?.registrar(sistema, abierto ? 'INTEGRACION_CIRCUITO_ABIERTO' : 'INTEGRACION_FALLA', ruta, vars, causa)
        if (abierto) log.error('Integración {}: interruptor ABIERTO tras {} fallas seguidas', sistema, politica.fallasApertura)
    }
}
