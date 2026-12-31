package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.CarteraController
import ec.coop.pjl.credito.frontera.DecisionController
import ec.coop.pjl.credito.frontera.FormalizacionController
import ec.coop.pjl.credito.frontera.PanelController
import ec.coop.pjl.credito.frontera.PedidoTitularController
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * El personal con alcance (agencia para ASESOR y JEFE_AGENCIA, casos asignados para COBRANZA) recibe la misma respuesta por
 * un registro fuera de su alcance que por uno que no existe, en todas las rutas; las listas y los totales se filtran igual.
 */
class AlcancePersonalTest {

    static final String CEDULA = '1145525752'
    static final Long GESTOR = 20L, OTRO_GESTOR = 21L
    static final long EXISTE = 1L, NO_EXISTE = 999L

    /** Un socio de Catamayo con una solicitud, un documento, un crédito, una alerta y una gestión del otro gestor. */
    static class BdDeOtraAgencia extends Bd {
        final List<String> escrituras = []
        final List<List> lecturas = []
        String estado = 'EN_PROCESO'
        Long gestorAsignado = OTRO_GESTOR

        BdDeOtraAgencia() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            lecturas << [sql, p]
            boolean hay = (p.id ?: p.c ?: p.d) as Object != null && ((p.id ?: p.c ?: p.d).toString() in ['1', CEDULA])
            if (sql.contains('FROM tb_gestion_cobranza') && p.containsKey('u')) {
                return hay && p.u == gestorAsignado ? [[ok: 1]] : []
            }
            if (!hay) return []
            if (sql.contains('FROM tb_gestion_cobranza')) return [[idGestion: 1L, idCredito: 1L, idUsuario: gestorAsignado, estado: 'ASIGNADA', fase: 'TEMPRANA']]
            if (sql.contains('FROM tb_alerta_cartera WHERE')) return [[idAlerta: 1L, idCredito: 1L, atendida: 'N']]
            if (sql.contains('FROM v_cartera')) return [[idCredito: 1L, idSocio: 7L, agencia: 'Catamayo', estado: 'VENCIDO', diasMora: 40]]
            if (sql.contains('FROM tb_socio')) return [[idSocio: 7L, cedula: CEDULA, agencia: 'Catamayo', nombres: 'María', correo: 'maria@pjl-credito.test']]
            if (sql.contains('FROM tb_documento')) return [[idDocumento: 1L, nombreArchivo: 'cedula.pdf', tipoMime: 'application/pdf', uriExpediente: 'nube/1']]
            if (sql =~ /FROM (tb_solicitud_credito|v_bandeja_solicitudes|v_expediente_solicitud)/) {
                return [[idSolicitud: 1L, idSocio: 7L, agencia: 'Catamayo', estado: estado, idSubetapa: '1.2', montoSolicitado: 1000.0G, plazoMeses: 12]]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { escrituras << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { escrituras << tabla; 1L }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { escrituras << procedimiento; [(0): 1L] }
    }

    final BdDeOtraAgencia bd = new BdDeOtraAgencia()
    final SolicitudRepositorio solicitudes = new SolicitudRepositorio(bd)
    final CarteraRepositorio creditos = new CarteraRepositorio(bd)
    final CatalogoRepositorio catalogo = new CatalogoRepositorio(bd)
    final SocioRepositorio socios = new SocioRepositorio(bd)
    int consultasAlCore = 0
    final CoreBancarioCliente core = new CoreBancarioCliente('http://core.test', new PoliticaIntegracion(100, 100, 0, 0)) {
        @Override
        Map socio(String cedula) { consultasAlCore++; [numeroSocio: '1', nombres: 'MARIA', apellidos: 'JIMENEZ', agencia: 'Catamayo', cuentas: [[saldo: 10]]] }
    }
    final SolicitudServicio servicio = new SolicitudServicio(bd, solicitudes, socios, catalogo, null, core, null, null, null, null, null)
    final CarteraServicio cartera = new CarteraServicio(bd, creditos, catalogo, socios, core)
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SolicitudController(servicio, solicitudes), new DecisionController(servicio),
            new FormalizacionController(servicio), new CarteraController(cartera, creditos), new PanelController(catalogo, creditos, solicitudes, core, socios),
            new PedidoTitularController(null, new ConsentimientoServicio(bd, socios)))
            .setControllerAdvice(new ManejoErrores()).build()

    /** Cuerpo que supera las comprobaciones previas de cada ruta, para que decida el alcance. */
    static final Map<String, Map> CUERPOS = [
        'patch /solicitudes/{id}'                 : [estado: 'DESISTIDA'],
        'post /solicitudes/{id}/kyc'              : [codigoDactilar: 'V1234E5678'],
        'post /solicitudes/{id}/kyc/desbloqueo'   : [motivo: 'Cédula revisada en ventanilla'],
        'put /solicitudes/{id}/fecha-nacimiento'  : [motivo: 'Cédula revisada en ventanilla'],
        'put /cobranzas/{id}'                     : [accion: 'LLAMADA', resultado: 'CONTACTADO'],
        'put /desembolsos/{id}/legalizacion'      : [:],
        'post /alertas/{id}/atencion'             : [:],
        'post /socios/{id}/consentimiento/revocacion': [respaldo: 'FORM-001'],
    ]
    /** Rutas con otra prueba propia de alcance, porque su servicio es otro. */
    static final List<String> EN_OTRA_PRUEBA = ['post /cartera/{id}/recaudos', 'post /socios/{id}/contacto', 'post /socios/{id}/contacto/confirmacion']
    /** Sin datos de un socio: un reporte agregado por fecha. */
    static final List<String> SIN_SOCIO = ['get /reportes/diarios/{fecha}']

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    static void entrar(String rol, String agencia, Long idUsuario) {
        def jwt = Jwt.withTokenValue('t').header('alg', 'RS256').subject("${rol}.uno".toString().toLowerCase()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300)).claim('rol', rol).claim('nombre', rol).claim('idUsuario', idUsuario)
        if (agencia != null) jwt.claim('agencia', agencia)
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt.build())
    }

    private List pedir(String operacion, long id) {
        def (verbo, ruta) = operacion.split(' ', 2).toList()
        String url = '/api/v1' + ruta.replace('{id}', id.toString()).replace('{idDocumento}', '1')
                .replace('{cedula}', id == EXISTE ? CEDULA : '1104680135')
        def peticion = ruta.endsWith('/documentos') ? multipart(url).file(new MockMultipartFile('archivo', 'c.pdf', 'application/pdf', new byte[1])).param('tipo', 'CEDULA') :
                request(HttpMethod.valueOf(verbo.toUpperCase()), url).contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(CUERPOS[operacion] ?: [:]))
        def r = mvc.perform(peticion).andReturn().response
        String texto = r.getContentAsString(StandardCharsets.UTF_8)
        Object cuerpo = texto ? new JsonSlurper().parseText(texto) : [:]
        [r.status, cuerpo instanceof Map ? cuerpo.codigo : null, cuerpo instanceof Map ? cuerpo.detail : null]
    }

    private static List<String> rutasCon(String rol) {
        AccesoLecturasTest.rolesDelCodigo().findAll { ruta, roles -> ruta.contains('{') && roles && rol in roles && !(ruta in EN_OTRA_PRUEBA + SIN_SOCIO) &&
                !ruta.contains('/auth/') }.keySet().toSorted()
    }

    /** Recorre las rutas declaradas en el código: una nueva con un id queda cubierta sin tocar esta prueba. */
    @Test
    void loAjenoRespondeIgualQueLoInexistenteEnTodasLasRutas() {
        [ASESOR: 30L, JEFE_AGENCIA: 31L, COBRANZA: GESTOR].each { rol, id ->
            entrar(rol, 'Loja Centro', id)
            List<String> rutas = rutasCon(rol)
            assertTrue(rutas.size() >= 3, "${rol}: ${rutas}")
            rutas.each { String ruta ->
                bd.estado = ruta.contains('legalizacion') ? 'DESEMBOLSADA' : 'EN_PROCESO'
                bd.escrituras.clear()
                consultasAlCore = 0
                List ajeno = pedir(ruta, EXISTE)
                assertEquals([404, 'NO_ENCONTRADO'], ajeno.take(2), "${rol} ${ruta}: ${ajeno}")
                assertEquals([], bd.escrituras, "${rol} ${ruta} no deja efectos")
                assertEquals(0, consultasAlCore, "${rol} ${ruta} no consulta el core")
                // El socio inexistente aquí se conoce por el core, así que su agencia sale de allí
                assertEquals(pedir(ruta, NO_EXISTE), ajeno, "${rol} ${ruta}")
            }
        }
    }

    @Test
    void loPropioSeLeeComoSiempre() {
        entrar('ASESOR', 'Catamayo', 30L)
        assertEquals(200, pedir('get /core/socios/{cedula}', EXISTE)[0])
        assertEquals('Catamayo', solicitudes.cabecera(1L).agencia)
        assertEquals(1L, solicitudes.bloquear(1L).idSolicitud)
        entrar('JEFE_AGENCIA', 'Catamayo', 31L)
        assertEquals(1L, creditos.credito(1L).idCredito)
        entrar('COBRANZA', 'Loja Centro', OTRO_GESTOR)
        assertEquals(1L, creditos.credito(1L).idCredito, 'cobranza se rige por el caso asignado, no por la agencia')
        ['ANALISTA', 'RIESGO', 'COMITE', 'OPERACIONES', 'CARTERA', 'CUMPLIMIENTO', 'ADMIN'].each {
            entrar(it, 'Loja Centro', 32L)
            assertEquals(1L, solicitudes.cabecera(1L).idSolicitud, it)
            assertEquals(1L, creditos.credito(1L).idCredito, it)
        }
        SecurityContextHolder.clearContext()
        assertEquals(1L, solicitudes.bloquear(1L).idSolicitud, 'los procesos programados no tienen agencia')
    }

    @Test
    void sinAgenciaEnLaSesionNoSeVeNada() {
        ['ASESOR', 'JEFE_AGENCIA'].each { rol ->
            [null, ''].each { agencia ->
                entrar(rol, agencia, 30L)
                assertEquals(404, pedir('get /solicitudes/{id}', EXISTE)[0])
            }
        }
        entrar('COBRANZA', 'Catamayo', null)
        assertEquals(404, pedir('get /cartera/{id}', EXISTE)[0])
    }

    /** Listas, panel, alertas, visitas y provisiones: la condición va en el SQL y el valor, con bind. */
    @Test
    void lasListasYLosTotalesSeFiltranPorAlcance() {
        Map<String, Closure> consultas = [
            bandeja    : { solicitudes.bandeja([:]) }, cartera: { creditos.cartera([:]) }, alertas: { creditos.alertas() },
            indicadores: { catalogo.indicadores() }, etapas: { catalogo.kpiEtapas() }, provisiones: { catalogo.provisiones('2026-12') },
        ]
        consultas.each { nombre, consulta ->
            entrar('JEFE_AGENCIA', 'Loja Centro', 31L)
            bd.lecturas.clear()
            consulta()
            def (String sql, Map p) = bd.lecturas.last()
            assertTrue(sql.contains(':alcanceAgencia') && p.alcanceAgencia == 'Loja Centro' && !sql.contains('Loja Centro'), "${nombre}: ${sql} ${p}")
            entrar('COBRANZA', 'Loja Centro', GESTOR)
            bd.lecturas.clear()
            consulta()
            (sql, p) = bd.lecturas.last()
            assertTrue(sql.contains(':alcanceGestor') && p.alcanceGestor == GESTOR && sql.contains("estado = 'ASIGNADA'"), "${nombre}: ${sql} ${p}")
            assertNull(p.alcanceAgencia, nombre)
            entrar('ADMIN', 'Loja Centro', 1L)
            bd.lecturas.clear()
            consulta()
            (sql, p) = bd.lecturas.last()
            assertFalse(sql.contains(':alcance'), "${nombre}: ${sql}")
        }
    }

    @Test
    void elAsesorNoRegistraSolicitudesDeSociosDeOtraAgencia() {
        entrar('ASESOR', 'Loja Centro', 30L)
        def catalogoFalso = new CatalogoRepositorio(bd) {
            @Override
            Map producto(Long id) { [idProducto: id, nombre: 'Consumo', segmento: 'CONSUMO', montoMinimo: 100.0G, montoMaximo: 9000.0G, plazoMaximoMeses: 60] }
        }
        def s = new SolicitudServicio(bd, solicitudes, socios, catalogoFalso, null, core, null, null, null, null, null)
        def e = org.junit.jupiter.api.Assertions.assertThrows(ec.coop.pjl.credito.comun.ErrorNegocio) {
            s.crear([cedula: CEDULA, idProducto: 1, monto: 500, plazoMeses: 12, destino: 'Estudios'], 'AGENCIA')
        }
        assertEquals([404, 'El socio no existe.'], [e.estado.value(), e.message])
        assertEquals([], bd.escrituras)
    }
}
