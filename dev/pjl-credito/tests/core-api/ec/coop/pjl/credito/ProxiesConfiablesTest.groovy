package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals

import org.apache.catalina.connector.Connector
import org.apache.catalina.connector.Request
import org.apache.catalina.connector.Response
import org.apache.catalina.valves.RemoteIpValve
import org.apache.catalina.valves.ValveBase
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml

/**
 * IP del cliente detrás de los proxies (auditoría, consentimiento LOPDP, límite por IP de la
 * recuperación de clave). Prueba el RemoteIpValve de Tomcat, que activa
 * server.forward-headers-strategy=native, con las regex reales de application.yml y de los
 * dos Compose: un cliente de la LAN no puede falsificar su IP con X-Forwarded-For.
 */
class ProxiesConfiablesTest {

    static final File PRODUCTO = new File('..').canonicalFile

    static String porDefecto() {
        Map yml = new Yaml().load(new File(PRODUCTO, 'core-api/src/main/resources/application.yml').text) as Map
        String valor = yml.server.tomcat.remoteip.'internal-proxies'
        valor.substring('${PJL_PROXIES_CONFIABLES:'.length(), valor.length() - 1)
    }

    static String deCompose(String ruta) {
        Map compose = new Yaml().load(new File(PRODUCTO, ruta).text) as Map
        compose.services.'core-api'.environment.PJL_PROXIES_CONFIABLES
    }

    /** remoteAddr que ve la aplicación para una conexión desde «origen» con ese X-Forwarded-For. */
    static String ipVista(String proxies, String origen, String xff) {
        def valve = new RemoteIpValve(internalProxies: proxies)
        String vista = null
        valve.next = new ValveBase() {
            @Override
            void invoke(Request req, Response res) { vista = req.remoteAddr }
        }
        def req = new Request(new Connector(), new org.apache.coyote.Request())
        req.remoteAddr = origen
        req.remoteHost = origen
        if (xff) req.coyoteRequest.mimeHeaders.addValue('X-Forwarded-For').string = xff
        valve.invoke(req, null)
        vista
    }

    @Test
    void 'por defecto solo confía en loopback'() {
        String p = porDefecto()
        assertEquals('203.0.113.7', ipVista(p, '127.0.0.1', '203.0.113.7'))
        assertEquals('192.168.1.50', ipVista(p, '192.168.1.50', '8.8.8.8'))
        assertEquals('10.0.0.5', ipVista(p, '10.0.0.5', '8.8.8.8'))
    }

    @Test
    void 'compose de desarrollo: confía en el gateway y las SPA, no en la LAN ni en el host'() {
        String p = deCompose('docker-compose.yml')
        // gateway (172.29.10.10) sobrescribe el header con la IP real del cliente
        assertEquals('192.168.1.50', ipVista(p, '172.29.10.10', '192.168.1.50'))
        // un usuario de la LAN que llegara directo no puede falsificar su IP
        assertEquals('192.168.1.50', ipVista(p, '192.168.1.50', '8.8.8.8'))
        // tampoco desde el puente de Docker (127.0.0.1:8080 publicado) ni desde otro contenedor
        assertEquals('172.29.10.1', ipVista(p, '172.29.10.1', '8.8.8.8'))
        assertEquals('172.29.10.20', ipVista(p, '172.29.10.20', '8.8.8.8'))
        // el WAF (172.29.10.14) no habla con core-api: pasa por el gateway
        assertEquals('172.29.10.14', ipVista(p, '172.29.10.14', '8.8.8.8'))
    }

    @Test
    void 'compose del release: confía solo en los nginx de web-trx y app-socio'() {
        String p = deCompose('deployments/release/docker-compose.release.yaml')
        assertEquals('192.168.1.50', ipVista(p, '172.29.20.12', '192.168.1.50'))
        assertEquals('192.168.1.51', ipVista(p, '172.29.20.13', '192.168.1.51'))
        assertEquals('192.168.1.50', ipVista(p, '192.168.1.50', '8.8.8.8'))
        assertEquals('172.29.20.1', ipVista(p, '172.29.20.1', '8.8.8.8'))
    }

    @Test
    void 'el release limita el ritmo de peticiones igual que nginx en desarrollo'() {
        Map compose = new Yaml().load(new File(PRODUCTO, 'deployments/release/docker-compose.release.yaml').text) as Map
        String release = compose.configs.borde.content
        String plantilla = new File(PRODUCTO, 'nginx/limites.conf.template').text
        def reglas = { String t -> t.substring(t.indexOf('map $uri')).trim() }
        // Compose escribe $$ por $ y lleva el valor por defecto en la variable
        assertEquals(reglas(plantilla), reglas(release.replace('$$', '$').replaceAll(/:-[0-9a-z\/]+}/, '}')))
    }

    @Test
    void 'sin proxies de confianza vale la IP de la conexión y no la cabecera'() {
        assertEquals('10.0.0.9', ipVista('', '10.0.0.9', '203.0.113.7'))
    }
}
