package ec.coop.pjl.credito.comun

import groovy.transform.CompileStatic
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/**
 * Entorno de ejecución. Producción = perfil «produccion» / «prod» / «production» o PJL_ENTORNO=produccion
 * (mismo criterio que GuardiaSimulador). Fuera de producción (desarrollo, UAT) se admiten parámetros
 * SINTETICO_UAT; en producción solo cuentan los OFICIALES y su ausencia bloquea decisiones financieras.
 */
@CompileStatic
@Component
class Entorno {

    static final List<String> PRODUCTIVOS = ['produccion', 'prod', 'production']

    final boolean produccion
    final String nombre

    Entorno(Environment env) {
        nombre = (env.getProperty('pjl.entorno') ?: 'desarrollo').toLowerCase()
        produccion = nombre in PRODUCTIVOS || env.activeProfiles.any { String p -> p.toLowerCase() in PRODUCTIVOS }
    }

    /** Valor del indicador p_admite_sintetico de PKG_CREDITO. */
    String admiteSintetico() { produccion ? 'N' : 'S' }
}
