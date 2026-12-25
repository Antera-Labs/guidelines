package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.SolicitudController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets

/**
 * CU-1.1, POST /solicitudes (US-06): 201 con la solicitud, 403 sin autorización LOPDP y 422 que dice qué dato falta
 * o no es válido. Pasa por el controlador y ManejoErrores reales; solo Oracle está simulado.
 */
class RecepcionSolicitudTest {

    static final String CEDULA = '1145525752'

    static class BdFalsa extends Bd {
        final List<String> efectos = []
        boolean conConsentimiento = true

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM v_tarifario')) {
                return p.id == 1L ? [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]] : []
            }
            if (sql.contains('FROM tb_socio')) return [[idSocio: 7L, cedula: CEDULA, agencia: 'Loja Centro']]
            if (sql.contains('tb_consentimiento_lopdp')) return conConsentimiento ? [[idConsentimiento: 3L]] : []
            sql.contains('FROM v_bandeja_solicitudes') ? [[idSolicitud: 15L, idSubetapa: '1.2', estado: 'EN_PROCESO']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { efectos << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { efectos << "INSERT ${tabla}".toString(); 15L }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { efectos << procedimiento; [:] }
    }

    final BdFalsa bd = new BdFalsa()
    final SocioRepositorio socios = new SocioRepositorio(bd)
    final SolicitudServicio servicio = new SolicitudServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
            null, null, null, null, new ConsentimientoServicio(bd, socios), null, null)
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SolicitudController(servicio, new SolicitudRepositorio(bd)))
            .setControllerAdvice(new ManejoErrores()).build()

    private static Map completa() {
        [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo',
         actividades: [[condicion: 'EMPLEADO_PUBLICO']], situacion: [sueldo: 1200]]
    }

    private List enviar(Map formulario) {
        def r = mvc.perform(post('/api/v1/solicitudes').contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(formulario))).andReturn().response
        [r.status, new JsonSlurper().parseText(r.getContentAsString(StandardCharsets.UTF_8))]
    }

    /** 422 con un mensaje que nombra el dato, sin haber tocado Oracle. */
    private void rechaza(Map cambios, String... esperado) {
        def (int estado, Map cuerpo) = enviar(completa() + cambios)
        assertEquals([422, 'REGLA_DE_NEGOCIO'], [estado, cuerpo.codigo], "${cambios}: ${cuerpo.detail}")
        esperado.each { assertTrue((cuerpo.detail as String).contains(it), "«${cuerpo.detail}» no menciona «${it}»") }
        assertEquals([], bd.efectos)
    }

    @Test
    void completaResponde201ConSuId() {
        def (int estado, Map cuerpo) = enviar(completa())
        assertEquals([201, 15], [estado, cuerpo.idSolicitud])
        assertTrue(bd.efectos.contains('INSERT tb_solicitud_credito'))
    }

    @Test
    void sinAutorizacionResponde403YNoSeRegistra() {
        bd.conConsentimiento = false
        def (int estado, Map cuerpo) = enviar(completa())
        assertEquals([403, 'SIN_CONSENTIMIENTO_LOPDP'], [estado, cuerpo.codigo])
        assertTrue(!bd.efectos.contains('INSERT tb_solicitud_credito'))
    }

    @Test
    void cadaObligatorioQueFaltaResponde422ConSuNombre() {
        [cedula: 'cédula', idProducto: 'producto', monto: 'monto', plazoMeses: 'plazo', destino: 'destino'].each { campo, nombre ->
            rechaza([(campo): null], nombre)
            rechaza([(campo): '  '], nombre)
        }
    }

    @Test
    void variosObligatoriosQueFaltanSeInformanJuntos() {
        rechaza([idProducto: null, monto: null, plazoMeses: null], 'producto', 'monto', 'plazo')
    }

    @Test
    void cedulaMontoOPlazoNoValidosResponden422() {
        rechaza([cedula: '1145525753'], 'cédula')
        rechaza([idProducto: 'abc'], 'producto')
        rechaza([monto: 'abc'], 'monto')
        rechaza([plazoMeses: 'abc'], 'plazo')
        rechaza([plazoMeses: 12.5], 'plazo')
        rechaza([monto: 100], 'monto')
        rechaza([plazoMeses: 61], 'plazo')
    }

    /** Oracle no los admite vacíos: sin esta validación la respuesta era un 503. */
    @Test
    void losObligatoriosDeCadaSeccionResponden422() {
        rechaza([actividades: [[empresa: 'Ferretería']]], 'condición laboral')
        rechaza([conyuge: [nombres: 'Ana']], 'apellidos del cónyuge')
        rechaza([referencias: [[nombre: 'Luis Vega']]], 'tipo de referencia')
        rechaza([bienes: [[tipo: 'CASA', descripcion: 'Casa en Loja', valorComercial: null]]], 'valor comercial')
    }

    @Test
    void unaFechaDeNacimientoMalEscritaResponde422() {
        rechaza([socio: [fechaNacimiento: '31/12/1990']], 'fecha de nacimiento')
        rechaza([conyuge: [nombres: 'Ana', apellidos: 'Vega', fechaNacimiento: '1990-13-01']], 'fecha de nacimiento')
    }
}
