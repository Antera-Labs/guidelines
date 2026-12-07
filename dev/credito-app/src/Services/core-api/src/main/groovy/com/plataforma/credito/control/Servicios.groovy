package com.plataforma.credito.control

import com.plataforma.credito.comun.Cedula
import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.comun.UsuarioActual
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.PagoIntentoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.Transaccion
import com.plataforma.credito.integracion.CoreBancarioCliente
import com.plataforma.credito.integracion.NubePrivadaCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.math.RoundingMode
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** LOPDP: autorización de consulta a la central de riesgos y uso de datos personales. */
@Service
class ConsentimientoServicio {

    static final String VERSION_TEXTO = '2026.1'
    final Bd bd
    final SocioRepositorio socios

    ConsentimientoServicio(Bd bd, SocioRepositorio socios) { this.bd = bd; this.socios = socios }

    @Transactional
    Long firmar(Long idSocio, String canal, Map datos) {
        if (!datos?.acepta) throw ErrorNegocio.regla('Debes aceptar la autorización para continuar.')
        Map socio = socios.porId(idSocio)
        String nombres = "${socio.nombres} ${socio.apellidoPaterno} ${socio.apellidoMaterno ?: ''}".trim()
        String firma = MessageDigest.getInstance('SHA-256')
                .digest("${socio.cedula}|${VERSION_TEXTO}|${Instant.now()}|${UsuarioActual.ip()}".bytes).encodeHex().toString()
        Long id = bd.insertar('tb_consentimiento_lopdp', [
            id_socio: idSocio, nombres: nombres, cedula: socio.cedula, celular: datos.celular ?: socio.celular,
            correo: datos.correo ?: socio.correo, actividad_economica: (datos.actividadEconomica as String)?.take(120),
            canal: canal, version_texto: VERSION_TEXTO, firma_hash: firma, ip_origen: UsuarioActual.ip()?.take(45),
            vigente_hasta: LocalDate.now().plusMonths(24),
        ], 'ID_CONSENTIMIENTO')
        bd.auditar(UsuarioActual.usuario(), 'CONSENTIMIENTO_LOPDP', 'SOCIO', idSocio, "Firma ${firma.take(12)}…", UsuarioActual.ip())
        id
    }

    @Transactional
    List<Map> revocar(Long idSocio, Long idConsentimiento) {
        int n = bd.ejecutar('''UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
                                WHERE id_consentimiento = :c AND id_socio = :s AND revocado = 'N' ''', [c: idConsentimiento, s: idSocio])
        if (!n) throw ErrorNegocio.noEncontrado('La autorización vigente')
        bd.auditar(UsuarioActual.usuario(), 'REVOCAR_CONSENTIMIENTO', 'SOCIO', idSocio, "Consentimiento ${idConsentimiento}", UsuarioActual.ip())
        socios.consentimientos(idSocio)
    }
}

/** CU-06: monitoreo de cartera, pagos, cobranza y provisiones. */
@Slf4j
@Service
class CarteraServicio {

    final Bd bd
    final CarteraRepositorio repo
    final CatalogoRepositorio catalogo
    final SocioRepositorio socios
    final CoreBancarioCliente core
    final PagoIntentoRepositorio intentos
    final Transaccion tx

    CarteraServicio(Bd bd, CarteraRepositorio repo, CatalogoRepositorio catalogo, SocioRepositorio socios, CoreBancarioCliente core,
                    PagoIntentoRepositorio intentos, Transaccion tx) {
        this.bd = bd; this.repo = repo; this.catalogo = catalogo; this.socios = socios; this.core = core
        this.intentos = intentos; this.tx = tx
    }

    Map detalle(Long id) {
        repo.credito(id) + [tabla: repo.tabla(id), pagos: repo.pagos(id), gestiones: repo.gestiones(id),
                            alertas: repo.alertas(idCredito: id), totalAdeudado: repo.totalAdeudado(id)]
    }

    static final String CLAVE_VALIDA = /[A-Za-z0-9-]{8,36}/
    static final String CONCILIACION = 'Conciliación automática'

    /**
     * Pago de cuota idempotente (T02). La clave (cabecera Idempotency-Key) identifica el intento:
     * repetirla devuelve el mismo resultado sin debitar ni registrar otra vez.
     * Canal MOVIL: débito en el core sin transacción abierta, luego registro en Oracle. Si el
     * registro falla, el débito se reversa; si el reverso tampoco responde, el intento queda en
     * REVERSO_PENDIENTE y la conciliación lo reintenta hasta devolver el dinero.
     */
    Map pagar(Long idCredito, BigDecimal monto, String canal, Long idSocioPropietario = null, String clave = null) {
        if (!clave) {
            if (canal == 'MOVIL') throw new IllegalArgumentException('Falta la cabecera Idempotency-Key. Actualiza la app e intenta de nuevo.')
            clave = UUID.randomUUID().toString()
        }
        if (!(clave ==~ CLAVE_VALIDA)) throw new IllegalArgumentException('Idempotency-Key debe tener de 8 a 36 letras, números o guiones.')
        Map cr = repo.credito(idCredito)
        // M4: un crédito ajeno responde igual que uno inexistente (404), así no se pueden enumerar
        if (idSocioPropietario != null && (cr.idSocio as Long) != idSocioPropietario) throw ErrorNegocio.noEncontrado('El crédito')
        if (monto == null || monto <= 0.0G) throw ErrorNegocio.regla('Ingresa un monto mayor que cero.')
        monto = monto.setScale(2, RoundingMode.HALF_UP)

        Map previo = intentos.porClave(clave)
        if (previo) return repetir(previo, idCredito, monto)
        // Validaciones de PKG_CREDITO.REGISTRAR_PAGO antes de debitar: evitan débitos que luego habría que reversar
        if (cr.estado == 'CANCELADO') throw ErrorNegocio.conflicto('El crédito ya está cancelado.')
        if (monto > ((repo.totalAdeudado(idCredito) ?: 0) as BigDecimal) + 0.005G) throw ErrorNegocio.regla('El monto supera el total adeudado.')

        String referencia = "${canal == 'MOVIL' ? 'APP' : 'VEN'}-${clave}"
        String cuenta = canal == 'MOVIL' ? cuentaAhorros(cr.idSocio as Long) : null
        Long idIntento
        try {
            idIntento = intentos.crear([clave: clave, id_credito: idCredito, monto: monto, canal: canal, referencia: referencia,
                                        cuenta: cuenta, registrado_por: UsuarioActual.nombre().take(40)])
        } catch (DuplicateKeyException ignorada) {
            // Otra petición con la misma clave llegó primero
            return repetir(intentos.porClave(clave), idCredito, monto)
        }
        if (cuenta) {
            try {
                Map debito = core.debitar(cuenta, monto, referencia)
                intentos.actualizar(idIntento, [estado: 'DEBITADO', comprobante: (debito?.comprobante as String)?.take(40)])
            } catch (ErrorNegocio rechazo) {
                intentos.actualizar(idIntento, [estado: 'FALLIDO', mensaje: rechazo.message?.take(300)])
                throw rechazo
            } catch (ErrorIntegracion sinRespuesta) {
                log.warn('Débito {} sin confirmar del core: {}', referencia, sinRespuesta.message)
                throw new ErrorNegocio(HttpStatus.GATEWAY_TIMEOUT, 'PAGO_PENDIENTE',
                        'El core bancario no confirmó el débito. Revisa tu crédito en unos minutos: si se debitó, el pago se registrará solo. No pagues de nuevo.')
            }
        }
        repetir(completar(idIntento, UsuarioActual.nombre()), idCredito, monto)
    }

    private Map repetir(Map i, Long idCredito, BigDecimal monto) {
        if ((i.idCredito as Long) != idCredito || (i.monto as BigDecimal).compareTo(monto) != 0) {
            throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'CLAVE_REUTILIZADA', 'Esta clave de pago ya se usó con otro crédito o monto.')
        }
        switch (i.estado) {
            case 'REGISTRADO':
                return resultado(i)
            case 'FALLIDO':
                throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'PAGO_FALLIDO',
                        "El pago no se completó${i.mensaje ? ': ' + i.mensaje : '.'} Si hubo débito, el valor fue devuelto.".toString())
            default:
                throw new ErrorNegocio(HttpStatus.CONFLICT, 'PAGO_EN_PROCESO',
                        'El pago se está confirmando con el core bancario. Revisa tu crédito en unos minutos antes de volver a pagar.')
        }
    }

    private Map resultado(Map i) {
        [idPago: i.idPago, referencia: i.referencia, monto: i.monto, credito: repo.credito(i.idCredito as Long)]
    }

    /**
     * Registra en Oracle el pago ya debitado (MOVIL) o recibido en ventanilla. Si el registro falla
     * y hubo débito, lo reversa. Devuelve el intento en su estado final.
     */
    private Map completar(Long idIntento, String actor) {
        try {
            return tx.en {
                Map i = intentos.bloquear(idIntento)
                boolean listo = i.cuenta ? i.estado == 'DEBITADO' : i.estado == 'PENDIENTE'
                if (!listo) return i
                def r = bd.llamar('pkg_credito.registrar_pago', [i.idCredito, i.monto, i.canal, i.referencia, actor.take(40)], [Bd.NUMERO])
                Long idPago = (r[0] as Number).longValue()
                intentos.actualizar(idIntento, [estado: 'REGISTRADO', id_pago: idPago])
                bd.auditar(UsuarioActual.usuario(), 'PAGO', 'CREDITO', i.idCredito, "Pago ${i.monto} canal ${i.canal} ref ${i.referencia}", UsuarioActual.ip())
                i + [estado: 'REGISTRADO', idPago: idPago]
            }
        } catch (Exception e) {
            Map i = intentos.porId(idIntento)
            if (i?.estado == 'REGISTRADO') return i // falló después del commit: el pago quedó registrado
            String motivo = e instanceof ErrorNegocio ? e.message : 'No se pudo registrar el pago en la base de datos.'
            if (i?.cuenta) {
                reversar(i, motivo)
            } else if (i) {
                intentos.actualizar(idIntento, [estado: 'FALLIDO', mensaje: motivo.take(300)])
            }
            throw e
        }
    }

    /** Devuelve el débito: core idempotente por referencia, así que reintentarlo nunca acredita dos veces. */
    private void reversar(Map i, String motivo) {
        try {
            // Sin esta marca no se reversa: si Oracle no responde, el intento sigue DEBITADO y la conciliación registra el pago
            intentos.actualizar(i.idIntento as Long, [estado: 'REVERSO_PENDIENTE', mensaje: motivo?.take(300)])
        } catch (Exception e) {
            log.error('Débito {} sin registrar ni reversar: queda para conciliación', i.referencia, e)
            return
        }
        try {
            core.acreditar(i.cuenta as String, i.monto as BigDecimal, "REV-${i.referencia}".toString())
            intentos.actualizar(i.idIntento as Long, [estado: 'FALLIDO'])
            log.warn('Débito {} reversado por fallo al registrar el pago', i.referencia)
        } catch (Exception e) {
            intentos.actualizar(i.idIntento as Long, [intentos_reverso: ((i.intentosReverso ?: 0) as Integer) + 1])
            log.error('Reverso del débito {} pendiente: {}', i.referencia, e.message)
        }
    }

    private String cuentaAhorros(Long idSocio) {
        Map socio = socios.porId(idSocio)
        String cuenta = ((core.socio(socio.cedula as String)?.cuentas ?: []) as List<Map>).find { it.tipo == 'AHORRO_VISTA' }?.numero
        if (!cuenta) throw ErrorNegocio.regla('No encontramos tu cuenta de ahorros.')
        cuenta
    }

    /** Conciliación: resuelve los intentos de pago sin confirmar hace más de `minutos`. */
    void conciliarPagos(int minutos) {
        intentos.sinResolver(minutos).each { Map i ->
            try {
                conciliarPago(i)
            } catch (Exception e) {
                log.error('No se pudo conciliar el intento de pago {}', i.referencia, e)
            }
        }
    }

    void conciliarPago(Map i) {
        Long id = i.idIntento as Long
        switch (i.estado) {
            case 'PENDIENTE':
                // Ventanilla: el proceso murió antes de registrar. Móvil: el débito no se confirmó y hay que preguntar al core.
                Map op = i.cuenta ? core.operacion(i.referencia as String) : null
                if (op) {
                    if (transicion(id, 'PENDIENTE', [estado: 'DEBITADO', comprobante: (op.comprobante as String)?.take(40)])) {
                        completarSinError(id)
                    }
                } else {
                    transicion(id, 'PENDIENTE', [estado: 'FALLIDO', mensaje: 'El pago no llegó a completarse.'])
                }
                break
            case 'DEBITADO':
                completarSinError(id)
                break
            case 'REVERSO_PENDIENTE':
                reversar(i, i.mensaje as String)
                break
        }
    }

    private void completarSinError(Long id) {
        try {
            completar(id, CONCILIACION)
        } catch (Exception e) {
            log.warn('El pago del intento {} no se pudo registrar y se reversó (o quedó para reverso): {}', id, e.message)
        }
    }

    /** Cambia el estado solo si el intento sigue en `desde` (con la fila bloqueada). */
    private boolean transicion(Long id, String desde, Map<String, Object> campos) {
        tx.en {
            if (intentos.bloquear(id)?.estado != desde) return false
            intentos.actualizar(id, campos)
            true
        }
    }

    @Transactional
    Map gestionar(Long idCredito, Map g) {
        Map cr = repo.credito(idCredito)
        if (cr.estado == 'CANCELADO') throw ErrorNegocio.conflicto('El crédito está cancelado.')
        if (!(g.accion in ['LLAMADA', 'MENSAJE', 'VISITA', 'NOTIFICACION', 'ACUERDO_PAGO', 'DEMANDA'])) throw ErrorNegocio.regla('Acción de cobranza no válida.')
        if (!(g.resultado in ['CONTACTADO', 'NO_CONTACTADO', 'PROMESA_PAGO', 'PAGO_REALIZADO', 'RENUENTE'])) throw ErrorNegocio.regla('Resultado no válido.')
        String fase = g.fase ?: (cr.faseCobranza ?: 'PREVENTIVA')
        if (g.resultado == 'PROMESA_PAGO' && !g.fechaCompromiso) throw ErrorNegocio.regla('Indica la fecha del compromiso de pago.')
        bd.insertar('tb_gestion_cobranza', [
            id_credito: idCredito, fase: g.accion == 'DEMANDA' ? 'JUDICIAL' : fase, accion: g.accion, resultado: g.resultado,
            fecha_compromiso: g.fechaCompromiso ? LocalDate.parse(g.fechaCompromiso as String) : null,
            monto_compromiso: g.montoCompromiso, observacion: (g.observacion as String)?.take(500), id_usuario: UsuarioActual.idUsuario(),
        ])
        if (g.accion == 'DEMANDA') bd.ejecutar("UPDATE tb_credito SET estado = 'JUDICIAL' WHERE id_credito = :id", [id: idCredito])
        if (g.resultado in ['PROMESA_PAGO', 'PAGO_REALIZADO']) {
            bd.ejecutar("UPDATE tb_alerta_cartera SET atendida = 'S' WHERE id_credito = :id AND atendida = 'N'", [id: idCredito])
        }
        detalle(idCredito)
    }

    @Transactional
    void atenderAlerta(Long idAlerta) {
        if (!bd.ejecutar("UPDATE tb_alerta_cartera SET atendida = 'S' WHERE id_alerta = :id", [id: idAlerta])) throw ErrorNegocio.noEncontrado('La alerta')
    }

    @Transactional
    Map monitorear() {
        bd.llamar('pkg_credito.actualizar_cartera', [])
        bd.auditar(UsuarioActual.usuario(), 'MONITOREO_CARTERA', 'CARTERA', null, null, UsuarioActual.ip())
        catalogo.indicadores()
    }

    Map provisiones(String periodo) {
        String p = periodo ?: YearMonth.now().toString()
        def filas = catalogo.provisiones(p)
        [periodo: p, periodos: catalogo.periodosProvision(), categorias: filas,
         total: [creditos: filas.sum { it.creditos } ?: 0, ead: filas.sum { it.ead } ?: 0, perdidaEsperada: filas.sum { it.perdidaEsperada } ?: 0]]
    }

    @Transactional
    Map calcularProvisiones(String periodo) {
        String p = periodo ?: YearMonth.now().toString()
        if (!(p ==~ /\d{4}-\d{2}/)) throw ErrorNegocio.regla('El período debe tener el formato AAAA-MM.')
        bd.llamar('pkg_credito.calcular_provisiones', [p])
        bd.auditar(UsuarioActual.usuario(), 'CALCULO_PROVISIONES', 'CARTERA', p, null, UsuarioActual.ip())
        provisiones(p)
    }
}

/**
 * Autenticación con JWT firmado (HS256), con límite de intentos (T06):
 *  - 5 fallos de un usuario en 15 minutos (o 10 en una hora) lo bloquean; el contador se reinicia con un ingreso correcto;
 *  - 30 fallos desde una IP en 15 minutos bloquean esa IP;
 *  - los fallos se cuentan en tb_auditoria, así el límite se comparte entre instancias;
 *  - si el usuario no existe igual se calcula un hash, para que el tiempo no revele qué usuarios existen.
 */
@Slf4j
@Service
class AutenticacionServicio {
    private static final SecureRandom ALEATORIO = new SecureRandom()
    private static final long REFRESH_HORAS = 8

    static final int MAX_FALLOS_15_MIN = 5
    static final int MAX_FALLOS_HORA = 10
    static final int MAX_FALLOS_IP = 30
    static final String INTENTOS = '''
        WITH exito AS (SELECT NVL(MAX(fecha), TIMESTAMP '1970-01-01 00:00:00') f FROM tb_auditoria
                        WHERE accion = 'LOGIN' AND usuario = :u AND fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(60, 'MINUTE'))
        SELECT COUNT(CASE WHEN a.usuario = :u AND a.fecha > e.f AND a.fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(15, 'MINUTE') THEN 1 END) AS usuario15,
               COUNT(CASE WHEN a.usuario = :u AND a.fecha > e.f THEN 1 END) AS usuario60,
               COUNT(CASE WHEN a.ip_origen = :ip AND a.fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(15, 'MINUTE') THEN 1 END) AS ip15
          FROM tb_auditoria a CROSS JOIN exito e
         WHERE a.accion = 'LOGIN_FALLIDO' AND a.fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(60, 'MINUTE')'''

    final SocioRepositorio socios
    final PasswordEncoder encoder
    final JwtEncoder jwt
    final Bd bd
    final RecuperacionClaveServicio correos
    final long minutos
    /** Hash de relleno: se compara cuando el usuario no existe, con el mismo costo que uno real. */
    private final String hashRelleno

    AutenticacionServicio(SocioRepositorio socios, PasswordEncoder encoder, JwtEncoder jwt, Bd bd, RecuperacionClaveServicio correos,
                          @Value('${credito.jwt.minutos:15}') long minutos) {
        this.socios = socios; this.encoder = encoder; this.jwt = jwt; this.bd = bd; this.correos = correos; this.minutos = minutos
        this.hashRelleno = encoder.encode(UUID.randomUUID().toString())
    }

    @Transactional(noRollbackFor = ErrorNegocio)
    Map login(String usuario, String clave, String app) {
        String nombre = usuario?.trim()?.take(40) ?: '-'
        String ip = UsuarioActual.ip()
        Map intentos = bd.uno(INTENTOS, [u: nombre, ip: ip]) ?: [:]
        if (bloqueado(intentos)) {
            bd.auditar(nombre, 'LOGIN_BLOQUEADO', 'USUARIO', null, app, ip)
            throw new ErrorNegocio(HttpStatus.TOO_MANY_REQUESTS, 'DEMASIADOS_INTENTOS',
                    'Demasiados intentos fallidos. Espera 15 minutos o restablece tu clave.')
        }
        Map u = usuario ? socios.usuario(usuario.trim()) : null
        boolean claveOk = encoder.matches(clave ?: '', (u?.claveHash ?: hashRelleno) as String)
        if (!u || !clave || !claveOk) {
            bd.auditar(nombre, 'LOGIN_FALLIDO', 'USUARIO', u?.idUsuario, app, ip)
            if (u && ((intentos.usuario15 ?: 0) as int) + 1 == MAX_FALLOS_15_MIN) avisarBloqueo(u, ip)
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'CREDENCIALES', 'Usuario o clave incorrectos.')
        }
        boolean esSocio = u.rol == 'SOCIO'
        if (app == 'movil' && !esSocio) throw ErrorNegocio.prohibido('La app móvil es solo para socios. Usa la Web Trx.')
        if (app == 'web' && esSocio) throw ErrorNegocio.prohibido('La Web Trx es para el personal de la institución. Usa la app del socio.')
        int actualizado = bd.ejecutar('''UPDATE tb_usuario SET ultimo_acceso = LOCALTIMESTAMP
            WHERE id_usuario = :id AND activo = 'S' AND clave_hash = :clave''',
            [id: u.idUsuario, clave: u.claveHash])
        if (!actualizado) throw sesionVencida()
        bd.auditar(u.usuario as String, 'LOGIN', 'USUARIO', u.idUsuario, app, ip)
        String familia = UUID.randomUUID().toString()
        String refresh = nuevoRefresh()
        bd.ejecutar('''INSERT INTO tb_refresh_token (hash_token, id_usuario, familia, expira)
            VALUES (:hash, :id, :familia, LOCALTIMESTAMP + NUMTODSINTERVAL(:horas, 'HOUR'))''',
            [hash: hashRefresh(refresh), id: u.idUsuario, familia: familia, horas: REFRESH_HORAS])
        emitir(u, refresh, familia)
    }

    @Transactional
    Map renovar(String refresh) {
        String hash = hashRefresh(refresh)
        Map origen = bd.uno('SELECT id_usuario, familia FROM tb_refresh_token WHERE hash_token = :hash', [hash: hash])
        if (!origen) throw sesionVencida()
        Map u = bd.uno("SELECT * FROM tb_usuario WHERE id_usuario = :id AND activo = 'S' FOR UPDATE", [id: origen.idUsuario])
        if (!u) throw sesionVencida()
        int rotado = bd.ejecutar('''UPDATE tb_refresh_token SET rotado = LOCALTIMESTAMP
            WHERE hash_token = :hash AND rotado IS NULL AND revocado IS NULL AND expira > LOCALTIMESTAMP''', [hash: hash])
        if (!rotado) throw sesionVencida()
        String nuevo = nuevoRefresh()
        bd.ejecutar('''INSERT INTO tb_refresh_token (hash_token, id_usuario, familia, expira)
            SELECT :nuevo, id_usuario, familia, expira FROM tb_refresh_token WHERE hash_token = :anterior''',
            [nuevo: hashRefresh(nuevo), anterior: hash])
        emitir(u, nuevo, origen.familia as String)
    }

    @Transactional
    void cerrar(String refresh) {
        String hash = hashRefresh(refresh)
        Map sesion = bd.uno('SELECT id_usuario, familia FROM tb_refresh_token WHERE hash_token = :hash', [hash: hash])
        if (!sesion) return
        bd.uno('SELECT id_usuario FROM tb_usuario WHERE id_usuario = :id FOR UPDATE', [id: sesion.idUsuario])
        bd.ejecutar('''UPDATE tb_refresh_token SET revocado = LOCALTIMESTAMP
            WHERE id_usuario = :id AND familia = :familia AND revocado IS NULL''',
            [id: sesion.idUsuario, familia: sesion.familia])
    }

    @Scheduled(cron = '0 20 3 * * *')
    void limpiarSesionesVencidas() {
        bd.ejecutar('DELETE FROM tb_refresh_token WHERE expira <= LOCALTIMESTAMP')
    }

    private static String nuevoRefresh() {
        byte[] bytes = new byte[32]
        ALEATORIO.nextBytes(bytes)
        Base64.urlEncoder.withoutPadding().encodeToString(bytes)
    }

    private static String hashRefresh(String refresh) {
        if (!(refresh ==~ /[A-Za-z0-9_-]{43}/)) throw sesionVencida()
        MessageDigest.getInstance('SHA-256').digest(refresh.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).encodeHex().toString()
    }

    private static ErrorNegocio sesionVencida() {
        new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'SESION_VENCIDA', 'La sesión venció. Vuelve a ingresar.')
    }

    private Map emitir(Map u, String refresh, String familia) {
        Instant ahora = Instant.now()
        def claims = JwtClaimsSet.builder()
                .issuer('credito-core-api').subject(u.usuario as String).issuedAt(ahora).expiresAt(ahora.plus(Duration.ofMinutes(minutos)))
                .claim('sid', familia)
                .claim('rol', u.rol).claim('nombre', u.nombreCompleto).claim('idUsuario', u.idUsuario)
                .claim('agencia', u.agencia ?: '')
        if (u.idSocio) claims.claim('idSocio', u.idSocio)
        String token = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).tokenValue
        [token: token, refreshToken: refresh, expiraEn: minutos * 60,
         usuario: [usuario: u.rol == 'SOCIO' ? Cedula.enmascarar(u.usuario as String) : u.usuario,
                   nombre: u.nombreCompleto, rol: u.rol, agencia: u.agencia, idSocio: u.idSocio]]
    }

    static boolean bloqueado(Map intentos) {
        ((intentos.usuario15 ?: 0) as int) >= MAX_FALLOS_15_MIN || ((intentos.usuario60 ?: 0) as int) >= MAX_FALLOS_HORA ||
                ((intentos.ip15 ?: 0) as int) >= MAX_FALLOS_IP
    }

    private void avisarBloqueo(Map u, String ip) {
        bd.auditar(u.usuario as String, 'CUENTA_BLOQUEADA', 'USUARIO', u.idUsuario, "${MAX_FALLOS_15_MIN} intentos fallidos", ip)
        if (u.correo) correos.avisarBloqueo(u.correo as String, u.nombreCompleto as String)
    }
}

/** Información no transaccional servida desde la nube privada. */
@Service
class InformacionServicio {

    final NubePrivadaCliente nube
    final Bd bd

    InformacionServicio(NubePrivadaCliente nube, Bd bd) {
        this.nube = nube
        this.bd = bd
    }

    Map productos() { nube.informacion('productos') ?: [productos: []] }

    Map agencias() { nube.informacion('agencias') ?: [agencias: []] }

    Map avisos() { nube.informacion('avisos') ?: [avisos: []] }

    /** Simulador con el tarifario publicado y el cálculo de amortización de Oracle. */
    Map simular(Long idProducto, BigDecimal monto, Integer plazo) {
        Map p = (productos().productos as List<Map>).find { (it.id as Long) == idProducto }
        if (!p) throw ErrorNegocio.noEncontrado('El producto')
        if (monto == null || monto < (p.montoMinimo as BigDecimal) || monto > (p.montoMaximo as BigDecimal)) {
            throw ErrorNegocio.regla(String.format('El monto debe estar entre $%,.2f y $%,.2f.', p.montoMinimo as BigDecimal, p.montoMaximo as BigDecimal))
        }
        if (!plazo || plazo < 1 || plazo > (p.plazoMaximoMeses as Integer)) throw ErrorNegocio.regla("El plazo máximo es ${p.plazoMaximoMeses} meses.")
        BigDecimal tasa = p.tasaReferencial as BigDecimal
        def tabla = bd.lista('''SELECT numero, capital, interes, cuota, saldo
                                FROM TABLE(pkg_credito.tabla_simulada(:monto, :tasa, :plazo))
                                ORDER BY numero''', [monto: monto, tasa: tasa, plazo: plazo])
        BigDecimal cuota = tabla.first().cuota as BigDecimal
        BigDecimal total = tabla.sum { it.cuota as BigDecimal } as BigDecimal
        [producto: p.nombre, tasaNominal: tasa,
         tasaEfectiva: BigDecimal.valueOf((Math.pow(1 + tasa.doubleValue() / 1200, 12) - 1) * 100).setScale(2, RoundingMode.HALF_UP),
         monto: monto, plazoMeses: plazo, cuota: cuota, totalIntereses: (total - monto).setScale(2, RoundingMode.HALF_UP),
         totalPagar: total.setScale(2, RoundingMode.HALF_UP), tabla: tabla,
         nota: 'Valores referenciales con el tarifario publicado. La tasa final depende de la evaluación de riesgo.']
    }
}
