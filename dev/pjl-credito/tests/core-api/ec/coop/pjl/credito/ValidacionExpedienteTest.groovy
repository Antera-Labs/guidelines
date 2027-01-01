package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.ErrorDevolucionExpediente
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.FormalizacionController
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.annotation.Transactional

import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * AL-54 (CU-5.1): verifica que una inconsistencia al validar expediente devuelve 409 (EXPEDIENTE_DEVUELTO),
 * persiste el historial de devolución al asesor y su auditoría sin revertir la transacción ni modificar el core,
 * mantiene la formalización bloqueada, deja el expediente visible al asesor con `devolucionExpediente`, y tras
 * subsanar la inconsistencia responde 200 y habilita la formalización.
 */
class ValidacionExpedienteTest {

    @AfterEach
    void limpiarContexto() { SecurityContextHolder.clearContext() }

    private static void autenticar(String usuario, String rol, Long idUsuario) {
        Jwt jwt = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject(usuario)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol)
                .claim('nombre', usuario)
                .claim('idUsuario', idUsuario)
                .claim('agencia', 'Loja Centro')
                .build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt, [new SimpleGrantedAuthority("ROLE_${rol}")])
    }

    static class BdExpediente extends Bd {
        boolean declaraLicitud = false
        final List<Map<String, Object>> historial = []
        final List<Map<String, Object>> auditoria = []
        final List<String> actualizaciones = []
        long seqHistorial = 0L

        BdExpediente() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud = :id') && sql.contains('declara_licitud')) {
                return [[esPep: false, declaraLicitud: declaraLicitud]]
            }
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 9L, idSocio: 7L, agencia: 'Loja Centro', idProducto: 1L, idEtapa: 5, idSubetapa: '5.1',
                         estado: 'APROBADA', dictamen: 'APROBADO', tipoOperacion: 'NUEVA', idCreditoOrigen: null]]
            }
            if (sql.contains('FROM tb_socio WHERE id_socio = :id FOR UPDATE')) {
                return [[idSocio: 7L]]
            }
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: '1145525752', estado: 'ACTIVO', nombres: 'María', apellidoPaterno: 'López']]
            }
            if (sql.contains('FROM tb_condicion_credito')) {
                return [[idSolicitud: 9L, montoAprobado: 5000.0G, plazoMeses: 12, tasaNominal: 15.2G,
                         cuotaMensual: 451.7G, aceptadaSocio: true, contratoFirmado: false, version: 1]]
            }
            if (sql.contains('FROM tb_documento')) return ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { [tipo: it, estado: 'VALIDADO'] }
            if (sql.contains('FROM tb_decision')) {
                return [[instancia: 'MATRIZ_AUTOMATICA', veredictoMaestro: 'APROBADO', montoAprobado: 5000.0G, plazo: 12]]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO']]
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[idSolicitud: 9L, totalIngresos: 1500.0G]]
            }
            if (sql.contains('FROM tb_historial_solicitud')) {
                long maxVal = (historial.findAll { it.evento == 'Expediente validado' }.collect { it.idHistorial as Long }.max() ?: 0L)
                long maxDev = (historial.findAll { it.evento == 'Expediente devuelto al asesor' }.collect { it.idHistorial as Long }.max() ?: 0L)
                return [[n: maxVal > maxDev ? 1 : 0]]
            }
            if (sql.contains('FROM v_linea_tiempo')) {
                return historial.collect { new LinkedHashMap<>(it) }
            }
            if (sql.contains('FROM v_expediente_solicitud')) {
                return [[idSolicitud: 9L, idSocio: 7L, agencia: 'Loja Centro', estado: 'APROBADA', idEtapa: 5, idSubetapa: '5.1',
                         montoAprobado: null, versionOferta: 1]]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            actualizaciones << sql
            1
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String evento, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            historial << [
                idHistorial : ++seqHistorial,
                idSolicitud : idSolicitud,
                idSubetapa  : sub,
                evento      : evento,
                detalle     : detalle,
                actor       : actor,
                visibleSocio: visibleSocio,
                fecha       : '2026-12-30T12:00:00',
            ]
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {
            auditoria << [usuario: usuario, accion: accion, entidad: entidad, idEntidad: idEntidad, detalle: detalle]
        }
    }

    @Test
    void inconsistenciaDevuelve409PersisteHistorialDevolucionYTrasSubsanarResponde200() {
        BdExpediente bd = new BdExpediente()
        String estadoCore = 'INACTIVO'
        int lecturasCore = 0
        CoreBancarioCliente core = new CoreBancarioCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override
            Map socio(String cedula) {
                lecturasCore++
                [estado: estadoCore, cuentas: []]
            }
        }
        SolicitudRepositorio repo = new SolicitudRepositorio(bd)
        SocioRepositorio socios = new SocioRepositorio(bd)
        SolicitudServicio servicio = new SolicitudServicio(bd, repo, socios, null, null, core, null, null, null, null, null)
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new FormalizacionController(servicio),
                new SolicitudController(servicio, repo))
                .setControllerAdvice(new ManejoErrores()).build()

        // Confirmar que @Transactional conserva el historial de devolución (noRollbackFor = ErrorDevolucionExpediente)
        Transactional txVal = SolicitudServicio.getMethod('validarExpediente', Long).getAnnotation(Transactional)
        Transactional txForm = SolicitudServicio.getMethod('formalizar', Long, Map).getAnnotation(Transactional)
        assertTrue(txVal.noRollbackFor().contains(ErrorDevolucionExpediente))
        assertTrue(txForm.noRollbackFor().contains(ErrorDevolucionExpediente))

        // 1. Caso inconsistente (socio inactivo en core + sin declaración de licitud) → 409 + historial + auditoría
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        def rValErr = mvc.perform(post('/api/v1/formalizaciones/validar')
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonOutput.toJson([idSolicitud: 9]))).andReturn().response
        Map bodyErr = new JsonSlurper().parseText(rValErr.getContentAsString(StandardCharsets.UTF_8)) as Map

        assertEquals(409, rValErr.status)
        assertEquals('EXPEDIENTE_DEVUELTO', bodyErr.codigo)
        assertTrue((bodyErr.detail as String).contains('inactivo en el core'))
        assertTrue((bodyErr.detail as String).contains('licitud de fondos'))
        assertEquals(1, bd.historial.count { it.evento == 'Expediente devuelto al asesor' && it.idSubetapa == '5.1' })
        assertEquals(1, bd.auditoria.count { it.accion == 'DEVOLVER_EXPEDIENTE' && it.idEntidad == 9L })
        assertTrue(bd.actualizaciones.every { it.startsWith('UPDATE tb_socio SET estado = ') }, 'No debe registrar formalización ni mutar la solicitud ante inconsistencia')

        // 2. Formalización permanece bloqueada mientras siga inconsistente → 409
        def rFormErr = mvc.perform(post('/api/v1/formalizaciones')
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonOutput.toJson([idSolicitud: 9, version: 1, contratoFirmado: true, pagareFirmado: true,
                                            firmasValidadas: true, garantiasConstituidas: true, tipoOperacion: 'NUEVA'])))
                .andReturn().response
        assertEquals(409, rFormErr.status)
        assertEquals('EXPEDIENTE_DEVUELTO', (new JsonSlurper().parseText(rFormErr.getContentAsString(StandardCharsets.UTF_8)) as Map).codigo)
        assertTrue(bd.actualizaciones.every { it.startsWith('UPDATE tb_socio SET estado = ') })

        // 3. El asesor consulta el expediente y recibe el contrato `devolucionExpediente` + línea de tiempo
        autenticar('asesor.uno', 'ASESOR', 11L)
        def rAsesor = mvc.perform(get('/api/v1/solicitudes/9')).andReturn().response
        Map expAsesor = new JsonSlurper().parseText(rAsesor.getContentAsString(StandardCharsets.UTF_8)) as Map
        assertEquals(200, rAsesor.status)
        assertNotNull(expAsesor.devolucionExpediente)
        assertEquals(true, expAsesor.devolucionExpediente.devuelto)
        assertEquals('DEVUELTO_ASESOR', expAsesor.devolucionExpediente.siguiente)
        assertTrue((expAsesor.devolucionExpediente.motivo as String).contains('inactivo en el core'))

        // 4. Subsanada la ficha y la declaración: CU-5.1 responde 200, registra 'Expediente validado' y limpia devolucionExpediente
        estadoCore = 'ACTIVO'
        bd.declaraLicitud = true
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        def rValOk = mvc.perform(post('/api/v1/formalizaciones/validar')
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonOutput.toJson([idSolicitud: 9]))).andReturn().response
        Map expOk = new JsonSlurper().parseText(rValOk.getContentAsString(StandardCharsets.UTF_8)) as Map

        assertEquals(200, rValOk.status)
        assertNull(expOk.devolucionExpediente)
        assertEquals(1, bd.historial.count { it.evento == 'Expediente validado' && it.idSubetapa == '5.1' })
        assertEquals(1, bd.auditoria.count { it.accion == 'VALIDAR_EXPEDIENTE' })
        assertTrue(lecturasCore >= 3)
    }
}
