package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.DerechosTitularServicio
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.integracion.ErrorNoEnviado
import ec.coop.pjl.credito.integracion.NubePrivadaCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DuplicateKeyException
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus

import java.time.LocalDate

/**
 * Derechos del titular (LOPDP): cada pedido vence a los 15 días, cada rol responde lo suyo, aceptar tiene efecto y sin un plazo
 * de conservación aprobado no se elimina nada. Las sentencias reales se prueban con Oracle (tests/e2e/riesgos_sad.py).
 * Los plazos de conservación son sintéticos.
 */
class DerechosTitularTest {

    static class BdFalsa extends Bd {
        final List<String> sentencias = []
        final List<List> consultas = []
        final List<Map> insertadas = []
        final List<String> auditorias = []
        Map pedido
        List<Map> solicitudes = []
        boolean eliminable = true, impugnable = true, participo = false, interes = false, repetido = false, abierto = false
        Closure alSuprimir

        BdFalsa() { super(null) }

        @Override Map uno(String sql, Map p = [:]) {
            consultas << [sql, p]
            if (sql.contains('cedula_propia')) return [cedulaPropia: '1100000099']
            if (sql.contains("estado = 'RECIBIDO'") && sql.startsWith('SELECT 1 AS si FROM lop_pedido')) return abierto ? [si: 1] : null
            if (sql.contains("d.instancia = 'MATRIZ_AUTOMATICA'")) return impugnable ? [si: 1] : null
            if (sql.contains('SELECT 1 AS si')) return eliminable ? [si: 1] : null
            if (sql.contains('FROM tb_socio')) return [idSocio: 7L, identificacion: '1100000007', nombres: 'Ana', creadoEn: 'x']
            if (sql.contains('p.id_pedido = :id AND p.id_socio = :s')) return pedido && pedido.idSocio == p.s && pedido.idPedido == p.id ? pedido : null
            if (sql.contains('FROM lop_pedido')) return pedido
            null
        }
        @Override List<Map> lista(String sql, Map p = [:]) {
            consultas << [sql, p]
            if (sql.contains("'CREACION' AS paso")) return participo ? [[paso: 'FALLO', idUsuario: 3L]] : []
            if (sql.contains('cedula_conyuge')) return [[cedulaSocio: '1100000007', detalleGarantia: interes ? 'Garante 110000009-9' : null]]
            if (sql.contains('FROM lop_archivo_borrar')) return porBorrar().collect { [uri: it.uri, idSolicitud: it.id_solicitud] }
            if (sql.contains('uri_expediente')) return [[uriExpediente: "nube-privada://expediente/1100000007/${p.id}/a.pdf".toString()]] * 2     // dos filas con el mismo archivo
            sql.contains('AND NOT EXISTS (SELECT 1 FROM lop_supresion') ? solicitudes : []
        }
        @Override int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('DELETE FROM lop_archivo_borrar')) insertadas.removeAll { it.uri == p.uri } else sentencias << sql
            1
        }
        @Override Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (repetido) throw new DuplicateKeyException('uk_lop_pedido_abierto')
            insertadas << (fila + [tabla: tabla])
            if (tabla == 'lop_supresion') alSuprimir?.call(fila.id_solicitud)
            if (tabla == 'lop_pedido') pedido = [idPedido: 5L, idSocio: fila.id_socio, tipo: fila.tipo, estado: 'RECIBIDO']
            5L
        }
        @Override void avanzarEtapa(Long id, String subetapa, String evento, String detalle, String actor) { sentencias << "ETAPA ${subetapa}".toString() }
        @Override void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { auditorias << accion }

        List<Map> porBorrar() { insertadas.findAll { it.tabla == 'lop_archivo_borrar' } }

        List<String> borradas() { sentencias.findAll { it.startsWith('DELETE') } }
    }

    static class Transacciones extends AbstractPlatformTransactionManager {
        int confirmadas = 0, revertidas = 0
        @Override protected Object doGetTransaction() { new Object() }
        @Override protected void doBegin(Object t, TransactionDefinition d) { }
        @Override protected void doCommit(DefaultTransactionStatus s) { confirmadas++ }
        @Override protected void doRollback(DefaultTransactionStatus s) { revertidas++ }
    }

    final BdFalsa bd = new BdFalsa()
    final Transacciones tm = new Transacciones()
    final List<String> archivos = []
    BigDecimal meses
    String estado = 'RECHAZADA'
    String agencia = 'Loja Centro'
    String cedula = '1100000007'
    boolean revocada = false

    private DerechosTitularServicio servicio(Closure alBorrar = { String uri -> archivos << uri }) {
        def prueba = this
        def repo = new SolicitudRepositorio(bd) {
            @Override Map bloquear(Long id) { [idSolicitud: id, idSocio: 7L, estado: prueba.estado] }
        }
        def socios = new SocioRepositorio(bd) {
            @Override Map porId(Long id) { [idSocio: id, agencia: 'Loja Centro', cedula: prueba.cedula] }
            @Override boolean autorizacionRevocada(Long id) { prueba.revocada }
            @Override boolean autorizacionVigente(Long id) { !prueba.revocada }
            @Override String agenciaDelUsuario(Long idUsuario) { prueba.agencia }
        }
        def parametros = new ParametroServicio(null, null) {
            @Override BigDecimal valor(String codigo, Long producto) { codigo == DerechosTitularServicio.CONSERVACION ? prueba.meses : null }
            @Override String origen(String codigo, Long producto) { 'SINTETICO_UAT v1' }
        }
        def nube = new NubePrivadaCliente('http://127.0.0.1:1', new PoliticaIntegracion(100, 100, 0, 0)) {
            @Override void borrarDocumento(String uri) { alBorrar(uri) }
        }
        new DerechosTitularServicio(bd, repo, socios, parametros, nube, new ConsentimientoServicio(bd, socios), tm)
    }

    private static void entrar(String rol, Long idSocio = null) {
        def b = Jwt.withTokenValue('t').header('alg', 'none').subject('ana').claim('rol', rol).claim('idUsuario', 3)
        if (idSocio) b.claim('idSocio', idSocio)
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(b.build(), null)
    }

    @AfterEach
    void salir() { SecurityContextHolder.clearContext() }

    private static Map acepta() { [resultado: 'ACEPTADO', respuesta: 'Revisamos tu pedido.'] }

    private static List falla(Closure c) { assertThrows(ErrorNegocio, c).with { [it.estado.value(), it.codigo] } }

    // ------------------------------------------------------------------ pedidos
    @Test
    void cadaPedidoVenceALosQuinceDiasYQuedaSinLaCedula() {
        [[tipo: 'ACCESO'], [tipo: 'PORTABILIDAD'], [tipo: 'ELIMINACION'], [tipo: 'RECTIFICACION', motivo: 'Mi celular cambió.'],
         [tipo: 'OPOSICION', motivo: 'No quiero publicidad.'], [tipo: 'IMPUGNACION', idSolicitud: 9, motivo: 'Mis ingresos cambiaron.']].each { Map d ->
            Map r = servicio().registrar(7L, d)
            Map fila = bd.insertadas.last()
            assertEquals([LocalDate.now().plusDays(15), 'MOVIL', 'socio', d.tipo], [fila.fecha_limite, fila.canal, fila.registrado_por, r.tipo])
        }
        assertEquals(9L, bd.insertadas.last().id_solicitud)
    }

    @Test
    void unPedidoIncompletoNoSeRegistra() {
        [[tipo: 'OTRO'], null, [tipo: 'RECTIFICACION'], [tipo: 'OPOSICION', motivo: 'corto'], [tipo: 'IMPUGNACION', motivo: 'Sin indicar la solicitud.'],
         [tipo: 'IMPUGNACION', idSolicitud: 9, motivo: 'corto'], [tipo: 'IMPUGNACION', idSolicitud: 'x', motivo: 'Mis ingresos cambiaron.'],
         [tipo: 'ACCESO', idSolicitud: 9], [tipo: 'ACCESO', motivo: 'x' * 1001]].each { Map d ->
            assertEquals([422, 'REGLA_DE_NEGOCIO'], falla { servicio().registrar(7L, d) }, String.valueOf(d))
        }
        assertEquals([], bd.insertadas)
    }

    @Test
    void loAjenoRespondeComoInexistente() {
        assertEquals([404, 'NO_ENCONTRADO'], falla { servicio().registrar(8L, [tipo: 'IMPUGNACION', idSolicitud: 9, motivo: 'La solicitud es de otro.']) })
        bd.pedido = [idPedido: 5L, idSocio: 7L]
        def movil = new MovilController(null, null, null, null, null, null, null, null)
        movil.derechos = servicio()
        entrar('SOCIO', 7L)
        assertEquals(5L, movil.pedido(5L).idPedido)
        entrar('SOCIO', 8L)
        assertEquals([404, 'NO_ENCONTRADO'], falla { movil.pedido(5L) })
    }

    @Test
    void unPedidoIgualEnTramiteNoSeRepite() {
        bd.repetido = true
        assertEquals([409, 'PEDIDO_ABIERTO'], falla { servicio().registrar(7L, [tipo: 'ACCESO']) })
        bd.repetido = false
        bd.impugnable = false
        Map d = [tipo: 'IMPUGNACION', idSolicitud: 9, motivo: 'Mis ingresos cambiaron.']
        assertEquals([409, 'ESTADO_INVALIDO'], falla { servicio().registrar(7L, d) })
        bd.abierto = true
        assertEquals([409, 'PEDIDO_ABIERTO'], falla { servicio().registrar(7L, d) })
        assertEquals([], bd.insertadas)
    }

    @Test
    void laAgenciaRegistraConRespaldoYSoloDeSusSocios() {
        entrar('ASESOR')
        Map d = [idSocio: 7, tipo: 'ACCESO', respaldo: 'Formulario 001-2027']
        servicio().registrarEnAgencia(d)
        assertEquals(['AGENCIA', 'ana', 'Formulario 001-2027'], bd.insertadas.last().with { [it.canal, it.registrado_por, it.respaldo] })
        [d - [respaldo: d.respaldo], d + [respaldo: ' '], d + [respaldo: 'x' * 121], d - [idSocio: 7]].each {
            assertEquals([422, 'REGLA_DE_NEGOCIO'], falla { servicio().registrarEnAgencia(it) }, it.toString())
        }
        agencia = 'Catamayo'
        assertEquals([404, 'NO_ENCONTRADO'], falla { servicio().registrarEnAgencia(d) })
        assertEquals(1, bd.insertadas.size())
    }

    @Test
    void cadaRolVeLosPedidosQueLeTocan() {
        def ultima = { bd.consultas.last() }
        entrar('CUMPLIMIENTO')
        servicio().bandeja('RECIBIDO')
        assertEquals([estado: 'RECIBIDO'], ultima()[1])
        assertTrue((ultima()[0] as String).contains('dias_restantes'))
        entrar('JEFE_AGENCIA')
        servicio().bandeja(null)
        assertEquals([agencia: 'Loja Centro'], ultima()[1])
        assertTrue((ultima()[0] as String).contains('so.agencia = :agencia'))
        entrar('COMITE')
        servicio().bandeja(null)
        assertTrue((ultima()[0] as String).contains("p.tipo = 'IMPUGNACION'"))
        int antes = bd.consultas.size()
        entrar('ADMIN')
        assertEquals([], servicio().bandeja(null))
        assertEquals(antes, bd.consultas.size())
        assertEquals([422, 'REGLA_DE_NEGOCIO'], falla { servicio().bandeja('OTRO') })
    }

    @Test
    void laRespuestaEsMotivadaUnicaYDelRolQueCorresponde() {
        bd.pedido = [idPedido: 5L, tipo: 'ACCESO', idSocio: 7L, estado: 'RECIBIDO']
        ['ADMIN', 'JEFE_AGENCIA', 'COMITE', 'RIESGO'].each {
            entrar(it)
            assertEquals([403, 'PROHIBIDO'], falla { servicio().responder(5L, acepta()) }, it)
        }
        entrar('CUMPLIMIENTO')
        [[resultado: 'NEGADO'], [resultado: 'NEGADO', respuesta: '  '], [resultado: 'ACEPTADO', respuesta: 'corta'],
         [resultado: 'QUIZA', respuesta: 'Una respuesta larga.'], [resultado: 'NEGADO', respuesta: 'x' * 1001], null].each { Map d ->
            assertEquals([422, 'REGLA_DE_NEGOCIO'], falla { servicio().responder(5L, d) }, String.valueOf(d))
        }
        assertEquals([], bd.sentencias)
        servicio().responder(5L, [resultado: 'NEGADO', respuesta: 'No tenemos esos datos.'])
        assertEquals(1, bd.sentencias.size())
        bd.pedido.estado = 'RESUELTO'
        assertEquals([409, 'ESTADO_INVALIDO'], falla { servicio().responder(5L, acepta()) })
        bd.pedido.estado = 'RECIBIDO'
        bd.pedido.tipo = 'IMPUGNACION'
        assertEquals([403, 'PROHIBIDO'], falla { servicio().responder(5L, acepta()) })
        bd.pedido = null
        assertEquals([404, 'NO_ENCONTRADO'], falla { servicio().responder(5L, acepta()) })
    }

    @Test
    void aceptarUnaImpugnacionLlevaElCasoAlComiteSinOtroDictamen() {
        entrar('COMITE')
        bd.pedido = [idPedido: 5L, tipo: 'IMPUGNACION', idSolicitud: 9L, idSocio: 7L, estado: 'RECIBIDO']
        bd.participo = true
        assertEquals([409, 'MISMA_PERSONA'], falla { servicio().responder(5L, acepta()) })
        assertEquals([], bd.sentencias)
        bd.participo = false
        bd.interes = true
        assertEquals([409, 'CONFLICTO_INTERES'], falla { servicio().responder(5L, acepta()) })
        assertEquals([], bd.sentencias)
        bd.interes = false
        servicio().responder(5L, acepta())
        assertTrue(bd.sentencias.any { it.contains("estado = 'EN_COMITE'") })
        assertTrue(bd.sentencias.contains('ETAPA 4.2'))
        assertFalse(bd.sentencias.any { it.contains('SUSPENDIDA') })
        assertTrue(bd.auditorias.contains('REABRIR_POR_IMPUGNACION'))
        assertEquals([], bd.insertadas.findAll { it.tabla == 'tb_decision' })
        bd.sentencias.clear()
        servicio().responder(5L, [resultado: 'NEGADO', respuesta: 'El cálculo es correcto.'])
        assertFalse(bd.sentencias.any { it.contains('EN_COMITE') })
        estado = 'EN_COMITE'
        assertEquals([409, 'ESTADO_INVALIDO'], falla { servicio().responder(5L, acepta()) })
    }

    @Test
    void siRevocoSuAutorizacionElCasoReabiertoEsperaALaNuevaFirma() {
        entrar('COMITE')
        revocada = true
        bd.pedido = [idPedido: 5L, tipo: 'IMPUGNACION', idSolicitud: 9L, idSocio: 7L, estado: 'RECIBIDO']
        servicio().responder(5L, acepta())
        assertTrue(bd.sentencias.findIndexOf { it.contains("estado = 'EN_COMITE'") } < bd.sentencias.findIndexOf { it.contains("estado = 'SUSPENDIDA'") })
    }

    @Test
    void nadieTramitaSuPropioPedido() {
        cedula = '1100000099'
        entrar('ASESOR')
        assertEquals([409, 'CONFLICTO_INTERES'], falla { servicio().registrarEnAgencia([idSocio: 7, tipo: 'ACCESO', respaldo: 'Formulario 001-2027']) })
        entrar('CUMPLIMIENTO')
        bd.pedido = [idPedido: 5L, tipo: 'ACCESO', idSocio: 7L, estado: 'RECIBIDO']
        assertEquals([409, 'CONFLICTO_INTERES'], falla { servicio().responder(5L, acepta()) })
        assertEquals([[], []], [bd.sentencias, bd.insertadas])
    }

    @Test
    void laCopiaNoIncluyeDatosDeOtrasPersonasNiLasListas() {
        entrar('SOCIO', 7L)
        Map c = servicio().copia(7L)
        assertEquals('1100000007', c.socio.identificacion)
        assertNull(c.socio.idSocio)
        String sql = bd.consultas*.get(0).join(' ')
        ['tb_conyuge', 'tb_referencia', 'tb_validacion_kyc'].each { assertFalse(sql.contains(it), it) }
        assertTrue(bd.consultas.findAll { (it[0] as String).contains(':s') }.every { it[1] == [s: 7L] })
        assertTrue(bd.auditorias.contains('COPIA_DATOS_TITULAR'))
    }

    // ------------------------------------------------------------------ conservación
    @Test
    void sinPlazoAprobadoNoSeEliminaNada() {
        bd.solicitudes = [[idSolicitud: 1L]]
        assertEquals(0, servicio().aplicarConservacion())
        bd.pedido = [idPedido: 5L, tipo: 'ELIMINACION', idSocio: 7L, estado: 'RECIBIDO']
        entrar('CUMPLIMIENTO')
        def e = assertThrows(ErrorNegocio) { servicio().responder(5L, acepta()) }
        assertTrue(e.message.contains(DerechosTitularServicio.CONSERVACION), e.message)
        assertEquals([], bd.borradas())
        assertEquals([], archivos)
    }

    @Test
    void vencidoElPlazoEliminaElExpedienteYDejaConstanciaSinTocarLaAuditoria() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L], [idSolicitud: 2L]]
        assertEquals(2, servicio().aplicarConservacion())
        assertEquals(2 * DerechosTitularServicio.TABLAS_EXPEDIENTE.size(), bd.borradas().size())
        assertTrue(DerechosTitularServicio.TABLAS_EXPEDIENTE.containsAll(['tb_conyuge', 'tb_referencia', 'tb_documento']))
        assertTrue(bd.sentencias.any { it.contains('detalle_garantia = NULL') })
        assertEquals([], archivos)              // la nube no se toca hasta confirmar
        assertEquals([2, 2, 0], [servicio().borrarArchivos(), archivos.size(), bd.porBorrar().size()])
        assertEquals(['PLAZO', 'PLAZO'], bd.insertadas.findAll { it.tabla == 'lop_supresion' }*.causa)
        assertFalse(bd.sentencias.any { it.contains('tb_auditoria') })
        assertFalse(DerechosTitularServicio.TABLAS_EXPEDIENTE.any {
            it in ['tb_auditoria', 'tb_validacion_kyc', 'tb_consentimiento_lopdp', 'tb_decision', 'tb_evaluacion', 'tb_historial_solicitud', 'tb_credito', 'tb_pago']
        })
    }

    @Test
    void unPedidoAceptadoEliminaYQuedaLigadoALaConstancia() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L]]
        bd.pedido = [idPedido: 5L, tipo: 'ELIMINACION', idSocio: 7L, estado: 'RECIBIDO']
        entrar('CUMPLIMIENTO')
        servicio().responder(5L, acepta())
        assertEquals(['PEDIDO', 5L], bd.insertadas.find { it.tabla == 'lop_supresion' }.with { [it.causa, it.id_pedido] })
        bd.solicitudes = []
        assertEquals([422, 'REGLA_DE_NEGOCIO'], falla { servicio().responder(5L, acepta()) })
    }

    @Test
    void unaSolicitudConCreditoODineroPedidoNoEsEliminable() {
        meses = 12G
        servicio().aplicarConservacion()
        String sql = bd.consultas.last()[0]
        ['FROM tb_credito c WHERE c.id_solicitud = s.id_solicitud', 'FROM int_operacion_core o WHERE o.id_solicitud = s.id_solicitud'].each {
            assertTrue(sql.contains("NOT EXISTS (SELECT 1 ${it}"), sql)
        }
        assertFalse(sql.contains('SUSPENDIDA'))
        bd.solicitudes = [[idSolicitud: 1L]]
        bd.eliminable = false                  // dejó de serlo entre la lista y el bloqueo
        assertEquals(0, servicio().aplicarConservacion())
        assertEquals([], bd.borradas())
    }

    @Test
    void siRetiranElPlazoAMitadDeLaCorridaNoSeEliminaMas() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L], [idSolicitud: 2L], [idSolicitud: 3L]]
        bd.alSuprimir = { meses = null }
        assertEquals(1, servicio().aplicarConservacion())
        assertEquals(1, bd.porBorrar().size())
        assertEquals(1, bd.insertadas.count { it.tabla == 'lop_supresion' })
    }

    @Test
    void siFallaUnExpedienteSeRevierteYLosDemasSiguen() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L], [idSolicitud: 2L]]
        bd.alSuprimir = { Object id -> if (id == 1L) throw new IllegalStateException('base caída') }
        assertEquals(1, servicio().aplicarConservacion())
        assertEquals([1, 1], [tm.revertidas, tm.confirmadas])
    }

    @Test
    void unArchivoQueLaNubeNoBorroSeReintenta() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L], [idSolicitud: 2L]]
        servicio().aplicarConservacion()
        assertEquals(1, servicio { String uri -> if (uri.contains('/1/')) throw new ErrorIntegracion('nube', 'caída') }.borrarArchivos())
        assertEquals([1L], bd.porBorrar()*.id_solicitud)
        assertEquals([1, 0], [servicio().borrarArchivos(), bd.porBorrar().size()])
    }

    @Test
    void siLaNubeNoEstaDisponibleElBorradoEsperaALaProximaVuelta() {
        meses = 12G
        bd.solicitudes = [[idSolicitud: 1L], [idSolicitud: 2L]]
        servicio().aplicarConservacion()
        int intentos = 0
        assertEquals(0, servicio { String uri -> intentos++; throw new ErrorNoEnviado('nube', 'interruptor abierto') }.borrarArchivos())
        assertEquals([1, 2], [intentos, bd.porBorrar().size()])
    }

    @Test
    void borrarUnArchivoQueYaNoEstaNoEsUnError() {
        List<String> pedidos = []
        def servidor = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        servidor.createContext('/') { ex ->
            pedidos << "${ex.requestMethod} ${ex.requestURI.path}".toString()
            ex.sendResponseHeaders(ex.requestURI.path.endsWith('no-esta.pdf') ? 404 : ex.requestURI.path.endsWith('falla.pdf') ? 500 : 204, -1)
            ex.close()
        }
        servidor.start()
        try {
            def nube = new NubePrivadaCliente("http://127.0.0.1:${servidor.address.port}", new PoliticaIntegracion(1000, 2000, 0, 0))
            nube.borrarDocumento('nube-privada://expediente/1100000007/1/a.pdf')
            nube.borrarDocumento('nube-privada://expediente/1100000007/1/no-esta.pdf')
            assertEquals(['DELETE /expediente/1100000007/1/a.pdf', 'DELETE /expediente/1100000007/1/no-esta.pdf'], pedidos)
            assertThrows(ErrorIntegracion) { nube.borrarDocumento('nube-privada://expediente/1100000007/1/falla.pdf') }
            assertThrows(ErrorIntegracion) { nube.borrarDocumento('nube-privada://expediente/../1/a.pdf') }
        } finally {
            servidor.stop(0)
        }
    }
}
