package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.Entorno
import groovy.transform.CompileStatic
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.context.EnvironmentAware
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/**
 * core-api no supone dónde corre: sin un perfil explícito, o con un perfil o un PJL_ENTORNO que no conoce, no arranca. Un
 * nombre mal escrito no puede convertir una producción en un entorno de pruebas. Se comprueba antes de crear ningún componente.
 */
@Component
@CompileStatic
class GuardiaEntorno implements BeanFactoryPostProcessor, EnvironmentAware {

    /** Entornos que no son producción. uat-local es el clúster de deployments/kind-local. */
    static final List<String> DE_PRUEBA = ['desarrollo', 'uat', 'uat-local']
    private static final List<String> ENTORNOS = DE_PRUEBA + Entorno.PRODUCTIVOS
    private static final List<String> PERFILES = ['simulador'] + ENTORNOS

    private Environment env

    @Override
    void setEnvironment(Environment environment) { env = environment }

    @Override
    void postProcessBeanFactory(ConfigurableListableBeanFactory fabrica) { comprobar(env) }

    static void comprobar(Environment env) {
        List<String> perfiles = env.activeProfiles as List<String>
        if (perfiles.empty || perfiles.any { String p -> !(p.toLowerCase(Locale.ROOT) in PERFILES) }) {
            throw new IllegalStateException("SPRING_PROFILES_ACTIVE debe nombrar el perfil de ejecución (${PERFILES.join(', ')}): core-api no arranca sin él.".toString())
        }
        String entorno = env.getProperty('pjl.entorno')
        if (entorno && !(entorno.toLowerCase(Locale.ROOT) in ENTORNOS)) {
            throw new IllegalStateException("PJL_ENTORNO debe ser uno de: ${ENTORNOS.join(', ')}.".toString())
        }
    }
}
