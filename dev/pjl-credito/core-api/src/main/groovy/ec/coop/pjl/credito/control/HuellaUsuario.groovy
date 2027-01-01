package ec.coop.pjl.credito.control

import groovy.transform.CompileStatic
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.SecureRandom

/**
 * Lo que la bitácora guarda cuando lo escrito en «usuario» no es una cuenta: puede ser una clave puesta en el campo equivocado
 * o la cédula de alguien. Un hash simple no sirve, porque las cédulas posibles son pocas y se prueban todas; por eso es un
 * HMAC con una clave que no está en la base. Sale de la clave privada del JWT: es la misma en todas las réplicas y no hay otro
 * secreto que administrar. Al rotarla cambian las huellas. Son 32 bits: bastan para reconocer la repetición de un mismo texto.
 */
@Component
@CompileStatic
class HuellaUsuario {

    private static final String HMAC = 'HmacSHA256'

    private final SecretKeySpec clave

    /** Sin claves configuradas: una al azar, que vale mientras viva el proceso. */
    HuellaUsuario() {
        byte[] azar = new byte[32]
        new SecureRandom().nextBytes(azar)
        clave = new SecretKeySpec(azar, HMAC)
    }

    @Autowired
    HuellaUsuario(KeyPair claves) {
        clave = new SecretKeySpec(hmac(new SecretKeySpec(claves.private.encoded, HMAC), 'pjl/bitacora/usuario'), HMAC)
    }

    String de(String escrito) {
        String texto = escrito?.trim()?.toLowerCase(Locale.ROOT)
        texto ? 'desconocido:' + hmac(clave, texto).encodeHex().toString().substring(0, 8) : '-'
    }

    private static byte[] hmac(SecretKeySpec clave, String texto) {
        Mac mac = Mac.getInstance(HMAC)
        mac.init(clave)
        mac.doFinal(texto.getBytes(StandardCharsets.UTF_8))
    }
}
