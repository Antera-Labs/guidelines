package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import groovy.json.JsonOutput
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets

/**
 * US-76 (AL-102): verifica que ScoringMlCliente registra la métrica pjl_inferencia (ASR-01: p95 < 300 ms)
 * tanto en respuesta exitosa como en respaldo GLM, y conserva intacto inferenciaMs reportado por POST /v1/pd.
 */
class InferenciaAsrTest {

    @Test
    void clienteRegistraMetricaPjlInferenciaYConservaInferenciaMsDeScoringMl() {
        HttpServer srv = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        int[] codigo = [200] as int[]
        srv.createContext('/v1/pd') { ex ->
            byte[] cuerpo = JsonOutput.toJson([
                pd: 0.042, score: 710, modelo: 'xgb-pjl-test', inferenciaMs: 7.45,
                factores: [],
            ]).getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add('Content-Type', 'application/json')
            ex.sendResponseHeaders(codigo[0], cuerpo.length)
            ex.responseBody.withCloseable { it.write(cuerpo) }
        }
        srv.start()
        try {
            def registro = new SimpleMeterRegistry()
            def cliente = new ScoringMlCliente("http://127.0.0.1:${srv.address.port}")
            cliente.registro = registro

            // 1) Respuesta 200: preserva inferenciaMs sin red y registra timer resultado=ok
            Map resp = cliente.pd([edad: 40, monto: 5000, plazoMeses: 24, segmento: 'CONSUMO', estadoCivil: 'CASADO', dependencia: 'DEPENDIENTE'])
            assertNotNull(resp)
            assertEquals(7.45d, (resp.inferenciaMs as Number).doubleValue(), 0.001d)
            assertTrue((resp.inferenciaMs as Number).doubleValue() < 300.0d)

            Timer timerOk = registro.find('pjl_inferencia').tag('ruta', '/v1/pd').tag('resultado', 'ok').timer()
            assertNotNull(timerOk)
            assertEquals(1L, timerOk.count())

            // 2) Fallo 503: devuelve null para respaldo GLM y registra timer resultado=respaldo_glm
            codigo[0] = 503
            assertNull(cliente.pd([edad: 40]))
            Timer timerRespaldo = registro.find('pjl_inferencia').tag('ruta', '/v1/pd').tag('resultado', 'respaldo_glm').timer()
            assertNotNull(timerRespaldo)
            assertEquals(1L, timerRespaldo.count())
        } finally {
            srv.stop(0)
        }
    }
}
