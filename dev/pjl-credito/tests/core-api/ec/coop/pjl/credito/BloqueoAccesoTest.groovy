package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import org.junit.jupiter.api.Test
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Ingreso con tope de intentos (OWASP A07, SEPS 2026-0157 Art. 8 num. 8). El doble de Oracle aplica la misma regla que
 * la sentencia de BloqueoAcceso; la sentencia real se prueba con el sistema levantado (tests/e2e/riesgos_sad.py).
 */
class BloqueoAccesoTest {

    static class BdFalsa extends Bd {
        int intentos = 0
        boolean bloqueada = false
        List<String> bitacora = []
        List<Map> enlaces = []

        BdFalsa() { super(null) }

        @Override
        synchronized Object valor(String sql, Map p = [:]) {
            if (sql.contains('intentos_fallidos > :maximo')) return bloqueada && intentos > (p.maximo as int) ? 1 : 0
            if (sql.contains('FROM tb_recuperacion_clave')) return enlaces.count { !it.usado }
            if (sql.contains('FROM tb_auditoria')) return bitacora.count('LOGIN_BLOQUEADO')
            null
        }

        @Override
        Map uno(String sql, Map p = [:]) {
            def e = enlaces.find { it.h == p.h && !it.usado }
            e ? [idRecuperacion: e.h, idUsuario: 7L, usuario: 'ana'] : null
        }

        @Override
        synchronized int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('INSERT INTO tb_recuperacion_clave')) { enlaces << [h: p.h, usado: false]; return 1 }
            if (sql.contains('SET usado')) { enlaces.find { it.h == p.id }.usado = true; return 1 }
            if (sql.contains('= :maximo + 1')) {
                if (!bloqueada || intentos != (p.maximo as int)) return 0
                intentos++
                return 1
            }
            if (sql.contains('intentos_fallidos + 1')) {
                if (bloqueada) return 0
                bloqueada = ++intentos >= (p.maximo as int)
                return 1
            }
            if (sql.contains('intentos_fallidos = 0')) { intentos = 0; bloqueada = false }
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { bitacora << accion }
    }

    final BdFalsa bd = new BdFalsa()
    final List<String> correos = []
    final List<String> comparados = Collections.synchronizedList([])
    Closure alComparar = { }
    String rol = 'ASESOR'

    AutenticacionServicio servicio(int maxFallosIp = 30) {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048)
        def par = g.generateKeyPair()
        def jwt = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(new RSAKey.Builder((RSAPublicKey) par.public).privateKey((RSAPrivateKey) par.private).build())))
        def socios = new SocioRepositorio(bd) {
            @Override
            Map usuario(String u) { u == 'ana' ? [idUsuario: 7L, usuario: 'ana', claveHash: 'h:correcta', rol: rol, nombreCompleto: 'Ana', correo: 'ana@pjl-credito.test'] : null }
        }
        def encoder = new PasswordEncoder() {
            String encode(CharSequence c) { "h:${c}" }
            boolean matches(CharSequence c, String h) { comparados << h; alComparar(); h == "h:${c}" }
        }
        def avisos = new RecuperacionClaveServicio(bd, encoder, null, 'http://web.test', 'http://app.test/', 'no-responder@pjl-credito.test', 30) {
            @Override
            void avisarBloqueo(Map u, String destino, int m, String ip) { correos << destino }
        }
        new AutenticacionServicio(socios, encoder, jwt, bd, new BloqueoAcceso(bd, 15, maxFallosIp), avisos, 480L)
    }

    static ErrorNegocio falla(AutenticacionServicio s, String usuario, String clave) {
        assertThrows(ErrorNegocio) { s.login(usuario, clave, 'web') }
    }

    @Test
    void alTercerFalloSeBloqueaYNiLaClaveCorrectaEntra() {
        def s = servicio()
        3.times { falla(s, 'ana', 'mala') }
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'))
        assertEquals(['ana@pjl-credito.test'], correos)
        falla(s, 'ana', 'correcta')
        assertEquals(1, correos.size(), 'el aviso se envía una vez por bloqueo')
        assertFalse(bd.bitacora.contains('LOGIN'))
    }

    @Test
    void elIngresoCorrectoReiniciaLaCuenta() {
        def s = servicio()
        3.times {
            2.times { falla(s, 'ana', 'mala') }
            assertNotNull(s.login('ana', 'correcta', 'web').token)
        }
        assertEquals(0, bd.intentos)
        assertFalse(bd.bitacora.contains('LOGIN_BLOQUEADO'))
    }

    @Test
    void laRespuestaEsLaMismaConUsuarioInexistenteOBloqueado() {
        def s = servicio()
        def errores = [falla(s, 'nadie', 'x')] + (1..4).collect { falla(s, 'ana', 'mala') }
        assertEquals(1, errores*.message.toSet().size())
        assertEquals(1, errores*.codigo.toSet().size())
        assertEquals(errores.size(), comparados.size(), 'siempre se compara un hash')
        assertEquals(['h:correcta'] * 4, comparados.drop(1), 'bloqueada o no, la cuenta compara su propio hash: tarda lo mismo')
    }

    @Test
    void dosIngresosSimultaneosConLaClaveCorrectaEntran() {
        def s = servicio()
        2.times { falla(s, 'ana', 'mala') }
        def comparando = new CountDownLatch(1), seguir = new CountDownLatch(1)
        alComparar = { comparando.countDown(); seguir.await(5, TimeUnit.SECONDS) }
        def primero = CompletableFuture.supplyAsync { s.login('ana', 'correcta', 'web').token }
        assertTrue(comparando.await(5, TimeUnit.SECONDS))
        def segundo = CompletableFuture.supplyAsync { s.login('ana', 'correcta', 'web').token }
        Thread.sleep(200)
        assertFalse(segundo.done, 'espera a que termine el intento en curso')
        seguir.countDown()
        assertNotNull(primero.get(5, TimeUnit.SECONDS))
        assertNotNull(segundo.get(5, TimeUnit.SECONDS))
        assertEquals(0, bd.intentos)
    }

    /** Deja a la vista el correo que se enviaría (el envío va en otro hilo). */
    private RecuperacionClaveServicio conCorreo(List<String> textos, CountDownLatch enviado) {
        new RecuperacionClaveServicio(bd, null, null, 'http://web.test', 'http://app.test/', 'no-responder@pjl-credito.test', 30) {
            @Override
            protected void enviar(String destino, String asunto, String texto, String html) { textos << texto; enviado.countDown() }
        }
    }

    @Test
    void elSocioBloqueadoRecibeUnSoloEnlaceQueQuitaElBloqueo() {
        def textos = [], enviado = new CountDownLatch(1)
        def r = conCorreo(textos, enviado)
        bd.intentos = 4; bd.bloqueada = true
        def socio = [idUsuario: 7L, usuario: 'ana', rol: 'SOCIO', nombreCompleto: 'Ana']
        2.times { r.avisarBloqueo(socio, 'ana@pjl-credito.test', 15, '10.0.0.1') }
        assertTrue(enviado.await(5, TimeUnit.SECONDS))
        assertEquals(1, bd.enlaces.size(), 'con un enlace vigente no se envía otro correo')
        String token = (textos[0] =~ /http:\/\/app\.test\/desbloquear#token=([\w-]{43})/)[0][1]
        assertEquals(410, assertThrows(ErrorNegocio) { r.restablecer(token, 'Otra-clave-2026') }.estado.value(), 'no sirve para cambiar la clave')
        assertEquals(true, r.desbloquear(token).desbloqueado)
        assertFalse(bd.bloqueada)
        assertTrue(bd.bitacora.contains('DESBLOQUEAR_ACCESO'))
        assertEquals(410, assertThrows(ErrorNegocio) { r.desbloquear(token) }.estado.value(), 'sirve una sola vez')
    }

    @Test
    void alPersonalSeLeAvisaUnaVezPorHoraYSinEnlace() {
        def textos = [], enviado = new CountDownLatch(1)
        def r = conCorreo(textos, enviado)
        def u = [idUsuario: 7L, usuario: 'ana', rol: 'ASESOR', nombreCompleto: 'Ana']
        2.times { bd.bitacora << 'LOGIN_BLOQUEADO'; r.avisarBloqueo(u, 'ana@pjl-credito.test', 15, null) }
        assertTrue(enviado.await(5, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertEquals(1, textos.size())
        assertTrue(textos[0].contains('¿Olvidaste tu clave?'))
        assertEquals([], bd.enlaces)
    }

    @Test
    void unaIpConDemasiadosFallosRecibe429() {
        def s = servicio()
        30.times { falla(s, "inexistente${it}", 'x') }
        assertEquals(429, falla(s, 'ana', 'correcta').estado.value())
    }

    @Test
    void conElTopePorIpApagadoNadieBloqueaALosDemas() {
        def s = servicio(0)
        40.times { falla(s, "inexistente${it}", 'x') }
        assertNotNull(s.login('ana', 'correcta', 'web').token)
        3.times { falla(s, 'ana', 'mala') }
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'), 'el bloqueo por cuenta no depende del tope por IP')
    }

    @Test
    void elRegistroDeIpTieneLimite() {
        def b = new BloqueoAcceso(bd, 15, 1)
        (BloqueoAcceso.MAX_IPS + 500).times { b.falloDesde("ip${it}") }
        assertFalse(b.ipPermitida('ip0'))
        assertEquals(true, b.ipPermitida("ip${BloqueoAcceso.MAX_IPS + 10}"))
    }
}
