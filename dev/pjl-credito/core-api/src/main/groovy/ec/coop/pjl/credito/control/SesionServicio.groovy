package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import groovy.transform.CompileStatic
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * Vida de la sesión. El token es corto y lleva la versión de sesión de la cuenta (claim «ver») y la hora del ingreso
 * («ingreso»). {@link VigenciaSesion} compara la versión, el rol y la agencia con la base en cada petición, así que
 * salir, cambiar la clave o desactivar la cuenta vale desde la petición siguiente en todas las réplicas.
 * No hay un registro de sesiones: salir sube la versión y cierra todas las de esa cuenta, en todos sus dispositivos.
 */
@Service
@CompileStatic
class SesionServicio {

    static final String VERSION = 'ver'
    static final String INGRESO = 'ingreso'
    static final String EMISOR = 'pjl-core-api'

    private final JwtEncoder jwt
    private final Bd bd
    private final long minutos
    private final long maximoHoras

    SesionServicio(JwtEncoder jwt, Bd bd, @Value('${pjl.jwt.minutos:15}') long minutos, @Value('${pjl.jwt.maximo-horas:8}') long maximoHoras) {
        this.jwt = jwt; this.bd = bd; this.minutos = minutos; this.maximoHoras = maximoHoras
    }

    /** Destinatario del token: la app del socio o la Web Trx, según el rol de la cuenta. */
    static String destinatario(Object rol) { rol == 'SOCIO' ? 'pjl-credito-movil' : 'pjl-credito-web' }

    /** Token de un ingreso nuevo. `u` es la fila de TB_USUARIO leída al comprobar la credencial. */
    static String emitir(JwtEncoder jwt, Map u, long minutos, Map<String, Object> extra = [:]) {
        Instant ahora = Instant.now()
        Map<String, Object> claims = [rol: u.rol, nombre: u.nombreCompleto, idUsuario: u.idUsuario, agencia: u.agencia ?: '',
                                      (VERSION): u.versionSesion ?: 0L, (INGRESO): ahora.epochSecond] as Map<String, Object>
        if (u.idSocio) claims.idSocio = u.idSocio
        firmar(jwt, u.usuario as String, ahora, ahora.plus(Duration.ofMinutes(minutos)), claims + extra)
    }

    /**
     * La cuenta con la que se ingresa: por su alias o, si no tiene uno, por su usuario. Con alias, el usuario ya no sirve. Hace
     * siempre las dos consultas, para que el tiempo no diga cuál acertó. Si el usuario de alguien del personal coincide con el
     * alias de un socio, vale la del canal por el que se entra.
     */
    static Map cuentaDeIngreso(Bd bd, SocioRepositorio socios, String nombre, boolean socio) {
        Map porUsuario = socios.usuario(nombre)
        Map porAlias = bd.uno('SELECT * FROM tb_usuario WHERE LOWER(alias) = LOWER(:u) AND activo = \'S\'', [u: nombre])
        List<Map> posibles = [porUsuario?.alias ? null : porUsuario, porAlias].findAll { Map u -> u != null }
        posibles.find { Map u -> (u.rol == 'SOCIO') == socio } ?: (posibles ? posibles[0] : null)
    }

    /**
     * Ingreso correcto, con clave o con huella: guarda el anterior y, si es un socio, se lo avisa. La renovación del token
     * no pasa por aquí.
     */
    static void anotarIngreso(Bd bd, Map u) {
        bd.ejecutar('UPDATE tb_usuario SET ultimo_acceso = LOCALTIMESTAMP, ingreso_anterior = ultimo_acceso WHERE id_usuario = :id',
                [id: u.idUsuario])
        if (u.rol == 'SOCIO' && u.idSocio) {
            new AvisoServicio(bd).registrar(u.idSocio as Long, AvisoServicio.INGRESO, AvisoServicio.REALIZADO, "ING-${UUID.randomUUID()}".toString())
        }
    }

    /** Hasta cuándo vale la clave; null si no se conoce cuándo se cambió. */
    static LocalDateTime claveVence(Object claveCambiada, long dias) {
        claveCambiada instanceof LocalDateTime ? ((LocalDateTime) claveCambiada).plusDays(dias) : null
    }

    /**
     * El ingreso anterior de la cuenta, si su sesión aún podría seguir abierta (dentro de la duración máxima): la app lo
     * muestra para que el titular reconozca un ingreso que no es suyo.
     */
    static LocalDateTime ingresoAnterior(Object ultimoAcceso, long maximoHoras) {
        LocalDateTime anterior = ultimoAcceso instanceof LocalDateTime ? (LocalDateTime) ultimoAcceso : null
        anterior != null && anterior.isAfter(LocalDateTime.now().minusHours(maximoHoras)) ? anterior : null
    }

    /**
     * Token nuevo para una sesión vigente. Conserva la versión del token recibido, no la de la base: si la cuenta salió
     * mientras tanto, el nuevo tampoco vale. No pasa de la duración máxima contada desde el ingreso.
     */
    Map renovar(Jwt actual) {
        Object version = actual?.getClaim(VERSION)
        Object ingreso = actual?.getClaim(INGRESO)
        if (!(version instanceof Number) || !(ingreso instanceof Number)) {
            throw ErrorNegocio.conflicto('Esta sesión la administra el proveedor de identidad y se renueva allí.')
        }
        Instant ahora = Instant.now()
        Instant limite = Instant.ofEpochSecond(((Number) ingreso).longValue()).plus(Duration.ofHours(maximoHoras))
        if (!ahora.isBefore(limite)) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'SESION_MAXIMA', 'La sesión llegó a su duración máxima. Ingresa de nuevo.')
        }
        Instant vence = ahora.plus(Duration.ofMinutes(minutos))
        if (vence.isAfter(limite)) vence = limite
        Map<String, Object> claims = actual.claims.findAll { String k, Object v -> !(k in ['iss', 'sub', 'aud', 'iat', 'exp']) }
        [token: firmar(jwt, actual.subject, ahora, vence, claims), expiraEn: Duration.between(ahora, vence).seconds]
    }

    /** Cierra todas las sesiones de la cuenta. Con un token del IdP no hay nada que cerrar aquí: lo hace el proveedor. */
    @Transactional
    void salir(Jwt actual) {
        Object id = actual?.getClaim(VERSION) == null ? null : actual.getClaim('idUsuario')
        if (id != null) bd.ejecutar('UPDATE tb_usuario SET version_sesion = version_sesion + 1 WHERE id_usuario = :id', [id: id])
        bd.auditar(UsuarioActual.usuario(), 'SALIR', 'USUARIO', id, null, UsuarioActual.ip())
    }

    private static String firmar(JwtEncoder jwt, String sujeto, Instant emitido, Instant vence, Map<String, Object> claims) {
        JwtClaimsSet.Builder b = JwtClaimsSet.builder().issuer(EMISOR).subject(sujeto)
                .audience([destinatario(claims.rol)]).issuedAt(emitido).expiresAt(vence)
        claims.each { String k, Object v -> b.claim(k, v) }
        jwt.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), b.build())).tokenValue
    }
}

/** Un token propio lleva su emisor, el destinatario de su rol y un vencimiento; si comparte la clave otro servicio, el suyo no vale aquí. */
@CompileStatic
class TokenPropio implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2TokenValidatorResult AJENO =
            OAuth2TokenValidatorResult.failure(new OAuth2Error('invalid_token', 'El token no es de este sistema', null))

    @Override
    OAuth2TokenValidatorResult validate(Jwt jwt) {
        boolean propio = jwt.getClaimAsString('iss') == SesionServicio.EMISOR && jwt.issuedAt != null && jwt.expiresAt != null &&
                jwt.audience?.contains(SesionServicio.destinatario(jwt.getClaim('rol')))
        propio ? OAuth2TokenValidatorResult.success() : AJENO
    }
}

/**
 * Compara cada token del core-api con su cuenta: activa y con la misma versión, rol y agencia. Es una consulta por
 * clave primaria y no se guarda en caché: con varias réplicas, una caché retrasaría el cierre de la sesión.
 */
@CompileStatic
class VigenciaSesion implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2TokenValidatorResult CERRADA =
            OAuth2TokenValidatorResult.failure(new OAuth2Error('invalid_token', 'La sesion ya no esta vigente', null))

    private final Bd bd

    VigenciaSesion(Bd bd) { this.bd = bd }

    @Override
    OAuth2TokenValidatorResult validate(Jwt jwt) {
        Object id = jwt.getClaim('idUsuario')
        Object version = jwt.getClaim(SesionServicio.VERSION)
        if (!(id instanceof Number) || !(version instanceof Number)) return CERRADA
        Map u = bd.uno('SELECT activo, rol, agencia, version_sesion FROM tb_usuario WHERE id_usuario = :id', [id: id])
        boolean vigente = u != null && u.activo in [true, 'S'] && u.rol == jwt.getClaim('rol') && (u.agencia ?: '') == (jwt.getClaim('agencia') ?: '') &&
                ((u.versionSesion ?: 0L) as Number).longValue() == ((Number) version).longValue()
        vigente ? OAuth2TokenValidatorResult.success() : CERRADA
    }
}
