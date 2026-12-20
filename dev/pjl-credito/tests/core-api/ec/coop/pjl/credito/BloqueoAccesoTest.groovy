package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows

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

/**
 * Ingreso con tope de intentos (OWASP A07, SEPS 2026-0157 Art. 8 num. 8). El doble de Oracle aplica la misma regla que
 * la sentencia de BloqueoAcceso; la sentencia real se prueba con el sistema levantado (tests/e2e/riesgos_sad.py).
 */
class BloqueoAccesoTest {

    static class BdFalsa extends Bd {
        int intentos = 0
        boolean bloqueada = false
        List<String> bitacora = []

        BdFalsa() { super(null) }

        @Override
        synchronized int ejecutar(String sql, Map p = [:]) {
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
    int comparaciones = 0

    AutenticacionServicio servicio(int maxFallosIp = 30) {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048)
        def par = g.generateKeyPair()
        def jwt = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(new RSAKey.Builder((RSAPublicKey) par.public).privateKey((RSAPrivateKey) par.private).build())))
        def socios = new SocioRepositorio(bd) {
            @Override
            Map usuario(String u) { u == 'ana' ? [idUsuario: 7L, usuario: 'ana', claveHash: 'h:correcta', rol: 'ASESOR', nombreCompleto: 'Ana', correo: 'ana@pjl-credito.test'] : null }
        }
        def encoder = new PasswordEncoder() {
            String encode(CharSequence c) { "h:${c}" }
            boolean matches(CharSequence c, String h) { comparaciones++; h == "h:${c}" }
        }
        def avisos = new RecuperacionClaveServicio(bd, encoder, null, 'http://web.test', 'no-responder@pjl-credito.test', 30) {
            @Override
            void avisarBloqueo(String nombre, String destino, int m) { correos << destino }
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
        assertEquals(errores.size(), comparaciones, 'siempre se compara un hash: el tiempo no delata la cuenta')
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
