package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import groovy.json.JsonOutput
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec

class BiometriaWebAuthnTest {

    private static String b64Url(byte[] b) {
        Base64.urlEncoder.withoutPadding().encodeToString(b)
    }

    private static NimbusJwtEncoder encoderPrueba() {
        KeyPairGenerator gen = KeyPairGenerator.getInstance('RSA')
        gen.initialize(2048)
        KeyPair kp = gen.generateKeyPair()
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) kp.public).privateKey((RSAPrivateKey) kp.private).keyID('test').build()
        new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)))
    }

    @Test
    void validaFormatoYHashDeCodigoDactilarSinTextoPlano() {
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234E5678'))
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('v1234e5678'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234-5678'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido(null))

        String h1 = BiometriaWebAuthnServicio.hashCodigoDactilar(10L, 'V1234E5678')
        String h2 = BiometriaWebAuthnServicio.hashCodigoDactilar(11L, 'V1234E5678')
        assertEquals(64, h1.length())
        assertFalse(h1.contains('V1234E5678'))
        assertNotEquals(h1, h2)

        String sim = BiometriaWebAuthnServicio.codigoDactilarSimulado('1145525752')
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido(sim))
        assertEquals(sim, BiometriaWebAuthnServicio.codigoDactilarSimulado('1145525752'))
    }

    @Test
    void flujoCompletoWebAuthnRegistroYVerificacionEcdsa() {
        List<Map<String, Object>> creds = []
        Bd bdFake = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map params = [:]) { creds }

            @Override
            Map<String, Object> uno(String sql, Map params = [:]) {
                if (sql.contains('tb_credencial_webauthn')) return creds.find { it.credentialId == params.cid }
                if (sql.contains('tb_usuario')) {
                    Map<String, Object> u = [idUsuario: 9L, usuario: '1145525752', nombreCompleto: 'María Fernanda', rol: 'SOCIO', agencia: 'Matriz', idSocio: 1L]
                    return u
                }
                null
            }

            @Override
            int ejecutar(String sql, Map params = [:]) {
                if (sql.startsWith('UPDATE tb_credencial_webauthn')) {
                    def c = creds.find { it.idCredencial == params.id }
                    if (c) c.signCount = params.sc
                }
                1
            }

            @Override
            Long insertar(String tabla, Map vals, String pk) {
                Map<String, Object> fila = [
                    idCredencial    : 1L,
                    idSocio         : vals.id_socio,
                    credentialId    : vals.credential_id,
                    clavePublicaCose: vals.clave_publica_cose,
                    algoritmo       : vals.algoritmo,
                    signCount       : vals.sign_count,
                    metodoBiometrico: vals.metodo_biometrico,
                ]
                creds << fila
                1L
            }

            @Override
            void auditar(String u, String ev, String ent, Object idEnt, String det, String ip) { }
        }
        SocioRepositorio sociosFake = new SocioRepositorio(bdFake) {
            @Override
            Map porId(Long id) { [idSocio: 1L, cedula: '1145525752', nombres: 'María', apellidoPaterno: 'Fernanda'] }

            @Override
            Map usuario(String u) { [idUsuario: 9L, usuario: u, rol: 'SOCIO', idSocio: 1L] }
        }

        def svc = new BiometriaWebAuthnServicio(bdFake, sociosFake, encoderPrueba(), 480L, 'localhost', 'PJL')

        // 1. Generar par ECDSA P-256 simulando el enclave seguro del teléfono
        KeyPairGenerator ecGen = KeyPairGenerator.getInstance('EC')
        ecGen.initialize(new ECGenParameterSpec('secp256r1'))
        KeyPair dispositivoKp = ecGen.generateKeyPair()

        // 2. Registro WebAuthn
        Map opsReg = svc.opcionesRegistro(1L, 'localhost:8082')
        String clientDataReg = b64Url(JsonOutput.toJson([type: 'webauthn.create', challenge: opsReg.challenge, origin: 'https://localhost:8082']).getBytes(StandardCharsets.UTF_8))
        Map reg = svc.registrarCredencial(1L, [
            credentialId    : 'cred-pixel9-001',
            clavePublica    : b64Url(dispositivoKp.public.encoded),
            algoritmo       : 'ES256',
            clientDataJSON  : clientDataReg,
            metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
            dispositivo     : 'Android (BiometricPrompt)',
        ])
        assertEquals(1L, reg.idCredencial)

        // 3. Verificación LOGIN con firma ECDSA real y flags UP+UV (0x05)
        Map opsLogin = svc.opcionesVerificacion('1145525752', 'LOGIN', null, 'localhost:8082')
        byte[] clientBytes = JsonOutput.toJson([type: 'webauthn.get', challenge: opsLogin.challenge, origin: 'https://localhost:8082']).getBytes(StandardCharsets.UTF_8)
        byte[] authData = new byte[37]
        authData[32] = (byte) 0x05 // UP (0x01) + UV (0x04)
        authData[36] = (byte) 1    // sign_count = 1
        byte[] clientHash = MessageDigest.getInstance('SHA-256').digest(clientBytes)
        byte[] firmado = new byte[authData.length + clientHash.length]
        System.arraycopy(authData, 0, firmado, 0, authData.length)
        System.arraycopy(clientHash, 0, firmado, authData.length, clientHash.length)
        Signature signer = Signature.getInstance('SHA256withECDSA')
        signer.initSign(dispositivoKp.private)
        signer.update(firmado)
        byte[] firma = signer.sign()

        Map loginResp = svc.validarVerificacion([
            credentialId     : 'cred-pixel9-001',
            clientDataJSON   : b64Url(clientBytes),
            authenticatorData: b64Url(authData),
            signature        : b64Url(firma),
            proposito        : 'LOGIN',
        ])
        assertNotNull(loginResp.token)
        assertEquals('SOCIO', (loginResp.usuario as Map).rol)

        // 4. Replay del mismo challenge debe fallar
        assertThrows(ErrorNegocio) {
            svc.validarVerificacion([
                credentialId     : 'cred-pixel9-001',
                clientDataJSON   : b64Url(clientBytes),
                authenticatorData: b64Url(authData),
                signature        : b64Url(firma),
                proposito        : 'LOGIN',
            ])
        }
    }
}
