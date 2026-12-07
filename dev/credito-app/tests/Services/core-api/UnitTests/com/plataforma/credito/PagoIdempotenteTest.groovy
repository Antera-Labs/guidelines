package com.plataforma.credito

import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.control.CarteraServicio
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpStatus

import static org.junit.jupiter.api.Assertions.*

/** T02: pago móvil idempotente con reverso confiable. */
class PagoIdempotenteTest {

    CoreFalso core = new CoreFalso()
    BdFalsa bd = new BdFalsa()
    IntentosFalsos intentos = new IntentosFalsos()
    CarteraServicio servicio = new CarteraServicio(bd, new CarteraFalsa(), null, new SociosFalsos(), core, intentos, new TxFalsa())

    @AfterEach
    void ningunaLlamadaAlCoreConTransaccionAbierta() {
        assertEquals([], core.llamadasEnTransaccion)
    }

    private Map pagar(String clave, BigDecimal monto = 50.0G) { servicio.pagar(1L, monto, 'MOVIL', 7L, clave) }

    @Test
    void mismaClaveNoDebitaNiRegistraDosVeces() {
        Map primero = pagar('clave-0001')
        Map repetido = pagar('clave-0001')
        assertEquals(1, core.debitosAplicados)
        assertEquals(1, bd.pagosRegistrados)
        assertEquals(primero.idPago, repetido.idPago)
        assertEquals('APP-clave-0001', primero.referencia)
    }

    @Test
    void movilSinClaveSeRechaza() {
        assertThrows(IllegalArgumentException) { pagar(null) }
        assertThrows(IllegalArgumentException) { pagar('corta') }
        assertEquals(0, core.debitosAplicados)
    }

    @Test
    void mismaClaveConOtroMontoSeRechaza() {
        pagar('clave-0002')
        def e = assertThrows(ErrorNegocio) { pagar('clave-0002', 60.0G) }
        assertEquals('CLAVE_REUTILIZADA', e.codigo)
        assertEquals(1, core.debitosAplicados)
    }

    @Test
    void montoMayorAlAdeudadoNoSeDebita() {
        assertThrows(ErrorNegocio) { pagar('clave-0003', 1500.0G) }
        assertEquals(0, core.debitosAplicados)
    }

    @Test
    void siElRegistroFallaSeReversaElDebito() {
        bd.fallarRegistroPago = true
        assertThrows(DataAccessException) { pagar('clave-0004') }
        assertEquals('FALLIDO', intentos.porClave('clave-0004').estado)
        assertNotNull(core.operaciones['REV-APP-clave-0004'])
        // Reintento con la misma clave: no vuelve a debitar y explica que el valor se devolvió
        def e = assertThrows(ErrorNegocio) { pagar('clave-0004') }
        assertEquals('PAGO_FALLIDO', e.codigo)
        assertEquals(1, core.debitosAplicados)
    }

    @Test
    void siRegistroYReversoFallanQuedaReversoPendienteYLaConciliacionDevuelveElDinero() {
        bd.fallarRegistroPago = true
        core.fallarReversos = true
        assertThrows(DataAccessException) { pagar('clave-0005') }
        Map intento = intentos.porClave('clave-0005')
        assertEquals('REVERSO_PENDIENTE', intento.estado)
        assertEquals(1, intento.intentosReverso)
        assertNull(core.operaciones['REV-APP-clave-0005'])

        core.fallarReversos = false
        servicio.conciliarPagos(0)
        assertEquals('FALLIDO', intentos.porClave('clave-0005').estado)
        assertNotNull(core.operaciones['REV-APP-clave-0005'])
        assertEquals(0, bd.pagosRegistrados)
    }

    @Test
    void debitoSinConfirmarQuedaPendienteYLaConciliacionLoRegistra() {
        core.timeoutsTrasAplicar = 1
        def e = assertThrows(ErrorNegocio) { pagar('clave-0006') }
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, e.estado)
        assertEquals('PAGO_PENDIENTE', e.codigo)

        def enProceso = assertThrows(ErrorNegocio) { pagar('clave-0006') }
        assertEquals('PAGO_EN_PROCESO', enProceso.codigo)

        servicio.conciliarPagos(0)
        assertEquals('REGISTRADO', intentos.porClave('clave-0006').estado)
        Map r = pagar('clave-0006')
        assertNotNull(r.idPago)
        assertEquals(1, core.debitosAplicados)
        assertEquals(1, bd.pagosRegistrados)
    }

    @Test
    void debitoQueNuncaLlegoAlCoreSeCierraSinCobrar() {
        core.timeoutsSinAplicar = 1
        assertThrows(ErrorNegocio) { pagar('clave-0007') }
        servicio.conciliarPagos(0)
        assertEquals('FALLIDO', intentos.porClave('clave-0007').estado)
        assertEquals(0, core.debitosAplicados)
        assertEquals(0, bd.pagosRegistrados)
    }

    @Test
    void creditoAjenoRespondeComoInexistente() {
        // M4: 404 y no 403, para no revelar que el crédito existe
        def e = assertThrows(ErrorNegocio) { servicio.pagar(1L, 50.0G, 'MOVIL', 99L, 'clave-0008') }
        assertEquals(HttpStatus.NOT_FOUND, e.estado)
        assertEquals(0, core.debitosAplicados)
    }

    @Test
    void ventanillaSinClaveGeneraUna() {
        Map r = servicio.pagar(1L, 20.0G, 'VENTANILLA', null, null)
        assertTrue((r.referencia as String).startsWith('VEN-'))
        assertEquals(0, core.debitosAplicados)
        assertEquals(1, bd.pagosRegistrados)
    }
}
