package ec.coop.pjl.credito

import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

/**
 * Las consultas con filtros opcionales están excluidas de FindSecBugs (config/spotbugs/spotbugs-exclude.xml) porque
 * solo concatenan condiciones constantes. Esta prueba sostiene esa exclusión: ningún valor del usuario llega al SQL.
 */
class FiltrosSqlTest {

    static final String ATAQUE = "X' OR 1=1 --"

    static class BdEspia extends Bd {
        String sql
        Map params

        BdEspia() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map params = [:]) {
            this.sql = sql
            this.params = params
            []
        }
    }

    final BdEspia bd = new BdEspia()

    private void sinAtaque(int enBind) {
        assertFalse(bd.sql.toUpperCase().contains('OR 1=1'), bd.sql)
        assertEquals(enBind, bd.params.values().count { it.toString().toUpperCase().contains('OR 1=1') })
    }

    @Test
    void 'bandeja pasa los filtros con bind'() {
        new SolicitudRepositorio(bd).bandeja([etapa: '3', estado: ATAQUE, idSocio: ATAQUE, activas: ATAQUE, q: ATAQUE])
        sinAtaque(3)
        assertEquals(3, bd.params.etapa)
        assertTrue(bd.sql.contains('FETCH FIRST 200 ROWS ONLY'))
    }

    @Test
    void 'bandeja solo acepta un limite numerico y lo acota'() {
        def repo = new SolicitudRepositorio(bd)
        assertThrows(NumberFormatException) { repo.bandeja([limite: ATAQUE]) }
        assertThrows(NumberFormatException) { repo.bandeja([etapa: ATAQUE]) }
        repo.bandeja([limite: 9999])
        assertTrue(bd.sql.contains('FETCH FIRST 500 ROWS ONLY'))
    }

    @Test
    void 'cartera pasa los filtros con bind'() {
        new CarteraRepositorio(bd).cartera([idSocio: ATAQUE, estado: ATAQUE, incluirCancelados: ATAQUE, fase: ATAQUE,
                                            categoria: ATAQUE, enMora: ATAQUE, q: ATAQUE])
        sinAtaque(5)
        assertTrue(bd.sql.contains('FROM v_cartera '))
    }

    @Test
    void 'alertas pasa el credito con bind'() {
        new CarteraRepositorio(bd).alertas([idCredito: ATAQUE])
        sinAtaque(1)
        new CarteraRepositorio(bd).alertas()
        assertTrue(bd.sql.contains("a.atendida = 'N'"))
    }

    @Test
    void 'linea de tiempo solo agrega una condicion constante'() {
        def repo = new SolicitudRepositorio(bd)
        repo.lineaTiempo(7L, true)
        assertTrue(bd.sql.contains("AND visible_socio = 'S'"))
        repo.lineaTiempo(7L, false)
        assertFalse(bd.sql.contains('visible_socio'))
        assertEquals([id: 7L], bd.params)
    }
}
