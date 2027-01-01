package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals

import ec.coop.pjl.credito.config.SaludBaseDatos
import org.junit.jupiter.api.Test
import org.springframework.boot.health.contributor.Status

import java.sql.Connection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/** Una ráfaga de sondas con la base colgada no toma más de una conexión, y la sonda se recupera con la base. */
class SaludBaseDatosTest {

    @Test
    void lasSondasSimultaneasCompartenUnaConsulta() {
        def pedidas = new AtomicInteger()
        def colgada = new CountDownLatch(1)
        def conexion = [isValid: { int s -> true }, close: { }] as Connection
        def salud = new SaludBaseDatos([getConnection: { -> pedidas.incrementAndGet(); colgada.await(); conexion }] as DataSource)
        def hilos = Executors.newFixedThreadPool(20)
        try {
            def estados = (1..20).collect { hilos.submit({ salud.health().status } as java.util.concurrent.Callable) }*.get()
            assertEquals([Status.DOWN] as Set, estados as Set)
            assertEquals(1, pedidas.get())
            colgada.countDown()
            assertEquals(Status.UP, salud.health().status)
        } finally {
            hilos.shutdownNow()
            salud.cerrar()
        }
    }
}
