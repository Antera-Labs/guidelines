package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.BloqueoAcceso
import groovy.json.JsonSlurper
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.web.filter.OncePerRequestFilter

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** La aplicación completa, sin base y con PJL_PROXIES_CONFIABLES vacía: lo que responde antes de llegar a Oracle. */
class ArranqueConfiguradoTest {

    static final String CEDULA = '1145525752'
    static ConfigurableApplicationContext app
    static String salidaDelArranque

    /** Devuelve la IP que ven la bitácora y los topes. */
    static class IpVista {
        @Bean
        OncePerRequestFilter ipVista() {
            new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
                    res.setHeader('X-Ip-Vista', req.remoteAddr)
                    cadena.doFilter(req, res)
                }
            }
        }
    }

    @BeforeAll
    static void arrancar() {
        def consola = System.out
        def copia = new ByteArrayOutputStream()
        System.out = new PrintStream(copia, true, 'UTF-8')
        try {
            app = new SpringApplicationBuilder(CoreApiApplication, IpVista)
                    .initializers({ c -> LoggerFactory.getLogger('arranque').warn('primer mensaje {}', CEDULA) } as ApplicationContextInitializer)
                    .run('--server.port=0', '--spring.profiles.active=simulador', '--pjl.programador.activo=false', '--pjl.avisos.intervalo-ms=600000',
                            '--spring.datasource.url=jdbc:oracle:thin:@//127.0.0.1:1/NADA', '--spring.datasource.hikari.connection-timeout=300',
                            '--PJL_PROXIES_CONFIABLES=')
        } finally {
            System.out = consola
            salidaDelArranque = copia.toString('UTF-8')
        }
    }

    @AfterAll
    static void parar() { app?.close() }

    private static HttpResponse<String> enviar(String ruta, String cuerpo, String tipo = 'application/json', Map<String, String> cabeceras = [:]) {
        def p = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${app.environment.getProperty('local.server.port')}${ruta}"))
                .header('Content-Type', tipo).POST(HttpRequest.BodyPublishers.ofString(cuerpo))
        cabeceras.each { k, v -> p.header(k, v) }
        HttpClient.newHttpClient().send(p.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    void sinProxiesDeConfianzaValeLaIpDeLaConexionYElTopePorIpNoActua() {
        def r = enviar('/api/v1/auth/login', '{', 'application/json', ['X-Forwarded-For': '203.0.113.9'])
        assertEquals('127.0.0.1', r.headers().firstValue('X-Ip-Vista').get())
        assertFalse(app.getBean(BloqueoAcceso).distingueIp())
    }

    @Test
    void losDatosMalFormadosSinSesionResponden4xx() {
        [['/api/v1/auth/login', '{', 'application/json'], ['/api/v1/auth/login', '[]', 'application/json'],
         ['/api/v1/auth/login', 'x', 'multipart/form-data'],
         ['/api/v1/info/simulacion', '{"idProducto":{"a":1},"monto":1000,"plazoMeses":12}', 'application/json'],
         ['/api/v1/info/simulacion', '{"idProducto":1,"monto":"diez","plazoMeses":12}', 'application/json']].each { ruta, cuerpo, tipo ->
            def r = enviar(ruta, cuerpo, tipo)
            assertTrue(r.statusCode() in [400, 415, 422], "${ruta} ${cuerpo} ${tipo}: ${r.statusCode()} ${r.body()}")
            ['java', 'groovy', 'springframework', 'For input'].each { assertFalse(r.body().contains(it), r.body()) }
        }
    }

    @Test
    void elIdentificadorDeNginxEsElDeLaCorrelacion() {
        def correlacion = { Map c -> enviar('/api/v1/auth/login', '{', 'application/json', c).headers().firstValue('X-Correlation-Id').get() }
        assertEquals('a1b2c3d4e5f6a7b8', correlacion(['X-Request-Id': 'a1b2c3d4e5f6a7b8']))
        assertEquals('app-nativa-0001', correlacion(['X-Request-Id': 'a1b2c3d4e5f6a7b8', 'X-Correlation-Id': 'app-nativa-0001']))
        assertFalse(correlacion(['X-Request-Id': '<script>alert(1)']).contains('<'))
    }

    @Test
    void losPrimerosMensajesDelArranqueTambienSeEnmascaran() {
        assertTrue(salidaDelArranque.contains('primer mensaje 11******52'), salidaDelArranque.take(2000))
        assertFalse(salidaDelArranque.contains(CEDULA))
    }

    @Test
    void elErrorNoRepiteLoEnviado() {
        def r = enviar('/api/v1/auth/login', '{"usuario": Jimenez}')
        assertEquals([400, 'DATO_NO_VALIDO'], [r.statusCode(), (new JsonSlurper().parseText(r.body()) as Map).codigo])
        assertFalse(r.body().contains('Jimenez'))
    }
}
