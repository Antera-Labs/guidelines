package com.plataforma.credito

import com.plataforma.credito.simulador.ServidorWireMock
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path

import static org.junit.jupiter.api.Assertions.*

class ServicioSimuladorTest {
    @TempDir Path expediente

    @Test
    void sirveLosDatosYConservaElContenidoDelExpediente() {
        def servidor = ServidorWireMock.iniciar(0, expediente.toString())
        try {
            def cliente = HttpClient.newHttpClient()
            def pedir = { ruta, metodo = 'GET', cuerpo = '' ->
                def req = HttpRequest.newBuilder(URI.create(servidor.baseUrl() + ruta))
                    .method(metodo, HttpRequest.BodyPublishers.ofString(cuerpo)).build()
                cliente.send(req, HttpResponse.BodyHandlers.ofString())
            }
            def productos = pedir('/sim/nube/informacion/productos')
            assertEquals(200, productos.statusCode())
            assertTrue(new JsonSlurper().parseText(productos.body()) as boolean)
            assertEquals(404, pedir('/sim/nube/informacion/desconocido').statusCode())
            assertEquals(200, pedir('/sim/externos/1710034065/buro').statusCode())
            def documento = '/sim/nube/expediente/1710034065/1/solicitud.pdf'
            assertTrue(pedir(documento).body().startsWith('%PDF-'))
            assertEquals(200, pedir(documento, 'PUT', 'contenido de prueba').statusCode())
            assertEquals('contenido de prueba', pedir(documento).body())
        } finally {
            servidor.stop()
        }
    }
}
