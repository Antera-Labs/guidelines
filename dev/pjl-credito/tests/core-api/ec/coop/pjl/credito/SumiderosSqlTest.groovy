package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals

import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations

import java.lang.invoke.MethodType
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * FindSecBugs ignora en silencio un sumidero cuya firma ya no existe. Si cambia Bd o Spring y no se actualiza
 * config/spotbugs/sumideros-sql.txt, la CI dejaría de ver el SQL sin avisar: esta prueba lo impide.
 */
class SumiderosSqlTest {

    @Test
    void 'los sumideros declarados son exactamente los metodos que reciben SQL'() {
        List<String> declarados = new File('config/spotbugs/sumideros-sql.txt').readLines('UTF-8')
                .findAll { it && !it.startsWith('-') }
        def deBd = Bd.declaredMethods.findAll {
            Modifier.isPublic(it.modifiers) && it.name in ['lista', 'uno', 'valor', 'ejecutar', 'insertar', 'llamar', 'llamarNombrado']
        }
        def deSpring = NamedParameterJdbcOperations.methods.findAll { it.parameterTypes && it.parameterTypes[0] == String }

        assertEquals((deBd + deSpring).collect { sumidero(it) }.toSorted().join('\n'), declarados.toSorted().join('\n'))
    }

    private static String sumidero(Method m) {
        String firma = MethodType.methodType(m.returnType, m.parameterTypes).toMethodDescriptorString()
        "${m.declaringClass.name.replace('.', '/')}.${m.name}${firma}:${m.parameterCount - 1}".toString()
    }
}
