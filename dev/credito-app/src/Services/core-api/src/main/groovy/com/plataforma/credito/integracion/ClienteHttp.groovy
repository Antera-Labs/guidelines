package com.plataforma.credito.integracion

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import io.github.resilience4j.bulkhead.Bulkhead
import io.github.resilience4j.bulkhead.BulkheadConfig
import io.github.resilience4j.bulkhead.BulkheadFullException
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.retry.Retry
import io.github.resilience4j.retry.RetryConfig
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.Timer
import io.micrometer.observation.ObservationRegistry
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

import java.time.Duration
import java.util.function.Predicate
import java.util.function.Supplier

/** Base de los clientes de integración: timeouts cortos y errores traducidos. */
abstract class ClienteHttp {

    private Timer timer
    protected RestClient http
    protected final String sistema
    private final CircuitBreaker circuito
    private final Bulkhead concurrencia
    private final Retry reintentoLectura

    protected ClienteHttp(String baseUrl, String sistema, int conexionMs, int lecturaMs) {
        def fabrica = new SimpleClientHttpRequestFactory()
        fabrica.connectTimeout = conexionMs
        fabrica.readTimeout = lecturaMs
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(fabrica)
                .defaultHeader('Accept', MediaType.APPLICATION_JSON_VALUE).build()
        this.sistema = sistema
        Predicate<Throwable> transitoria = { Throwable e ->
            e instanceof RestClientException &&
                (!(e instanceof RestClientResponseException) || e.statusCode.is5xxServerError())
        } as Predicate<Throwable>
        circuito = CircuitBreaker.of(sistema, CircuitBreakerConfig.custom()
            .slidingWindowSize(20).minimumNumberOfCalls(10)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .ignoreExceptions(HttpClientErrorException)
            .recordException(transitoria).build())
        concurrencia = Bulkhead.of(sistema, BulkheadConfig.custom().maxConcurrentCalls(8).build())
        reintentoLectura = Retry.of(sistema, RetryConfig.custom()
            .maxAttempts(2).waitDuration(Duration.ofMillis(200)).retryOnException(transitoria).build())
    }

    @Autowired
    void configurarObservacion(ObservationRegistry observaciones,
                               MeterRegistry metricas) {
        http = http.mutate().observationRegistry(observaciones)
            .requestInterceptor { peticion, cuerpo, cadena ->
                String id = MDC.get('correlationId')
                if (id) peticion.headers.set('X-Correlation-Id', id)
                cadena.execute(peticion, cuerpo)
            }.build()
        metricas.gauge('credito.integracion.circuito.abierto',
            [Tag.of('sistema', sistema)], circuito,
            { c -> c.state in [CircuitBreaker.State.OPEN, CircuitBreaker.State.FORCED_OPEN] ? 1d : 0d })
        timer = metricas.timer('credito.integracion.latencia', 'sistema', sistema)
    }

    /** GET que devuelve null ante 404. */
    protected Map obtener(String ruta, Object... vars) {
        llamar(true) {
            try {
                http.get().uri(ruta, vars).retrieve().body(Map)
            } catch (HttpClientErrorException.NotFound ignored) {
                null
            }
        }
    }

    protected Map enviar(String ruta, Object cuerpo, Object... vars) {
        llamar(false) { http.post().uri(ruta, vars).contentType(MediaType.APPLICATION_JSON).body(cuerpo).retrieve().body(Map) }
    }

    protected <T> T llamar(boolean lectura, Closure<T> accion) {
        // Una llamada HTTP dentro de una transacción retiene el bloqueo y la conexión de Oracle
        // durante la conexión y la lectura: bajo carga agota el pool. Ver Transaccion.
        if (TransactionSynchronizationManager.actualTransactionActive) {
            throw new IllegalStateException("Llamada a ${sistema} dentro de una transacción de base de datos.")
        }
        try {
            Supplier<T> operacion = accion as Supplier<T>
            def latencia = timer
            Supplier<T> medida = latencia == null ? operacion : { -> latencia.record(operacion) } as Supplier<T>
            Supplier<T> protegida = Bulkhead.decorateSupplier(concurrencia,
                CircuitBreaker.decorateSupplier(circuito, medida))
            lectura ? reintentoLectura.executeSupplier(protegida) : protegida.get()
        } catch (CallNotPermittedException | BulkheadFullException e) {
            throw new ErrorIntegracion(sistema, 'Servicio temporalmente degradado.', e)
        } catch (HttpClientErrorException.UnprocessableEntity e) {
            def detalle = e.getResponseBodyAs(Map)?.detail ?: e.message
            throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'RECHAZO_' + sistema.toUpperCase().replace(' ', '_'), detalle as String)
        } catch (ResourceAccessException e) {
            throw new ErrorIntegracion(sistema, 'Sin respuesta: ' + e.message, e)
        } catch (RestClientResponseException e) {
            throw new ErrorIntegracion(sistema, "HTTP ${e.statusCode.value()}", e)
        } catch (RestClientException e) {
            // Conexión cortada o timeout mientras se leía el cuerpo: tampoco se sabe si el sistema aplicó la
            // operación. Sin esto llegaba como 500 genérico y el desembolso no quedaba auditado como pendiente.
            throw new ErrorIntegracion(sistema, 'Respuesta interrumpida: ' + e.message, e)
        }
    }
}
