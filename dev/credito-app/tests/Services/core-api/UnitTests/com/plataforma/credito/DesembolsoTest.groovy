package com.plataforma.credito

import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.control.MotorScoring
import com.plataforma.credito.control.SolicitudServicio
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

import static org.junit.jupiter.api.Assertions.*

/** T01 (desembolso idempotente), C1 (condiciones del comité) y C2 (garantías antes de desembolsar). */
class DesembolsoTest {

    CoreFalso core = new CoreFalso()
    BdFalsa bd = new BdFalsa()
    SolicitudesFalsas repo = new SolicitudesFalsas()
    SolicitudServicio servicio = new SolicitudServicio(bd, repo, new SociosFalsos(), new CatalogoFalso(),
            new MotorScoring(20000.0G, 'logit-credito-v1.2'), core, null, null, null, new TxFalsa())

    @BeforeEach
    void enlazar() { bd.solicitudes = repo }

    @AfterEach
    void ningunaLlamadaAlCoreConTransaccionAbierta() {
        assertEquals([], core.llamadasEnTransaccion)
    }

    @Test
    void desembolsoNormalAcreditaYRegistraUnaVez() {
        Map r = servicio.desembolsar(10L)
        assertEquals('DESEMBOLSADA', repo.fila.estado)
        assertEquals(1, core.acreditacionesAplicadas)
        assertEquals(1, bd.creditosCreados)
        assertEquals('OP-00000501', r.numeroOperacion)
    }

    @Test
    void timeoutTrasAcreditarYReintentoAcreditanUnaSolaVez() {
        core.timeoutsTrasAplicar = 1
        def e = assertThrows(ErrorNegocio) { servicio.desembolsar(10L) }
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, e.estado)
        assertEquals('DESEMBOLSO_PENDIENTE', e.codigo)
        assertEquals('DESEMBOLSANDO', repo.fila.estado)
        assertEquals(0, bd.creditosCreados)

        servicio.desembolsar(10L)
        assertEquals('DESEMBOLSADA', repo.fila.estado)
        assertEquals(1, core.acreditacionesAplicadas)
        assertEquals(1, bd.creditosCreados)
    }

    @Test
    void laConciliacionRegistraElCreditoSiElCoreAcredito() {
        core.timeoutsTrasAplicar = 1
        assertThrows(ErrorNegocio) { servicio.desembolsar(10L) }
        servicio.conciliarDesembolsos(0)
        assertEquals('DESEMBOLSADA', repo.fila.estado)
        assertEquals(1, core.acreditacionesAplicadas)
        assertEquals(1, bd.creditosCreados)
    }

    @Test
    void laConciliacionDevuelveAAprobadaSiElCoreNoAcredito() {
        core.timeoutsSinAplicar = 1
        assertThrows(ErrorNegocio) { servicio.desembolsar(10L) }
        servicio.conciliarDesembolsos(0)
        assertEquals('APROBADA', repo.fila.estado)
        assertNull(repo.fila.claveDesembolso)
        assertEquals(0, core.acreditacionesAplicadas)
        assertEquals(0, bd.creditosCreados)
    }

    @Test
    void sinGarantiasConstituidasNoSeDesembolsa() {
        repo.condicionFila.garantiasConstituidas = false
        def e = assertThrows(ErrorNegocio) { servicio.desembolsar(10L) }
        assertTrue(e.message.contains('garantías'))
        assertEquals('APROBADA', repo.fila.estado)
        assertEquals(0, core.acreditacionesAplicadas)
    }

    @Test
    void comiteNoApruebaMasDeLoSolicitadoNiUnPlazoFueraDelProducto() {
        repo.fila.estado = 'EN_COMITE'
        def monto = assertThrows(ErrorNegocio) {
            servicio.resolverComite(10L, [dictamen: 'APROBADO', motivo: 'Capacidad suficiente con garante', montoAprobado: 9000])
        }
        assertTrue(monto.message.contains('no puede superar el solicitado'))
        def plazo = assertThrows(ErrorNegocio) {
            servicio.resolverComite(10L, [dictamen: 'APROBADO', motivo: 'Capacidad suficiente con garante', plazoMeses: 120])
        }
        assertTrue(plazo.message.contains('plazo máximo'))
        assertEquals(0, bd.escrituras)
    }
}
