package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.frontera.PanelController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.NubePrivadaCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.MediaType
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * AL-30 (US-04): evita autorizaciones LOPDP duplicadas por socio y versión vigente,
 * serializa por socio y registra/expone el método de verificación controlado por el servidor.
 */
class ConsentimientoLopdpTest {

    static final Map FIRMA = [acepta: true, versionTexto: '2026.2', huellaTexto: BdConsentimientos.HUELLA].asImmutable()

    @AfterEach
    void limpiarContexto() { SecurityContextHolder.clearContext() }

    private static void autenticarSocio(Long idSocio) { autenticar(idSocio, 'SOCIO') }

    private static void autenticar(Long idSocio, String rol) {
        Jwt jwt = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject('1145525752')
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol)
                .claim('nombre', 'María Fernanda')
                .claim('idUsuario', 50L)
                .claim('agencia', 'Loja Centro')
                .claim('idSocio', idSocio)
                .build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt, [new SimpleGrantedAuthority('ROLE_' + rol)])
    }

    static class BdConsentimientos extends Bd {
        final List<Map<String, Object>> filas = []
        final List<Map<String, Object>> auditorias = []
        final List<Map<String, Object>> documentos = []
        final List<Map<String, Object>> consultasExternas = []
        static final String HUELLA = 'c' * 64
        String subetapaSolicitud = '1.3'
        /** Solicitudes del socio para la suspensión: id → [estado, estadoPrevio]. */
        final Map<Long, Map> solicitudes = [:]
        final List<Map> etapas = []
        int bloqueosSocio = 0
        long secuencia = 100L

        BdConsentimientos() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_socio WHERE id_socio = :id FOR UPDATE')) {
                bloqueosSocio++
                return [[idSocio: p.id]]
            }
            if (sql.contains('FROM tb_socio s WHERE s.id_socio = :id') || sql.contains('FROM tb_socio s WHERE s.identificacion = :c')) {
                return [[idSocio: 7L, cedula: '1145525752', nombres: 'María', apellidoPaterno: 'Fernanda',
                         apellidoMaterno: 'López', celular: '0991112222', correo: 'maria@coop.ec',
                         estado: 'ACTIVO', agencia: 'Loja Centro', fechaNacimiento: LocalDate.of(1990, 5, 10),
                         estadoCivil: 'CASADO', sexo: 'F', cargasFamiliares: 1, provincia: 'LOJA']]
            }
            if (sql.contains('FROM lop_texto')) {
                return [[tipo: p.t, version: '2026.2', contenido: 'Texto de prueba', huella: HUELLA, publicado: LocalDate.now()]]
            }
            if (sql.contains('FROM tb_solicitud_credito') && sql.contains('id_socio = :s')) {
                List<String> estados = sql.contains("estado = 'SUSPENDIDA'") ? ['SUSPENDIDA'] : p.estados as List<String>
                return solicitudes.findAll { it.value.estado in estados }
                        .collect { id, s -> [idSolicitud: id, idSubetapa: '3.1', estado: s.estado] as Map<String, Object> }
            }
            if (sql.contains('FROM tb_usuario')) return [[agencia: 'Loja Centro'] as Map<String, Object>]
            if (sql.contains('FROM tb_consentimiento_lopdp')) {
                List<Map<String, Object>> res = filas.findAll { (it.idSocio as Long) == ((p.id ?: p.s) as Long) }
                if (sql.contains("revocado = 'N'")) res = res.findAll { it.revocado == 'N' && it.reemplazado != 'S' }
                if (sql.contains('vigente_hasta >=')) res = res.findAll { !(it.vigenteHasta as LocalDate).isBefore(LocalDate.now()) }
                if (sql.contains('version_texto = :v')) {
                    res = res.findAll { it.versionTexto == p.v }
                }
                return res.reverse()
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo',
                         tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 91L, idSocio: 7L, idProducto: 1L, idEtapa: 2, idSubetapa: subetapaSolicitud,
                         estado: 'EN_PROCESO', dictamen: null, idConsentimiento: filas ? filas.last().idConsentimiento : null,
                         montoSolicitado: 2000.0G, plazoMeses: 12, agencia: 'Loja Centro']]
            }
            if (sql.contains('FROM v_bandeja_solicitudes') || sql.contains('FROM v_expediente_solicitud')) {
                return [[idSolicitud: 91L, estado: 'EN_PROCESO', idSubetapa: subetapaSolicitud, agencia: 'Loja Centro']]
            }
            if (sql.contains('FROM tb_documento')) {
                return documentos.collect { new LinkedHashMap<>(it) }
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[totalIngresos: 1500.0G, sueldo: 1500.0G, totalEgresos: 400.0G, gastosFinancieros: 0.0G,
                         totalActivos: 20000.0G, totalPasivos: 0.0G, bienesInmuebles: 15000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 36, saldoAhorros: 500.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
                         creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
            }
            if (sql.contains('FROM tb_consulta_externa')) {
                return [[fuente: 'BURO_CREDITO', scoreBuro: 820, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G,
                         peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N']]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM tb_actividad_economica')) {
                return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 36]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_credito')) return 0
            if (sql.contains('FROM tb_condicion_credito')) return 0.0G
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 36
            0
        }

        @Override
        Long insertar(String tabla, Map<String, Object> vals, String columnaId = null) {
            if (tabla == 'tb_consentimiento_lopdp') {
                long id = ++secuencia
                filas << [
                    idConsentimiento   : id,
                    idSocio            : vals.id_socio,
                    tipo               : 'CENTRAL_RIESGOS_Y_DATOS',
                    canal              : vals.canal,
                    versionTexto       : vals.version_texto,
                    firmaHash          : vals.firma_hash,
                    fechaOtorgamiento  : LocalDate.now(),
                    vigenteHasta       : vals.vigente_hasta,
                    verificadoBiometria: vals.verificado_biometria,
                    metodoVerificacion : vals.metodo_verificacion,
                    revocado           : 'N',
                    fechaRevocacion    : null,
                    reemplazado        : 'N',
                    cedula             : vals.cedula,
                    huellaTexto        : vals.huella_texto,
                    firmadoEn          : vals.firmado_en,
                ]
                assert filas.count { it.idSocio == vals.id_socio && it.revocado == 'N' && it.reemplazado != 'S' } == 1 : 'uk_consent_vigente'
                return id
            }
            if (tabla == 'tb_documento') {
                long id = documentos.size() + 1L
                documentos << [
                    idDocumento  : id,
                    tipo         : vals.tipo,
                    nombreArchivo: vals.nombre_archivo,
                    tipoMime     : vals.tipo_mime,
                    tamanoBytes  : vals.tamano_bytes,
                    estado       : 'RECIBIDO',
                    garantia     : vals.garantia,
                    valorGarantia: vals.valor_garantia,
                ]
                return id
            }
            if (tabla == 'tb_consulta_externa') {
                consultasExternas << new LinkedHashMap<>(vals)
            }
            91L
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('UPDATE tb_consentimiento_lopdp SET revocado')) {
                List<Map> abiertas = filas.findAll { it.idSocio == p.s && it.revocado == 'N' && it.reemplazado != 'S' && (p.c == null || it.idConsentimiento == p.c) }
                abiertas.each { it.revocado = 'S'; it.fechaRevocacion = LocalDate.now() }
                return abiertas.size()
            }
            if (sql.contains("SET reemplazado = 'S'")) {
                List<Map> abiertas = filas.findAll { it.idSocio == p.s && it.revocado == 'N' && it.reemplazado != 'S' }
                abiertas.each { it.reemplazado = 'S' }
                return abiertas.size()
            }
            if (sql.contains("estado = 'SUSPENDIDA' WHERE")) {
                Map s = solicitudes[p.id as Long]
                s.estadoPrevio = s.estado; s.estado = 'SUSPENDIDA'
            } else if (sql.contains('SET estado = estado_previo')) {
                Map s = solicitudes[p.id as Long]
                s.estado = s.estadoPrevio; s.estadoPrevio = null
            }
            1
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            if (!solicitudes) subetapaSolicitud = sub
            etapas << [id: idSolicitud, sub: sub, titulo: titulo, detalle: detalle]
        }

        @Override
        void auditar(String u, String accion, String entidad, Object idEnt, String det, String ip) {
            auditorias << [usuario: u, accion: accion, entidad: entidad, idEntidad: idEnt, detalle: det]
        }
    }

    @Test
    void firmarDeNuevoReemplazaLaAnteriorYRegistraElMetodoDeVerificacion() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)

        Long primero = servicio.firmar(7L, 'MOVIL', FIRMA + [verificadoBiometria: true, metodoVerificacion: 'WEBAUTHN_PLATAFORMA'])
        Long segundo = servicio.firmar(7L, 'MOVIL', FIRMA)

        assertNotEquals(primero, segundo)
        assertEquals(['S', 'N'], bd.filas*.reemplazado)
        assertEquals(segundo, socios.consentimientoVigente(7L).idConsentimiento)
        assertEquals(2, bd.bloqueosSocio)
        assertEquals('N', bd.filas[0].verificadoBiometria)
        assertEquals('CREDENCIALES', bd.filas[0].metodoVerificacion)
        assertEquals(2, bd.auditorias.count { it.accion == 'CONSENTIMIENTO_LOPDP' })
        assertTrue((bd.auditorias[0].detalle as String).contains('CREDENCIALES'))
    }

    @Test
    void permiteFirmarDeNuevoTrasRevocacionOVersioAnteriorYRegistraCanalAgencia() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)

        // Una autorización vigente de una versión anterior no bloquea firmar la versión vigente (2026.2)
        bd.filas << [
            idConsentimiento: 50L, idSocio: 7L, tipo: 'CENTRAL_RIESGOS_Y_DATOS', canal: 'MOVIL',
            versionTexto: '2025.1', fechaOtorgamiento: LocalDate.now().minusMonths(6),
            vigenteHasta: LocalDate.now().plusMonths(12), verificadoBiometria: 'N',
            metodoVerificacion: 'CREDENCIALES', revocado: 'N', fechaRevocacion: null,
        ]
        Long idActual = servicio.firmar(7L, 'MOVIL', FIRMA)
        assertNotEquals(50L, idActual)
        assertEquals(2, bd.filas.size())

        // En agencia se puede renovar mientras el socio no haya revocado
        Long idAgencia = servicio.firmar(7L, 'AGENCIA', FIRMA)
        assertEquals('PRESENCIAL', bd.filas.last().metodoVerificacion)

        // Tras revocar, solo el socio firma de nuevo y desde la app
        servicio.revocar(7L, idAgencia)
        def e = assertThrows(ErrorNegocio) { servicio.firmar(7L, 'AGENCIA', FIRMA) }
        assertEquals([403, 'REVOCADA_POR_EL_SOCIO'], [e.estado.value(), e.codigo])
        Long idNuevo = servicio.firmar(7L, 'MOVIL', FIRMA)
        assertNotEquals(idAgencia, idNuevo)
        assertEquals('N', bd.filas.last().verificadoBiometria)
    }

    @Test
    void endpointsMovilDejanUnaVigenteYExponenMetodoDeVerificacion() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MovilController(null, null, null, null, socios, servicio, null, null))
                .setControllerAdvice(new ManejoErrores()).build()

        def r1 = mvc.perform(post('/api/v1/movil/consentimientos')
                .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(FIRMA))).andReturn().response
        def r2 = mvc.perform(post('/api/v1/movil/consentimientos')
                .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(FIRMA))).andReturn().response
        def rGet = mvc.perform(get('/api/v1/movil/consentimientos')).andReturn().response

        assertEquals(201, r1.status)
        assertEquals(201, r2.status)
        assertEquals(200, rGet.status)

        List<Map> lista = new JsonSlurper().parseText(rGet.getContentAsString(StandardCharsets.UTF_8)) as List<Map>
        assertEquals(1, lista.count { it.reemplazado == 'N' })
        assertEquals('2026.2', lista[0].versionTexto)
        assertEquals('N', lista[0].verificadoBiometria)
        assertEquals('CREDENCIALES', lista[0].metodoVerificacion)
    }

    @Test
    void revalidacionPorVersionEnSolicitudEvaluacionConsultaSocioYDocumentos() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        CatalogoRepositorio catalogos = new CatalogoRepositorio(bd)
        SolicitudRepositorio repoSol = new SolicitudRepositorio(bd)
        ConsentimientoServicio consServ = new ConsentimientoServicio(bd, socios)

        int llamadasBuro = 0
        def externos = new ServiciosExternosCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override Map buro(String cedula) { llamadasBuro++; [score: 820, deudaTotal: 0, deudaVencida: 0, cuotaMensual: 0, peorCalificacion: 'A1'] }
            @Override Map centralRiesgos(String cedula) { [operacionesActivas: 0, deudaTotal: 0, deudaVencida: 0, cuotaMensual: 0, peorCalificacion: 'A1'] }
        }
        def core = new CoreBancarioCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override Map socio(String cedula) { [estado: 'ACTIVO', nombres: 'María', apellidos: 'Fernanda López', agencia: 'Loja Centro'] }
        }
        def nube = new NubePrivadaCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override String guardarDocumento(String cedula, Long idSol, String nombre, byte[] bytes, String mime) { "s3://exp/${idSol}/${nombre}" }
        }
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def eval = new EvaluacionServicio(bd, repoSol, socios, catalogos, new MotorScoring(new MotorScoring.Parametros()),
                new MotorNanocredito(), new ScoringMlCliente(''), null, new ValidacionesServidorTest.TxSinOp(), parametros, entorno)
        def eventos = { Object ev -> } as ApplicationEventPublisher
        def directo = { Runnable r -> r.run() } as Executor
        def solServ = new SolicitudServicio(bd, repoSol, socios, catalogos, eval, core, externos, nube, consServ, eventos, directo)
        def panelCtrl = new PanelController(catalogos, null, repoSol, core, socios)

        // 1. Solo existe una autorización vigente de versión anterior (2025.1): el recorrido exige nueva autorización
        bd.filas << [
            idConsentimiento: 40L, idSocio: 7L, tipo: 'CENTRAL_RIESGOS_Y_DATOS', canal: 'MOVIL',
            versionTexto: '2025.1', firmaHash: 'a' * 64, fechaOtorgamiento: LocalDate.now().minusMonths(4),
            vigenteHasta: LocalDate.now().plusMonths(12), verificadoBiometria: 'N',
            metodoVerificacion: 'CREDENCIALES', revocado: 'N', fechaRevocacion: null,
        ]
        Map formSinFirma = [cedula: '1145525752', idProducto: 1, monto: 2000, plazoMeses: 12, destino: 'Consumo',
                            actividades: [[condicion: 'EMPLEADO_PRIVADO']], situacion: [sueldo: 1500]]
        assertEquals(403, assertThrows(ErrorNegocio) { solServ.crear(formSinFirma, 'MOVIL') }.estado.value())

        bd.subetapaSolicitud = '2.2'
        assertEquals(403, assertThrows(ErrorNegocio) { solServ.validarDatosExternos(91L) }.estado.value())
        assertEquals(0, llamadasBuro)

        Map sol = [idSolicitud: 91L, idSocio: 7L, idProducto: 1L, montoSolicitado: 2000.0G, plazoMeses: 12]
        Map socioMap = socios.porId(7L)
        assertFalse((eval.armarEntrada(91L, sol, socioMap).entrada as MotorScoring.Entrada).consentimientoVigente)
        assertNull(panelCtrl.socio('1145525752').consentimiento)

        // 2. Al firmar la versión vigente (2026.2) se registra método del servidor y huella SHA-256 (64 hex), y todo el recorrido pasa
        Long idVigente = consServ.firmar(7L, 'MOVIL', FIRMA)
        assertEquals(2, bd.filas.size())
        assertEquals('CREDENCIALES', bd.filas.last().metodoVerificacion)
        assertTrue((bd.filas.last().firmaHash as String).matches(/^[0-9a-f]{64}$/))

        // Misma versión vigente: crear solicitud no vuelve a pedir ni duplicar autorización
        solServ.crear(formSinFirma, 'MOVIL')
        assertEquals(2, bd.filas.size())
        assertNotNull(panelCtrl.socio('1145525752').consentimiento)
        assertEquals(idVigente, panelCtrl.socio('1145525752').consentimiento.idConsentimiento)
        assertTrue((eval.armarEntrada(91L, sol, socioMap).entrada as MotorScoring.Entrada).consentimientoVigente)

        // El respaldo de la garantía lo carga el personal: la app no lo admite
        bd.subetapaSolicitud = '1.3'
        MockMultipartFile pdf = new MockMultipartFile('archivo', 'hipoteca.pdf', 'application/pdf', '%PDF-1.4'.bytes)
        assertEquals('TIPO_NO_PERMITIDO', assertThrows(ErrorNegocio) { solServ.registrarDocumento(91L, 'RESPALDO_GARANTIA', pdf, 'A13', 25000.0G) }.codigo)
        autenticar(null, 'ASESOR')
        List<Map> docs = solServ.registrarDocumento(91L, 'RESPALDO_GARANTIA', pdf, 'A13', 25000.0G)
        autenticarSocio(7L)
        assertEquals(1, docs.size())
        assertEquals(['RESPALDO_GARANTIA', 'A13', 25000.0G], [docs[0].tipo, docs[0].garantia, docs[0].valorGarantia])

        // Revalidación externa con versión vigente 2026.2 consulta buró y enlaza idConsentimiento vigente
        bd.subetapaSolicitud = '2.2'
        solServ.validarDatosExternos(91L)
        assertEquals(1, llamadasBuro)
        assertTrue(bd.consultasExternas.every { it.id_consentimiento == idVigente })

        // 3. Si el consentimiento vigente vence o se revoca, vuelve a bloquear con 403 sin llamar al buró
        bd.filas.last().vigenteHasta = LocalDate.now().minusDays(1)
        bd.subetapaSolicitud = '2.2'
        assertEquals(403, assertThrows(ErrorNegocio) { solServ.validarDatosExternos(91L) }.estado.value())
        assertEquals(1, llamadasBuro)
        assertFalse((eval.armarEntrada(91L, sol, socioMap).entrada as MotorScoring.Entrada).consentimientoVigente)

        bd.filas.last().vigenteHasta = LocalDate.now().plusMonths(12)
        consServ.revocar(7L, idVigente)
        assertEquals(403, assertThrows(ErrorNegocio) { solServ.crear(formSinFirma, 'MOVIL') }.estado.value())
        assertNull(panelCtrl.socio('1145525752').consentimiento)
    }

    private static List fallo(Closure accion) {
        def e = assertThrows(ErrorNegocio) { accion.call() }
        [e.estado.value(), e.codigo]
    }

    @Test
    void soloSeFirmaElTextoVigenteYLaHuellaSeRecalculaConLaFila() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, new SocioRepositorio(bd))
        assertEquals(422, fallo { servicio.firmar(7L, 'MOVIL', FIRMA + [acepta: 'false']) }[0])
        [[acepta: true], FIRMA + [versionTexto: '2026.1'], FIRMA + [huellaTexto: 'd' * 64]].each { Map d ->
            assertEquals([409, 'TEXTO_DESACTUALIZADO'], fallo { servicio.firmar(7L, 'MOVIL', d) })
        }
        assertEquals([], bd.filas)

        servicio.firmar(7L, 'MOVIL', FIRMA)
        Map f = bd.filas.last()
        String origen = [f.cedula, f.versionTexto, f.huellaTexto, f.firmadoEn, f.canal].join('|')
        assertEquals(java.security.MessageDigest.getInstance('SHA-256').digest(origen.getBytes('UTF-8')).encodeHex().toString(), f.firmaHash)
        assertTrue((f.firmadoEn as String).length() <= 40)
    }

    @Test
    void revocarCierraTodasLasVigentesYSuspendeLoQueEstaEnTramite() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)
        [60L, 61L].each { Long id ->
            bd.filas << [idConsentimiento: id, idSocio: 7L, versionTexto: '2026.2', vigenteHasta: LocalDate.now().plusMonths(12), revocado: 'N', reemplazado: 'N']
        }
        List<String> estados = ['EN_PROCESO', 'EN_COMITE', 'APROBADA', 'BLOQUEADA', 'ACREDITANDO', 'DESEMBOLSADA', 'RECHAZADA']
        estados.eachWithIndex { String e, int i -> bd.solicitudes[i + 1L] = [estado: e] }

        assertEquals([404, 'NO_ENCONTRADO'], fallo { servicio.revocar(7L, 999L) })
        List<Map> lista = servicio.revocar(7L, 60L)

        assertEquals(0, bd.filas.count { it.revocado == 'N' })
        assertEquals(['SUSPENDIDA'] * 3 + ['BLOQUEADA', 'ACREDITANDO', 'DESEMBOLSADA', 'RECHAZADA'], bd.solicitudes.values()*.estado)
        assertEquals(estados.take(3), bd.solicitudes.values().take(3)*.estadoPrevio)
        Map cerrada = lista.find { it.idConsentimiento == 60L }
        assertEquals([1L, 2L, 3L], cerrada.solicitudesSuspendidas)
        assertEquals([5L], cerrada.solicitudesEnDesembolso)
        assertTrue((cerrada.mensaje as String).contains('desembolso'), cerrada.mensaje as String)

        // Al firmar de nuevo, cada una vuelve a donde estaba
        servicio.firmar(7L, 'MOVIL', FIRMA)
        assertEquals(estados, bd.solicitudes.values()*.estado)
        assertTrue(bd.solicitudes.values().every { it.estadoPrevio == null })
    }

    @Test
    void laAgenciaRevocaConRespaldoSoloASusSocios() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)
        servicio.firmar(7L, 'AGENCIA', FIRMA)
        assertEquals(422, fallo { servicio.revocarEnAgencia(7L, [respaldo: ' ']) }[0])
        Map r = servicio.revocarEnAgencia(7L, [respaldo: 'Carta 2026-118 firmada'])
        assertEquals(1, r.autorizacionesCerradas)
        assertEquals([404, 'NO_ENCONTRADO'], fallo { servicio.revocarEnAgencia(7L, [respaldo: 'Carta 2026-118 firmada']) })

        def otra = new SocioRepositorio(bd) { @Override String agenciaDelUsuario(Long idUsuario) { 'Catamayo' } }
        assertEquals([404, 'NO_ENCONTRADO'], fallo { new ConsentimientoServicio(bd, otra).revocarEnAgencia(7L, [respaldo: 'Carta 2026-118 firmada']) })
    }
}
