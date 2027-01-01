package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.config.ManejoErrores
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

/**
 * Motor ML Scoring & RAG (SAD v7 §2, servicio interno scoring-ml): PD con XGBoost entrenado con la cartera histórica
 * y explicación del dictamen con las políticas que lo respaldan. Es un apoyo: si no responde en 3 segundos o no
 * está configurado, devuelve null y el motor sigue con el GLM v15 institucional.
 */
@Slf4j
@Component
class ScoringMlCliente {

    /** scoring-ml solo atiende a quien presenta el secreto compartido (PJL_SCORING_ML_SECRETO). */
    static final String CABECERA_SECRETO = 'X-PJL-Secreto'

    private final RestClient http
    /** ASR-01 (inferencia < 300 ms): tiempo de cada llamada vista desde core-api, red incluida. Opcional. */
    @Autowired(required = false) MeterRegistry registro

    ScoringMlCliente(String url) { this(url, '') }

    @Autowired
    ScoringMlCliente(@Value('${pjl.integraciones.scoring-ml-url:}') String url,
                     @Value('${pjl.integraciones.scoring-ml-secreto:}') String secreto) {
        if (!url) {
            http = null
            return
        }
        def fabrica = new SimpleClientHttpRequestFactory()
        fabrica.connectTimeout = 1500
        fabrica.readTimeout = 3000
        def cliente = RestClient.builder().baseUrl(url).requestFactory(fabrica)
                .defaultHeader('Accept', MediaType.APPLICATION_JSON_VALUE)
        if (secreto?.trim()) cliente.defaultHeader(CABECERA_SECRETO, secreto.trim())
        http = cliente.build()
    }

    boolean configurado() { http != null }

    /** POST /v1/pd → {pd, score, modelo, factores}; null si el servicio no está disponible. */
    Map pd(Map solicitud) { llamar('/v1/pd', solicitud) }

    /** POST /v1/explicacion → {explicacion, fuentes}; null si el servicio no está disponible. */
    Map explicacion(String dictamen, String motivo, List<Map> factores) {
        llamar('/v1/explicacion', [dictamen: dictamen, motivo: motivo ?: '',
                                   factores: factores.take(8).collect { [factor: it.factor as String, valor: it.valor as String, aporte: it.aporte ?: 0] }])
    }

    private Map llamar(String ruta, Map cuerpo) {
        if (!http) return null
        long inicio = System.nanoTime()
        String resultado = 'ok'
        try {
            http.post().uri(ruta).contentType(MediaType.APPLICATION_JSON).body(cuerpo).retrieve().body(Map)
        } catch (Exception e) {
            resultado = 'respaldo_glm'
            log.warn('scoring-ml no disponible ({}): se usa el modelo institucional', ManejoErrores.recortar(e.message))
            null
        } finally {
            if (registro) {
                Timer.builder('pjl_inferencia').description('Llamadas de core-api a scoring-ml (ASR-01: p95 < 300 ms)')
                        .tag('ruta', ruta).tag('resultado', resultado).publishPercentileHistogram()
                        .serviceLevelObjectives(java.time.Duration.ofMillis(300)).register(registro)
                        .record(System.nanoTime() - inicio, java.util.concurrent.TimeUnit.NANOSECONDS)
            }
        }
    }
}
