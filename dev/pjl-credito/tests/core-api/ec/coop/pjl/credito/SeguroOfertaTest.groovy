package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus

/**
 * CU-4.3 (US-13): la oferta informa el seguro de desgravamen antes de que el socio la acepte. El valor sale del
 * parámetro institucional que usa el desembolso; sin tasa (A-02) queda en null, nunca en cero. Solo Oracle está simulado.
 */
class SeguroOfertaTest {

    static class BdFalsa extends Bd {
        Map oferta = [montoAprobado: 4500.0G, idProducto: 19L, tasaProducto: null, debitado: null]
        Object parametro
        String origen
        final List<Map> consultas = []

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('pkg_credito.parametro')) consultas << p
            if (sql.contains('parametro_origen')) return [[v: origen]]
            if (sql.contains('pkg_credito.parametro(')) return [[v: parametro]]
            if (sql.contains('SELECT * FROM tb_condicion_credito')) return oferta ? [[idSolicitud: 9L, montoAprobado: oferta.montoAprobado]] : []
            oferta ? [oferta] : []
        }
    }

    static class SinTransaccion extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { new Object() }
        @Override protected void doBegin(Object t, org.springframework.transaction.TransactionDefinition d) { }
        @Override protected void doCommit(DefaultTransactionStatus s) { }
        @Override protected void doRollback(DefaultTransactionStatus s) { }
    }

    final BdFalsa bd = new BdFalsa()
    final Entorno entorno = new Entorno(new MockEnvironment())
    final ParametroServicio parametros = new ParametroServicio(bd, entorno)
    final SolicitudServicio servicio = new SolicitudServicio(bd, new SolicitudRepositorio(bd), null, null,
            new EvaluacionServicio(bd, null, null, null, null, null, null, null, new SinTransaccion(), parametros, entorno),
            null, null, null, null, null, null)

    @Test
    void conTasaVigenteCalculaElValorSobreElMontoAprobado() {
        bd.parametro = 0.0123G; bd.origen = 'SINTETICO_UAT v1'
        assertEquals([tasa: 0.0123G, valor: 55.35G, origen: 'SINTETICO_UAT v1', debitado: false], parametros.seguroDesgravamen(9L))
        assertEquals([[c: 'TASA_DESGRAVAMEN', p: 19L]] * 2, bd.consultas*.subMap(['c', 'p']))
    }

    @Test
    void sinTasaDefinidaNoInventaUnValorNiLoDaPorCero() {
        assertEquals([tasa: null, valor: null, origen: null, debitado: false], parametros.seguroDesgravamen(9L))
        bd.parametro = 0.0G; bd.origen = 'OFICIAL v2'
        assertEquals(0.00G, parametros.seguroDesgravamen(9L).valor)
    }

    @Test
    void sinParametroUsaLaTasaDelProductoComoElDesembolso() {
        bd.oferta.tasaProducto = 0.01G
        assertEquals([tasa: 0.01G, valor: 45.00G, origen: 'tasa del producto', debitado: false], parametros.seguroDesgravamen(9L))
    }

    @Test
    void despuesDelDesembolsoInformaLoQueSeDebito() {
        bd.parametro = 0.05G; bd.oferta.debitado = 55.35G
        assertEquals([tasa: null, valor: 55.35G, origen: null, debitado: true], parametros.seguroDesgravamen(9L))
    }

    @Test
    void elSocioVeElSeguroEnSuOfertaSinElOrigenInterno() {
        bd.parametro = 0.0123G; bd.origen = 'SINTETICO_UAT v1'
        Map oferta = servicio.ofertaSocio(9L)
        assertEquals([4500.0G, 55.35G], [oferta.montoAprobado, oferta.seguroDesgravamen.valor])
        assertFalse(oferta.seguroDesgravamen.containsKey('origen'))
        bd.oferta = null
        assertNull(servicio.ofertaSocio(9L))
    }
}
