package ec.coop.pjl.credito.simulador

import groovy.util.logging.Slf4j
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/**
 * Los simuladores (core bancario, Registro Civil, buró, SB/SEPS, listas PLA/FT y nube privada) son solo para
 * desarrollo y UAT: no son integraciones reales. Si el perfil «simulador» se activa en producción (perfil
 * «produccion» o PJL_ENTORNO=produccion), core-api no arranca.
 */
@Slf4j
@Component
@Profile('simulador')
class GuardiaSimulador {

    static final List<String> PRODUCTIVOS = ['produccion', 'prod', 'production']

    GuardiaSimulador(Environment env) {
        String entorno = (env.getProperty('pjl.entorno') ?: 'desarrollo').toLowerCase()
        boolean perfilProductivo = env.activeProfiles.any { it.toLowerCase() in PRODUCTIVOS }
        if (entorno in PRODUCTIVOS || perfilProductivo) {
            throw new IllegalStateException('El perfil «simulador» no puede activarse en producción: configure las integraciones reales.')
        }
        log.warn('SIMULADORES ACTIVOS (entorno {}): las integraciones externas son simuladas, no reales.', entorno)
    }
}
