package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jwt.SignedJWT
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import groovy.json.JsonOutput
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

import java.lang.reflect.Method
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.LocalDateTime

class BiometriaWebAuthnTest {

    private static final String ORIGEN = 'http://localhost:8082'
    private static final String RP_ID = 'localhost'

    private static String b64Url(byte[] b) {
        Base64.urlEncoder.withoutPadding().encodeToString(b)
    }

    private static NimbusJwtEncoder encoderPrueba() {
        KeyPairGenerator gen = KeyPairGenerator.getInstance('RSA')
        gen.initialize(2048)
        KeyPair kp = gen.generateKeyPair()
        RSAKey rsa = new RSAKey.Builder((RSAPublicKey) kp.public)
                .privateKey((RSAPrivateKey) kp.private).keyID('test').build()
        new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsa)))
    }

    static byte[] authDataCon(String rpId, int flags, int signCount) {
        byte[] authData = new byte[37]
        byte[] rpHash = MessageDigest.getInstance('SHA-256').digest(rpId.getBytes(StandardCharsets.UTF_8))
        System.arraycopy(rpHash, 0, authData, 0, 32)
        authData[32] = (byte) flags
        authData[33] = (byte) ((signCount >>> 24) & 0xFF)
        authData[34] = (byte) ((signCount >>> 16) & 0xFF)
        authData[35] = (byte) ((signCount >>> 8) & 0xFF)
        authData[36] = (byte) (signCount & 0xFF)
        authData
    }

    static byte[] firmarAsercion(KeyPair kp, byte[] authData, byte[] clientBytes) {
        byte[] clientHash = MessageDigest.getInstance('SHA-256').digest(clientBytes)
        byte[] firmado = new byte[authData.length + clientHash.length]
        System.arraycopy(authData, 0, firmado, 0, authData.length)
        System.arraycopy(clientHash, 0, firmado, authData.length, clientHash.length)
        Signature signer = Signature.getInstance('SHA256withECDSA')
        signer.initSign(kp.private)
        signer.update(firmado)
        signer.sign()
    }

    static Map<String, Object> entornoPrueba() {
        BCryptPasswordEncoder pwdEnc = new BCryptPasswordEncoder()
        String hashClave = pwdEnc.encode('Pjl.2026')
        List<Map<String, Object>> creds = []
        List<Map<String, Object>> retos = []
        List<Map<String, Object>> auditoria = []
        Map<String, Object> estadoUsuario = [intentosFallidos: 0, bloqueadoHasta: null, versionOferta: 1]

        Bd bdFake = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map params = [:]) {
                creds.findAll { it.idSocio == params.s && it.activa == 'S' }
            }

            @Override
            Map<String, Object> uno(String sql, Map params = [:]) {
                if (sql.contains('tb_credencial_webauthn')) {
                    return sql.contains("activa = 'S'")
                            ? creds.find { it.credentialId == params.cid && it.activa == 'S' }
                            : creds.find { it.credentialId == params.cid }
                }
                if (sql.contains('tb_condicion_credito')) return [version: estadoUsuario.versionOferta] as Map<String, Object>
                if (sql.contains('tb_usuario')) {
                    Map<String, Object> u = [
                        idUsuario     : 9L,
                        usuario       : '1145525752',
                        nombreCompleto: 'María Fernanda',
                        rol           : 'SOCIO',
                        agencia       : 'Matriz',
                        idSocio       : params.s ?: 1L,
                        claveHash     : hashClave,
                        bloqueadoHasta: estadoUsuario.bloqueadoHasta,
                    ]
                    return u
                }
                null
            }

            @Override
            int ejecutar(String sql, Map params = [:]) {
                if (sql.startsWith('INSERT INTO int_reto_webauthn')) {
                    retos << [challenge: params.ch, idSocio: params.s, proposito: params.p, operacion: params.o, expira: params.exp, usado: null]
                    return 1
                }
                if (sql.startsWith('UPDATE int_reto_webauthn')) {
                    def r = retos.find {
                        it.challenge == params.ch && it.idSocio == params.s && it.proposito == params.p &&
                                (sql.contains('operacion IS NULL') ? it.operacion == null : it.operacion == params.o) &&
                                it.usado == null && ((LocalDateTime) it.expira).isAfter(LocalDateTime.now())
                    }
                    if (!r) return 0
                    r.usado = LocalDateTime.now()
                    return 1
                }
                if (sql.contains('UPDATE tb_usuario SET intentos_fallidos = 0')) {
                    if (estadoUsuario.bloqueadoHasta && ((LocalDateTime) estadoUsuario.bloqueadoHasta).isAfter(LocalDateTime.now())) {
                        return 0
                    }
                    estadoUsuario.intentosFallidos = 0
                    estadoUsuario.bloqueadoHasta = null
                    return 1
                }
                if (sql.contains('SET intentos_fallidos = CASE')) {
                    if (estadoUsuario.bloqueadoHasta && ((LocalDateTime) estadoUsuario.bloqueadoHasta).isAfter(LocalDateTime.now())) {
                        return 0
                    }
                    int n = (estadoUsuario.intentosFallidos as int) + 1
                    estadoUsuario.intentosFallidos = n
                    if (n >= BloqueoAcceso.MAX_INTENTOS) {
                        estadoUsuario.bloqueadoHasta = LocalDateTime.now().plusMinutes(15)
                    }
                    return 1
                }
                if (sql.contains('SET intentos_fallidos = :maximo + 1')) {      // marca el bloqueo una sola vez
                    if (!estadoUsuario.bloqueadoHasta || estadoUsuario.intentosFallidos != params.maximo) return 0
                    estadoUsuario.intentosFallidos = (params.maximo as int) + 1
                    return 1
                }
                if (sql.contains('SET activa = \'N\'')) {
                    def c = creds.find { it.idCredencial == params.id && it.idSocio == params.s && it.activa == 'S' }
                    if (!c) return 0
                    c.activa = 'N'
                    return 1
                }
                if (sql.startsWith('UPDATE tb_credencial_webauthn SET sign_count')) {
                    def c = creds.find { it.idCredencial == params.id && (it.signCount ?: 0) == params.previo }
                    if (!c) return 0
                    c.signCount = params.sc
                    return 1
                }
                1
            }

            @Override
            Long insertar(String tabla, Map vals, String pk) {
                Map<String, Object> fila = [
                    idCredencial    : (creds.size() + 1L),
                    idSocio         : vals.id_socio,
                    credentialId    : vals.credential_id,
                    clavePublicaCose: vals.clave_publica_cose,
                    algoritmo       : vals.algoritmo,
                    signCount       : vals.sign_count,
                    metodoBiometrico: vals.metodo_biometrico,
                    activa          : vals.activa ?: 'S',
                ]
                creds << fila
                fila.idCredencial as Long
            }

            @Override
            void auditar(String u, String ev, String ent, Object idEnt, String det, String ip) {
                auditoria << [usuario: u, evento: ev, entidad: ent, id: idEnt, detalle: det]
            }
        }

        SocioRepositorio sociosFake = new SocioRepositorio(bdFake) {
            @Override
            Map porId(Long id) { [idSocio: id, cedula: '1145525752', nombres: 'María', apellidoPaterno: 'Fernanda'] }

            @Override
            Map usuario(String u) {
                u == '1145525752'
                        ? [idUsuario: 9L, usuario: u, rol: 'SOCIO', idSocio: 1L, bloqueadoHasta: estadoUsuario.bloqueadoHasta]
                        : null
            }
        }

        BloqueoAcceso bloqueo = new BloqueoAcceso(bdFake, 15, 30)
        AuditoriaSeguridad audSeg = new AuditoriaSeguridad(bdFake, bloqueo)
        BiometriaWebAuthnServicio svc = new BiometriaWebAuthnServicio(
                bdFake, sociosFake, encoderPrueba(), pwdEnc, audSeg, 480L, RP_ID, 'PJL', ORIGEN)
        [svc: svc, bd: bdFake, socios: sociosFake, creds: creds, retos: retos, auditoria: auditoria, estadoUsuario: estadoUsuario]
    }

    @Test
    void auditoriaYConsumoDeRetoUsanTransaccionIndependienteRequiresNew() {
        ['auditar', 'consumirReto', 'registrarFalloClave', 'aceptarClave', 'exigirIp', 'avisarBloqueo'].each { String nombre ->
            Method m = AuditoriaSeguridad.declaredMethods.find { it.name == nombre }
            assertNotNull(m, "Falta método ${nombre}")
            Transactional tx = m.getAnnotation(Transactional)
            assertNotNull(tx, "${nombre} debe tener @Transactional")
            assertEquals(Propagation.REQUIRES_NEW, tx.propagation(), "${nombre} debe usar REQUIRES_NEW para sobrevivir rollback")
        }
    }

    @Test
    void registroBiometricoBloqueaTrasTresClavesFallidasYPersisteAuditoria() {
        Map env = entornoPrueba()
        BiometriaWebAuthnServicio svc = env.svc as BiometriaWebAuthnServicio
        List<Map<String, Object>> auditoria = env.auditoria as List<Map<String, Object>>
        Map<String, Object> estadoUsuario = env.estadoUsuario as Map<String, Object>
        List<String> avisados = []
        svc.auditoriaSeguridad.avisos = new RecuperacionClaveServicio(null, null, null, 'x', 'x', 'x', 30) {
            @Override
            boolean avisarBloqueo(Map u, String destino, int minutos, String ip) { avisados << (u.usuario as String); true }
        }

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance('EC')
        ecGen.initialize(new ECGenParameterSpec('secp256r1'))
        KeyPair kp = ecGen.generateKeyPair()

        // 3 intentos fallidos con clave incorrecta bloquean la cuenta (OWASP A07 / SEPS-CE Art. 8 num. 8)
        3.times {
            Map ops = svc.opcionesRegistro(1L)
            String cd = b64Url(JsonOutput.toJson([type: 'webauthn.create', challenge: ops.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8))
            ErrorNegocio err = assertThrows(ErrorNegocio) {
                svc.registrarCredencial(1L, [clave: 'Mala.123', credentialId: 'c1', clavePublica: b64Url(kp.public.encoded), clientDataJSON: cd])
            }
            assertEquals(HttpStatus.UNAUTHORIZED, err.estado)
        }
        assertNotNull(estadoUsuario.bloqueadoHasta, 'La cuenta debe quedar bloqueada al 3er fallo de clave')
        assertEquals(3, auditoria.count { it.evento == 'BIOMETRIA_FALLO' && it.detalle == 'REGISTRO_CLAVE_INVALIDA' })

        assertEquals(['1145525752'], avisados, 'El tercer fallo avisa al titular una sola vez')
        assertEquals(1, auditoria.count { it.evento == 'LOGIN_BLOQUEADO' })

        // Aunque ahora envíe la clave correcta, sigue bloqueada
        Map ops4 = svc.opcionesRegistro(1L)
        String cd4 = b64Url(JsonOutput.toJson([type: 'webauthn.create', challenge: ops4.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8))
        ErrorNegocio errBloq = assertThrows(ErrorNegocio) {
            svc.registrarCredencial(1L, [clave: 'Pjl.2026', credentialId: 'c1', clavePublica: b64Url(kp.public.encoded), clientDataJSON: cd4])
        }
        assertEquals(HttpStatus.UNAUTHORIZED, errBloq.estado)
        assertTrue(auditoria.any { it.evento == 'BIOMETRIA_FALLO' && it.detalle == 'REGISTRO_CUENTA_BLOQUEADA' })
    }

    @Test
    void validaFormatoYSimuladorCodigoDactilar() {
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234E5678'))
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('v1234e5678'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido('V1234-5678'))
        assertFalse(BiometriaWebAuthnServicio.formatoCodigoDactilarValido(null))

        String sim = BiometriaWebAuthnServicio.codigoDactilarSimulado('1145525752')
        assertTrue(BiometriaWebAuthnServicio.formatoCodigoDactilarValido(sim))
        assertEquals(sim, BiometriaWebAuthnServicio.codigoDactilarSimulado('1145525752'))
    }

    @Test
    void flujoCompletoWebAuthnYPruebasNegativasDeSeguridad() {
        Map env = entornoPrueba()
        BiometriaWebAuthnServicio svc = env.svc as BiometriaWebAuthnServicio
        List<Map<String, Object>> retos = env.retos as List<Map<String, Object>>
        List<Map<String, Object>> auditoria = env.auditoria as List<Map<String, Object>>
        Map<String, Object> estadoUsuario = env.estadoUsuario as Map<String, Object>

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance('EC')
        ecGen.initialize(new ECGenParameterSpec('secp256r1'))
        KeyPair dispositivoKp = ecGen.generateKeyPair()

        // Registro válido con clave actual
        Map opsReg = svc.opcionesRegistro(1L)
        String clientDataReg = b64Url(JsonOutput.toJson([type: 'webauthn.create', challenge: opsReg.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8))
        Map reg = svc.registrarCredencial(1L, [
            clave           : 'Pjl.2026',
            credentialId    : 'cred-pixel9-001',
            clavePublica    : b64Url(dispositivoKp.public.encoded),
            algoritmo       : 'ES256',
            clientDataJSON  : clientDataReg,
            metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
            dispositivo     : 'Android (BiometricPrompt)',
        ])
        assertEquals(1L, reg.idCredencial)

        // Punto 1 (OWASP A01): otro socio NO puede registrar ni borrar un credentialId ya existente (409)
        Map opsOtro = svc.opcionesRegistro(2L)
        String cdOtro = b64Url(JsonOutput.toJson([type: 'webauthn.create', challenge: opsOtro.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8))
        ErrorNegocio errDup = assertThrows(ErrorNegocio) {
            svc.registrarCredencial(2L, [clave: 'Pjl.2026', credentialId: 'cred-pixel9-001', clavePublica: b64Url(dispositivoKp.public.encoded), clientDataJSON: cdOtro])
        }
        assertEquals(HttpStatus.CONFLICT, errDup.estado)

        // Punto 1 (OWASP A01): otro socio NO puede dar de baja la credencial del socio 1 (404)
        ErrorNegocio errBajaAjena = assertThrows(ErrorNegocio) { svc.revocarCredencial(2L, 1L) }
        assertEquals(HttpStatus.NOT_FOUND, errBajaAjena.estado)

        // Anti-enumeración: /verificar/opciones devuelve allowCredentials vacío
        assertEquals([], svc.opcionesVerificacion('9999999999', 'LOGIN', null).allowCredentials)
        Map opsLogin = svc.opcionesVerificacion('1145525752', 'LOGIN', null)
        assertEquals([], opsLogin.allowCredentials)

        // Punto 4 (OWASP A07): rechazar origin no permitido
        byte[] cdOrigenMalo = JsonOutput.toJson([type: 'webauthn.get', challenge: opsLogin.challenge, origin: 'https://evil.example']).getBytes(StandardCharsets.UTF_8)
        byte[] adOk = authDataCon(RP_ID, 0x05, 1)
        assertThrows(ErrorNegocio) {
            svc.validarVerificacion([
                credentialId: 'cred-pixel9-001', clientDataJSON: b64Url(cdOrigenMalo),
                authenticatorData: b64Url(adOk), signature: b64Url(firmarAsercion(dispositivoKp, adOk, cdOrigenMalo)), proposito: 'LOGIN',
            ])
        }
        assertTrue(auditoria.any { it.evento == 'BIOMETRIA_FALLO' && (it.detalle as String).startsWith('ORIGEN_NO_PERMITIDO') })

        // Punto 4 + OWASP A09: al fallar rpIdHash después de consumir el reto, el reto queda usado y la auditoría persiste
        Map opsRpMalo = svc.opcionesVerificacion('1145525752', 'LOGIN', null)
        byte[] cdRpMalo = JsonOutput.toJson([type: 'webauthn.get', challenge: opsRpMalo.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8)
        byte[] adRpMalo = authDataCon('otro-dominio.ec', 0x05, 1)
        assertThrows(ErrorNegocio) {
            svc.validarVerificacion([
                credentialId: 'cred-pixel9-001', clientDataJSON: b64Url(cdRpMalo),
                authenticatorData: b64Url(adRpMalo), signature: b64Url(firmarAsercion(dispositivoKp, adRpMalo, cdRpMalo)), proposito: 'LOGIN',
            ])
        }
        assertNotNull(retos.find { it.challenge == opsRpMalo.challenge }.usado, 'El reto debe permanecer consumido tras el error')
        assertTrue(auditoria.any { it.evento == 'BIOMETRIA_FALLO' && it.detalle == 'VERIF_RPID_HASH_INVALIDO' })

        // Verificación LOGIN válida (sign_count = 5) y claim idUsuario en JWT (UsuarioActual.idUsuario())
        Map opsValido = svc.opcionesVerificacion('1145525752', 'LOGIN', null)
        byte[] clientBytes = JsonOutput.toJson([type: 'webauthn.get', challenge: opsValido.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8)
        byte[] authData5 = authDataCon(RP_ID, 0x05, 5)
        Map loginResp = svc.validarVerificacion([
            credentialId     : 'cred-pixel9-001',
            clientDataJSON   : b64Url(clientBytes),
            authenticatorData: b64Url(authData5),
            signature        : b64Url(firmarAsercion(dispositivoKp, authData5, clientBytes)),
            proposito        : 'LOGIN',
        ])
        assertNotNull(loginResp.token)
        assertEquals(9L, SignedJWT.parse(loginResp.token as String).JWTClaimsSet.getLongClaim('idUsuario'))
        assertEquals('SOCIO', (loginResp.usuario as Map).rol)

        // Punto 4 (OWASP A07): rechazar sign_count que vuelve a cero (0 <= 5)
        Map opsClone = svc.opcionesVerificacion('1145525752', 'LOGIN', null)
        byte[] cdClone = JsonOutput.toJson([type: 'webauthn.get', challenge: opsClone.challenge, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8)
        byte[] adCero = authDataCon(RP_ID, 0x05, 0)
        assertThrows(ErrorNegocio) {
            svc.validarVerificacion([
                credentialId: 'cred-pixel9-001', clientDataJSON: b64Url(cdClone),
                authenticatorData: b64Url(adCero), signature: b64Url(firmarAsercion(dispositivoKp, adCero, cdClone)), proposito: 'LOGIN',
            ])
        }
        assertTrue(auditoria.any { it.evento == 'BIOMETRIA_FALLO' && (it.detalle as String).startsWith('VERIF_SIGNCOUNT_CLONADO') })

        // Punto 5 (OWASP A07/A09): cuenta con bloqueado_hasta futuro NO puede ingresar por biometría
        estadoUsuario.bloqueadoHasta = LocalDateTime.now().plusMinutes(15)
        assertThrows(ErrorNegocio) {
            svc.validarVerificacion([
                credentialId: 'cred-pixel9-001', clientDataJSON: b64Url(clientBytes),
                authenticatorData: b64Url(authDataCon(RP_ID, 0x05, 6)),
                signature: b64Url(firmarAsercion(dispositivoKp, authDataCon(RP_ID, 0x05, 6), clientBytes)), proposito: 'LOGIN',
            ])
        }
        assertTrue(auditoria.any { it.evento == 'BIOMETRIA_FALLO' && it.detalle == 'BIOMETRIA_LOGIN_BLOQUEADO' })

        // Baja propia de dispositivo funciona
        estadoUsuario.bloqueadoHasta = null
        svc.revocarCredencial(1L, 1L)
        assertTrue(svc.listarCredenciales(1L).empty)
    }

    @Test
    void consentimientoIgnoraBanderaBiometricaEnviadaPorElCliente() {
        Map<String, Object> insertado = [:]
        Bd bdFake = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map p = [:]) {
                sql.contains('lop_texto') ? [[tipo: 'AUTORIZACION', version: '2026.2', huella: 'c' * 64] as Map<String, Object>] : []
            }

            @Override
            int ejecutar(String sql, Map p = [:]) { 0 }

            @Override
            Long insertar(String tabla, Map vals, String pk) {
                insertado.putAll(vals)
                10L
            }

            @Override
            void auditar(String u, String ev, String ent, Object idEnt, String det, String ip) { }
        }
        SocioRepositorio sociosFake = new SocioRepositorio(bdFake) {
            @Override
            Map porId(Long id) { [idSocio: id, cedula: '1145525752', nombres: 'María', apellidoPaterno: 'Fernanda', celular: '099', correo: 'm@t.ec'] }
        }
        ConsentimientoServicio cs = new ConsentimientoServicio(bdFake, sociosFake)
        cs.firmar(1L, 'MOVIL', [acepta: true, versionTexto: '2026.2', huellaTexto: 'c' * 64,
                                verificadoBiometria: true, metodoVerificacion: 'WEBAUTHN_PLATAFORMA'])

        // Punto 3 (LOPDP Art. 8): el servidor ignora la declaración del cliente y guarda 'N' / 'CREDENCIALES'
        assertEquals('N', insertado.verificado_biometria)
        assertEquals('CREDENCIALES', insertado.metodo_verificacion)
    }
}
