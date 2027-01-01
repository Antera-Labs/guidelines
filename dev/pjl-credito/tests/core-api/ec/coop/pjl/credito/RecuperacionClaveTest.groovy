package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.entidad.Bd
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

import java.time.LocalDateTime

/**
 * Recuperación de la clave del personal (US-02): token de un uso, vencimiento, límites y bitácora. El doble de Oracle
 * aplica las mismas reglas que las sentencias; las reales, el bloqueo de fila y que el registro del rechazo sobreviva
 * a la transacción se prueban con el sistema levantado (tests/e2e/riesgos_sad.py).
 */
class RecuperacionClaveTest {

    static final String NUEVA = 'Lorente-Segura-2026'

    static class BdFalsa extends Bd {
        final List<Map> usuarios = [
                [idUsuario: 7L, usuario: 'ana', nombreCompleto: 'Ana', correo: 'ana@pjl-credito.test', rol: 'ASESOR', claveHash: 'h:anterior'],
                [idUsuario: 8L, usuario: 'luis', nombreCompleto: 'Luis', correo: null, rol: 'ASESOR', claveHash: 'h:x'],
                [idUsuario: 9L, usuario: '1100000001', nombreCompleto: 'Eva', correo: 'eva@pjl-credito.test', rol: 'SOCIO', claveHash: 'h:x']]
        final List<Map> enlaces = []
        final List<Map> bitacora = []
        final List<String> orden = []
        final List<String> sentencias = []
        boolean activa = true   // Filas convierte CHAR(1) 'S'/'N' en booleano

        BdFalsa() { super(null) }

        @Override
        Object valor(String sql, Map p = [:]) {
            sentencias << sql
            if (sql.contains('FROM tb_recuperacion_clave')) { orden << 'contar'; return enlaces.count { it.idUsuario == p.id } }
            if (sql.contains('FROM tb_auditoria')) {
                return bitacora.count { it.ip == p.ip && it.accion != 'RECUPERAR_CLAVE_LIMITE_IP' && sql.contains("'${it.accion}'") }
            }
            null
        }

        @Override
        Map uno(String sql, Map p = [:]) {
            sentencias << sql
            if (sql.contains('FOR UPDATE')) { orden << 'bloquear'; return [idUsuario: p.id] }
            if (sql.contains('LOWER(usuario)')) return usuarios.find { it.usuario == p.u }
            def e = enlaces.find { it.h == p.h }
            if (!e || (sql.contains('r.usado IS NULL') && (e.usado || !activa || e.expira <= LocalDateTime.now()))) return null
            usuarios.find { it.idUsuario == e.idUsuario } + [idRecuperacion: e.h, usado: e.usado, activo: activa]
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            sentencias << sql
            if (p.id == BloqueoAcceso.NADIE) return 0
            if (sql.contains('INSERT INTO tb_recuperacion_clave')) {
                enlaces << [h: p.h, idUsuario: p.id, expira: LocalDateTime.now().plusMinutes(p.m as int), usado: null]
                return 1
            }
            if (sql.contains('SET usado')) {
                orden << 'marcar'
                def tocados = enlaces.findAll { !it.usado && (it.h == p.id || it.idUsuario == p.id) }
                tocados.each { it.usado = LocalDateTime.now() }
                return tocados.size()
            }
            if (sql.contains('SET clave_hash')) usuarios.find { it.idUsuario == p.id }.claveHash = p.h
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) {
            bitacora << [usuario: usuario, accion: accion, id: id, detalle: detalle, ip: ip]
        }

        List<String> acciones() { bitacora*.accion }
    }

    final BdFalsa bd = new BdFalsa()
    final BloqueoAccesoTest.CorreoFalso smtp = new BloqueoAccesoTest.CorreoFalso()
    final RecuperacionClaveServicio servicio = nuevo()

    private RecuperacionClaveServicio nuevo() {
        def encoder = new PasswordEncoder() {
            String encode(CharSequence c) { "h:${c}" }
            boolean matches(CharSequence c, String h) { h == "h:${c}" }
        }
        new RecuperacionClaveServicio(bd, encoder, smtp, 'http://web.test/', 'http://app.test', 'no-responder@pjl-credito.test', 30)
    }

    @BeforeEach
    void peticion() { desde('10.0.0.1') }

    @AfterEach
    void limpiar() { RequestContextHolder.resetRequestAttributes() }

    private static void desde(String ip) {
        RequestContextHolder.requestAttributes = new ServletRequestAttributes(new MockHttpServletRequest(remoteAddr: ip))
    }

    /** El envío va en otro hilo. */
    private void esperarCorreos(int n) {
        long limite = System.currentTimeMillis() + 5000
        while (smtp.textos.size() < n) {
            assertTrue(System.currentTimeMillis() < limite, "llegaron ${smtp.textos.size()} correos de ${n}")
            Thread.sleep(10)
        }
    }

    private String pedirEnlace() {
        int antes = smtp.textos.size()
        servicio.solicitar('ana')
        esperarCorreos(antes + 1)
        (smtp.textos.last() =~ /http:\/\/web\.test\/restablecer#token=([\w-]{43})\s/)[0][1]
    }

    private void rechaza(String token) {
        def e = assertThrows(ErrorNegocio) { servicio.restablecer(token, NUEVA) }
        assertEquals([410, 'ENLACE_VENCIDO'], [e.estado.value(), e.codigo])
    }

    @Test
    void elEnlaceCambiaLaClaveUnaSolaVezYAvisaPorCorreo() {
        String token = pedirEnlace()
        assertEquals([valido: true, nombre: 'Ana', usuario: 'ana'], servicio.verificar(token))
        assertEquals([usuario: 'ana'], servicio.restablecer(token, NUEVA))
        assertEquals("h:${NUEVA}".toString(), bd.usuarios[0].claveHash)
        esperarCorreos(2)
        assertTrue(smtp.textos[1].contains('se cambió hace un momento'))

        assertEquals([valido: false], servicio.verificar(token))
        rechaza(token)
        assertEquals(['RECUPERAR_CLAVE_SOLICITUD', 'RECUPERAR_CLAVE_ENLACE_ABIERTO', 'RESTABLECER_CLAVE',
                      'RECUPERAR_CLAVE_ENLACE_RECHAZADO', 'RECUPERAR_CLAVE_ENLACE_RECHAZADO'], bd.acciones())
        assertEquals(['ana'] * 5, bd.bitacora*.usuario)
        assertEquals('Enlace usado o reemplazado', bd.bitacora.last().detalle)
    }

    @Test
    void niLaBaseNiLaBitacoraGuardanElToken() {
        String token = pedirEnlace()
        servicio.verificar(token)
        servicio.restablecer(token, NUEVA)
        rechaza(token)
        String hash = bd.enlaces[0].h
        assertNotEquals(token, hash)
        assertTrue(hash ==~ /[0-9a-f]{64}/)
        assertFalse(bd.bitacora.toString().contains(token))
        assertFalse(bd.bitacora.toString().contains(hash))
    }

    @Test
    void elEnlaceVenceALosTreintaMinutos() {
        String token = pedirEnlace()
        def expira = bd.enlaces[0].expira as LocalDateTime
        assertTrue(expira > LocalDateTime.now().plusMinutes(29) && expira <= LocalDateTime.now().plusMinutes(30))
        bd.enlaces[0].expira = LocalDateTime.now().minusSeconds(1)
        assertEquals([valido: false], servicio.verificar(token))
        rechaza(token)
        assertEquals('h:anterior', bd.usuarios[0].claveHash)
        assertEquals([['ana', 'Enlace vencido']] * 2, bd.bitacora.drop(1).collect { [it.usuario, it.detalle] })
    }

    @Test
    void elEnlaceDeUnaCuentaDesactivadaNoSirve() {
        String token = pedirEnlace()
        bd.activa = false
        rechaza(token)
        assertEquals('Cuenta inactiva', bd.bitacora.last().detalle)
    }

    @Test
    void unEnlaceDesconocidoOMalFormadoSeRechazaYSeRegistra() {
        ['a' * 43, "' OR 1=1 --", '', null].each { rechaza(it) }
        assertEquals([['-', 'RECUPERAR_CLAVE_ENLACE_RECHAZADO', 'Enlace desconocido']] * 4,
                bd.bitacora.collect { [it.usuario, it.accion, it.detalle] })
    }

    @Test
    void unaCuentaQueNoPuedeRecuperarNoSeDelata() {
        ['nadie', 'luis', '1100000001'].each { servicio.solicitar(it) }   // inexistente, sin correo y socio: sin error
        assertEquals([], bd.enlaces)
        assertEquals([], smtp.textos)
        assertEquals(['RECUPERAR_CLAVE_SIN_CUENTA'] * 3, bd.acciones())
        assertEquals(['luis', '1100000001'], bd.bitacora.drop(1)*.usuario)
        assertTrue(bd.bitacora[0].usuario ==~ /desconocido:[0-9a-f]{8}/, 'lo escrito no se guarda si no es una cuenta')
    }

    @Test
    void pedirElEnlaceCuestaLoMismoExistaONoLaCuenta() {
        def trabajo = { String usuario -> bd.sentencias.clear(); servicio.solicitar(usuario); bd.sentencias.collect { it } }
        def conCuenta = trabajo('ana')
        ['nadie', 'luis', '1100000001', 'ana', 'ana', 'ana'].each { assertEquals(conCuenta, trabajo(it), it) }
        assertEquals('RECUPERAR_CLAVE_LIMITE', bd.bitacora.last().accion)
        assertEquals(3, bd.enlaces.size())
    }

    @Test
    void elCuartoPedidoDelUsuarioNoEnviaOtroEnlace() {
        3.times { pedirEnlace() }
        desde('10.0.0.2')   // el límite es de la cuenta, no de la IP
        servicio.solicitar(' ANA ')
        assertEquals(3, bd.enlaces.size())
        assertEquals(1, bd.enlaces.count { !it.usado }, 'cada enlace nuevo anula el anterior')
        assertEquals('RECUPERAR_CLAVE_LIMITE', bd.bitacora.last().accion)
    }

    @Test
    void laCuentaSeBloqueaAntesDeContarYAntesDeUsarElEnlace() {
        String token = pedirEnlace()
        assertEquals(['bloquear', 'contar'], bd.orden.take(2))
        bd.orden.clear()
        servicio.restablecer(token, NUEVA)
        assertEquals(['bloquear', 'marcar'], bd.orden.take(2), 'el mismo orden en los dos pasos evita el interbloqueo')
    }

    @Test
    void elTopePorIpValeEntreReplicas() {
        def otraReplica = nuevo()
        5.times { servicio.solicitar("nadie${it}"); otraReplica.solicitar("nadie${it}") }
        [servicio, otraReplica].each { it.solicitar('ana') }
        assertEquals([], bd.enlaces)
        assertEquals(['RECUPERAR_CLAVE_LIMITE_IP'] * 2, bd.acciones().takeRight(2))
        desde('10.0.0.2')
        pedirEnlace()
    }

    @Test
    void unaClaveQueNoCumpleLasReglasNoGastaElEnlace() {
        String token = pedirEnlace()
        ['corta1', 'solo-letras-largas', '1234567890', 'x-ANA-lorente-2026', 'ñ1' * 25, null].each { clave ->
            assertEquals(422, assertThrows(ErrorNegocio) { servicio.restablecer(token, clave) }.estado.value(), "${clave}")
        }
        bd.usuarios[0].claveHash = "h:${NUEVA}".toString()
        assertEquals(422, assertThrows(ErrorNegocio) { servicio.restablecer(token, NUEVA) }.estado.value(), 'la misma clave')
        assertEquals('ana', servicio.restablecer(token, 'Otra-Segura-2026').usuario)
    }
}
