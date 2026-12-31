package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Alcance
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.security.SecureRandom
import java.time.LocalDateTime

/**
 * Cambio del correo o celular de un socio (SOC_CAMBIO_CONTACTO): se aplica solo cuando se confirma con un código enviado al
 * correo que ya tenía registrado, lo pida él o el personal. El contacto recibe los avisos y los enlaces de la cuenta, así que
 * no se edita en la ficha. Los códigos no se guardan ni se registran, y la bitácora no lleva los datos.
 */
@Slf4j
@Service
class ContactoServicio {

    private static final SecureRandom AZAR = new SecureRandom()

    final Bd bd
    final SocioRepositorio socios
    final RecuperacionClaveServicio correo
    final AvisoServicio avisos
    @Value('${pjl.contacto.vigencia-minutos:15}') int minutos = 15
    @Value('${pjl.contacto.max-intentos:5}') int maxIntentos = 5
    @Value('${pjl.contacto.max-pedidos-dia:5}') int maxPedidosDia = 5
    /** Sin el prefijo del codificador de claves: así cabe en la columna. Lento a propósito, porque el código es corto. */
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder()
    private final TransactionTemplate tx
    private final SeparacionFunciones separacion

    ContactoServicio(Bd bd, SocioRepositorio socios, RecuperacionClaveServicio correo, AvisoServicio avisos, PlatformTransactionManager tm) {
        this.bd = bd; this.socios = socios; this.correo = correo; this.avisos = avisos
        this.tx = new TransactionTemplate(tm)
        this.separacion = new SeparacionFunciones(bd)
    }

    Map pedir(Long idSocio, Map datos) {
        Map socio = alcanzable(idSocio)
        String nuevoCorreo = correoValido(datos?.correo), nuevoCelular = celularValido(datos?.celular)
        if (!nuevoCorreo && !nuevoCelular) throw ErrorNegocio.regla('Indica el correo o el celular nuevo.')
        String codigo = String.format('%06d', AZAR.nextInt(1_000_000))
        Map r = tx.execute {
            socios.bloquear(idSocio)
            String actual = correoActual(idSocio)
            String destino = actual ?: destinoSinCorreo(nuevoCorreo, datos?.motivo as String)
            Number pedidos = bd.valor('''SELECT COUNT(*) FROM soc_cambio_contacto
                                          WHERE id_socio = :s AND creado > LOCALTIMESTAMP - NUMTODSINTERVAL(24, 'HOUR')''', [s: idSocio]) as Number
            if (pedidos && pedidos.intValue() >= maxPedidosDia) {
                throw new ErrorNegocio(HttpStatus.TOO_MANY_REQUESTS, 'DEMASIADOS_PEDIDOS', 'Ya se pidieron varios cambios hoy. Intenta de nuevo mañana.')
            }
            // Un pedido nuevo anula el anterior: solo vale el último código
            bd.ejecutar("UPDATE soc_cambio_contacto SET estado = 'ANULADO', resuelto = LOCALTIMESTAMP WHERE id_socio = :s AND estado = 'PENDIENTE'", [s: idSocio])
            LocalDateTime expira = (bd.valor('SELECT LOCALTIMESTAMP AS ahora FROM dual') as LocalDateTime).plusMinutes(minutos)
            Long id = bd.insertar('soc_cambio_contacto', [id_socio: idSocio, correo: nuevoCorreo, celular: nuevoCelular, hash_codigo: encoder.encode(codigo),
                                                          pedido_por: UsuarioActual.usuario().take(40), ip_origen: UsuarioActual.ip()?.take(45), expira: expira], 'ID_CAMBIO')
            String detalle = "Cambio ${id}: ${campos(nuevoCorreo, nuevoCelular)}"
            if (!actual) detalle += ". Sin correo registrado: ${AuditoriaIntegracion.enmascarar((datos.motivo as String).trim())}"
            bd.auditar(UsuarioActual.usuario(), 'PEDIR_CAMBIO_CONTACTO', 'SOCIO', idSocio, detalle.toString(), UsuarioActual.ip())
            [idCambio: id, expira: expira, destino: destino]
        } as Map
        enviar(r.destino as String, socio, 'Código para cambiar tus datos de contacto',
                ["Código: ${codigo}".toString(), "Vence en ${minutos} minutos.".toString(), "Cambio pedido: ${campos(nuevoCorreo, nuevoCelular)}.".toString(),
                 'No compartas este código si no pediste el cambio.'])
        [idCambio: r.idCambio, expira: r.expira, enviadoA: enmascarar(r.destino as String)]
    }

    Map confirmar(Long idSocio, Long idCambio, String codigo) {
        Map socio = alcanzable(idSocio)
        if (idCambio == null) throw ErrorNegocio.regla('Indica el cambio que confirmas (idCambio).')
        // El intento fallido se confirma en la base antes de responder el error: si se lanzara dentro, se desharía la cuenta
        Map r = tx.execute { aplicar(idSocio, idCambio, codigo?.trim()) } as Map
        if (r.error) throw (ErrorNegocio) r.error
        if (r.anterior && r.correo && r.anterior != r.correo) {
            enviar(r.anterior as String, socio, 'Cambiamos tus datos de contacto',
                    ["Cambio realizado: ${r.campos}.".toString(), 'Desde ahora los avisos llegan al nuevo correo.'])
        }
        [idCambio: idCambio, estado: 'CONFIRMADO']
    }

    private Map aplicar(Long idSocio, Long idCambio, String codigo) {
        socios.bloquear(idSocio)
        Map c = bd.uno('''SELECT id_cambio, correo, celular, hash_codigo, intentos, estado, CASE WHEN expira > LOCALTIMESTAMP THEN 1 ELSE 0 END AS vigente
                            FROM soc_cambio_contacto WHERE id_cambio = :c AND id_socio = :s FOR UPDATE''', [c: idCambio, s: idSocio])
        if (!c) throw ErrorNegocio.noEncontrado('El cambio de contacto')
        if (c.estado != 'PENDIENTE') throw ErrorNegocio.conflicto('El cambio ya no está pendiente. Pide uno nuevo.')
        if (!(c.vigente as int)) {
            anular(idCambio, c.intentos as int)
            return [error: codigoInvalido('El código venció. Pide uno nuevo.')]
        }
        if (!(codigo ==~ /\d{6}/) || !encoder.matches(codigo, (c.hashCodigo as String).trim())) {
            int intentos = (c.intentos as int) + 1
            bd.auditar(UsuarioActual.usuario(), 'CODIGO_CONTACTO_FALLIDO', 'SOCIO', idSocio, "Cambio ${idCambio}, intento ${intentos}".toString(), UsuarioActual.ip())
            if (intentos >= maxIntentos) {
                anular(idCambio, intentos)
                return [error: codigoInvalido('Se agotaron los intentos. Pide un código nuevo.')]
            }
            bd.ejecutar('UPDATE soc_cambio_contacto SET intentos = :n WHERE id_cambio = :c', [n: intentos, c: idCambio])
            return [error: codigoInvalido('El código no es correcto.')]
        }
        String anterior = correoActual(idSocio)
        if (c.correo) {
            bd.ejecutar('UPDATE tb_socio SET correo = :v WHERE id_socio = :s', [v: c.correo, s: idSocio])
            // La cuenta de la app usa primero su propio correo: si lo tiene, cambia también
            bd.ejecutar("UPDATE tb_usuario SET correo = :v WHERE id_socio = :s AND rol = 'SOCIO' AND correo IS NOT NULL", [v: c.correo, s: idSocio])
        }
        if (c.celular) bd.ejecutar('UPDATE tb_socio SET celular = :v WHERE id_socio = :s', [v: c.celular, s: idSocio])
        bd.ejecutar("UPDATE soc_cambio_contacto SET estado = 'CONFIRMADO', resuelto = LOCALTIMESTAMP WHERE id_cambio = :c", [c: idCambio])
        avisos.registrar(idSocio, AvisoServicio.CONTACTO, AvisoServicio.REALIZADO, "CON-${idCambio}".toString())
        String cambiados = campos(c.correo, c.celular)
        bd.auditar(UsuarioActual.usuario(), 'CAMBIAR_CONTACTO', 'SOCIO', idSocio, "Cambio ${idCambio}: ${cambiados}".toString(), UsuarioActual.ip())
        [anterior: anterior, correo: c.correo, campos: cambiados]
    }

    private void anular(Long idCambio, int intentos) {
        bd.ejecutar("UPDATE soc_cambio_contacto SET estado = 'ANULADO', intentos = :n, resuelto = LOCALTIMESTAMP WHERE id_cambio = :c", [n: intentos, c: idCambio])
    }

    private static ErrorNegocio codigoInvalido(String mensaje) { new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'CODIGO_INVALIDO', mensaje) }

    /** El socio, si está al alcance de la sesión; el personal no cambia su propio contacto por este canal. */
    private Map alcanzable(Long idSocio) {
        Map socio = socios.porId(idSocio)
        if (!socio || !Alcance.incluyeAgencia(socio.agencia)) throw ErrorNegocio.noEncontrado('El socio')
        separacion.exigirCedulasAjenas([socio.cedula])
        socio
    }

    /** El mismo correo que usan los avisos: el de la cuenta de la app y, si no tiene, el de la ficha. */
    private String correoActual(Long idSocio) {
        Map f = bd.uno('''SELECT NVL((SELECT MAX(u.correo) FROM tb_usuario u WHERE u.id_socio = s.id_socio AND u.rol = 'SOCIO' AND u.activo = 'S'), s.correo) AS correo_actual
                            FROM tb_socio s WHERE s.id_socio = :s''', [s: idSocio])
        (f?.correoActual as String)?.trim() ?: null
    }

    /** Sin un correo donde comprobarlo, responde el Jefe de Agencia: verifica al socio en persona y deja el motivo. */
    private static String destinoSinCorreo(String nuevoCorreo, String motivo) {
        if (UsuarioActual.rol() != 'JEFE_AGENCIA') {
            throw ErrorNegocio.prohibido('No hay un correo registrado donde enviar el código. El Jefe de Agencia puede registrar el primero.')
        }
        if (!nuevoCorreo) throw ErrorNegocio.regla('El socio no tiene un correo registrado: indica también el correo nuevo.')
        String texto = motivo?.trim()
        if (!texto || texto.length() < 10 || texto.length() > 300) throw ErrorNegocio.regla('Escribe el motivo (entre 10 y 300 caracteres).')
        nuevoCorreo
    }

    private static String correoValido(Object valor) {
        String v = valor?.toString()?.trim() ?: null
        if (v != null && (v.length() > 120 || !(v ==~ /[^\s\p{Cc}@<>"',;:]+@[A-Za-z0-9](?:[A-Za-z0-9\-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9\-]*[A-Za-z0-9])?)+/))) {
            throw ErrorNegocio.regla('El correo no es válido.')
        }
        v
    }

    private static String celularValido(Object valor) {
        String v = valor?.toString()?.trim() ?: null
        if (v != null && !(v ==~ /09\d{8}/)) throw ErrorNegocio.regla('El celular debe tener 10 dígitos y empezar con 09.')
        v
    }

    private static String campos(Object correo, Object celular) { [correo ? 'correo' : null, celular ? 'celular' : null].findAll().join(' y ') }

    static String enmascarar(String correo) {
        int a = correo.indexOf('@')
        (a > 1 ? correo[0] : '') + '•••' + correo.substring(Math.max(a, 0))
    }

    /** Después de confirmar la transacción y sin retener la respuesta: el servidor de correo puede tardar. */
    private void enviar(String destino, Map socio, String asunto, List<String> datos) {
        Thread.ofVirtual().name('correo-contacto').start {
            if (!correo.enviarMovimiento(destino, socio.nombres as String, "LorenteScore: ${asunto.uncapitalize()}".toString(), datos)) {
                log.warn('No salió el correo del cambio de contacto')
            }
        }
    }
}
