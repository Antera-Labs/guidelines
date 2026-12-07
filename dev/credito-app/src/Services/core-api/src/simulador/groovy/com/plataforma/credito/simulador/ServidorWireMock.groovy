package com.plataforma.credito.simulador

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2
import com.github.tomakehurst.wiremock.http.ResponseDefinition
import com.github.tomakehurst.wiremock.stubbing.ServeEvent
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

/** Las rutas de WireMock comparten los saldos, referencias y archivos del simulador. */
class ServidorWireMock implements ResponseDefinitionTransformerV2 {
    final SimuladorController datos

    ServidorWireMock(String directorio) { datos = new SimuladorController(directorio) }

    String getName() { 'credito-demo' }
    boolean applyGlobally() { false }

    static void main(String[] args) {
        def server = iniciar(8080, System.getenv('CREDITO_EXPEDIENTE_DIR') ?: '/var/credito/expediente')
        Runtime.runtime.addShutdownHook(new Thread({ server.stop() } as Runnable))
    }

    static WireMockServer iniciar(int puerto, String directorio) {
        def extension = new ServidorWireMock(directorio)
        def server = new WireMockServer(options().port(puerto).disableRequestJournal().extensions(extension))
        server.start()
        def rutas = [
            [get(urlPathMatching('/sim/core/socios/[0-9]{10,13}')), 'socio'],
            [get(urlPathMatching('/sim/core/operaciones/[^/]+')), 'operacion'],
            [post(urlPathMatching('/sim/core/cuentas/[^/]+/acreditaciones')), 'acreditar'],
            [post(urlPathMatching('/sim/core/cuentas/[^/]+/debitos')), 'debitar'],
            [get(urlPathMatching('/sim/nube/informacion/[a-z-]+')), 'informacion'],
            [get(urlPathMatching('/sim/nube/expediente/[0-9]{10,13}/[0-9]+/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,119}')), 'leerDocumento'],
            [put(urlPathMatching('/sim/nube/expediente/[0-9]{10,13}/[0-9]+/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,119}')), 'guardar'],
        ]
        ['registro-civil':'registroCivil', biometria:'biometria', listas:'listas', buro:'buro', 'central-riesgos':'central'].each { ruta, metodo ->
            rutas << [get(urlPathMatching("/sim/externos/[0-9]{10,13}/${ruta}")), metodo]
        }
        rutas.each { stub, metodo ->
            server.stubFor(stub.willReturn(aResponse().withTransformers(extension.name).withTransformerParameter('metodo', metodo)))
        }
        server
    }

    ResponseDefinition transform(ServeEvent evento) {
        def req = evento.request
        List partes = new URI(req.url).path.tokenize('/')
        String metodo = evento.transformerParameters.getString('metodo')
        Object resultado
        switch (metodo) {
            case ['acreditar','debitar']:
                resultado = datos."${metodo}"(partes[3], new JsonSlurper().parse(req.body))
                break
            case ['leerDocumento','guardar']:
                def argumentos = [partes[3], partes[4] as Long, partes[5]]
                if (metodo == 'guardar') argumentos << req.body
                resultado = datos."${metodo}"(*argumentos)
                break
            case ['registroCivil','biometria','listas','buro','central']:
                resultado = datos."${metodo}"(partes[2])
                break
            case ['socio','operacion','informacion']:
                resultado = datos."${metodo}"(partes.last())
                break
            default:
                return aResponse().withStatus(404).build()
        }
        def respuesta = resultado instanceof ResponseEntity ? resultado : ResponseEntity.ok(resultado)
        def salida = aResponse().withStatus(respuesta.statusCode.value())
        def cuerpo = respuesta.body
        if (cuerpo instanceof byte[]) {
            salida.withHeader('Content-Type', respuesta.headers.contentType.toString()).withBody(cuerpo)
        } else if (cuerpo != null) {
            salida.withHeader('Content-Type', 'application/json').withBody(JsonOutput.toJson(
                cuerpo instanceof ProblemDetail ? [status: cuerpo.status, detail: cuerpo.detail] : cuerpo))
        }
        salida.build()
    }
}
