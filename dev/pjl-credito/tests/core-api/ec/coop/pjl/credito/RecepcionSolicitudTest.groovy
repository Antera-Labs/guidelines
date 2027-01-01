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
        final List<String> auditados = []
        boolean conConsentimiento = true
        int activas = 0
        String consultaActivas

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM v_tarifario')) {
                return p.id == 1L ? [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]] : []
            }
            if (sql.contains('FROM tb_socio') && sql.contains('FOR UPDATE')) efectos << 'bloquear socio'
            if (sql.contains('FROM tb_socio')) return [[idSocio: 7L, cedula: CEDULA, agencia: 'Loja Centro']]
            if (sql.contains('tb_consentimiento_lopdp')) return conConsentimiento ? [[idConsentimiento: 3L]] : []
            sql.contains('FROM v_bandeja_solicitudes') ? [[idSolicitud: 15L, idSubetapa: '1.2', estado: 'EN_PROCESO']] : []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (!sql.contains('FROM tb_solicitud_credito') || sql.contains('id_producto')) return 0
            assert efectos.any { it == 'bloquear socio' }: 'se cuenta con el socio bloqueado'
            consultaActivas = sql
            activas
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { efectos << sql; 1 }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { auditados << "${accion} ${entidad} ${id} ${detalle}".toString() }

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
    void unSocioTieneUnMaximoDeSolicitudesActivas() {
        bd.activas = servicio.maxActivas - 1
        assertEquals(201, enviar(completa())[0])
        ['EN_PROCESO', 'BLOQUEADA', 'EN_COMITE', 'APROBADA', 'ACREDITANDO', 'SUSPENDIDA'].each { assertTrue(bd.consultaActivas.contains("'${it}'"), it) }
        bd.efectos.clear()
        bd.activas = servicio.maxActivas
        def (int estado, Map cuerpo) = enviar(completa())
        assertEquals([409, 'MAXIMO_SOLICITUDES'], [estado, cuerpo.codigo])
        assertTrue(!bd.efectos.contains('INSERT tb_solicitud_credito'))
    }

    /** La bitácora dice qué campos de la ficha cambiaron, no con qué valores. */
    @Test
    void losCamposCambiadosDeLaFichaQuedanAnotadosPorSuNombre() {
        assertEquals(201, enviar(completa() + [idSocio: 7, socio: [telefono: '0991234567', canton: 'Catamayo']])[0])
        assertEquals(['ACTUALIZAR_FICHA SOCIO 7 Campos: canton, telefono, actividadEconomica'],
                bd.auditados.findAll { it.startsWith('ACTUALIZAR_FICHA') }.collect { String fila ->
                    assertTrue(!fila.contains('0991234567') && !fila.contains('Catamayo'), fila)
                    fila
                })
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
        rechaza([socio: [cargasFamiliares: null]], 'cargas familiares')
    }

    @Test
    void unaFechaDeNacimientoMalEscritaResponde422() {
        rechaza([socio: [fechaNacimiento: '31/12/1990']], 'fecha de nacimiento')
        rechaza([conyuge: [nombres: 'Ana', apellidos: 'Vega', fechaNacimiento: '1990-13-01']], 'fecha de nacimiento')
    }

    /** Oracle solo admite los valores de sus CHECK: sin esta validación la respuesta era un 503. */
    @Test
    void losValoresFueraDeCatalogoResponden422() {
        rechaza([actividades: [[condicion: 'ASTRONAUTA']]], 'condición laboral')
        rechaza([actividades: [[condicion: 'OTROS'], [condicion: 'OTROS', sector: 'MINERIA']]], 'sector')
        rechaza([referencias: [[nombre: 'Luis Vega', tipo: 'VECINO']]], 'tipo de referencia')
        rechaza([bienes: [[tipo: 'YATE', descripcion: 'Velero', valorComercial: 9000]]], 'tipo de bien')
        rechaza([socio: [estadoCivil: 'SEPARADO', sexo: 'X']], 'estado civil', 'sexo')
        rechaza([tipoPago: 'SEMANAL'], 'tipo de pago')
    }

    @Test
    void losMontosQueNoSonNumerosResponden422YSeInformanJuntos() {
        rechaza([bienes: [[tipo: 'CASA', descripcion: 'Casa en Loja', valorComercial: 'mucho']], situacion: [sueldo: 'mil', bienesInmuebles: 'uno']],
                'valor comercial de los bienes', 'sueldo', 'bienes inmuebles')
        rechaza([bienes: [[tipo: 'CASA', descripcion: 'Casa en Loja', valorComercial: -1]]], 'valor comercial')
        rechaza([situacion: [sueldo: 10_000_000_000G]], 'sueldo')
        rechaza([actividades: [[condicion: 'OTROS', tiempoTrabajoMeses: 'dos años']]], 'tiempo de trabajo')
        rechaza([croquis: [casaLat: 'Loja']], 'latitud')
    }

    @Test
    void losTextosQueNoCabenResponden422ConSuMaximo() {
        rechaza([socio: [telefono: '0' * 20]], 'teléfono del socio (máximo 15 caracteres)')
        rechaza([actividades: [[condicion: 'OTROS', empresa: 'x' * 121]], conyuge: [nombres: 'Ana', apellidos: 'Vega', celular: '9' * 16]],
                'empresa de la actividad económica (máximo 120 caracteres)', 'celular del cónyuge (máximo 15 caracteres)')
        rechaza([referencias: [[tipo: 'PERSONAL', nombre: 'Luis Vega', telefono: '0' * 16]],
                 bienes: [[tipo: 'CASA', descripcion: 'x' * 251, valorComercial: 9000]]], 'teléfono de la referencia', 'descripción del bien')
        rechaza([autorizacion: [acepta: true, correo: 'a' * 121]], 'correo de la autorización')
        // Justo en el límite, con tildes y espacios que se recortan al guardar, sí entra
        assertEquals(201, enviar(completa() + [socio: [telefono: " ${'0' * 15} ".toString(), canton: 'ñ' * 40]])[0])
    }

    @Test
    void loQueEnvianLaWebYLaAppSigueEntrando() {
        // La web manda vacíos, booleanos y filas sin llenar; lo que no se guarda no se valida
        def (int estado, Map cuerpo) = enviar(completa() + [
            tipoPago: 'FIJO', calidad: 'DEUDOR', croquis: [casaLat: -3.99313, casaLng: -79.20422],
            socio: [sexo: '', estadoCivil: 'UNION_LIBRE', cargasFamiliares: 0, separacionBienes: 'N', instruccion: '', tiempoResidenciaMeses: null],
            actividades: [[condicion: 'COMERCIANTE', sector: '', tipoContratacion: '', afiliacion: 'NINGUNO', tiempoTrabajoMeses: '48', localPropio: false, ventasAnuales: null]],
            conyuge: [nombres: '', tiempoTrabajoMeses: 'x'],
            referencias: [[tipo: 'CUENTA_BANCARIA', nombre: 'Banco', tipoCuenta: 'AHORROS'], [tipo: 'OTRA', nombre: '']],
            bienes: [[tipo: 'CASA', descripcion: 'Casa', valorComercial: '45000.50', hipotecado: true], [tipo: 'YATE', descripcion: '', valorComercial: 'x']],
            situacion: [sueldo: '1200.50', efectivo: '', bancos: null]])
        assertEquals([201, 15], [estado, cuerpo.idSolicitud], cuerpo.detail as String)
    }

    /** Las listas de VALORES son las de los CHECK de la tabla: si el esquema cambia, esta prueba lo avisa. */
    @Test
    void losValoresAdmitidosCoincidenConElEsquema() {
        String sql = new File('../database/01_esquema.sql').getText('UTF-8')
        [solicitud: ['tb_solicitud_credito', [tipoPago: 'tipo_pago', calidad: 'calidad']], socio: ['tb_socio', SolicitudServicio.SOCIO_EDITABLE],
         actividad: ['tb_actividad_economica', SolicitudServicio.ACTIVIDAD], referencia: ['tb_referencia', SolicitudServicio.REFERENCIA],
         bien     : ['tb_bien', SolicitudServicio.BIEN], conyuge: ['tb_conyuge', SolicitudServicio.CONYUGE],
         situacion: ['tb_situacion_financiera', SolicitudServicio.SITUACION],
         croquis  : ['tb_solicitud_credito', [casaLat: 'croquis_casa_lat', casaLng: 'croquis_casa_lng', negocioLat: 'croquis_negocio_lat', negocioLng: 'croquis_negocio_lng']],
        ].each { String seccion, List origen ->
            String tabla = (sql =~ /(?s)CREATE TABLE ${origen[0]} \((.*?)\n\);/)[0][1]
            Map esperado = [:], largos = [:]
            (origen[1] as Map<String, String>).each { campo, columna ->
                def catalogo = tabla =~ /(?m)^ +${columna} .*CHECK \(${columna} IN \(([^)]*)\)/
                def largo = tabla =~ /(?m)^ +${columna} +VARCHAR2\((\d+)/
                def cifras = tabla =~ /(?m)^ +${columna} +NUMBER\((\d+)(?:,(\d+))?\)/
                if (catalogo) esperado[campo] = catalogo[0][1].replace("'", '').split(',').toList()
                else if (largo) largos[campo] = largo[0][1] as int
                else if (cifras) esperado[campo] = (cifras[0][1] as int) - ((cifras[0][2] ?: 0) as int)
            }
            assertEquals(esperado, SolicitudServicio.VALORES[seccion].collectEntries { campo, regla -> [campo, regla[1]] }, seccion)
            assertEquals(largos, SolicitudServicio.LARGOS.subMap(largos.keySet()).collectEntries { campo, regla -> [campo, regla[1]] }, seccion)
            if (largos) assertTrue((SolicitudServicio.TEXTOS[seccion][1] as Set).containsAll(largos.keySet()), seccion)
        }
    }
}
