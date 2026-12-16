package ec.coop.pjl.credito

import ec.coop.pjl.credito.control.ContabilidadServicio
import ec.coop.pjl.credito.integracion.BandejaSalida
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.*

/** [Objetivo] INT-06: contrato de los movimientos contables (partida doble por concepto, sin inventar cuentas). */
class ContabilidadTest {

    static BigDecimal suma(List<Map> partidas, String naturaleza) { (partidas.findAll { it.naturaleza == naturaleza }*.valor.sum() ?: 0.0G) as BigDecimal }

    static Map datos(String movimiento, List<Map> partidas) {
        [movimiento: movimiento, referencia: 'OP-00000001', idCredito: 1, fecha: '2026-12-15', moneda: 'USD', planCuentas: ContabilidadServicio.PLAN, partidas: partidas]
    }

    @Test
    void elDesembolsoCuadraYCumpleElContrato() {
        // Novación de 5.000 con desgravamen de 61,50 y 1.800,25 de la operación de origen; 100 de otros débitos
        List<Map> p = ContabilidadServicio.partidasDesembolso(5000.0G, 3038.25G, 61.50G, 1800.25G)
        assertEquals(0, suma(p, 'DEBE').compareTo(suma(p, 'HABER')))
        assertEquals(0, 100.0G.compareTo(p.find { it.concepto == 'OTROS_DEBITOS' }.valor as BigDecimal))
        Map e = BandejaSalida.sobre('MovimientoContable', 'OP-00000001', datos('DESEMBOLSO', p), 'corr-contable')
        assertEquals('ec.coop.pjl.credito.MovimientoContable.v1', e.type)
        // Operación original sin débitos: solo cartera contra el depósito del socio
        assertEquals(['CARTERA_DE_CREDITO', 'DEPOSITO_DEL_SOCIO'], ContabilidadServicio.partidasDesembolso(900.0G, 900.0G, 0.0G, 0.0G)*.concepto)
    }

    @Test
    void acreditarMasQueElNetoNoSeContabiliza() {
        assertThrows(IllegalStateException) { ContabilidadServicio.partidasDesembolso(1000.0G, 1000.0G, 10.0G, 0.0G) }
    }

    @Test
    void elPagoCuadraYSuOrigenDependeDelCanal() {
        List<Map> p = ContabilidadServicio.partidasPago('MOVIL', 105.0G, 80.0G, 24.5G, 0.5G)
        assertEquals('DEPOSITO_DEL_SOCIO', p[0].concepto)
        assertEquals('CAJA', ContabilidadServicio.partidasPago('VENTANILLA', 80.0G, 80.0G, 0.0G, 0.0G)[0].concepto)
        assertNotNull(BandejaSalida.sobre('MovimientoContable', 'PAGO-1', datos('PAGO', p), 'corr-contable'))
        assertThrows(IllegalStateException) { ContabilidadServicio.partidasPago('MOVIL', 105.0G, 80.0G, 24.5G, 0.0G) }
    }

    @Test
    void laProvisionEsUnSaldoPorCategoriaYNoAdmiteOtraCuenta() {
        Map d = [periodo: '2026-12', fecha: '2026-12-15', moneda: 'USD', planCuentas: ContabilidadServicio.PLAN, total: 12.5G,
                 categorias: [[categoria: 'A', creditos: 3, exposicion: 1000.0G, perdidaEsperada: 12.5G]]]
        assertNotNull(BandejaSalida.sobre('ProvisionCalculada', 'PROV-2026-12', d, 'corr-contable'))
        assertThrows(IllegalStateException) { BandejaSalida.sobre('ProvisionCalculada', 'PROV-2026-12', d + [planCuentas: '1.4.01'], 'corr-contable') }
    }

    @Test
    void sinMensajeriaNoHaceNada() {
        def c = new ContabilidadServicio(null, new BandejaSalida(null, false))
        assertEquals(0, 0.0G.compareTo(c.saldoOrigen(1)))
        c.desembolso(1, 'OP-1', 10.0G, 10.0G, 0.0G)
        c.pago(1)
        c.provision('2026-12', [])
    }
}
