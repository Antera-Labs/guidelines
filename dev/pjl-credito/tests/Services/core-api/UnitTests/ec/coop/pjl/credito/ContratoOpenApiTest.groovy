package ec.coop.pjl.credito

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.yaml.snakeyaml.Yaml

import java.nio.file.Files
import java.nio.file.Path

import static org.junit.jupiter.api.Assertions.assertEquals

/**
 * El contrato compartido (src/Shared/contracts/openapi-v1.yaml, SAD §2 y §8) debe describir
 * exactamente los endpoints /api/v1 de los controladores: ni uno de más ni uno de menos.
 * Si falla, actualiza scripts/generar_contratos.py y ejecútalo.
 */
class ContratoOpenApiTest {

    static final String PREFIJO = '/api/v1'

    Set<String> operacionesDelCodigo() {
        def escaner = new ClassPathScanningCandidateComponentProvider(false)
        escaner.addIncludeFilter(new AnnotationTypeFilter(RestController))
        Set<String> ops = new TreeSet<>()
        escaner.findCandidateComponents('ec.coop.pjl.credito').each { bd ->
            Class<?> c = Class.forName(bd.beanClassName)
            def base = AnnotatedElementUtils.findMergedAnnotation(c, RequestMapping)
            List<String> prefijos = base?.path()?.toList() ?: ['']
            c.declaredMethods.each { m ->
                def rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping)
                if (!rm) return
                List<String> rutas = rm.path().toList() ?: ['']
                prefijos.each { p ->
                    rutas.each { r ->
                        String completa = (p + r).replaceAll('/+$', '')
                        if (!completa.startsWith(PREFIJO)) return // simulador y actuator quedan fuera
                        rm.method().each { verbo -> ops << "${verbo.name().toLowerCase()} ${completa.substring(PREFIJO.length())}".toString() }
                    }
                }
            }
        }
        ops
    }

    Set<String> operacionesDelContrato() {
        Path yaml = Path.of('../../Shared/contracts/openapi-v1.yaml')
        Map doc = new Yaml().load(Files.readString(yaml))
        assertEquals(PREFIJO, doc.servers[0].url)
        Set<String> ops = new TreeSet<>()
        (doc.paths as Map<String, Map>).each { ruta, verbos -> verbos.keySet().each { v -> ops << "${v} ${ruta}".toString() } }
        ops
    }

    @Test
    void elContratoCubreTodosLosEndpoints() {
        def codigo = operacionesDelCodigo()
        def contrato = operacionesDelContrato()
        assertEquals([], (codigo - contrato).toList(), 'Endpoints sin contrato en openapi-v1.yaml')
        assertEquals([], (contrato - codigo).toList(), 'Operaciones del contrato que core-api no expone')
    }
}
