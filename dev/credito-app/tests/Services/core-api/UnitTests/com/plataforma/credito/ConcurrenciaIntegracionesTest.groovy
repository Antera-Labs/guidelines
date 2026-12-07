package com.plataforma.credito

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.integracion.ClienteHttp
import org.junit.jupiter.api.Test

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import static org.junit.jupiter.api.Assertions.*

class ConcurrenciaIntegracionesTest {

    private static class ClienteDePrueba extends ClienteHttp {
        ClienteDePrueba(String nombre) { super('http://localhost', nombre, 1000, 1000) }

        String consultar(Closure<String> accion) { llamar(true, accion) }
    }

    @Test
    void saturarUnSistemaNoAgotaElCupoDeOtro() {
        def core = new ClienteDePrueba('core')
        def nube = new ClienteDePrueba('nube')
        def iniciadas = new CountDownLatch(8)
        def liberar = new CountDownLatch(1)
        def ejecutor = Executors.newFixedThreadPool(8)
        try {
            def pendientes = (1..8).collect {
                ejecutor.submit({
                    core.consultar {
                        iniciadas.countDown()
                        assertTrue(liberar.await(10, TimeUnit.SECONDS))
                        'ok'
                    }
                } as Callable<String>)
            }
            assertTrue(iniciadas.await(5, TimeUnit.SECONDS))
            def error = assertThrows(ErrorIntegracion) { core.consultar { 'sin cupo' } }
            assertEquals('Servicio temporalmente degradado.', error.message)
            assertEquals('ok', nube.consultar { 'ok' })
            liberar.countDown()
            pendientes.each { assertEquals('ok', it.get(5, TimeUnit.SECONDS)) }
            assertEquals('ok', core.consultar { 'ok' })
        } finally {
            liberar.countDown()
            ejecutor.shutdownNow()
        }
    }
}
