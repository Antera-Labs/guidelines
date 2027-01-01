package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import jakarta.mail.MessagingException
import org.springframework.mail.MailException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Recuperación de clave del personal (Web Trx).
 * - La respuesta a «pedir enlace» es siempre la misma: no revela si una cuenta existe.
 * - El token (256 bits) viaja solo en el correo; la base guarda su SHA-256, vence y se usa una vez.
 * - El correo se envía en un hilo aparte y las sentencias son las mismas exista o no la cuenta: el tiempo tampoco la delata.
 * - Cada paso queda en la bitácora, también abrir el enlace y los intentos con uno vencido o usado.
 * También avisa de una cuenta bloqueada por intentos fallidos. El socio, que no recupera su clave en línea, recibe ahí un
 * enlace de un solo uso que quita el bloqueo sin cambiar la clave: así un tercero no lo deja esperando.
 */
@Slf4j
@Service
class RecuperacionClaveServicio {

    static final int MAX_POR_USUARIO = 3      // enlaces por usuario cada 15 minutos
    static final int MAX_POR_IP = 10          // pedidos por IP cada 15 minutos, entre todas las réplicas
    static final long VENTANA_MS = 15 * 60 * 1000L
    static final int MINUTOS_DESBLOQUEO = 60  // vigencia del enlace; también, cada cuánto se repite el aviso de bloqueo
    /** Separa los dos usos del token: el de desbloqueo no sirve para cambiar la clave, ni al revés. */
    private static final String DESBLOQUEO = 'desbloqueo:'

    final Bd bd
    final PasswordEncoder encoder
    final JavaMailSender correo
    final String webUrl
    final String appUrl
    final String remitente
    final int minutos
    /** Tope por IP de los enlaces rechazados, con su propia cuenta: no cierra el ingreso. */
    @Autowired(required = false) BloqueoAcceso bloqueo
    @Autowired(required = false) HuellaUsuario huellas = new HuellaUsuario()
    private static final String ENLACE = 'enlace|'
    private final SecureRandom azar = new SecureRandom()
    private final Map<String, List<Long>> pedidosPorIp = new ConcurrentHashMap<>()

    RecuperacionClaveServicio(Bd bd, PasswordEncoder encoder, JavaMailSender correo,
                              @Value('${pjl.recuperacion.web-url}') String webUrl,
                              @Value('${pjl.recuperacion.app-url}') String appUrl,
                              @Value('${pjl.recuperacion.remitente}') String remitente,
                              @Value('${pjl.recuperacion.minutos:30}') int minutos) {
        this.bd = bd; this.encoder = encoder; this.correo = correo
        this.webUrl = webUrl.replaceAll('/+$', ''); this.appUrl = appUrl.replaceAll('/+$', ''); this.remitente = remitente; this.minutos = minutos
    }

    // ------------------------------------------------------------------ 1. pedir el enlace
    @Transactional
    void solicitar(String usuario) {
        String ip = UsuarioActual.ip()
        String u = usuario?.trim()?.toLowerCase()?.take(40)
        if (!u) return
        boolean conTope = bloqueo == null || bloqueo.distingueIp()
        if (conTope && (!permitirIp(ip) || pedidosDe(ip) >= MAX_POR_IP)) {
            // Una fila por ventana, aunque siga pidiendo
            if (bloqueo == null || bloqueo.primeraVez('RECUPERAR_CLAVE_LIMITE_IP', ip)) bd.auditar(huellas.de(u), 'RECUPERAR_CLAVE_LIMITE_IP', 'USUARIO', null, null, ip)
            return
        }
        Map fila = bd.uno('''SELECT id_usuario, usuario, nombre_completo, correo, rol FROM tb_usuario
                              WHERE LOWER(usuario) = :u AND activo = 'S' ''', [u: u])
        boolean recuperable = fila && fila.rol != 'SOCIO' && fila.correo
        Long id = recuperable ? fila.idUsuario as Long : BloqueoAcceso.NADIE
        // Los pedidos simultáneos de una cuenta van en fila: sin esto contarían a la vez y pasarían del límite
        bloquearCuenta(id)
        int recientes = (bd.valor('''SELECT COUNT(*) FROM tb_recuperacion_clave
                                       WHERE id_usuario = :id AND fecha_solicitud > LOCALTIMESTAMP - NUMTODSINTERVAL(15, 'MINUTE')''', [id: id]) ?: 0) as int
        boolean emite = recuperable && recientes < MAX_POR_USUARIO
        Long destinatario = emite ? id : BloqueoAcceso.NADIE
        // Un enlace nuevo anula los anteriores que no se usaron.
        bd.ejecutar('UPDATE tb_recuperacion_clave SET usado = LOCALTIMESTAMP WHERE id_usuario = :id AND usado IS NULL', [id: destinatario])
        String token = nuevoToken()
        guardarToken(destinatario, token, minutos, ip)
        if (!recuperable) {
            bd.auditar(fila ? fila.usuario as String : huellas.de(u), 'RECUPERAR_CLAVE_SIN_CUENTA', 'USUARIO', fila?.idUsuario,
                    fila ? 'Sin correo registrado' : null, ip)
            return
        }
        if (!emite) {
            bd.auditar(fila.usuario as String, 'RECUPERAR_CLAVE_LIMITE', 'USUARIO', id, null, ip)
            return
        }
        bd.auditar(fila.usuario as String, 'RECUPERAR_CLAVE_SOLICITUD', 'USUARIO', id, "Enlace enviado a ${enmascarar(fila.correo as String)}".toString(), ip)
        String enlace = "${webUrl}/restablecer#token=${token}"
        String nombre = fila.nombreCompleto as String, destino = fila.correo as String
        Thread.ofVirtual().name('correo-recuperacion').start {
            enviar(destino, 'Restablece tu clave de LorenteScore', textoEnlace(nombre, enlace), htmlEnlace(nombre, enlace))
        }
    }

    // ------------------------------------------------------------------ 2. abrir el enlace
    Map verificar(String token) {
        String ip = UsuarioActual.ip()
        exigirIp(ip)
        Map r = vigente(token)
        if (!r) {
            auditarRechazo(token, ip)
            return [valido: false]
        }
        bd.auditar(r.usuario as String, 'RECUPERAR_CLAVE_ENLACE_ABIERTO', 'USUARIO', r.idUsuario, null, ip)
        [valido: true, nombre: r.nombreCompleto, usuario: r.usuario]
    }

    // ------------------------------------------------------------------ 3. crear la nueva clave
    /** Los rechazos ocurren antes de cambiar nada: la transacción se confirma igual para conservar su registro. */
    @Transactional(noRollbackFor = ErrorNegocio)
    Map restablecer(String token, String clave) {
        String ip = UsuarioActual.ip()
        exigirIp(ip)
        Map r = vigente(token)
        if (!r) {
            auditarRechazo(token, ip)
            throw enlaceVencido()
        }
        String problema = problemaDeClave(clave, r.usuario as String)
        if (problema) throw ErrorNegocio.regla(problema)
        if (encoder.matches(clave, r.claveHash as String)) throw ErrorNegocio.regla('La nueva clave debe ser distinta de la anterior.')
        String hash = encoder.encode(clave)   // tarda: se calcula antes de bloquear la cuenta
        // La cuenta se bloquea antes que el enlace, igual que al pedirlo: en otro orden podrían esperarse entre sí
        bloquearCuenta(r.idUsuario as Long)
        // Se marca usado solo si nadie lo usó entre la lectura y ahora.
        if (!marcarUsado(r)) {
            auditarRechazo(token, ip)
            throw enlaceVencido()
        }
        bd.ejecutar('''UPDATE tb_usuario SET clave_hash = :h, clave_cambiada = LOCALTIMESTAMP, intentos_fallidos = 0, bloqueado_hasta = NULL,
                              version_sesion = version_sesion + 1 WHERE id_usuario = :id''', [h: hash, id: r.idUsuario])
        bd.ejecutar('UPDATE tb_recuperacion_clave SET usado = LOCALTIMESTAMP WHERE id_usuario = :id AND usado IS NULL', [id: r.idUsuario])
        bd.ejecutar('''UPDATE tb_credencial_webauthn SET activa = 'N'
                        WHERE id_socio = (SELECT id_socio FROM tb_usuario WHERE id_usuario = :id) AND activa = 'S' ''', [id: r.idUsuario])
        bd.auditar(r.usuario as String, 'RESTABLECER_CLAVE', 'USUARIO', r.idUsuario, null, ip)
        String nombre = r.nombreCompleto as String, destino = r.correo as String
        avisarCambioDeClave(nombre, destino)
        [usuario: r.usuario]
    }

    /** Aviso al personal de que su clave cambió. El socio lo recibe con sus demás avisos (INT_AVISO). */
    void avisarCambioDeClave(String nombre, String destino) {
        if (destino) Thread.ofVirtual().name('correo-aviso-clave').start {
            enviar(destino, 'Tu clave de LorenteScore se cambió', textoAviso(nombre), htmlAviso(nombre))
        }
    }

    /** Correo de un movimiento de la cuenta, con la plantilla de la cooperativa y sin enlaces; false si no salió. */
    boolean enviarMovimiento(String destino, String nombre, String asunto, List<String> datos) {
        String consejo = 'Si no reconoces este movimiento, comunícate de inmediato con la cooperativa. Nunca te pediremos tu clave.'
        String texto = ([("Hola, ${nombre}:".toString())] + [datos.join('\n'), consejo,
                'Cooperativa de Ahorro y Crédito Padre Julián Lorente Ltda.']).join('\n\n')
        String filas = datos.collect { "<p style=\"margin:0 0 4px\">${esc(it)}</p>".toString() }.join('')
        enviar(destino, asunto, texto, plantilla("Hola, ${esc(nombre)}:", "${filas}<p style=\"margin:16px 0 0;color:#4a5668\">${consejo}</p>"))
    }

    // ------------------------------------------------------------------ cuenta bloqueada por intentos fallidos
    /**
     * Aviso al titular (SEPS 2026-0157 Art. 8 num. 8); false si no toca enviarlo. Se repite como mucho una vez por hora: nadie
     * puede llenarle el buzón. Si el envío falla no cuenta como aviso, y el siguiente bloqueo lo intenta de nuevo.
     */
    boolean avisarBloqueo(Map u, String destino, int minutosBloqueo, String ip) {
        if (!destino) return false
        Long id = u.idUsuario as Long
        boolean socio = u.rol == 'SOCIO'
        if (socio ? enlacePendiente(id) : avisadoHacePoco(u.usuario as String)) return false
        String token = socio ? nuevoToken() : null
        if (socio) guardarToken(id, DESBLOQUEO + token, MINUTOS_DESBLOQUEO, ip)
        String enlace = socio ? "${appUrl}/desbloquear#token=${token}" : null
        String nombre = u.nombreCompleto as String, usuario = u.usuario as String
        String aviso = "Bloqueamos tu acceso durante ${minutosBloqueo} minutos porque alguien falló la clave ${BloqueoAcceso.MAX_INTENTOS} veces seguidas. Tu clave sigue siendo la misma."
        String salida = socio ? "Si necesitas ingresar antes, desbloquea tu acceso con este enlace (vence en ${MINUTOS_DESBLOQUEO} minutos y sirve una sola vez):"
                : 'Si necesitas ingresar antes, usa «¿Olvidaste tu clave?» en la pantalla de ingreso.'
        String consejo = 'Si no fuiste tú, avisa a la cooperativa. Nunca te pediremos tu clave.'
        String boton = enlace ? """<p style="margin:0 0 16px"><a href="${esc(enlace)}">Desbloquear mi acceso</a></p>""" : ''
        Thread.ofVirtual().name('correo-bloqueo').start {
            boolean enviado = enviar(destino, 'Bloqueamos tu acceso por intentos fallidos',
                    ["Hola, ${nombre}:", aviso, salida, enlace, consejo].findAll().join('\n\n'),
                    plantilla("Hola, ${esc(nombre)}:", "<p>${aviso}</p><p>${salida}</p>${boton}<p>${consejo}</p>"))
            if (enviado) bd.auditar(usuario, 'AVISO_BLOQUEO', 'USUARIO', id, null, ip)
            else if (socio) anularEnlace(DESBLOQUEO + token)
        }
        true
    }

    /** Quita el bloqueo con el enlace del correo. No cambia la clave ni abre una sesión. */
    @Transactional(noRollbackFor = ErrorNegocio)
    Map desbloquear(String token) {
        String ip = UsuarioActual.ip()
        exigirIp(ip)
        Map r = vigente(token, DESBLOQUEO)
        if (!r || !marcarUsado(r)) {
            bloqueo?.falloDesde(ENLACE + (ip ?: '-'))
            throw enlaceVencido()
        }
        bd.ejecutar('UPDATE tb_usuario SET intentos_fallidos = 0, bloqueado_hasta = NULL WHERE id_usuario = :id', [id: r.idUsuario])
        bd.auditar(r.usuario as String, 'DESBLOQUEAR_ACCESO', 'USUARIO', r.idUsuario, null, ip)
        [desbloqueado: true]
    }

    private boolean enlacePendiente(Long id) {
        ((bd.valor('SELECT COUNT(*) FROM tb_recuperacion_clave WHERE id_usuario = :id AND usado IS NULL AND expira > LOCALTIMESTAMP', [id: id]) ?: 0) as int) > 0
    }

    private boolean avisadoHacePoco(String usuario) {
        ((bd.valor('''SELECT COUNT(*) FROM tb_auditoria WHERE fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                       AND usuario = :u AND accion = 'AVISO_BLOQUEO' ''', [m: MINUTOS_DESBLOQUEO, u: usuario]) ?: 0) as int) > 0
    }

    /** El correo no salió: el enlace no sirve a nadie y no debe frenar el próximo aviso. */
    private void anularEnlace(String token) {
        bd.ejecutar('UPDATE tb_recuperacion_clave SET usado = LOCALTIMESTAMP WHERE hash_token = :h AND usado IS NULL', [h: sha256(token)])
    }

    /** Reglas de la clave nueva (las mismas que muestra la pantalla). */
    static String problemaDeClave(String clave, String usuario) {
        if (!clave || clave.length() < 10) return 'La clave debe tener al menos 10 caracteres.'
        if (clave.getBytes(StandardCharsets.UTF_8).length > 72) return 'La clave es demasiado larga (máximo 72 caracteres).'
        if (!(clave =~ /\p{L}/) || !(clave =~ /\d/)) return 'Combina letras y números.'
        if (usuario && clave.toLowerCase().contains(usuario.toLowerCase())) return 'La clave no puede contener tu usuario.'
        null
    }

    // ------------------------------------------------------------------ apoyo
    private void guardarToken(Long id, String token, int vigencia, String ip) {
        bd.ejecutar('''INSERT INTO tb_recuperacion_clave (id_usuario, hash_token, expira, ip_origen)
                       SELECT id_usuario, :h, LOCALTIMESTAMP + NUMTODSINTERVAL(:m, 'MINUTE'), :ip FROM tb_usuario WHERE id_usuario = :id''',
                [id: id, h: sha256(token), m: vigencia, ip: ip?.take(45)])
    }

    private boolean marcarUsado(Map r) {
        bd.ejecutar('UPDATE tb_recuperacion_clave SET usado = LOCALTIMESTAMP WHERE id_recuperacion = :id AND usado IS NULL',
                [id: r.idRecuperacion]) == 1
    }

    private void bloquearCuenta(Long id) {
        bd.uno('SELECT id_usuario FROM tb_usuario WHERE id_usuario = :id FOR UPDATE', [id: id])
    }

    private void exigirIp(String ip) { bloqueo?.exigirIp(ip, null, 'RECUPERAR_CLAVE_ENLACE_LIMITE_IP', ENLACE) }

    /** Deja el motivo en la bitácora, sin el token ni su hash. A quien lo intenta se le responde siempre lo mismo. */
    private void auditarRechazo(String token, String ip) {
        bloqueo?.falloDesde(ENLACE + (ip ?: '-'))
        Map r = bienFormado(token) ? bd.uno('''SELECT r.usado, u.id_usuario, u.usuario, u.activo
                    FROM tb_recuperacion_clave r JOIN tb_usuario u ON u.id_usuario = r.id_usuario
                   WHERE r.hash_token = :h''', [h: sha256(token)]) : null
        String motivo = 'Enlace vencido'
        if (!r) motivo = 'Enlace desconocido'
        else if (r.usado) motivo = 'Enlace usado o reemplazado'
        else if (!r.activo) motivo = 'Cuenta inactiva'
        bd.auditar((r?.usuario ?: '-') as String, 'RECUPERAR_CLAVE_ENLACE_RECHAZADO', 'USUARIO', r?.idUsuario, motivo, ip)
    }

    private static boolean bienFormado(String token) { token ==~ /[A-Za-z0-9_\-]{43}/ }

    private Map vigente(String token, String uso = '') {
        if (!bienFormado(token)) return null
        bd.uno('''SELECT r.id_recuperacion, u.id_usuario, u.usuario, u.nombre_completo, u.correo, u.clave_hash
                    FROM tb_recuperacion_clave r JOIN tb_usuario u ON u.id_usuario = r.id_usuario
                   WHERE r.hash_token = :h AND r.usado IS NULL AND r.expira > LOCALTIMESTAMP AND u.activo = 'S' ''', [h: sha256(uso + token)])
    }

    private static ErrorNegocio enlaceVencido() {
        new ErrorNegocio(HttpStatus.GONE, 'ENLACE_VENCIDO', 'El enlace venció o ya se usó. Pide uno nuevo.')
    }

    /** Pedidos ya registrados de esa IP: cada uno deja una sola fila, y la bitácora es común a todas las réplicas. */
    private int pedidosDe(String ip) {
        (bd.valor('''SELECT COUNT(*) FROM tb_auditoria WHERE fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(15, 'MINUTE') AND ip_origen = :ip
                      AND accion IN ('RECUPERAR_CLAVE_SOLICITUD', 'RECUPERAR_CLAVE_SIN_CUENTA', 'RECUPERAR_CLAVE_LIMITE')''', [ip: ip?.take(45)]) ?: 0) as int
    }

    /** Freno en memoria para las ráfagas: cuenta el pedido antes de que su registro se confirme en Oracle. */
    private boolean permitirIp(String ip) {
        long ahora = System.currentTimeMillis()
        if (pedidosPorIp.size() >= BloqueoAcceso.MAX_IPS) {
            pedidosPorIp.values().removeIf { List<Long> x -> synchronized (x) { !x || x.last() < ahora - VENTANA_MS } }
            // Lleno: no se anota una IP nueva; la cuenta de la bitácora sigue valiendo
            if (pedidosPorIp.size() >= BloqueoAcceso.MAX_IPS && !pedidosPorIp.containsKey(ip ?: '-')) return true
        }
        List<Long> l = pedidosPorIp.computeIfAbsent(ip ?: '-') { Collections.synchronizedList(new ArrayList<Long>()) }
        synchronized (l) {
            l.removeIf { it < ahora - VENTANA_MS }
            if (l.size() >= MAX_POR_IP) return false
            l << ahora
            return true
        }
    }

    private String nuevoToken() {
        byte[] b = new byte[32]
        azar.nextBytes(b)
        Base64.urlEncoder.withoutPadding().encodeToString(b)
    }

    private static String sha256(String t) {
        MessageDigest.getInstance('SHA-256').digest(t.getBytes(StandardCharsets.UTF_8)).encodeHex().toString()
    }

    private static String enmascarar(String c) {
        int a = c.indexOf('@')
        a > 1 ? c[0] + '•••' + c.substring(a) : '•••' + c.substring(Math.max(a, 0))
    }

    /** false si el servidor de correo no lo aceptó. */
    protected boolean enviar(String destino, String asunto, String texto, String html) {
        try {
            def mensaje = correo.createMimeMessage()
            def h = new MimeMessageHelper(mensaje, true, 'UTF-8')
            h.from = remitente
            h.to = destino
            h.subject = asunto
            h.setText(texto, html)
            correo.send(mensaje)
            log.info('Correo «{}» enviado', asunto)
            return true
        } catch (MailException | MessagingException e) {
            // Sin el detalle del servidor de correo: suele repetir la dirección del destinatario
            log.error('No se pudo enviar el correo «{}»: {}', asunto, e.class.simpleName)
            return false
        }
    }

    // ------------------------------------------------------------------ correos
    private static String esc(String s) {
        (s ?: '').replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;').replace('"', '&quot;')
    }

    private String textoEnlace(String nombre, String enlace) {
        """Hola, ${nombre}:

Recibimos un pedido para restablecer tu clave de LorenteScore, el sistema de crédito de la Cooperativa de Ahorro y Crédito Padre Julián Lorente.

Crea tu nueva clave en este enlace (vence en ${minutos} minutos y sirve una sola vez):
${enlace}

Si no lo pediste, ignora este correo: tu clave actual sigue igual.

Cooperativa de Ahorro y Crédito Padre Julián Lorente Ltda.""".toString()
    }

    private String htmlEnlace(String nombre, String enlace) {
        plantilla("Hola, ${esc(nombre)}:", """
          <p style="margin:0 0 16px">Recibimos un pedido para restablecer tu clave de <strong>LorenteScore</strong>, el sistema de crédito de la cooperativa.</p>
          <p style="margin:0 0 24px"><a href="${esc(enlace)}" style="display:inline-block;background:#f5b500;color:#1a212d;font-weight:700;text-decoration:none;padding:12px 22px;border-radius:12px">Crear mi nueva clave</a></p>
          <p style="margin:0 0 16px;color:#4a5668">El enlace vence en ${minutos} minutos y sirve una sola vez. Si el botón no funciona, copia esta dirección en el navegador:<br><span style="word-break:break-all;color:#16588e">${esc(enlace)}</span></p>
          <p style="margin:0;color:#4a5668">Si no lo pediste, ignora este correo: tu clave actual sigue igual.</p>""")
    }

    private String textoAviso(String nombre) {
        """Hola, ${nombre}:

La clave de tu cuenta de LorenteScore se cambió hace un momento.

Si no fuiste tú, comunícate de inmediato con el administrador del sistema de la cooperativa.

Cooperativa de Ahorro y Crédito Padre Julián Lorente Ltda.""".toString()
    }

    private String htmlAviso(String nombre) {
        plantilla("Hola, ${esc(nombre)}:", """
          <p style="margin:0 0 16px">La clave de tu cuenta de <strong>LorenteScore</strong> se cambió hace un momento.</p>
          <p style="margin:0;color:#4a5668">Si no fuiste tú, comunícate de inmediato con el administrador del sistema de la cooperativa.</p>""")
    }

    private static String plantilla(String saludo, String cuerpo) {
        """<!doctype html><html lang="es"><body style="margin:0;background:#f2f6fb;font-family:Manrope,Segoe UI,Arial,sans-serif;color:#1a212d">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f2f6fb;padding:32px 12px"><tr><td align="center">
  <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:560px;background:#ffffff;border-radius:16px;overflow:hidden;border:1px solid #dde4ed">
    <tr><td style="background:#0e3a60;padding:22px 28px;color:#ffffff;font-size:24px;font-weight:800;letter-spacing:-0.5px">Lorente<span style="color:#f5b500">Score</span>
      <div style="font-size:13px;font-weight:600;color:#c9dcee;letter-spacing:0;margin-top:4px">Cooperativa de Ahorro y Crédito Padre Julián Lorente</div></td></tr>
    <tr><td style="padding:28px;font-size:15px;line-height:1.55">
      <p style="margin:0 0 16px;font-weight:700">${saludo}</p>${cuerpo}
    </td></tr>
    <tr><td style="padding:16px 28px;border-top:1px solid #dde4ed;font-size:12px;color:#5f6b7e">Correo automático: no respondas a este mensaje.</td></tr>
  </table>
</td></tr></table></body></html>""".toString()
    }
}
