package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.seguridad.Cedula
import groovy.json.JsonException
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.regex.Pattern

/**
 * ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn / FIDO2) y código dactilar.
 *
 * Cumplimiento OWASP A01/A04/A07/A09, LOPDP Art. 8/25/37 y SEPS-CE Art. 5 num. 3 / Art. 8 num. 8:
 * - Cero plantillas biométricas en servidor (solo clave pública SPKI en tb_credencial_webauthn).
 * - Retos WebAuthn persistidos en Oracle (int_reto_webauthn) para soportar múltiples réplicas de core-api.
 * - Validación estricta de origin, rpIdHash (SHA-256 del rpId fijo de configuración), UP+UV y signCount.
 * - Sin enumeración de cédulas en /verificar/opciones (allowCredentials vacío en LOGIN público).
 * - Reautenticación con clave al registrar dispositivo, baja individual (filtrada por socio) y bloqueo de cuenta.
 */
@Service
@CompileStatic
class BiometriaWebAuthnServicio {

    static final Pattern PATRON_DACTILAR = Pattern.compile('^[A-Z0-9]{10}$')
    static final long TTL_CHALLENGE_SEG = 300L
    static final Set<String> PROPOSITOS_VALIDOS = ['LOGIN', 'CONSENTIMIENTO_LOPDP'] as Set<String>
    /** Confirmación de una operación: solo la verifica SegundoFactorServicio, nunca los endpoints de verificación. */
    static final String TRANSACCION = 'TRANSACCION'
    static final Set<String> ALGORITMOS_VALIDOS = ['ES256', 'RS256'] as Set<String>
    /** Lo que la app del socio declara (app-socio/src/biometria.ts). Se muestra después: solo se guardan estos textos. */
    static final Set<String> METODOS = ['WEBAUTHN_PLATAFORMA'] as Set<String>
    static final Set<String> DISPOSITIVOS = ['iOS (Face ID / Touch ID)', 'Huawei (HMS Biometría)', 'Xiaomi/Poco (HyperOS/MIUI)',
                                             'Android (BiometricPrompt)', 'Navegador con sensor local'] as Set<String>
    private static final Pattern ID_CREDENCIAL = ~/[A-Za-z0-9_-]{1,255}/
    private static final int LARGO_CLAVE_PUBLICA = 2000
    static final String FALLO_GENERICO = 'No se pudo verificar tu biometría. Intenta nuevamente o usa tu clave.'
    private static final SecureRandom RNG = new SecureRandom()

    final Bd bd
    final SocioRepositorio socios
    final JwtEncoder jwt
    final PasswordEncoder passwordEncoder
    final AuditoriaSeguridad auditoriaSeguridad
    final long minutosJwt
    final String rpId
    final String rpNombre
    final Set<String> origenesPermitidos
    final byte[] rpIdHashEsperado
    /** Duración máxima de la sesión, la misma que aplica SesionServicio. */
    @Value('${pjl.jwt.maximo-horas:8}')
    long maximoHoras = 8

    BiometriaWebAuthnServicio(
            Bd bd,
            SocioRepositorio socios,
            JwtEncoder jwt,
            PasswordEncoder passwordEncoder,
            AuditoriaSeguridad auditoriaSeguridad,
            @Value('${pjl.jwt.minutos:15}') long minutosJwt,
            @Value('${pjl.biometria.rp-id:localhost}') String rpId,
            @Value('${pjl.biometria.rp-nombre:COAC Padre Julián Lorente}') String rpNombre,
            @Value('${pjl.biometria.origenes:${pjl.cors:http://localhost:8082}}') String origenesCsv) {
        this.bd = bd
        this.socios = socios
        this.jwt = jwt
        this.passwordEncoder = passwordEncoder
        this.auditoriaSeguridad = auditoriaSeguridad
        this.minutosJwt = minutosJwt
        this.rpId = rpId?.trim() ?: 'localhost'
        this.rpNombre = rpNombre
        this.origenesPermitidos = ((origenesCsv ?: '').split(',')*.trim())
                .findAll { String s -> !s.empty } as Set<String>
        this.rpIdHashEsperado = MessageDigest.getInstance('SHA-256')
                .digest(this.rpId.getBytes(StandardCharsets.UTF_8))
    }

    /** Valida el formato del código dactilar ecuatoriano (10 caracteres alfanuméricos, reverso de cédula). */
    static boolean formatoCodigoDactilarValido(String codigo) {
        codigo != null && PATRON_DACTILAR.matcher(codigo.trim().toUpperCase(Locale.ROOT)).matches()
    }

    /** Genera un código dactilar determinístico para el simulador de Registro Civil (solo dev/UAT). */
    static String codigoDactilarSimulado(String cedula) {
        byte[] digest = MessageDigest.getInstance('SHA-256')
                .digest("PJL-SIM-RC|${cedula}".getBytes(StandardCharsets.UTF_8))
        char l1 = ('A' as char) + (Math.abs((int) digest[0]) % 26) as char
        char l2 = ('A' as char) + (Math.abs((int) digest[1]) % 26) as char
        int n1 = Math.abs(ByteBuffer.wrap(digest, 2, 4).int) % 10000
        int n2 = Math.abs(ByteBuffer.wrap(digest, 6, 4).int) % 10000
        String.format('%c%04d%c%04d', l1, n1, l2, n2)
    }

    /** Lista las credenciales WebAuthn activas del socio autenticado (nunca expone claves privadas). */
    List<Map<String, Object>> listarCredenciales(Long idSocio) {
        bd.lista('''SELECT id_credencial, credential_id, algoritmo, metodo_biometrico, dispositivo, creado_en, ultimo_uso
                      FROM tb_credencial_webauthn
                     WHERE id_socio = :s AND activa = 'S'
                     ORDER BY creado_en DESC''', [s: idSocio])
    }

    /** Genera un reto WebAuthn persistido en Oracle para enrolar la biometría local del dispositivo. */
    @Transactional
    Map<String, Object> opcionesRegistro(Long idSocio) {
        Map socio = socios.porId(idSocio)
        String challenge = nuevoChallenge()
        guardarReto(challenge, idSocio, 'REGISTRO')
        List<Map<String, Object>> existentes = listarCredenciales(idSocio)
        [
            challenge             : challenge,
            rp                    : [id: rpId, name: rpNombre],
            user                  : [
                id         : Base64.urlEncoder.withoutPadding()
                        .encodeToString("socio-${idSocio}".getBytes(StandardCharsets.UTF_8)),
                name       : Cedula.enmascarar(socio.cedula as String),
                displayName: "${socio.nombres} ${socio.apellidoPaterno}".trim(),
            ],
            pubKeyCredParams      : [
                [type: 'public-key', alg: -7],   // ES256 (ECDSA P-256)
                [type: 'public-key', alg: -257], // RS256 (RSA)
            ],
            timeout               : 60000,
            attestation           : 'none',
            authenticatorSelection: [
                authenticatorAttachment: 'platform',
                residentKey            : 'required',
                requireResidentKey     : true,
                userVerification       : 'required',
            ],
            excludeCredentials    : existentes.collect { Map c -> [id: c.credentialId, type: 'public-key'] },
        ]
    }

    /**
     * Registra la clave pública SPKI del dispositivo (Art. 25 LOPDP: cero plantillas biométricas).
     * OWASP A01/A07: exige reautenticación con clave actual, rechaza credential_id duplicados (409)
     * y verifica clientData.type + clientData.origin + challenge persistido de un solo uso.
     */
    @Transactional
    Map<String, Object> registrarCredencial(Long idSocio, Map datos) {
        Map<String, Object> u = exigirClave(idSocio, datos?.clave as String, 'REGISTRO', 'Debes confirmar tu clave actual para activar la biometría.')

        String credentialId = (datos?.credentialId as String)?.trim()
        String clavePublica = (datos?.clavePublica as String)?.trim()
        String algoritmo = ((datos?.algoritmo as String)?.trim()?.toUpperCase(Locale.ROOT)) ?: 'ES256'
        String clientDataB64 = (datos?.clientDataJSON as String)?.trim()
        String metodo = (datos?.metodoBiometrico as String)?.trim() ?: 'WEBAUTHN_PLATAFORMA'
        String dispositivo = (datos?.dispositivo as String)?.trim() ?: null

        if (!credentialId || !clavePublica || !clientDataB64) {
            auditarFallo(u.usuario as String, idSocio, 'REGISTRO_DATOS_INCOMPLETOS')
            throw ErrorNegocio.regla('Datos de registro biométrico incompletos.')
        }
        if (!(algoritmo in ALGORITMOS_VALIDOS)) {
            auditarFallo(u.usuario as String, idSocio, 'REGISTRO_ALGORITMO_NO_SOPORTADO')
            throw ErrorNegocio.regla('Algoritmo WebAuthn no soportado (use ES256 o RS256).')
        }
        if (!(metodo in METODOS) || (dispositivo && !(dispositivo in DISPOSITIVOS)) || !ID_CREDENCIAL.matcher(credentialId).matches() ||
                clavePublica.length() > LARGO_CLAVE_PUBLICA) {
            auditarFallo(u.usuario as String, idSocio, 'REGISTRO_DATOS_NO_VALIDOS')
            throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'DATO_NO_VALIDO', 'Los datos del dispositivo no son válidos.')
        }

        Map clientData = decodificarClientData(clientDataB64, u.usuario as String, idSocio)
        if (clientData.type != 'webauthn.create') {
            auditarFallo(u.usuario as String, idSocio, 'REGISTRO_TIPO_INVALIDO')
            throw ErrorNegocio.regla('Tipo de ceremonia WebAuthn inválido para registro.')
        }
        validarOrigen(clientData.origin as String, u.usuario as String, idSocio)
        consumirReto(clientData.challenge as String, idSocio, 'REGISTRO', u.usuario as String)

        // Verifica que la clave pública sea un X.509 SubjectPublicKeyInfo válido (nunca datos biométricos)
        decodificarClavePublica(clavePublica, algoritmo, u.usuario as String, idSocio)

        // OWASP A01: nunca borrar credenciales existentes; rechazar si credential_id ya existe
        Map<String, Object> dup = bd.uno('SELECT id_credencial FROM tb_credencial_webauthn WHERE credential_id = :cid', [cid: credentialId])
        if (dup) {
            auditarFallo(u.usuario as String, idSocio, 'REGISTRO_CREDENCIAL_DUPLICADA')
            throw ErrorNegocio.conflicto('Esta credencial biométrica ya se encuentra registrada.')
        }

        Long idCred = bd.insertar('tb_credencial_webauthn', [
            id_socio          : idSocio,
            credential_id     : credentialId,
            clave_publica_cose: clavePublica,
            algoritmo         : algoritmo,
            sign_count        : 0L,
            metodo_biometrico : metodo,
            dispositivo       : dispositivo,
            activa            : 'S',
        ], 'ID_CREDENCIAL')
        bd.auditar(UsuarioActual.usuario(), 'BIOMETRIA_REGISTRO', 'CREDENCIAL_WEBAUTHN', idCred,
                "Credencial ${idCred} (${metodo})", UsuarioActual.ip())
        [idCredencial: idCred, credentialId: credentialId, metodoBiometrico: metodo, dispositivo: dispositivo]
    }

    /** La cuenta del socio, si confirma su clave actual. Los fallos cuentan para el mismo bloqueo que el ingreso. */
    private Map<String, Object> exigirClave(Long idSocio, String claveDada, String accion, String rechazo) {
        String ip = UsuarioActual.ip()
        auditoriaSeguridad.exigirIp(ip)
        String clave = claveDada ?: ''
        Map<String, Object> u = bd.uno(
                'SELECT id_usuario, usuario, rol, nombre_completo, correo, clave_hash, bloqueado_hasta FROM tb_usuario WHERE id_socio = :s AND rol = \'SOCIO\' AND activo = \'S\'',
                [s: idSocio])
        if (!u) {
            auditarFallo(null, idSocio, "${accion}_USUARIO_INACTIVO".toString())
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', rechazo)
        }
        Long idUsuario = (u.idUsuario as Number).longValue()
        if (estaBloqueado(u.bloqueadoHasta)) {
            auditarFallo(u.usuario as String, idSocio, "${accion}_CUENTA_BLOQUEADA".toString())
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', 'Tu cuenta está temporalmente bloqueada.')
        }
        if (clave.empty || !passwordEncoder.matches(clave, u.claveHash as String)) {
            // OWASP A07 / SEPS-CE Art. 8 num. 8: aplica el mismo tope de 3 fallos en transacción REQUIRES_NEW
            boolean recienBloqueada = auditoriaSeguridad.registrarFalloClave(idUsuario)
            auditoriaSeguridad.falloDesde(ip)
            auditarFallo(u.usuario as String, idSocio, "${accion}_CLAVE_INVALIDA".toString())
            if (recienBloqueada) auditoriaSeguridad.avisarBloqueo(u, socios.correoAvisos(idSocio), ip)
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', rechazo)
        }
        if (!auditoriaSeguridad.aceptarClave(idUsuario)) {
            auditarFallo(u.usuario as String, idSocio, "${accion}_CUENTA_BLOQUEADA".toString())
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', 'Tu cuenta está temporalmente bloqueada.')
        }
        u
    }

    /**
     * Da de baja una credencial biométrica propia del socio autenticado (OWASP A01: filtrado por id_socio). Pide la clave actual:
     * sin credencial, quien tenga la sesión abierta podría evitar el segundo factor.
     */
    @Transactional
    void revocarCredencial(Long idSocio, Long idCredencial, String clave) {
        exigirClave(idSocio, clave, 'BAJA', 'Debes confirmar tu clave actual para dar de baja el dispositivo.')
        int n = bd.ejecutar('''UPDATE tb_credencial_webauthn SET activa = 'N'
                                WHERE id_credencial = :id AND id_socio = :s AND activa = 'S' ''',
                [id: idCredencial, s: idSocio])
        if (n != 1) throw ErrorNegocio.noEncontrado('La credencial biométrica')
        bd.auditar(UsuarioActual.usuario(), 'BIOMETRIA_BAJA', 'CREDENCIAL_WEBAUTHN', idCredencial,
                'Dispositivo dado de baja por el titular', UsuarioActual.ip())
    }

    /**
     * Genera opciones y reto persistido para autenticación biométrica (LOGIN o CONSENTIMIENTO_LOPDP).
     * Anti-enumeración (OWASP A01/A07): en LOGIN público nunca revela si la cédula existe o tiene
     * biometría activa ni expone credential_id (allowCredentials vacío — passkey/discoverable).
     */
    @Transactional
    Map<String, Object> opcionesVerificacion(String usuario, String proposito, Long idSocioAutenticado) {
        String prop = (proposito?.trim()?.toUpperCase(Locale.ROOT)) ?: 'LOGIN'
        if (!(prop in PROPOSITOS_VALIDOS)) {
            throw ErrorNegocio.regla('Propósito biométrico no válido.')
        }

        String challenge = nuevoChallenge()
        if (prop == 'CONSENTIMIENTO_LOPDP') {
            if (!idSocioAutenticado) throw ErrorNegocio.prohibido('Requiere sesión activa de socio.')
            List<Map<String, Object>> creds = listarCredenciales(idSocioAutenticado)
            if (!creds) throw ErrorNegocio.regla('No tienes biometría activada en este dispositivo.')
            guardarReto(challenge, idSocioAutenticado, prop)
            return opcionesPara(challenge, prop, creds)
        }

        auditoriaSeguridad.exigirIp(UsuarioActual.ip())
        // LOGIN público: respuesta idéntica, y con las mismas sentencias, exista o no la cédula / tenga o no biometría activa
        Map u = SesionServicio.cuentaDeIngreso(bd, socios, usuario?.trim() ?: '-', true)
        Long idSocio = (u?.idSocio as Long) ?: BloqueoAcceso.NADIE
        boolean activa = !listarCredenciales(idSocio).empty && !estaBloqueado(u?.bloqueadoHasta)
        guardarReto(challenge, activa ? idSocio : BloqueoAcceso.NADIE, prop)
        opcionesPara(challenge, prop, [])
    }

    /** Reto ligado a una operación del socio (tipo, referencia y monto). */
    @Transactional
    Map<String, Object> opcionesTransaccion(Long idSocio, String operacion) {
        List<Map<String, Object>> creds = listarCredenciales(idSocio)
        if (!creds) throw ErrorNegocio.regla('Activa primero la biometría de tu dispositivo.')
        String challenge = nuevoChallenge()
        guardarReto(challenge, idSocio, TRANSACCION, operacion)
        opcionesPara(challenge, TRANSACCION, creds)
    }

    /** Comprueba la confirmación de una operación; cualquier falla es un ErrorNegocio y gasta el reto. */
    void verificarTransaccion(Long idSocio, String operacion, Map segundoFactor) {
        Object asercion = segundoFactor.asercion
        String idReto = segundoFactor.idReto as String
        try {
            verificarAsercion(asercion instanceof Map ? (Map) asercion : [:], idSocio, TRANSACCION, operacion, idReto)
        } catch (ErrorNegocio e) {
            if (idReto) auditoriaSeguridad.consumirReto(idReto, idSocio, TRANSACCION, operacion)
            throw e
        }
    }

    private Map<String, Object> opcionesPara(String challenge, String proposito, List<Map<String, Object>> creds) {
        [
            challenge       : challenge,
            rpId            : rpId,
            timeout         : 60000,
            userVerification: 'required',
            proposito       : proposito,
            allowCredentials: creds.collect { Map c -> [id: c.credentialId, type: 'public-key'] },
        ] as Map<String, Object>
    }

    /** Ingreso o confirmación LOPDP con la biometría del dispositivo. */
    @Transactional
    Map<String, Object> validarVerificacion(Map datos, Long idSocioAutenticado = null) {
        String prop = ((datos?.proposito as String)?.trim()?.toUpperCase(Locale.ROOT)) ?: 'LOGIN'
        if (!(prop in PROPOSITOS_VALIDOS)) {
            auditarFallo(null, idSocioAutenticado, 'VERIF_PROPOSITO_INVALIDO')
            throw ErrorNegocio.regla('Propósito biométrico no válido.')
        }
        boolean ingreso = prop == 'LOGIN'
        if (ingreso) auditoriaSeguridad.exigirIp(UsuarioActual.ip())
        Map<String, Map<String, Object>> verificada
        try {
            verificada = verificarAsercion(datos, idSocioAutenticado, prop)
        } catch (ErrorNegocio e) {
            if (ingreso) auditoriaSeguridad.falloDesde(UsuarioActual.ip())
            throw e
        }
        Map<String, Object> cred = verificada.cred, u = verificada.cuenta
        Long idSocio = (cred.idSocio as Number).longValue()

        if (prop == 'CONSENTIMIENTO_LOPDP') {
            Long idC = Montos.identificador(datos.idConsentimiento, 'autorización')
            if (idC) {
                int confirmadas = bd.ejecutar('''UPDATE tb_consentimiento_lopdp
                                  SET verificado_biometria = 'S', metodo_verificacion = :m
                                WHERE id_consentimiento = :c AND id_socio = :s AND revocado = 'N' AND reemplazado = 'N' ''',
                        [m: cred.metodoBiometrico, c: idC, s: idSocio])
                if (confirmadas != 1) throw ErrorNegocio.noEncontrado('Una autorización vigente con ese número')
            }
            bd.auditar(u.usuario as String, 'BIOMETRIA_LOPDP', 'SOCIO', idSocio,
                    "Consentimiento ${idC ?: 'pendiente'} (${cred.metodoBiometrico})", UsuarioActual.ip())
            return [verificadoBiometria: true, metodoVerificacion: cred.metodoBiometrico, idConsentimiento: idC]
        }

        String token = SesionServicio.emitir(jwt, u, minutosJwt, [amr: 'webauthn_biometric'] as Map<String, Object>)
        SesionServicio.anotarIngreso(bd, u)
        bd.auditar(u.usuario as String, 'LOGIN_BIOMETRICO', 'USUARIO', u.idUsuario,
                "Acceso WebAuthn (${cred.metodoBiometrico})", UsuarioActual.ip())
        [
            token   : token,
            expiraEn: minutosJwt * 60,
            ingresoAnterior: SesionServicio.ingresoAnterior(u.ultimoAcceso, maximoHoras),
            usuario : [
                usuario: Cedula.enmascarar(u.usuario as String),
                nombre : u.nombreCompleto,
                rol    : u.rol,
                agencia: u.agencia,
                idSocio: u.idSocio,
            ],
        ]
    }

    /**
     * Valida la firma criptográfica WebAuthn/FIDO2 (ECDSA P-256 o RSA-SHA256) emitida por el enclave
     * seguro del teléfono, verificando origin, rpIdHash, banderas UP+UV, signCount estricto y bloqueo.
     * Con idReto, el reto firmado debe ser ese. Devuelve la credencial y la cuenta de su titular.
     */
    private Map<String, Map<String, Object>> verificarAsercion(Map datos, Long idSocioAutenticado, String prop,
                                                               String operacion = null, String idReto = null) {
        String credentialId = (datos?.credentialId as String)?.trim()
        String clientDataB64 = (datos?.clientDataJSON as String)?.trim()
        String authDataB64 = (datos?.authenticatorData as String)?.trim()
        String firmaB64 = (datos?.signature as String)?.trim()
        if (!credentialId || !clientDataB64 || !authDataB64 || !firmaB64) {
            auditarFallo(null, idSocioAutenticado, 'VERIF_DATOS_INCOMPLETOS')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        Map<String, Object> cred = bd.uno('''SELECT id_credencial, id_socio, clave_publica_cose, algoritmo, sign_count, metodo_biometrico
                                               FROM tb_credencial_webauthn
                                              WHERE credential_id = :cid AND activa = 'S' ''', [cid: credentialId])
        if (!cred) {
            auditarFallo(null, idSocioAutenticado, 'VERIF_CREDENCIAL_INEXISTENTE')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        Long idSocio = (cred.idSocio as Number).longValue()
        if (prop != 'LOGIN' && (!idSocioAutenticado || idSocioAutenticado != idSocio)) {
            auditarFallo(UsuarioActual.usuario(), idSocioAutenticado, 'VERIF_SOCIO_NO_COINCIDE')
            throw ErrorNegocio.prohibido('La credencial no pertenece al socio autenticado.')
        }

        Map<String, Object> u = bd.uno(
                'SELECT id_usuario, usuario, nombre_completo, rol, agencia, id_socio, bloqueado_hasta, version_sesion, ultimo_acceso FROM tb_usuario WHERE id_socio = :s AND rol = \'SOCIO\' AND activo = \'S\'',
                [s: idSocio])
        if (!u) {
            auditarFallo(null, idSocio, 'VERIF_USUARIO_INACTIVO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        if (estaBloqueado(u.bloqueadoHasta)) {
            auditarFallo(u.usuario as String, idSocio, 'BIOMETRIA_LOGIN_BLOQUEADO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        byte[] clientDataBytes = bytesDe(clientDataB64, u.usuario as String, idSocio)
        Map clientData = decodificarClientDataBytes(clientDataBytes, u.usuario as String, idSocio)
        if (clientData.type != 'webauthn.get') {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_TIPO_INVALIDO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        validarOrigen(clientData.origin as String, u.usuario as String, idSocio)
        if (prop == TRANSACCION && (!idReto || clientData.challenge as String != idReto)) {
            auditarFallo(u.usuario as String, idSocio, 'RETO_DISTINTO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        consumirReto(clientData.challenge as String, idSocio, prop, u.usuario as String, operacion)

        byte[] authData = bytesDe(authDataB64, u.usuario as String, idSocio)
        if (authData.length < 37) {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_AUTHDATA_CORTO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        // OWASP A07: validar rpIdHash (primeros 32 bytes de authenticatorData == SHA-256(rpId))
        byte[] rpIdHashRecibido = Arrays.copyOfRange(authData, 0, 32)
        if (!MessageDigest.isEqual(rpIdHashRecibido, rpIdHashEsperado)) {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_RPID_HASH_INVALIDO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        int flags = authData[32] & 0xFF
        boolean userPresent = (flags & 0x01) != 0
        boolean userVerified = (flags & 0x04) != 0
        if (!userPresent || !userVerified) {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_SIN_UP_UV')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        long signCount = ((authData[33] & 0xFFL) << 24) | ((authData[34] & 0xFFL) << 16) |
                ((authData[35] & 0xFFL) << 8) | (authData[36] & 0xFFL)
        long prevCount = (cred.signCount as Number ?: 0L).longValue()
        // OWASP A07: si ya había contador positivo, no se acepta retroceso ni vuelta a cero
        if (prevCount > 0L && signCount <= prevCount) {
            auditarFallo(u.usuario as String, idSocio, "VERIF_SIGNCOUNT_CLONADO(${signCount}<=${prevCount})")
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        byte[] clientHash = MessageDigest.getInstance('SHA-256').digest(clientDataBytes)
        byte[] firmado = new byte[authData.length + clientHash.length]
        System.arraycopy(authData, 0, firmado, 0, authData.length)
        System.arraycopy(clientHash, 0, firmado, authData.length, clientHash.length)

        PublicKey pub = decodificarClavePublica(cred.clavePublicaCose as String, cred.algoritmo as String, u.usuario as String, idSocio)
        String jcaAlg = (cred.algoritmo as String) == 'RS256' ? 'SHA256withRSA' : 'SHA256withECDSA'
        if (!firmaValida(jcaAlg, pub, firmado, bytesDe(firmaB64, u.usuario as String, idSocio))) {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_FIRMA_INVALIDA')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }

        // Condicionado al contador leído: dos usos simultáneos de la misma firma no pasan los dos
        int n = bd.ejecutar('UPDATE tb_credencial_webauthn SET sign_count = :sc, ultimo_uso = LOCALTIMESTAMP WHERE id_credencial = :id AND NVL(sign_count, 0) = :previo',
                [sc: signCount, id: cred.idCredencial, previo: prevCount])
        if (n != 1) {
            auditarFallo(u.usuario as String, idSocio, 'VERIF_SIGNCOUNT_SIMULTANEO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        [cred: cred, cuenta: u]
    }

    private void guardarReto(String challenge, Long idSocio, String proposito, String operacion = null) {
        bd.ejecutar('DELETE FROM int_reto_webauthn WHERE expira < LOCALTIMESTAMP OR usado IS NOT NULL', [:])
        // El vencimiento sale del reloj de Oracle, el mismo que lo comprueba. Sin un socio (NADIE) no inserta nada
        bd.ejecutar('''INSERT INTO int_reto_webauthn (challenge, id_socio, proposito, operacion, expira)
                       SELECT :ch, id_socio, :p, :o, LOCALTIMESTAMP + NUMTODSINTERVAL(:seg, 'SECOND') FROM tb_socio WHERE id_socio = :s''', [
            ch : challenge,
            s  : idSocio,
            p  : proposito,
            o  : operacion,
            seg: TTL_CHALLENGE_SEG,
        ] as Map<String, Object>)
    }

    private void consumirReto(String challenge, Long idSocio, String proposito, String usuario, String operacion = null) {
        if (!challenge) {
            auditarFallo(usuario, idSocio, 'RETO_AUSENTE')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
        // OWASP A09: se consume en transacción REQUIRES_NEW para no revertirse si falla una validación posterior
        if (!auditoriaSeguridad.consumirReto(challenge, idSocio, proposito, operacion)) {
            auditarFallo(usuario, idSocio, 'RETO_EXPIRADO_O_REUSADO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
    }

    private void validarOrigen(String origin, String usuario, Long idSocio) {
        if (!origin || !(origin in origenesPermitidos)) {
            auditarFallo(usuario, idSocio, "ORIGEN_NO_PERMITIDO(${origin?.take(60)?.replaceAll('[^A-Za-z0-9:/._-]', '?')})")
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
    }

    private Map decodificarClientData(String b64, String usuario, Long idSocio) {
        decodificarClientDataBytes(bytesDe(b64, usuario, idSocio), usuario, idSocio)
    }

    private Map decodificarClientDataBytes(byte[] bytes, String usuario, Long idSocio) {
        try {
            Object parsed = new JsonSlurper().parse(bytes, 'UTF-8')
            if (!(parsed instanceof Map)) throw new IllegalArgumentException('JSON no es objeto')
            (Map) parsed
        } catch (JsonException | IllegalArgumentException ignored) {
            auditarFallo(usuario, idSocio, 'CLIENTDATA_JSON_INVALIDO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
    }

    private PublicKey decodificarClavePublica(String b64, String algoritmo, String usuario, Long idSocio) {
        try {
            byte[] der = decodificarB64Url(b64)
            String family = algoritmo == 'RS256' ? 'RSA' : 'EC'
            KeyFactory.getInstance(family).generatePublic(new X509EncodedKeySpec(der))
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
            auditarFallo(usuario, idSocio, 'CLAVE_PUBLICA_INVALIDA')
            throw ErrorNegocio.regla('La clave pública WebAuthn no tiene formato SPKI válido.')
        }
    }

    private static boolean estaBloqueado(Object bloqueadoHasta) {
        if (bloqueadoHasta == null) return false
        LocalDateTime hasta = bloqueadoHasta instanceof Timestamp
                ? ((Timestamp) bloqueadoHasta).toLocalDateTime()
                : (bloqueadoHasta instanceof LocalDateTime ? (LocalDateTime) bloqueadoHasta : null)
        hasta != null && hasta.isAfter(LocalDateTime.now())
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false) MetricasSeguridad metricas

    private void auditarFallo(String usuario, Long idSocio, String motivo) {
        // Sin sesión es un ingreso; con ella, el registro de la huella o la confirmación de una operación
        if (UsuarioActual.jwt() == null && !motivo.startsWith('REGISTRO_')) metricas?.ingresoFallido('biometria')
        String actor = usuario ? Cedula.enmascarar(usuario) : (UsuarioActual.usuario() ?: 'anonimo')
        auditoriaSeguridad.auditar(actor, 'BIOMETRIA_FALLO', 'CREDENCIAL_WEBAUTHN', idSocio, motivo, UsuarioActual.ip())
    }

    private byte[] bytesDe(String b64, String usuario, Long idSocio) {
        try {
            decodificarB64Url(b64)
        } catch (IllegalArgumentException ignored) {
            auditarFallo(usuario, idSocio, 'BASE64_INVALIDO')
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'NO_AUTORIZADO', FALLO_GENERICO)
        }
    }

    private static boolean firmaValida(String algoritmo, PublicKey clave, byte[] datos, byte[] firma) {
        try {
            Signature s = Signature.getInstance(algoritmo)
            s.initVerify(clave)
            s.update(datos)
            s.verify(firma)
        } catch (GeneralSecurityException ignored) {   // una firma mal formada no es una firma válida
            false
        }
    }

    private static byte[] decodificarB64Url(String valor) {
        String limpio = valor.replace('-', '+').replace('_', '/')
        int pad = (4 - (limpio.length() % 4)) % 4
        Base64.decoder.decode(limpio + ('=' * pad))
    }

    private static String nuevoChallenge() {
        byte[] bytes = new byte[32]
        RNG.nextBytes(bytes)
        Base64.urlEncoder.withoutPadding().encodeToString(bytes)
    }
}
