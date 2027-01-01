package ec.coop.pjl.credito.control

import groovy.transform.CompileStatic

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Deja anotar cada cosa una sola vez por ventana, para que insistir no llene la bitácora. Acotado: lleno, lo nuevo no se anota. */
@CompileStatic
class AnotacionUnica {

    private final Map<String, Long> vistas = new ConcurrentHashMap<>()
    private final AtomicLong ultimaLimpieza = new AtomicLong()

    int getTamano() { vistas.size() }

    boolean primeraVez(String clave) {
        long ahora = System.currentTimeMillis(), desde = ahora - BloqueoAcceso.VENTANA_MS
        if (vistas.size() >= BloqueoAcceso.MAX_IPS && !vistas.containsKey(clave)) {
            // Lleno: se limpia una vez por minuto como máximo
            long anterior = ultimaLimpieza.get()
            if (ahora - anterior > BloqueoAcceso.LIMPIEZA_MS && ultimaLimpieza.compareAndSet(anterior, ahora)) {
                vistas.values().removeIf { Long t -> t < desde }
            }
            if (vistas.size() >= BloqueoAcceso.MAX_IPS) return false
        }
        boolean primera = false
        vistas.compute(clave) { String k, Long t ->
            if (t != null && t >= desde) return t
            primera = true
            ahora
        }
        primera
    }
}
