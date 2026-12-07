package com.plataforma.credito.integracion

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

/** Base de los clientes de integración: timeouts cortos y errores traducidos. */
abstract class ClienteHttp {

    protected final RestClient http
    protected final String sistema

    protected ClienteHttp(String baseUrl, String sistema) {
        def fabrica = new SimpleClientHttpRequestFactory()
        fabrica.connectTimeout = 3000
        fabrica.readTimeout = 8000
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(fabrica)
                .defaultHeader('Accept', MediaType.APPLICATION_JSON_VALUE).build()
        this.sistema = sistema
    }

    /** GET que devuelve null ante 404. */
    protected Map obtener(String ruta, Object... vars) {
        llamar {
            try {
                http.get().uri(ruta, vars).retrieve().body(Map)
            } catch (HttpClientErrorException.NotFound ignored) {
                null
            }
        }
    }

    protected Map enviar(String ruta, Object cuerpo, Object... vars) {
        llamar { http.post().uri(ruta, vars).contentType(MediaType.APPLICATION_JSON).body(cuerpo).retrieve().body(Map) }
    }

    protected <T> T llamar(Closure<T> accion) {
        // Una llamada HTTP dentro de una transacción retiene el bloqueo y la conexión de Oracle
        // hasta 11 s (connect + read): bajo carga agota el pool. Ver Transaccion.
        if (TransactionSynchronizationManager.actualTransactionActive) {
            throw new IllegalStateException("Llamada a ${sistema} dentro de una transacción de base de datos.")
        }
        try {
            accion.call()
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
