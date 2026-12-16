package ec.coop.pjl.seguridad

import groovy.transform.CompileStatic

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyPair
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/** Claves RSA del JWT RS256 (SAD v2.1.0 §12.1): carga y validación del tamaño mínimo. */
@CompileStatic
final class ClavesRsa {

    static final int BITS_MINIMOS = 2048

    private ClavesRsa() {}

    /** Privada PKCS#8 y pública X.509, en PEM, DER Base64 o ruta de archivo. */
    static KeyPair cargar(String privada, String publica) {
        def kf = KeyFactory.getInstance('RSA')
        def pub = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(der(publica)))
        def priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(der(privada)))
        if (pub.modulus.bitLength() < BITS_MINIMOS) {
            throw new IllegalStateException("La clave RSA del JWT debe tener ${BITS_MINIMOS} bits o más.")
        }
        new KeyPair(pub, priv)
    }

    /** PEM, DER en Base64 o ruta de archivo → bytes DER. */
    static byte[] der(String valor) {
        String texto = valor.trim()
        if (!texto.contains('-----BEGIN') && texto.length() < 400 && Files.isRegularFile(Path.of(texto))) {
            texto = Files.readString(Path.of(texto))
        }
        Base64.mimeDecoder.decode(texto.replaceAll(/-----(BEGIN|END)[^-]*-----/, '').replaceAll(/\s/, ''))
    }
}
