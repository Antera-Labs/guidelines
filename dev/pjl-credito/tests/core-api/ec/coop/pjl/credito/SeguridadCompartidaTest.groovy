package ec.coop.pjl.credito

import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.seguridad.ClavesRsa
import ec.coop.pjl.seguridad.Rol
import org.junit.jupiter.api.Test

import java.security.KeyPairGenerator

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

/** shared-core-security.jar (SAD §8.2): roles RBAC y claves RSA del JWT RS256 (§12.1). */
class SeguridadCompartidaTest {

    @Test
    void elPersonalIncluyeLosActoresDelSadYNoAlSocio() {
        assertTrue(Rol.PERSONAL.containsAll(['JEFE_AGENCIA', 'CUMPLIMIENTO', 'COMITE', 'ADMIN']))
        assertFalse(Rol.PERSONAL.contains('SOCIO'))
        assertEquals(Rol.PERSONAL, SeguridadConfig.ROLES_PERSONAL)
    }

    @Test
    void cargaUnParRsaDe2048BitsEnPem() {
        def par = generar(2048)
        def cargado = ClavesRsa.cargar(pem('PRIVATE KEY', par.private.encoded), pem('PUBLIC KEY', par.public.encoded))
        assertEquals(par.public, cargado.public)
    }

    @Test
    void rechazaClavesRsaDeMenosDe2048Bits() {
        def par = generar(1024)
        assertThrows(IllegalStateException) {
            ClavesRsa.cargar(Base64.encoder.encodeToString(par.private.encoded), Base64.encoder.encodeToString(par.public.encoded))
        }
    }

    private static generar(int bits) {
        def gen = KeyPairGenerator.getInstance('RSA')
        gen.initialize(bits)
        gen.generateKeyPair()
    }

    private static String pem(String tipo, byte[] der) {
        "-----BEGIN ${tipo}-----\n${Base64.mimeEncoder.encodeToString(der)}\n-----END ${tipo}-----"
    }
}
