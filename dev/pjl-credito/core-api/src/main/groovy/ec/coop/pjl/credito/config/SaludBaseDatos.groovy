package ec.coop.pjl.credito.config

import groovy.transform.CompileStatic
import jakarta.annotation.PreDestroy
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.stereotype.Component

import java.sql.Connection
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * La base para la sonda de disponibilidad (grupo readiness; la de vida no la mira). Responde en un plazo fijo aunque la conexión
 * se quede colgada: la consulta va en otro hilo y no se la espera más.
 */
@CompileStatic
@Component('baseDatos')
class SaludBaseDatos implements HealthIndicator {

    static final long ESPERA_MS = 3000

    private final DataSource fuente
    // Hilos de plataforma: el controlador de Oracle bloquea dentro de «synchronized» y un hilo virtual retendría a su portador
    private final ExecutorService hilos = Executors.newCachedThreadPool({ Runnable r ->
        Thread t = new Thread(r, 'salud-base')
        t.daemon = true
        t
    } as ThreadFactory)

    SaludBaseDatos(DataSource fuente) { this.fuente = fuente }

    @Override
    Health health() {
        Future<Boolean> consulta = hilos.submit({
            Connection c = fuente.connection
            try {
                c.isValid(2)
            } finally {
                c.close()
            }
        } as Callable<Boolean>)
        try {
            return consulta.get(ESPERA_MS, TimeUnit.MILLISECONDS) ? Health.up().build() : Health.down().build()
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt()
        } catch (Exception ignored) {       // sin el detalle: la sonda es pública
            consulta.cancel(true)
        }
        Health.down().build()
    }

    @PreDestroy
    void cerrar() { hilos.shutdownNow() }
}
