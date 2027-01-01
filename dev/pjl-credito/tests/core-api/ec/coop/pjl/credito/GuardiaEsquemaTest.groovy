package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertSame
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.config.GuardiaEsquema
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.mock.env.MockEnvironment

/** core-api no opera en producción sobre un esquema sin migrar. */
class GuardiaEsquemaTest {

    static class BdVersion extends Bd {
        Closure<List<Map<String, Object>>> respuesta

        BdVersion(Closure<List<Map<String, Object>>> respuesta) {
            super(null)
            this.respuesta = respuesta
        }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) { respuesta(p) }
    }

    private static Entorno entorno(String nombre) { new Entorno(new MockEnvironment().withProperty('pjl.entorno', nombre)) }

    @Test
    void 'con la migracion aplicada arranca'() {
        new GuardiaEsquema(entorno('produccion'), new BdVersion({ Map p -> [[aplicada: p.m == GuardiaEsquema.MIGRACION ? 1 : 0]] }))
    }

    @Test
    void 'sin la migracion produccion se detiene y los demas entornos solo avisan'() {
        def sin = new BdVersion({ Map p -> [[aplicada: 0]] })
        assertTrue(assertThrows(IllegalStateException) { new GuardiaEsquema(entorno('produccion'), sin) }.message.contains(GuardiaEsquema.MIGRACION))
        new GuardiaEsquema(entorno('desarrollo'), sin)
    }

    @Test
    void 'una base que no responde no se toma por migrada'() {
        def caida = new DataAccessResourceFailureException('sin conexión')
        def error = assertThrows(IllegalStateException) { new GuardiaEsquema(entorno('produccion'), new BdVersion({ Map p -> throw caida })) }
        assertSame(caida, error.cause)
    }

    @Test
    void 'exige la ultima migracion del repositorio'() {
        def ultima = new File('../database/migraciones').list().findAll { it ==~ /\d{4}-.*\.sql/ && !(it ==~ /.*_(rollback|validacion|inspeccion)\.sql/) }.max()
        assertEquals("${GuardiaEsquema.MIGRACION}.sql".toString(), ultima)
    }
}
