package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertSame
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.config.GuardiaCuentasDemostracion
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.mock.env.MockEnvironment

/** En producción, core-api solo arranca contra una base comprobada y sin cuentas de demostración. */
class CuentasDemostracionTest {

    static class BdCuentas extends Bd {
        Closure<List<Map<String, Object>>> respuesta
        List<String> consultas = []

        BdCuentas(Closure<List<Map<String, Object>>> respuesta) {
            super(null)
            this.respuesta = respuesta
        }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            consultas << sql
            respuesta()
        }
    }

    private static Entorno entorno(String nombre, String... perfiles) {
        def env = new MockEnvironment().withProperty('pjl.entorno', nombre)
        env.setActiveProfiles(perfiles)
        new Entorno(env)
    }

    private static BdCuentas conCuentas(Number n) { new BdCuentas({ [[cuentas: n]] }) }

    @Test
    void 'produccion se detiene si hay cuentas de demostracion, sin nombrarlas'() {
        [entorno('produccion'), entorno('PROD'), entorno('uat', 'produccion')].each { Entorno e ->
            def error = assertThrows(IllegalStateException) { new GuardiaCuentasDemostracion(e, conCuentas(11)) }
            assertTrue(error.message.contains('cuentas de demostración'))
            assertFalse(error.message.contains('@'))
        }
    }

    @Test
    void 'la consulta reconoce los dominios de los datos de prueba y no mira si la cuenta esta activa'() {
        def bd = conCuentas(0)
        new GuardiaCuentasDemostracion(entorno('produccion'), bd)
        assertEquals(1, bd.consultas.size())
        String datos = new File('../database/05_datos_prueba.sql').getText('UTF-8')
        List<String> dominios = (bd.consultas[0] =~ /%(@[a-z.-]+)'/).collect { (it as List)[1] as String }
        assertEquals(['@pjl-credito.test', '@correo.example'], dominios)
        dominios.each { assertTrue(datos.contains(it), it) }
        assertFalse(bd.consultas[0].toLowerCase().contains('activo'))
    }

    @Test
    void 'una base que no responde no se toma por una base limpia'() {
        def caida = new DataAccessResourceFailureException('sin conexión')
        def error = assertThrows(IllegalStateException) {
            new GuardiaCuentasDemostracion(entorno('produccion'), new BdCuentas({ throw caida }))
        }
        assertSame(caida, error.cause)
        assertTrue(error.message.contains('No se pudo comprobar'))
        assertThrows(IllegalStateException) { new GuardiaCuentasDemostracion(entorno('produccion'), new BdCuentas({ [] })) }
    }

    @Test
    void 'desarrollo y UAT usan los datos de prueba sin consulta previa'() {
        ['desarrollo', 'uat', 'uat-local'].each { String nombre ->
            def bd = conCuentas(71)
            new GuardiaCuentasDemostracion(entorno(nombre, 'simulador'), bd)
            assertEquals([], bd.consultas)
        }
    }

    @Configuration
    @Import([Entorno, GuardiaCuentasDemostracion])
    static class Aplicacion {
        @Bean
        Bd bd() { conCuentas(1) }
    }

    @Test
    void 'el arranque de Spring falla en produccion'() {
        def app = { new SpringApplicationBuilder(Aplicacion).web(WebApplicationType.NONE).logStartupInfo(false) }
        def error = assertThrows(Exception) { app().run('--pjl.entorno=produccion', '--spring.main.banner-mode=off').close() }
        Throwable raiz = error
        while (raiz.cause) raiz = raiz.cause
        assertTrue(raiz.message.contains('cuentas de demostración'))
        app().run('--pjl.entorno=uat', '--spring.main.banner-mode=off').close()
    }
}
