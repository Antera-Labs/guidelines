package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import org.junit.jupiter.api.Test
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey

/** Las claves PBKDF2 heredadas pasan a BCrypt en el primer ingreso correcto (SAD §12.1, SEC-02), con el codificador real. */
class RecifradoClaveTest {

    static final String CLAVE = 'Pjl.2026'

    /** Una fila de tb_usuario: aplica el cambio de clave solo si se cumple la condición de la sentencia. */
    static class BdFalsa extends Bd {
        String guardado
        int recifrados = 0

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) { [] }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('= :maximo + 1')) return 0   // un solo fallo no bloquea la cuenta
            if (!sql.contains('SET clave_hash')) return 1
            if (sql.contains('clave_hash = :anterior') && p.anterior != guardado) return 0
            guardado = p.h
            recifrados++
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { }
    }

    final BdFalsa bd = new BdFalsa()
    final PasswordEncoder encoder = new SeguridadConfig().passwordEncoder()
    final String heredado = hashDeLosDatosDePrueba()
    /** Lo que el ingreso leyó de la cuenta; null: lo que está guardado. */
    String leido

    private static String hashDeLosDatosDePrueba() {
        String fila = Files.readString(Path.of('../database/05_datos_prueba.sql')).readLines().find { it.contains("'dmaldonado'") }
        (fila =~ /'(\{pbkdf2[^']+)'/)[0][1]
    }

    private AutenticacionServicio servicio() {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048)
        def par = g.generateKeyPair()
        def jwk = new RSAKey.Builder((RSAPublicKey) par.public).privateKey((RSAPrivateKey) par.private).build()
        def socios = new SocioRepositorio(bd) {
            @Override
            Map usuario(String u) { [idUsuario: 2L, usuario: u, claveHash: leido ?: bd.guardado, rol: 'ASESOR', nombreCompleto: 'Diana'] }
        }
        new AutenticacionServicio(socios, encoder, new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk))), bd,
                new BloqueoAcceso(bd, 15, 30), null, 480L)
    }

    @Test
    void elPrimerIngresoCorrectoPasaDePbkdf2ABcryptYElSiguienteNoRecifra() {
        bd.guardado = heredado
        def s = servicio()
        assertNotNull(s.login('dmaldonado', CLAVE, 'web').token)
        assertTrue(bd.guardado.startsWith('{bcrypt}'), bd.guardado.take(10))
        assertTrue(encoder.matches(CLAVE, bd.guardado))
        assertNotNull(s.login('dmaldonado', CLAVE, 'web').token)
        assertEquals(1, bd.recifrados)
    }

    @Test
    void unaClaveIncorrectaNoRecifra() {
        bd.guardado = heredado
        def s = servicio()
        assertThrows(ErrorNegocio) { s.login('dmaldonado', 'mala', 'web') }
        assertEquals(heredado, bd.guardado)
    }

    @Test
    void noReponeLaClaveAnteriorSiSeRestablecioDuranteElIngreso() {
        String nueva = encoder.encode('Otra.2026')
        bd.guardado = nueva
        leido = heredado
        assertNotNull(servicio().login('dmaldonado', CLAVE, 'web').token)
        assertEquals(nueva, bd.guardado)
        assertEquals(0, bd.recifrados)
    }
}
