package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.AvisoServicio
import ec.coop.pjl.credito.control.ContactoServicio
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.ContactoController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** El correo y el celular de un socio cambian solo con un código enviado al correo que ya tenía, lo pida él o el personal. */
class CambioContactoTest {

    static final String ACTUAL = 'maria@pjl-credito.test', NUEVO = 'nueva@pjl-credito.test', SOCIO = '1145525752'

    static class BdContacto extends Bd {
        Map socio = [idSocio: 7L, cedula: SOCIO, nombres: 'María', agencia: 'Loja Centro', correo: ACTUAL, celular: '0991112223']
        Map cuenta = [correo: null]
        List<Map> cambios = []
        List<Map> auditorias = []
        List<List> avisos = []
        String cedulaPropia
        LocalDateTime ahora = LocalDateTime.now()

        BdContacto() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('AS cedula_propia')) return [[cedulaPropia: cedulaPropia]]
            if (sql.contains('AS ahora')) return [[ahora: ahora]]
            if (sql.contains('AS correo_actual')) return [[correoActual: cuenta.correo ?: socio.correo]]
            if (sql.contains('COUNT(*) FROM soc_cambio_contacto')) return [[n: cambios.count { it.idSocio == p.s }]]
            if (sql.contains('FROM soc_cambio_contacto')) {
                return cambios.findAll { it.idCambio == p.c && it.idSocio == p.s }.collect { it + [vigente: it.expira > ahora ? 1 : 0] }
            }
            if (sql.contains('FROM tb_socio')) return p.id == 7L ? [socio] : []
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('INTO int_aviso')) avisos = avisos + [[p.s, p.t, p.r, p.f]]
            if (sql.contains('UPDATE tb_socio SET correo')) socio = socio + [correo: p.v]
            if (sql.contains('UPDATE tb_socio SET celular')) socio = socio + [celular: p.v]
            if (sql.contains('UPDATE tb_usuario SET correo') && cuenta.correo) cuenta = [correo: p.v]
            if (sql.contains('UPDATE soc_cambio_contacto')) {
                cambios = cambios.collect {
                    if (p.c ? it.idCambio != p.c : it.estado != 'PENDIENTE') return it
                    String estado = sql.contains("'ANULADO'") ? 'ANULADO' : sql.contains("'CONFIRMADO'") ? 'CONFIRMADO' : it.estado
                    it + [estado: estado, intentos: p.n ?: it.intentos]
                }
            }
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') auditorias = auditorias + [fila]
            if (tabla != 'soc_cambio_contacto') return 1L
            assert fila.hash_codigo.toString().length() <= 64: 'hash_codigo CHAR(64)'
            assert !cambios.any { it.estado == 'PENDIENTE' }: 'uk_soc_cambio_pendiente'
            cambios = cambios + [[idCambio: cambios.size() + 1L, idSocio: fila.id_socio, correo: fila.correo, celular: fila.celular,
                                  hashCodigo: fila.hash_codigo.toString().padRight(64), intentos: 0, estado: 'PENDIENTE', expira: fila.expira]]
            cambios.size() as Long
        }
    }

    final BdContacto bd = new BdContacto()
    final OperacionesCoreFalsas.Transacciones tm = new OperacionesCoreFalsas.Transacciones(
            { [bd.socio, bd.cuenta, bd.cambios, bd.auditorias, bd.avisos] },
            { List f -> bd.socio = f[0]; bd.cuenta = f[1]; bd.cambios = f[2]; bd.auditorias = f[3]; bd.avisos = f[4] })
    /** [destino, asunto, datos] de cada correo; salen en otro hilo. */
    final LinkedBlockingQueue<List> correos = new LinkedBlockingQueue<>()
    final RecuperacionClaveServicio correo = new RecuperacionClaveServicio(bd, null, null, 'http://web.test', 'http://app.test', 'no-responder@pjl-credito.test', 30) {
        @Override
        boolean enviarMovimiento(String destino, String nombre, String asunto, List<String> datos) { correos << [destino, asunto, datos]; true }
    }
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ContactoController(
            new ContactoServicio(bd, new SocioRepositorio(bd), correo, new AvisoServicio(bd), tm))).setControllerAdvice(new ManejoErrores()).build()

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void personal(String rol = 'ASESOR', String agencia = 'Loja Centro') { AlcancePersonalTest.entrar(rol, agencia, 30L) }

    private static void socio(Long id = 7L) {
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(
                Jwt.withTokenValue('t').header('alg', 'RS256').subject('maria').claim('rol', 'SOCIO').claim('idSocio', id).build())
    }

    private List enviar(String ruta, Map cuerpo) {
        def r = mvc.perform(post("/api/v1${ruta}").contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(cuerpo))).andReturn().response
        [r.status, new JsonSlurper().parseText(r.getContentAsString(StandardCharsets.UTF_8))]
    }

    private List correoEnviado() { correos.poll(5, TimeUnit.SECONDS) }

    private static String codigo(List mensaje) { (mensaje[2][0] =~ /\d{6}/)[0] }

    private static String otro(String codigo) { codigo == '000000' ? '000001' : '000000' }

    @Test
    void elCodigoVaAlCorreoActualYSinElNadaCambia() {
        personal()
        List r = enviar('/socios/7/contacto', [correo: NUEVO, celular: '0987654321'])
        assertEquals([202, 'm•••@pjl-credito.test'], [r[0], r[1].enviadoA])
        assertEquals(['idCambio', 'expira', 'enviadoA'] as Set, r[1].keySet())
        List mensaje = correoEnviado()
        assertEquals(ACTUAL, mensaje[0])
        assertFalse(mensaje.toString().contains(NUEVO))
        assertEquals([ACTUAL, '0991112223'], [bd.socio.correo, bd.socio.celular], 'pedirlo no lo cambia')
        String codigo = codigo(mensaje)
        assertFalse(bd.cambios.toString().contains(codigo), 'el código solo se guarda como hash')
        assertEquals([422, 'CODIGO_INVALIDO'], enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: otro(codigo)]).with { [it[0], it[1].codigo] })
        assertEquals(200, enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: codigo])[0])
        assertEquals([NUEVO, '0987654321'], [bd.socio.correo, bd.socio.celular])
        // Aviso a los dos: el de la bandeja sale al contacto nuevo y el directo, al anterior
        assertEquals([[7L, 'CONTACTO', 'REALIZADO', 'CON-1']], bd.avisos)
        assertEquals(ACTUAL, correoEnviado()[0])
        assertEquals(409, enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: codigo])[0], 'el código sirve una vez')
    }

    @Test
    void laBitacoraNoLlevaLosDatosNiElCodigo() {
        personal()
        enviar('/socios/7/contacto', [correo: NUEVO, celular: '0987654321'])
        String codigo = codigo(correoEnviado())
        enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: otro(codigo)])
        enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: codigo])
        assertEquals(['PEDIR_CAMBIO_CONTACTO', 'CODIGO_CONTACTO_FALLIDO', 'CAMBIAR_CONTACTO'], bd.auditorias*.accion)
        String bitacora = bd.auditorias*.detalle.toString()
        [NUEVO, ACTUAL, '0987654321', codigo].each { assertFalse(bitacora.contains(it), bitacora) }
        assertTrue(bitacora.contains('correo y celular'))
    }

    @Test
    void cincoIntentosFallidosAnulanElCodigo() {
        socio()
        assertEquals(202, enviar('/movil/contacto', [correo: NUEVO])[0])
        String codigo = codigo(correoEnviado())
        5.times { assertEquals(422, enviar('/movil/contacto/confirmacion', [idCambio: 1, codigo: otro(codigo)])[0]) }
        assertEquals([5, 'ANULADO'], [bd.cambios[0].intentos, bd.cambios[0].estado], 'el rechazo no deshace la cuenta')
        assertEquals(409, enviar('/movil/contacto/confirmacion', [idCambio: 1, codigo: codigo])[0])
        assertEquals(ACTUAL, bd.socio.correo)
    }

    @Test
    void elCodigoVenceYUnPedidoNuevoAnulaElAnterior() {
        socio()
        enviar('/movil/contacto', [correo: NUEVO])
        String primero = codigo(correoEnviado())
        enviar('/movil/contacto', [celular: '0987654321'])
        String segundo = codigo(correoEnviado())
        assertEquals(409, enviar('/movil/contacto/confirmacion', [idCambio: 1, codigo: primero])[0])
        bd.ahora = bd.ahora.plusMinutes(ContactoServicio.MINUTOS + 1)
        assertEquals([422, 'CODIGO_INVALIDO'], enviar('/movil/contacto/confirmacion', [idCambio: 2, codigo: segundo]).with { [it[0], it[1].codigo] })
        assertEquals('0991112223', bd.socio.celular)
        3.times { enviar('/movil/contacto', [correo: NUEVO]) }
        assertEquals(429, enviar('/movil/contacto', [correo: NUEVO])[0])
    }

    @Test
    void sinCorreoRegistradoRespondeElJefeDeAgenciaConMotivo() {
        bd.socio = bd.socio + [correo: null]
        personal()
        assertEquals(403, enviar('/socios/7/contacto', [correo: NUEVO, motivo: 'Socio presente con su cédula'])[0])
        socio()
        assertEquals(403, enviar('/movil/contacto', [correo: NUEVO, motivo: 'Socio presente con su cédula'])[0])
        personal('JEFE_AGENCIA')
        assertEquals(422, enviar('/socios/7/contacto', [correo: NUEVO])[0])
        assertEquals(422, enviar('/socios/7/contacto', [celular: '0987654321', motivo: 'Socio presente con su cédula'])[0])
        assertEquals([], bd.cambios)
        assertEquals(202, enviar('/socios/7/contacto', [correo: NUEVO, motivo: 'Socio presente con su cédula'])[0])
        List mensaje = correoEnviado()
        assertEquals(NUEVO, mensaje[0])
        assertEquals(200, enviar('/socios/7/contacto/confirmacion', [idCambio: 1, codigo: codigo(mensaje)])[0])
        assertEquals(NUEVO, bd.socio.correo)
        assertNull(correos.poll(200, TimeUnit.MILLISECONDS), 'no había un contacto anterior al que avisar')
    }

    @Test
    void elCorreoDeLaCuentaDeLaAppTambienCambia() {
        bd.cuenta = [correo: 'cuenta@pjl-credito.test']
        socio()
        enviar('/movil/contacto', [correo: NUEVO])
        List mensaje = correoEnviado()
        assertEquals('cuenta@pjl-credito.test', mensaje[0], 'es el que reciben los avisos')
        enviar('/movil/contacto/confirmacion', [idCambio: 1, codigo: codigo(mensaje)])
        assertEquals([NUEVO, NUEVO], [bd.cuenta.correo, bd.socio.correo])
    }

    @Test
    void elSocioDeOtraAgenciaRespondeIgualQueUnoInexistenteYElCambioAjenoTambien() {
        personal('ASESOR', 'Catamayo')
        [['/socios/7/contacto', [correo: NUEVO]], ['/socios/7/contacto/confirmacion', [idCambio: 1, codigo: '123456']]].each { ruta, cuerpo ->
            def ajeno = enviar(ruta, cuerpo).with { [it[0], it[1].codigo, it[1].detail] }
            assertEquals([404, 'NO_ENCONTRADO', 'El socio no existe.'], ajeno)
            assertEquals(ajeno, enviar(ruta.replace('7', '99'), cuerpo).with { [it[0], it[1].codigo, it[1].detail] })
        }
        assertEquals([], bd.cambios)
        personal()
        assertEquals(404, enviar('/socios/7/contacto/confirmacion', [idCambio: 55, codigo: '123456'])[0])
        bd.cedulaPropia = SOCIO
        assertEquals([409, 'CONFLICTO_INTERES'], enviar('/socios/7/contacto', [correo: NUEVO]).with { [it[0], it[1].codigo] })
    }

    @Test
    void losDatosSeValidanAntesDeEnviarNada() {
        socio()
        [[:], [correo: 'sin-arroba'], [correo: 'a@b'], [correo: "a@pjl.test\r\nBcc: x@y.test"], [correo: 'a,b@pjl.test'], [celular: '12345'], [celular: '0987 654321']].each {
            assertEquals(422, enviar('/movil/contacto', it)[0], it.toString())
        }
        assertEquals([], bd.cambios)
        assertNull(correos.poll(200, TimeUnit.MILLISECONDS))
    }

    /** La ficha y el alta de un socio que ya existe no tocan el contacto; el de un socio nuevo sí se guarda. */
    @Test
    void elContactoNoSeEditaEnLaFicha() {
        assertEquals([:], SolicitudServicio.SOCIO_EDITABLE.subMap(['correo', 'celular']))
        assertEquals([:], SolicitudServicio.columnas([correo: NUEVO, celular: '0987654321'], SolicitudServicio.SOCIO_EDITABLE))
        assertEquals([celular: 'celular', correo: 'correo'], SolicitudServicio.CONTACTO)
        assertNotEquals([:], SolicitudServicio.columnas([correo: NUEVO], SolicitudServicio.CONTACTO))
        assertTrue((SolicitudServicio.TEXTOS.socio[1] as Set).containsAll(['correo', 'celular']), 'su largo se sigue comprobando')
    }
}
