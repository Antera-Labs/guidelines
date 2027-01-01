package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

import io.micrometer.core.instrument.MeterRegistry
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** La aplicación completa contra una base que acepta la conexión y no contesta nunca. */
class BaseColgadaTest {

    static ServerSocket base
    static final List<Socket> ABIERTAS = [].asSynchronized()
    static ConfigurableApplicationContext app

    @BeforeAll
    static void arrancar() {
        base = new ServerSocket(0, 50, InetAddress.loopbackAddress)
        Thread.ofVirtual().start {
            try {
                while (true) ABIERTAS << base.accept()
            } catch (IOException ignored) { }
        }
        app = new SpringApplicationBuilder(CoreApiApplication).logStartupInfo(false).run('--server.port=0', '--spring.profiles.active=simulador', '--pjl.programador.activo=false',
                "--spring.datasource.url=jdbc:oracle:thin:@//127.0.0.1:${base.localPort}/COLGADA".toString(), '--pjl.avisos.intervalo-ms=600000')
        // Se mide con la aplicación ya en marcha: las sondas se repiten y el arranque del servlet no cuenta
        pedir('/actuator/health/liveness')
        pedir('/api/v1/auth/login', '{')
    }

    @AfterAll
    static void parar() {
        base?.close()
        ABIERTAS.each { it.close() }
        app?.close()
    }

    private static List pedir(String ruta, String cuerpo = null) {
        def peticion = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${app.environment.getProperty('local.server.port')}${ruta}"))
                .timeout(Duration.ofSeconds(30))
        if (cuerpo) peticion.header('Content-Type', 'application/json').POST(HttpRequest.BodyPublishers.ofString(cuerpo))
        long inicio = System.nanoTime()
        def respuesta = HttpClient.newHttpClient().send(peticion.build(), HttpResponse.BodyHandlers.ofString())
        [respuesta.statusCode(), (System.nanoTime() - inicio).intdiv(1_000_000L), respuesta.body()]
    }

    @Test
    void laSondaDeDisponibilidadRespondeQueNoEnMenosDe5Segundos() {
        def (estado, ms) = pedir('/actuator/health/readiness')
        assertEquals(503, estado)
        assertTrue(ms < 5000, "${ms} ms")
    }

    @Test
    void laSondaDeVidaNoDependeDeLaBase() {
        def (estado, ms) = pedir('/actuator/health/liveness')
        assertEquals(200, estado)
        assertTrue(ms < 2000, "${ms} ms")
    }

    @Test
    void unaPeticionRecibe503ExplicitoSinEsperar() {
        def (estado, ms, cuerpo) = pedir('/api/v1/auth/login', '{"usuario":"analista","clave":"Pjl.2026","app":"web"}')
        assertEquals(503, estado)
        assertTrue(cuerpo.toString().contains('BASE_DE_DATOS'), cuerpo.toString())
        assertTrue(ms < 8000, "${ms} ms")
    }

    @Test
    void lasMetricasDeSeguridadExistenEnCeroDesdeElArranque() {
        def registro = app.getBean(MeterRegistry)
        def series = { String nombre, String etiqueta ->
            registro.find(nombre).counters().findAll { it.count() == 0d }.collect { etiqueta ? it.id.getTag(etiqueta) : nombre }.toSorted()
        }
        assertEquals(['biometria', 'movil', 'web'], series('pjl_ingresos_fallidos', 'canal'))
        assertEquals(['pjl_bloqueos'], series('pjl_bloqueos', null))
        assertEquals(['pjl_accesos_denegados'], series('pjl_accesos_denegados', null))
        assertEquals(['credito', 'documento', 'expediente', 'listado', 'socio'], series('pjl_lecturas_datos', 'tipo'))
    }
}
