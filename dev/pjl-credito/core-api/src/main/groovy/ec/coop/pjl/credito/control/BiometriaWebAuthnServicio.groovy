package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.seguridad.Cedula
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn / FIDO2) y código dactilar.
 *
 * Cumple Art. 25 LOPDP: cero captura, transmisión o almacenamiento de plantillas biométricas
 * (huella o rostro). La verificación ocurre en el enclave seguro del dispositivo (iOS Face ID/Touch ID,
 * Android BiometricPrompt, Huawei HMS, Poco/Xiaomi HyperOS/MIUI) y Oracle solo persiste la clave
 * pública en {@code tb_credencial_webauthn}.
 */
@CompileStatic
@Service
class BiometriaWebAuthnServicio {

    static final long TTL_CHALLENGE_SEG = 300L
    static final String PROPOSITOS_LOGIN = 'LOGIN'
    static final String PROPOSITOS_CONSENTIMIENTO = 'CONSENTIMIENTO_LOPDP'

    private static final SecureRandom RNG = new SecureRandom()
    private final Map<String, Map<String, Object>> retos = new ConcurrentHashMap<>()

    final Bd bd
    final SocioRepositorio socios
    final JwtEncoder jwt
    final long minutosJwt
    final String rpId
    final String rpNombre

    BiometriaWebAuthnServicio(Bd bd, SocioRepositorio socios, JwtEncoder jwt,
                              @Value('${pjl.jwt.minutos:480}') long minutosJwt,
                              @Value('${pjl.webauthn.rp-id:localhost}') String rpId,
                              @Value('${pjl.webauthn.rp-nombre:COAC Padre Julián Lorente}') String rpNombre) {
        this.bd = bd
        this.socios = socios
        this.jwt = jwt
        this.minutosJwt = minutosJwt
        this.rpId = rpId
        this.rpNombre = rpNombre
    }

    /** Valida formato del código dactilar ecuatoriano (10 caracteres alfanuméricos, nunca logueado). */
    static boolean formatoCodigoDactilarValido(String codigo) {
        codigo != null && codigo.trim().toUpperCase(Locale.ROOT) ==~ /^[A-Z0-9]{10}$/
    }

    /** Hash SHA-256 con salt determinístico por solicitud para auditoría sin persistir texto plano. */
    static String hashCodigoDactilar(Long idSolicitud, String codigo) {
        String norm = codigo.trim().toUpperCase(Locale.ROOT)
        byte[] digest = MessageDigest.getInstance('SHA-256')
                .digest("pjl-dactilar-v1|${idSolicitud}|${norm}".getBytes(StandardCharsets.UTF_8))
        digest.encodeHex().toString()
    }

    /** Código dactilar determinístico para el simulador de Registro Civil en desarrollo/UAT. */
    static String codigoDactilarSimulado(String cedula) {
        byte[] d = MessageDigest.getInstance('SHA-256')
                .digest("pjl-rc-seed|${cedula}".getBytes(StandardCharsets.UTF_8))
        String letras = 'ABCDEFGHJKLMNPQRSTVWXYZ'
        char l1 = letras.charAt((d[0] & 0xFF) % letras.length())
        char l2 = letras.charAt((d[1] & 0xFF) % letras.length())
        int n1 = ((d[2] & 0xFF) * 256 + (d[3] & 0xFF)) % 10000
        int n2 = ((d[4] & 0xFF) * 256 + (d[5] & 0xFF)) % 10000
        String.format(Locale.ROOT, '%c%04d%c%04d', l1, n1, l2, n2)
    }

    /** Paso 1 de registro: genera challenge WebAuthn/FIDO2 de un solo uso para el socio autenticado. */
    Map<String, Object> opcionesRegistro(Long idSocio, String hostSolicitado = null) {
        Map socio = socios.porId(idSocio)
        if (!socio) throw ErrorNegocio.noEncontrado('El socio')
        String challenge = nuevoChallenge()
        retos[challenge] = [
            idSocio  : idSocio,
            proposito: 'REGISTRO',
            expira   : Instant.now().plusSeconds(TTL_CHALLENGE_SEG),
        ] as Map<String, Object>
        limpiarRetosVencidos()

        List<Map> existentes = credencialesActivas(idSocio)
        String rpEfectivo = resolverRpId(hostSolicitado)
        [
            challenge             : challenge,
            rp                    : [id: rpEfectivo, name: rpNombre],
            user                  : [
                id         : Base64.urlEncoder.withoutPadding().encodeToString("socio-${idSocio}".getBytes(StandardCharsets.UTF_8)),
                name       : Cedula.enmascarar(socio.cedula as String),
                displayName: "${socio.nombres} ${socio.apellidoPaterno}".trim(),
            ],
            pubKeyCredParams      : [
                [type: 'public-key', alg: -7],   // ES256 (ECDSA P-256)
                [type: 'public-key', alg: -257], // RS256
            ],
            timeout               : 60000,
            attestation           : 'none',
            authenticatorSelection: [
                authenticatorAttachment: 'platform',
                residentKey            : 'preferred',
                userVerification       : 'required',
            ],
            excludeCredentials    : existentes.collect { Map c -> [id: c.credentialId, type: 'public-key'] },
        ] as Map<String, Object>
    }

    /** Paso 2 de registro: valida challenge y persiste únicamente la clave pública en Oracle. */
    @Transactional
    Map<String, Object> registrarCredencial(Long idSocio, Map<String, Object> cuerpo) {
        String credentialId = (cuerpo?.credentialId as String)?.trim()
        String clavePublica = (cuerpo?.clavePublica as String)?.trim()
        String clientDataB64 = (cuerpo?.clientDataJSON as String)?.trim()
        String metodo = ((cuerpo?.metodoBiometrico as String) ?: 'WEBAUTHN_PLATAFORMA').trim().take(40)
        String dispositivo = ((cuerpo?.dispositivo as String) ?: 'Dispositivo móvil').trim().take(120)
        String algoritmo = ((cuerpo?.algoritmo as String) ?: 'ES256').trim().take(20)

        if (!credentialId || !clavePublica || !clientDataB64) {
            throw ErrorNegocio.regla('Faltan datos de la credencial WebAuthn (credentialId, clavePublica, clientDataJSON).')
        }
        Map clientData = decodificarClientData(clientDataB64)
        if (clientData.type != 'webauthn.create') {
            throw ErrorNegocio.regla('Tipo de operación WebAuthn inválido para registro.')
        }
        consumirChallenge(clientData.challenge as String, idSocio, 'REGISTRO')

        bd.ejecutar('DELETE FROM tb_credencial_webauthn WHERE credential_id = :cid', [cid: credentialId])
        Long idCred = bd.insertar('tb_credencial_webauthn', [
            id_socio          : idSocio,
            credential_id     : credentialId.take(255),
            clave_publica_cose: clavePublica.take(2000),
            algoritmo         : algoritmo,
            sign_count        : 0L,
            metodo_biometrico : metodo,
            dispositivo       : dispositivo,
            activa            : 'S',
        ], 'ID_CREDENCIAL')
        bd.auditar(UsuarioActual.usuario(), 'WEBAUTHN_REGISTRO', 'SOCIO', idSocio,
                "Credencial ${idCred} (${metodo})", UsuarioActual.ip())
        [idCredencial: idCred, credentialId: credentialId, metodoBiometrico: metodo, dispositivo: dispositivo] as Map<String, Object>
    }

    /** Paso 1 de verificación: genera challenge de un solo uso para LOGIN o step-up CONSENTIMIENTO_LOPDP. */
    Map<String, Object> opcionesVerificacion(String usuario, String proposito, Long idSocioAutenticado = null, String hostSolicitado = null) {
        String prop = (proposito ?: PROPOSITOS_LOGIN).trim().toUpperCase(Locale.ROOT)
        if (!(prop in [PROPOSITOS_LOGIN, PROPOSITOS_CONSENTIMIENTO])) {
            throw ErrorNegocio.regla('Propósito biométrico no válido (use LOGIN o CONSENTIMIENTO_LOPDP).')
        }
        Long idSocio = idSocioAutenticado
        if (!idSocio) {
            if (!usuario?.trim()) throw ErrorNegocio.regla('Indica tu cédula para ingresar con biometría.')
            Map u = socios.usuario(usuario.trim())
            if (!u || u.rol != 'SOCIO' || !u.idSocio) {
                throw new ErrorNegocio(HttpStatus.NOT_FOUND, 'BIOMETRIA_NO_CONFIGURADA',
                        'No encontramos biometría activa para este dispositivo. Ingresa con tu clave.')
            }
            idSocio = (u.idSocio as Number).longValue()
        }
        List<Map> creds = credencialesActivas(idSocio)
        if (!creds) {
            throw new ErrorNegocio(HttpStatus.NOT_FOUND, 'BIOMETRIA_NO_CONFIGURADA',
                    'Aún no has activado huella o rostro en este dispositivo. Ingresa con tu clave para activarlo.')
        }
        String challenge = nuevoChallenge()
        retos[challenge] = [
            idSocio  : idSocio,
            proposito: prop,
            expira   : Instant.now().plusSeconds(TTL_CHALLENGE_SEG),
        ] as Map<String, Object>
        limpiarRetosVencidos()

        [
            challenge       : challenge,
            rpId            : resolverRpId(hostSolicitado),
            timeout         : 60000,
            userVerification: 'required',
            proposito       : prop,
            allowCredentials: creds.collect { Map c -> [id: c.credentialId, type: 'public-key'] },
        ] as Map<String, Object>
    }

    /** Paso 2 de verificación: valida la aserción WebAuthn/FIDO2 y emite JWT RS256 o marca LOPDP verificado. */
    @Transactional
    Map<String, Object> validarVerificacion(Map<String, Object> cuerpo, Long idSocioAutenticado = null) {
        String credentialId = (cuerpo?.credentialId as String)?.trim()
        String clientDataB64 = (cuerpo?.clientDataJSON as String)?.trim()
        String authenticatorDataB64 = (cuerpo?.authenticatorData as String)?.trim()
        String signatureB64 = (cuerpo?.signature as String)?.trim()
        String proposito = ((cuerpo?.proposito as String) ?: PROPOSITOS_LOGIN).trim().toUpperCase(Locale.ROOT)
        Long idConsentimiento = cuerpo?.idConsentimiento ? (cuerpo.idConsentimiento as Number).longValue() : null

        if (!credentialId || !clientDataB64 || !authenticatorDataB64 || !signatureB64) {
            throw ErrorNegocio.regla('Faltan datos de verificación WebAuthn (credentialId, clientDataJSON, authenticatorData, signature).')
        }
        Map cred = bd.uno('''SELECT id_credencial, id_socio, credential_id, clave_publica_cose, algoritmo, sign_count, metodo_biometrico
                              FROM tb_credencial_webauthn
                             WHERE credential_id = :cid AND activa = 'S' ''', [cid: credentialId])
        if (!cred) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_INVALIDA', 'Credencial biométrica no reconocida.')
        }
        Long idSocio = (cred.idSocio as Number).longValue()
        if (idSocioAutenticado != null && idSocio != idSocioAutenticado) {
            throw ErrorNegocio.prohibido('La credencial biométrica no pertenece a tu cuenta.')
        }

        Map clientData = decodificarClientData(clientDataB64)
        if (clientData.type != 'webauthn.get') {
            throw ErrorNegocio.regla('Tipo de operación WebAuthn inválido para verificación.')
        }
        consumirChallenge(clientData.challenge as String, idSocio, proposito)

        byte[] authData = decodificarBase64Url(authenticatorDataB64)
        byte[] clientDataBytes = decodificarBase64Url(clientDataB64)
        byte[] sigBytes = decodificarBase64Url(signatureB64)

        if (authData.length < 37) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_INVALIDA', 'Datos del autenticador incompletos.')
        }
        int flags = authData[32] & 0xFF
        boolean userPresent = (flags & 0x01) != 0
        boolean userVerified = (flags & 0x04) != 0
        if (!userPresent || !userVerified) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_NO_VERIFICADO',
                    'Se requiere verificación biométrica (huella o rostro) en el dispositivo.')
        }
        long nuevoSignCount = (((long) (authData[33] & 0xFF)) << 24) |
                (((long) (authData[34] & 0xFF)) << 16) |
                (((long) (authData[35] & 0xFF)) << 8) |
                ((long) (authData[36] & 0xFF))
        long anteriorSignCount = (cred.signCount as Number).longValue()
        if (anteriorSignCount > 0 && nuevoSignCount > 0 && nuevoSignCount <= anteriorSignCount) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_CLONADA',
                    'Contador de firma inválido: posible clonación de credencial.')
        }

        verificarFirmaSiX509(cred.clavePublicaCose as String, cred.algoritmo as String, authData, clientDataBytes, sigBytes)

        bd.ejecutar('UPDATE tb_credencial_webauthn SET sign_count = :sc, ultimo_uso = LOCALTIMESTAMP WHERE id_credencial = :id',
                [sc: nuevoSignCount, id: cred.idCredencial])

        if (proposito == PROPOSITOS_CONSENTIMIENTO) {
            Long idC = idConsentimiento ?: (socios.consentimientoVigente(idSocio)?.idConsentimiento as Long)
            if (idC) {
                bd.ejecutar('''UPDATE tb_consentimiento_lopdp
                                  SET verificado_biometria = 'S', metodo_verificacion = :m
                                WHERE id_consentimiento = :c AND id_socio = :s''',
                        [m: cred.metodoBiometrico, c: idC, s: idSocio])
            }
            bd.auditar(UsuarioActual.usuario(), 'LOPDP_BIOMETRIA_OK', 'SOCIO', idSocio,
                    "Consentimiento ${idC ?: 'pendiente'} (${cred.metodoBiometrico})", UsuarioActual.ip())
            return [verificadoBiometria: true, metodoVerificacion: cred.metodoBiometrico, idConsentimiento: idC] as Map<String, Object>
        }

        // Propósito LOGIN: emitir JWT RS256 para el socio
        Map u = bd.uno("SELECT id_usuario, usuario, nombre_completo, rol, agencia, id_socio FROM tb_usuario WHERE id_socio = :s AND rol = 'SOCIO' AND activo = 'S'", [s: idSocio])
        if (!u) throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'CREDENCIALES', 'Cuenta de socio inactiva.')
        Instant ahora = Instant.now()
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer('pjl-core-api')
                .subject(u.usuario as String)
                .issuedAt(ahora)
                .expiresAt(ahora.plus(Duration.ofMinutes(minutosJwt)))
                .claim('rol', u.rol)
                .claim('nombre', u.nombreCompleto)
                .claim('idUsuario', u.idUsuario)
                .claim('agencia', u.agencia ?: '')
                .claim('idSocio', u.idSocio)
                .claim('amr', ['hwk', 'user'])
                .build()
        String token = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).tokenValue
        bd.ejecutar('UPDATE tb_usuario SET ultimo_acceso = LOCALTIMESTAMP WHERE id_usuario = :id', [id: u.idUsuario])
        bd.auditar(u.usuario as String, 'LOGIN_BIOMETRIA', 'USUARIO', u.idUsuario as Long, cred.metodoBiometrico as String, UsuarioActual.ip())
        [
            token   : token,
            expiraEn: minutosJwt * 60,
            usuario : [
                usuario: Cedula.enmascarar(u.usuario as String),
                nombre : u.nombreCompleto,
                rol    : u.rol,
                agencia: u.agencia,
                idSocio: u.idSocio,
            ],
        ] as Map<String, Object>
    }

    List<Map> credencialesActivas(Long idSocio) {
        bd.lista('''SELECT id_credencial, credential_id, metodo_biometrico, dispositivo, creado_en, ultimo_uso
                      FROM tb_credencial_webauthn
                     WHERE id_socio = :s AND activa = 'S'
                     ORDER BY creado_en DESC''', [s: idSocio])
    }

    @SuppressWarnings('CatchException')
    private void verificarFirmaSiX509(String claveB64, String algoritmo, byte[] authData, byte[] clientDataBytes, byte[] sigBytes) {
        byte[] spkiBytes = decodificarBase64Url(claveB64)
        byte[] clientHash = MessageDigest.getInstance('SHA-256').digest(clientDataBytes)
        byte[] firmado = new byte[authData.length + clientHash.length]
        System.arraycopy(authData, 0, firmado, 0, authData.length)
        System.arraycopy(clientHash, 0, firmado, authData.length, clientHash.length)

        String keyAlg = algoritmo == 'RS256' ? 'RSA' : 'EC'
        String sigAlg = algoritmo == 'RS256' ? 'SHA256withRSA' : 'SHA256withECDSA'
        try {
            PublicKey pub = KeyFactory.getInstance(keyAlg).generatePublic(new X509EncodedKeySpec(spkiBytes))
            Signature verifier = Signature.getInstance(sigAlg)
            verifier.initVerify(pub)
            verifier.update(firmado)
            if (!verifier.verify(sigBytes)) {
                throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_FIRMA_INVALIDA', 'Firma biométrica inválida.')
            }
        } catch (ErrorNegocio e) {
            throw e
        } catch (Exception e) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_FIRMA_INVALIDA', 'No se pudo verificar la firma biométrica del dispositivo.')
        }
    }

    private void consumirChallenge(String challenge, Long idSocio, String proposito) {
        if (!challenge) throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_RETO', 'Falta el challenge WebAuthn.')
        Map<String, Object> reto = retos.remove(challenge)
        if (!reto || ((Instant) reto.expira).isBefore(Instant.now())) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_RETO', 'El reto biométrico expiró. Inténtalo de nuevo.')
        }
        if (((Number) reto.idSocio).longValue() != idSocio || reto.proposito != proposito) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'WEBAUTHN_RETO', 'El reto biométrico no corresponde a esta operación.')
        }
    }

    private static Map decodificarClientData(String b64) {
        String json = new String(decodificarBase64Url(b64), StandardCharsets.UTF_8)
        Object parsed = new JsonSlurper().parseText(json)
        if (!(parsed instanceof Map)) throw ErrorNegocio.regla('clientDataJSON inválido.')
        (Map) parsed
    }

    private static byte[] decodificarBase64Url(String valor) {
        String limpio = valor.replace('-', '+').replace('_', '/')
        int pad = (4 - (limpio.length() % 4)) % 4
        Base64.decoder.decode(limpio + ('=' * pad))
    }

    private static String nuevoChallenge() {
        byte[] bytes = new byte[32]
        RNG.nextBytes(bytes)
        Base64.urlEncoder.withoutPadding().encodeToString(bytes)
    }

    private String resolverRpId(String hostSolicitado) {
        if (!hostSolicitado?.trim()) return rpId
        String trimmed = hostSolicitado.trim()
        int colon = trimmed.indexOf(':')
        String host = colon > 0 ? trimmed.substring(0, colon) : trimmed
        // Solo ASCII válido para DNS (evita homógrafos Unicode / CWE-176)
        StringBuilder sb = new StringBuilder(host.length())
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i)
            if (c >= ('A' as char) && c <= ('Z' as char)) {
                int lower = ((int) c) + 32
                sb.append((char) lower)
            } else if ((c >= ('a' as char) && c <= ('z' as char)) || (c >= ('0' as char) && c <= ('9' as char)) || c == ('.' as char) || c == ('-' as char)) {
                sb.append(c)
            } else {
                return rpId
            }
        }
        sb.length() > 0 ? sb.toString() : rpId
    }

    private void limpiarRetosVencidos() {
        Instant ahora = Instant.now()
        retos.entrySet().removeIf { Map.Entry<String, Map<String, Object>> e -> ((Instant) e.value.expira).isBefore(ahora) }
    }
}
