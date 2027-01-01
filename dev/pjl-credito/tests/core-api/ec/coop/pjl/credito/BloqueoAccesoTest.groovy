package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.AccesosDenegados
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.HuellaUsuario
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import ec.coop.pjl.credito.control.MetricasSeguridad
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Ingreso con tope de intentos (OWASP A07, SEPS 2026-0157 Art. 8 num. 8). El doble de Oracle aplica la misma regla que
 * la sentencia de BloqueoAcceso; la sentencia real se prueba con el sistema levantado (tests/e2e/riesgos_sad.py).
 */
class BloqueoAccesoTest {

    static class BdFalsa extends Bd {
        int intentos = 0
        boolean bloqueada = false
        final List<String> bitacora = Collections.synchronizedList([])
        List<Map> enlaces = []
        /** Sentencias en orden, sin sus datos. */
        final List<String> sentencias = Collections.synchronizedList([])
        final List<String> anotados = Collections.synchronizedList([])

        BdFalsa() { super(null) }

        @Override
        synchronized Object valor(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_recuperacion_clave')) return enlaces.count { !it.usado }
            if (sql.contains('FROM tb_auditoria')) return bitacora.count(sql.contains('AVISO_BLOQUEO') ? 'AVISO_BLOQUEO' : 'LOGIN_BLOQUEADO')
            null
        }

        @Override
        Map uno(String sql, Map p = [:]) {
            sentencias << sql
            def e = enlaces.find { it.h == p.h && !it.usado }
            e ? [idRecuperacion: e.h, idUsuario: 7L, usuario: 'ana'] : null
        }

        @Override
        synchronized int ejecutar(String sql, Map p = [:]) {
            sentencias << sql
            if (p.id == BloqueoAcceso.NADIE) return 0
            if (sql.contains('INSERT INTO tb_recuperacion_clave')) { enlaces << [h: p.h, usado: false]; return 1 }
            if (sql.contains('SET usado')) { enlaces.find { it.h == (p.id ?: p.h) }.usado = true; return 1 }
            if (sql.contains('= :maximo + 1')) {
                if (!bloqueada || intentos != (p.maximo as int)) return 0
                intentos++
                return 1
            }
            if (sql.contains('intentos_fallidos + 1')) {
                if (bloqueada) return 0
                bloqueada = ++intentos >= (p.maximo as int)
                return 1
            }
            if (sql.contains('intentos_fallidos = 0')) {
                // El acierto solo vale si la cuenta no está bloqueada; el enlace y la clave nueva la desbloquean siempre
                if (bloqueada && sql.contains('bloqueado_hasta <= LOCALTIMESTAMP')) return 0
                intentos = 0; bloqueada = false
            }
            1
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { bitacora << accion; anotados << usuario }
    }

    final BdFalsa bd = new BdFalsa()
    final List<String> correos = []
    final List<String> comparados = Collections.synchronizedList([])
    final List<String> heredados = Collections.synchronizedList([])
    Closure alComparar = { }
    String rol = 'ASESOR'

    AutenticacionServicio servicio(int maxFallosIp = 30) {
        def g = KeyPairGenerator.getInstance('RSA'); g.initialize(2048)
        def par = g.generateKeyPair()
        def jwt = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(new RSAKey.Builder((RSAPublicKey) par.public).privateKey((RSAPrivateKey) par.private).build())))
        def socios = new SocioRepositorio(bd) {
            @Override
            Map usuario(String u) { bd.sentencias << 'usuario'; u == 'ana' ? [idUsuario: 7L, usuario: 'ana', claveHash: 'h:correcta', rol: rol, nombreCompleto: 'Ana', correo: 'ana@pjl-credito.test'] : null }
        }
        def encoder = new PasswordEncoder() {
            String encode(CharSequence c) { "h:${c}" }
            boolean matches(CharSequence c, String h) { comparados << h; alComparar(); h == "h:${c}" }
        }
        def avisos = new RecuperacionClaveServicio(bd, encoder, null, 'http://web.test', 'http://app.test/', 'no-responder@pjl-credito.test', 30) {
            @Override
            boolean avisarBloqueo(Map u, String destino, int m, String ip) { correos << destino }
        }
        def s = new AutenticacionServicio(socios, encoder, jwt, bd, new BloqueoAcceso(bd, 15, maxFallosIp), avisos, 480L)
        s.heredado = new PasswordEncoder() {
            String encode(CharSequence c) { null }
            boolean matches(CharSequence c, String h) { heredados << h; false }
        }
        s.segundoPlano = { Runnable r -> r.run() }
        s
    }

    static ErrorNegocio falla(AutenticacionServicio s, String usuario, String clave) {
        assertThrows(ErrorNegocio) { s.login(usuario, clave, 'web') }
    }

    @Test
    void alTercerFalloSeBloqueaYNiLaClaveCorrectaEntra() {
        def s = servicio()
        3.times { falla(s, 'ana', 'mala') }
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'))
        assertEquals(['ana@pjl-credito.test'], correos)
        falla(s, 'ana', 'correcta')
        assertEquals(1, correos.size(), 'el aviso se envía una vez por bloqueo')
        assertFalse(bd.bitacora.contains('LOGIN'))
    }

    @Test
    void losFallosYElBloqueoSeCuentanSinUsuarioNiIp() {
        def registro = new SimpleMeterRegistry()
        def metricas = new MetricasSeguridad(registro)
        def s = servicio()
        s.metricas = metricas
        s.bloqueo.metricas = metricas
        3.times { falla(s, 'ana', 'mala') }
        falla(s, 'ana', 'correcta')
        assertEquals(4d, registro.get('pjl_ingresos_fallidos').tag('canal', 'web').counter().count())
        assertEquals(1d, registro.get('pjl_bloqueos').counter().count())
        assertTrue(registro.meters.every { m -> m.id.tags.every { it.key == 'canal' || it.key == 'tipo' } })
    }

    @Test
    void elIngresoCorrectoReiniciaLaCuenta() {
        def s = servicio()
        3.times {
            2.times { falla(s, 'ana', 'mala') }
            assertNotNull(s.login('ana', 'correcta', 'web').token)
        }
        assertEquals(0, bd.intentos)
        assertFalse(bd.bitacora.contains('LOGIN_BLOQUEADO'))
    }

    @Test
    void laRespuestaEsLaMismaConUsuarioInexistenteOBloqueado() {
        def s = servicio()
        def errores = [falla(s, 'nadie', 'x')] + (1..4).collect { falla(s, 'ana', 'mala') }
        assertEquals(1, errores*.message.toSet().size())
        assertEquals(1, errores*.codigo.toSet().size())
        assertEquals(errores.size(), comparados.size(), 'siempre se compara un hash')
        assertEquals(['h:correcta'] * 4, comparados.drop(1), 'bloqueada o no, la cuenta compara su propio hash: tarda lo mismo')
    }

    @Test
    void elRechazoHaceElMismoTrabajoExistaONoLaCuenta() {
        def s = servicio()
        def trabajo = { String usuario, String clave ->
            bd.sentencias.clear(); comparados.clear(); heredados.clear()
            falla(s, usuario, clave)
            [bd.sentencias.collect { it }, comparados.size(), heredados.size()]
        }
        def inexistente = trabajo('nadie', 'mala')
        assertEquals([1, 1], inexistente.drop(1), 'un hash de cada clase')
        3.times { assertEquals(inexistente, trabajo('ana', 'mala'), 'con cuenta, también al bloquearla') }
        assertEquals(inexistente, trabajo('ana', 'mala'), 'ya bloqueada')
        assertEquals(inexistente[0].size(), trabajo('ana', 'correcta')[0].size(), 'bloqueada y con la clave correcta')
        bd.bloqueada = false
        comparados.clear(); heredados.clear()
        s.login('ana', 'correcta', 'web')
        assertEquals([1, 0], [comparados.size(), heredados.size()], 'el ingreso correcto no paga el trabajo de más')
    }

    @Test
    void elAvisoDeBloqueoNoRetrasaLaRespuesta() {
        def s = servicio()
        List<Runnable> pendientes = []
        s.segundoPlano = { Runnable r -> pendientes << r }
        3.times { falla(s, 'ana', 'mala') }
        assertEquals([[], 1], [correos, pendientes.size()])
        pendientes[0].run()
        assertEquals([1, 1], [correos.size(), bd.bitacora.count('LOGIN_BLOQUEADO')])
    }

    /** Hay quien escribe su clave en el campo del usuario, y una cédula se adivina probando si la huella no lleva un secreto. */
    @Test
    void laBitacoraNoGuardaLoEscritoSiLaCuentaNoExiste() {
        def s = servicio(2)
        ['MiClave.2026', ' miclave.2026'].each { falla(s, it, 'x') }
        falla(s, 'MiClave.2026', 'x')   // tope de la IP
        def r = conCorreo()
        r.huellas = s.huellas
        r.solicitar('MiClave.2026')
        assertEquals(['LOGIN_FALLIDO', 'LOGIN_FALLIDO', 'LOGIN_LIMITE_IP', 'RECUPERAR_CLAVE_SIN_CUENTA'], bd.bitacora)
        assertEquals(1, bd.anotados.toSet().size(), 'lo mismo escrito deja la misma huella')
        assertTrue(bd.anotados[0] ==~ /desconocido:[0-9a-f]{8}/, bd.anotados[0])
        assertEquals(s.huellas.de('1100000007'), s.huellas.de('1100000007'))
        assertFalse(s.huellas.de('1100000007') == new HuellaUsuario().de('1100000007'), 'sin la clave no se puede recalcular')
        def par = DecodificadorJwtTest.par()
        assertEquals(new HuellaUsuario(par).de('x'), new HuellaUsuario(par).de('x'), 'igual en todas las réplicas')
        assertEquals('-', s.huellas.de('  '))
    }

    @Test
    void laClaveCorrectaEnLaAppEquivocadaQuedaRegistrada() {
        def s = servicio()
        assertEquals(403, assertThrows(ErrorNegocio) { s.login('ana', 'correcta', 'movil') }.estado.value())
        assertEquals(['LOGIN_APP_EQUIVOCADA'], bd.bitacora)
        assertEquals(['ana'], bd.anotados)
    }

    @Test
    void losAccesosDenegadosNoGastanElRegistroDeLosTopes() {
        def s = servicio(1)
        def accesos = new AccesosDenegados(new AuditoriaSeguridad(bd, s.bloqueo))
        (BloqueoAcceso.MAX_IPS.intdiv(AccesosDenegados.MAX_FILAS) + 10).times { n ->
            AccesosDenegados.MAX_FILAS.times { accesos.registrar("u${n}", 'GET', '/x', '10.0.0.1') }
        }
        assertTrue(accesos.@anotados.tamano <= BloqueoAcceso.MAX_IPS)
        2.times { falla(s, 'nadie', 'x') }
        assertEquals(1, bd.bitacora.count('LOGIN_LIMITE_IP'))
    }

    @Test
    void sinClaveNoSeConsultaLaCuentaNiGastaUnIntento() {
        def s = servicio()
        def errores = ['', null].collect { falla(s, 'ana', it) } + falla(s, 'nadie', '')
        assertEquals(1, errores*.message.toSet().size())
        assertEquals(0, bd.intentos)
        assertEquals([], comparados)
        assertEquals(3, bd.bitacora.count('LOGIN_FALLIDO'))
    }

    /** Lanza los ingresos y no deja contar ninguno hasta que todos comparan su clave a la vez. */
    private List<Boolean> aLaVez(AutenticacionServicio s, List<String> claves) {
        def juntos = new CountDownLatch(claves.size())
        alComparar = { juntos.countDown(); assertTrue(juntos.await(5, TimeUnit.SECONDS)) }
        def r = claves.collect { c ->
            CompletableFuture.supplyAsync({ try { s.login('ana', c, 'web').token != null } catch (ErrorNegocio ignored) { false } },
                    { Runnable tarea -> Thread.ofVirtual().start(tarea) })
        }*.get(10, TimeUnit.SECONDS)
        alComparar = { }
        r
    }

    @Test
    void ingresosSimultaneosConLaClaveCorrectaEntranTodos() {
        def s = servicio()
        2.times { falla(s, 'ana', 'mala') }
        assertEquals([true] * 10, aLaVez(s, ['correcta'] * 10))
        assertEquals(0, bd.intentos)
    }

    @Test
    void lasClavesMalasEnParaleloCuentanYAvisanUnaSolaVez() {
        def s = servicio()
        assertEquals([false] * 20, aLaVez(s, ['mala'] * 20))
        assertEquals(BloqueoAcceso.MAX_INTENTOS + 1, bd.intentos, 'bloqueada y marcada; los demás fallos no suman')
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'))
        assertEquals(1, correos.size())
        falla(s, 'ana', 'correcta')
    }

    @Test
    void unAciertoQueLlegaTrasElBloqueoNoEntra() {
        def s = servicio()
        def comparando = new CountDownLatch(1), seguir = new CountDownLatch(1)
        alComparar = { if (comparando.count) { comparando.countDown(); seguir.await(5, TimeUnit.SECONDS) } }
        def acierto = CompletableFuture.supplyAsync { falla(s, 'ana', 'correcta') }
        assertTrue(comparando.await(5, TimeUnit.SECONDS))
        3.times { falla(s, 'ana', 'mala') }
        seguir.countDown()
        assertEquals(401, acierto.get(5, TimeUnit.SECONDS).estado.value())
        assertTrue(bd.bloqueada)
    }

    static class CorreoFalso extends JavaMailSenderImpl {
        boolean caido = false
        final List<String> textos = Collections.synchronizedList([])

        /** Sin remitente, JavaMail busca el nombre del equipo en la red para el Message-ID y puede tardar segundos. */
        CorreoFalso() { javaMailProperties = ['mail.from': 'no-responder@pjl-credito.test'] as Properties }

        @Override
        void send(jakarta.mail.internet.MimeMessage m) {
            if (caido) { textos << 'FALLO'; throw new MailSendException('sin conexión') }
            m.saveChanges()
            def parte = m.content.getBodyPart(0).content
            while (!(parte instanceof String)) parte = parte.getBodyPart(0).content
            textos << (parte as String)
        }
    }

    final CorreoFalso smtp = new CorreoFalso()

    private RecuperacionClaveServicio conCorreo() {
        new RecuperacionClaveServicio(bd, null, smtp, 'http://web.test', 'http://app.test/', 'no-responder@pjl-credito.test', 30)
    }

    /** El envío va en otro hilo: espera a que se cumpla, sin pausas fijas. */
    private static void esperar(String que, Closure<Boolean> condicion) {
        long limite = System.currentTimeMillis() + 5000
        while (!condicion()) {
            assertTrue(System.currentTimeMillis() < limite, "no ocurrió: ${que}")
            Thread.sleep(10)
        }
    }

    @Test
    void elSocioBloqueadoRecibeUnSoloEnlaceQueQuitaElBloqueo() {
        def r = conCorreo()
        bd.intentos = 4; bd.bloqueada = true
        def socio = [idUsuario: 7L, usuario: 'ana', rol: 'SOCIO', nombreCompleto: 'Ana']
        assertTrue(r.avisarBloqueo(socio, 'ana@pjl-credito.test', 15, '10.0.0.1'))
        assertFalse(r.avisarBloqueo(socio, 'ana@pjl-credito.test', 15, '10.0.0.1'))
        esperar('el correo') { smtp.textos.size() == 1 }
        assertEquals(1, bd.enlaces.size(), 'con un enlace vigente no se envía otro correo')
        String token = (smtp.textos[0] =~ /http:\/\/app\.test\/desbloquear#token=([\w-]{43})/)[0][1]
        assertEquals(410, assertThrows(ErrorNegocio) { r.restablecer(token, 'Otra-clave-2026') }.estado.value(), 'no sirve para cambiar la clave')
        assertEquals(true, r.desbloquear(token).desbloqueado)
        assertFalse(bd.bloqueada)
        assertTrue(bd.bitacora.contains('DESBLOQUEAR_ACCESO'))
        assertEquals(410, assertThrows(ErrorNegocio) { r.desbloquear(token) }.estado.value(), 'sirve una sola vez')
    }

    @Test
    void siElCorreoFallaElSiguienteBloqueoVuelveAAvisar() {
        def r = conCorreo()
        ['SOCIO', 'ASESOR'].each { rol ->
            smtp.textos.clear(); smtp.caido = true
            def u = [idUsuario: 7L, usuario: 'ana', rol: rol, nombreCompleto: 'Ana']
            bd.bitacora << 'LOGIN_BLOQUEADO'
            r.avisarBloqueo(u, 'ana@pjl-credito.test', 15, null)
            esperar('el envío fallido') { smtp.textos == ['FALLO'] && bd.enlaces.every { it.usado } }
            smtp.caido = false
            bd.bitacora << 'LOGIN_BLOQUEADO'
            r.avisarBloqueo(u, 'ana@pjl-credito.test', 15, null)
            esperar("el segundo aviso a ${rol}") { smtp.textos.size() == 2 }
            esperar("el registro del aviso a ${rol}") { bd.bitacora.contains('AVISO_BLOQUEO') }
            bd.enlaces.clear(); bd.bitacora.clear()
        }
    }

    @Test
    void alPersonalSeLeCuentanLosAvisosEnviadosYNoLosBloqueos() {
        def r = conCorreo()
        def u = [idUsuario: 7L, usuario: 'ana', rol: 'ASESOR', nombreCompleto: 'Ana']
        4.times { bd.bitacora << 'LOGIN_BLOQUEADO' }   // ataque continuo sin ningún aviso en la última hora
        r.avisarBloqueo(u, 'ana@pjl-credito.test', 15, null)
        esperar('el aviso') { bd.bitacora.contains('AVISO_BLOQUEO') }
        assertFalse(r.avisarBloqueo(u, 'ana@pjl-credito.test', 15, null))
        assertEquals(1, smtp.textos.size(), 'ya avisado en la última hora')
        assertTrue(smtp.textos[0].contains('¿Olvidaste tu clave?'))
        assertEquals([], bd.enlaces)
    }

    @Test
    void unaIpConDemasiadosFallosRecibe429() {
        def s = servicio()
        30.times { falla(s, "inexistente${it}", 'x') }
        assertEquals(429, falla(s, 'ana', 'correcta').estado.value())
    }

    @Test
    void conElTopePorIpApagadoNadieBloqueaALosDemas() {
        def s = servicio(0)
        40.times { falla(s, "inexistente${it}", 'x') }
        assertNotNull(s.login('ana', 'correcta', 'web').token)
        3.times { falla(s, 'ana', 'mala') }
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'), 'el bloqueo por cuenta no depende del tope por IP')
    }

    @Test
    void elRegistroDeIpTieneLimite() {
        def b = new BloqueoAcceso(bd, 15, 1)
        (BloqueoAcceso.MAX_IPS + 500).times { b.falloDesde("ip${it}") }
        assertFalse(b.ipPermitida('ip0'))
        assertEquals(true, b.ipPermitida("ip${BloqueoAcceso.MAX_IPS + 10}"))
    }

    @Test
    void elBloqueoPorCuentaNoSePuedeApagar() {
        assertThrows(IllegalArgumentException) { new BloqueoAcceso(bd, 0, 0) }
    }

    @Test
    void losFallosDeUnaIpCaducanALosQuinceMinutos() {
        def b = new BloqueoAcceso(bd, 15, 1)
        b.falloDesde('ip')
        assertFalse(b.ipPermitida('ip'))
        b.@fallosPorIp['ip'][0] = System.currentTimeMillis() - BloqueoAcceso.VENTANA_MS - 1000
        assertTrue(b.ipPermitida('ip'))
        b.falloDesde('ip')
        assertEquals(1, b.@fallosPorIp['ip'].size(), 'el vencido se descarta')
    }

    private static void desde(String ip) {
        RequestContextHolder.requestAttributes = new ServletRequestAttributes(new MockHttpServletRequest(remoteAddr: ip))
    }

    @AfterEach
    void sinPeticion() { RequestContextHolder.resetRequestAttributes() }

    @Test
    void elTopeBloqueaSoloALaIpQueFallaYDejaUnaFilaPorVentana() {
        def s = servicio()
        desde('203.0.113.5')
        1000.times { falla(s, "inexistente${it}", 'x') }
        assertEquals(30, bd.bitacora.count('LOGIN_FALLIDO'))
        assertEquals(1, bd.bitacora.count('LOGIN_LIMITE_IP'), 'una sola fila tras el tope')
        def e = falla(s, 'ana', 'correcta')
        assertEquals([429, 'DEMASIADOS_INTENTOS'], [e.estado.value(), e.codigo])
        assertTrue(e.segundos > 0 && e.segundos <= 900, "${e.segundos}")
        assertEquals("${e.segundos}".toString(), new ManejoErrores().limite(e).headers.getFirst('Retry-After'))
        desde('203.0.113.6')
        assertNotNull(s.login('ana', 'correcta', 'web').token)
    }

    /** Sin proxies de confianza declarados, la IP de la conexión puede ser la del proxy: es la misma para todos. */
    @Test
    void sinProxiesDeConfianzaElTopePorIpNoBloqueaATodos() {
        def s = servicio()
        s.bloqueo.proxiesConfiables = ''
        desde('10.0.0.9')
        40.times { falla(s, "inexistente${it}", 'x') }
        assertNotNull(s.login('ana', 'correcta', 'web').token)
        3.times { falla(s, 'ana', 'mala') }
        assertEquals(1, bd.bitacora.count('LOGIN_BLOQUEADO'), 'el bloqueo por cuenta sigue')

        def r = conCorreo()
        r.bloqueo = s.bloqueo
        15.times { r.solicitar("nadie${it}") }
        assertEquals([0, 15], [bd.bitacora.count('RECUPERAR_CLAVE_LIMITE_IP'), bd.bitacora.count('RECUPERAR_CLAVE_SIN_CUENTA')])
    }

    @Test
    void losEnlacesFalsosTambienTienenTopePorIp() {
        def r = conCorreo()
        r.bloqueo = new BloqueoAcceso(bd, 15, 30)
        desde('203.0.113.7')
        30.times { assertEquals([valido: false], r.verificar('falso')) }
        [{ r.verificar('falso') }, { r.restablecer('falso', 'x') }, { r.desbloquear('falso') }].each { accion ->
            assertEquals(429, assertThrows(ErrorNegocio) { accion() }.estado.value())
        }
        assertEquals([30, 1], [bd.bitacora.count('RECUPERAR_CLAVE_ENLACE_RECHAZADO'), bd.bitacora.count('RECUPERAR_CLAVE_ENLACE_LIMITE_IP')])
        assertTrue(r.bloqueo.ipPermitida('203.0.113.7'), 'el ingreso lleva su propia cuenta')
    }

    @Test
    void unaAplicacionDesconocidaSeRechazaSinDejarRegistro() {
        def s = servicio()
        ['x' * 1000, 'otra', 'WEB'].each { app ->
            assertEquals(400, assertThrows(ErrorNegocio) { s.login('ana', 'correcta', app) }.estado.value())
        }
        assertEquals([], bd.bitacora)
    }
}
