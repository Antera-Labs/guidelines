package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.FormalizacionController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets

/**
 * CU-5.2, POST /formalizaciones (US-15): Operaciones confirma que comparó las firmas con la cédula. Sin esa
 * confirmación no se registra ninguna firma; con ella queda en la auditoría quién la hizo. Solo Oracle está simulado.
 */
class FirmasCedulaTest {

    static class BdFalsa extends Bd {
        final List<String> efectos = []
        final List<Map> auditoria = []

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_condicion_credito')) return [[montoAprobado: 5000.0G, aceptadaSocio: true]]
            if (sql.contains("evento = 'Expediente validado'")) return [[n: 1]]
            if (sql.contains('FROM tb_documento')) return ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { [tipo: it, estado: 'VALIDADO'] }
            sql.contains('solicitud') ? [[idSolicitud: 9L, idSocio: 7L, estado: 'APROBADA']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { efectos << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') auditoria << fila
            1L
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            efectos << "${procedimiento} ${entrada[1]} ${entrada[3]}".toString()
            [:]
        }
    }

    final BdFalsa bd = new BdFalsa()
    final SolicitudServicio servicio = new SolicitudServicio(bd, new SolicitudRepositorio(bd), null, null,
            null, null, null, null, null, null, null)
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FormalizacionController(servicio))
            .setControllerAdvice(new ManejoErrores()).build()

    private List enviar(Map cambios) {
        Map cuerpo = [idSolicitud: 9, version: 1, contratoFirmado: true, pagareFirmado: true, garantiasConstituidas: true, tipoOperacion: 'NUEVA'] + cambios
        def r = mvc.perform(post('/api/v1/formalizaciones').contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(cuerpo))).andReturn().response
        [r.status, new JsonSlurper().parseText(r.getContentAsString(StandardCharsets.UTF_8) ?: '{}')]
    }

    @Test
    void sinConfirmarLasFirmasResponde422YNoRegistraNada() {
        [[:], [firmasValidadas: false], [firmasValidadas: null], [firmasValidadas: 'false'], [pagareFirmado: false]].each { Map cambios ->
            def (int estado, Map cuerpo) = enviar(cambios)
            assertEquals([422, 'REGLA_DE_NEGOCIO'], [estado, cuerpo.codigo], "${cambios}")
            assertTrue((cuerpo.detail as String).contains('con la cédula'), "${cuerpo.detail}")
        }
        assertEquals([[], []], [bd.efectos, bd.auditoria])
    }

    @Test
    void laConfirmacionQuedaEnLaAuditoriaConSuUsuario() {
        assertEquals(200, enviar(firmasValidadas: true)[0])
        Map firmas = bd.auditoria.find { it.accion == 'VALIDACION_FIRMAS' }
        assertEquals(['sistema', 'SOLICITUD', '9'], [firmas?.usuario, firmas?.entidad, firmas?.id_entidad])
        assertEquals('NUEVA', bd.auditoria.find { it.accion == 'FORMALIZACION' }?.detalle)
        assertTrue(bd.efectos.any { it.contains('5.2') && it.contains('firmas validadas con la cédula') }, bd.efectos.toString())
    }

    @Test
    void guardarSinFirmasNoPideLaConfirmacionNiLaDaPorHecha() {
        assertEquals(200, enviar(contratoFirmado: false, pagareFirmado: false)[0])
        assertEquals(['FORMALIZACION'], bd.auditoria*.accion)
        assertTrue(!bd.efectos.any { it.contains('firmas validadas') })
    }
}
