package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.control.RelevoAvisos
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.time.LocalDateTime

/** Relevo por correo de los avisos al socio. Oracle y el servidor de correo están simulados. */
class RelevoAvisosTest {

    static class Tx implements PlatformTransactionManager {
        boolean abierta = false
        TransactionStatus getTransaction(TransactionDefinition d) { abierta = true; new SimpleTransactionStatus() }
        void commit(TransactionStatus s) { abierta = false }
        void rollback(TransactionStatus s) { abierta = false }
    }

    static class BdFalsa extends Bd {
        final List<Map> avisos = []
        final List<String> reservas = []
        long reloj = 0L

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            reservas << sql
            avisos.findAll { it.estado == 'PENDIENTE' && it.espera == 0 }.take(p.n as int)
                    .collect { [idAviso: it.idAviso, intentos: it.intentos] }
        }

        @Override
        Map uno(String sql, Map p = [:]) { new HashMap(avisos.find { it.idAviso == p.id }) }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            Map a = avisos.find { it.idAviso == p.id }
            if (sql.contains("AND estado_correo = 'PENDIENTE'") && (a.estado != 'PENDIENTE' || (p.reserva && a.proximoIntento != p.reserva))) return 0
            a.estado = p.e; a.intentos = p.i; a.espera = p.s; a.proximoIntento = ++reloj
            1
        }
    }

    final BdFalsa bd = new BdFalsa()
    final Tx tx = new Tx()
    Closure alEnviar
    final BloqueoAccesoTest.CorreoFalso smtp = new BloqueoAccesoTest.CorreoFalso() {
        @Override
        void send(jakarta.mail.internet.MimeMessage m) {
            assertFalse(tx.abierta, 'se envía sin transacción abierta')
            alEnviar?.call()
            super.send(m)
        }
    }

    private RelevoAvisos relevo(int maxIntentos = 3) {
        new RelevoAvisos(bd, new RecuperacionClaveServicio(bd, null, smtp, 'http://web.test', 'http://app.test', 'no-responder@pjl-credito.test', 30),
                tx, maxIntentos)
    }

    private Map aviso(Map cambios = [:]) {
        Map a = [idAviso: bd.avisos.size() + 1L, tipo: 'PAGO', resultado: 'RECHAZADO', referencia: 'APP-9 cuenta 2201000001', monto: 1234.5G,
                 ocurrido: LocalDateTime.of(2026, 12, 31, 9, 5), nombres: 'Eva', correo: 'eva@pjl-credito.test',
                 estado: 'PENDIENTE', intentos: 0, espera: 0] + cambios
        bd.avisos << a
        a
    }

    @Test
    void elCorreoDiceQueOcurrioSinDatosSensiblesNiEnlaces() {
        Map a = aviso()
        assertEquals(1, relevo().relevar(10))
        assertEquals('ENVIADO', a.estado)
        assertEquals(1, a.intentos)
        assertTrue(bd.reservas[0].contains('SKIP LOCKED'))
        String texto = smtp.textos[0]
        ['31/12/2026', '09:05', 'Pago', 'APP-9', '$1,234.50', 'Rechazado'].each { assertTrue(texto.contains(it), "${it}: ${texto}") }
        ['2201000001', 'http', 'eva@'].each { assertFalse(texto.contains(it), it) }
        assertEquals(0, relevo().relevar(10), 'no se envía dos veces')
    }

    @Test
    void unEnvioLentoNoDeshaceLoQueOtraReplicaYaEntrego() {
        Map a = aviso()
        alEnviar = { a.estado = 'ENVIADO'; smtp.caido = true }
        relevo(1).relevar(10)
        assertEquals('ENVIADO', a.estado)
        Map b = aviso()
        alEnviar = { b.proximoIntento = -1L }
        relevo(1).relevar(10)
        assertEquals(['PENDIENTE', 0], [b.estado, b.intentos], 'otra réplica lo volvió a reservar')
        smtp.caido = false
        b.espera = 0
        assertEquals(1, relevo().relevar(10))
        assertEquals('ENVIADO', b.estado, 'lo entregado se anota aunque la reserva haya vencido')
    }

    @Test
    void sinCorreoNoHayEnvio() {
        Map a = aviso(correo: null)
        assertEquals(0, relevo().relevar(10))
        assertEquals('SIN_CORREO', a.estado)
        assertEquals([], smtp.textos)
    }

    @Test
    void elFalloSeReintentaConEsperaCrecienteYAlMaximoQuedaFallido() {
        smtp.caido = true
        Map a = aviso(monto: null, tipo: 'INGRESO', resultado: 'REALIZADO')
        def esperas = []
        2.times {
            relevo().relevar(10)
            assertEquals('PENDIENTE', a.estado)
            esperas << a.espera
            a.espera = 0
        }
        relevo().relevar(10)
        assertEquals(['FALLIDO', 3], [a.estado, a.intentos])
        assertEquals([30L, 60L], esperas)
        assertEquals(3600L, RelevoAvisos.esperaSegundos(50))
    }
}
