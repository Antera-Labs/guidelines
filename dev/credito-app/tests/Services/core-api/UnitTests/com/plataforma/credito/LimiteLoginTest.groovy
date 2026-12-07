package com.plataforma.credito

import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.control.AutenticacionServicio
import com.plataforma.credito.control.RecuperacionClaveServicio
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.entidad.SocioRepositorio
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import javax.crypto.spec.SecretKeySpec

import static org.junit.jupiter.api.Assertions.*

/** T06: límite de intentos de login contado en la bitácora y sin revelar qué usuarios existen. */
class LimiteLoginTest {

    /** Bitácora en memoria: responde la consulta de intentos como lo haría Oracle (todo dentro de la ventana). */
    static class BitacoraFalsa extends Bd {
        List<Map> filas = []

        BitacoraFalsa() { super(null) }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) {
            filas << [usuario: usuario, accion: accion]
        }

        @Override
        Map<String, Object> uno(String sql, Map params) {
            int desde = filas.findLastIndexOf { it.accion == 'LOGIN' && it.usuario == params.u } + 1
            int fallos = filas.drop(desde).count { it.accion == 'LOGIN_FALLIDO' && it.usuario == params.u } as int
            [usuario15: fallos, usuario60: fallos, ip15: 0]
        }

        @Override
        int ejecutar(String sql, Map params) { 1 }
    }

    /** Cuenta las comparaciones de clave para comprobar el hash de relleno. */
    static class CodificadorContado implements PasswordEncoder {
        int comparaciones = 0

        String encode(CharSequence c) { "h:${c}" }

        boolean matches(CharSequence c, String hash) { comparaciones++; hash == "h:${c}" }
    }

    static class CorreosFalsos extends RecuperacionClaveServicio {
        List<String> avisos = []

        CorreosFalsos() { super(null, null, null, 'http://web', 'remitente', 30) }

        @Override
        void avisarBloqueo(String destino, String nombre) { avisos << destino }
    }

    BitacoraFalsa bd = new BitacoraFalsa()
    CodificadorContado encoder = new CodificadorContado()
    CorreosFalsos correos = new CorreosFalsos()
    SocioRepositorio usuarios = new SocioRepositorio(null) {
        @Override
        Map usuario(String u) {
            u == 'ana' ? [idUsuario: 5L, usuario: 'ana', claveHash: 'h:Clave.2026', rol: 'ANALISTA', nombreCompleto: 'Ana', correo: 'ana@x.test'] : null
        }
    }
    AutenticacionServicio auth = new AutenticacionServicio(usuarios, encoder,
            new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(('k' * 32).bytes, 'HmacSHA256'))), bd, correos, 480)

    private ErrorNegocio fallar(String usuario, String clave) {
        assertThrows(ErrorNegocio) { auth.login(usuario, clave, 'web') }
    }

    @Test
    void cincoFallosBloqueanAunConLaClaveCorrectaYAvisanPorCorreo() {
        5.times { assertEquals(HttpStatus.UNAUTHORIZED, fallar('ana', 'mala').estado) }
        def e = fallar('ana', 'Clave.2026')
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.estado)
        assertEquals(['ana@x.test'], correos.avisos)
    }

    @Test
    void unIngresoCorrectoReiniciaElContador() {
        4.times { fallar('ana', 'mala') }
        assertNotNull(auth.login('ana', 'Clave.2026', 'web').token)
        4.times { assertEquals(HttpStatus.UNAUTHORIZED, fallar('ana', 'mala').estado) }
    }

    @Test
    void usuarioInexistenteSeBloqueaIgualYSeCalculaElHash() {
        5.times { fallar('nadie', 'x') }
        assertEquals(5, encoder.comparaciones)
        def e = fallar('nadie', 'x')
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.estado)
        assertEquals('Demasiados intentos fallidos. Espera 15 minutos o restablece tu clave.', e.message)
        assertEquals([], correos.avisos)
    }

    @Test
    void limiteDeHoraYPorIp() {
        assertTrue(AutenticacionServicio.bloqueado([usuario15: 0, usuario60: 10, ip15: 0]))
        assertTrue(AutenticacionServicio.bloqueado([usuario15: 0, usuario60: 0, ip15: 30]))
        assertFalse(AutenticacionServicio.bloqueado([usuario15: 4, usuario60: 9, ip15: 29]))
    }
}
