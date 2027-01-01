package ec.coop.pjl.credito.control

import groovy.transform.CompileStatic
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component

/**
 * Contadores de seguridad para las alertas (Prometheus añade «_total»). Existen en cero desde el arranque, para que una regla no
 * dependa del primer incidente. Las etiquetas salen de listas cerradas: nunca un usuario, una IP ni un dato de la petición.
 */
@CompileStatic
@Component
class MetricasSeguridad {

    static final List<String> CANALES = ['web', 'movil', 'biometria']
    static final List<String> TIPOS = ['socio', 'expediente', 'credito', 'documento', 'listado']

    private final Map<String, Counter> ingresos, lecturas
    private final Counter bloqueos, denegados

    MetricasSeguridad(MeterRegistry registro) {
        ingresos = CANALES.collectEntries { String c ->
            [(c): Counter.builder('pjl_ingresos_fallidos').description('Ingresos rechazados').tag('canal', c).register(registro)]
        } as Map<String, Counter>
        lecturas = TIPOS.collectEntries { String t ->
            [(t): Counter.builder('pjl_lecturas_datos').description('Lecturas de datos personales por el personal').tag('tipo', t).register(registro)]
        } as Map<String, Counter>
        bloqueos = Counter.builder('pjl_bloqueos').description('Cuentas bloqueadas por intentos fallidos').register(registro)
        denegados = Counter.builder('pjl_accesos_denegados').description('Peticiones rechazadas con 403').register(registro)
    }

    void ingresoFallido(String canal) { ingresos.get(canal)?.increment() }

    void lectura(String tipo) { lecturas.get(tipo)?.increment() }

    void bloqueo() { bloqueos.increment() }

    void accesoDenegado() { denegados.increment() }
}
