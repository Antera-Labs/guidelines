package com.plataforma.credito

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import static org.junit.jupiter.api.Assertions.*

@SpringBootTest(properties = ['spring.task.scheduling.enabled=false', 'credito.conciliacion.cada-ms=3600000'])
@AutoConfigureMockMvc
@ActiveProfiles('simulador')
class ContratoApiTest {
    @Autowired MockMvc mvc
    @Autowired ObjectMapper mapper

    @Test
    void elContratoPublicadoCoincideConLaCopiaVersionada() {
        def respuesta = mvc.perform(MockMvcRequestBuilders.get('/v3/api-docs')).andReturn().response
        assertEquals(200, respuesta.status, respuesta.contentAsString)
        Map contrato = mapper.readValue(respuesta.contentAsByteArray, Map)
        assertTrue((contrato.paths as Map).containsKey('/api/v1/auth/renovar'))
        contrato.remove('servers')
        String json = mapper.writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .withDefaultPrettyPrinter().writeValueAsString(contrato).replace('\r\n', '\n') + '\n'
        File raiz = new File('../../..')
        File versionado = new File(raiz, 'docs/openapi.json')
        if (System.getenv('CREDITO_REGENERAR_OPENAPI') == '1') {
            versionado.setText(json, 'UTF-8')
            return
        }
        assertEquals(versionado.getText('UTF-8').replace('\r\n', '\n'), json,
            'Regenera el contrato con scripts/generar-tipos-api.mjs y ContratoApiTest.')
        String hash = MessageDigest.getInstance('SHA-256').digest(json.getBytes(StandardCharsets.UTF_8)).encodeHex().toString()
        String web = new File(raiz, 'src/UIs/web/src/app/nucleo/openapi.generated.ts').getText('UTF-8').replace('\r\n', '\n')
        String movil = new File(raiz, 'src/UIs/movil/src/openapi.generated.ts').getText('UTF-8').replace('\r\n', '\n')
        assertTrue(web.startsWith("// OpenAPI SHA-256: ${hash}\n"), 'Regenera los tipos TypeScript.')
        assertEquals(web, movil, 'Los clientes deben usar la misma generación del contrato.')
    }
}
