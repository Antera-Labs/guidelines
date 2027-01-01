package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorDevolucionExpediente
import ec.coop.pjl.credito.comun.ErrorNegocio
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
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.bind.annotation.PutMapping

import java.time.Instant
import java.time.LocalDate

/**
 * Controles que rodean al motor: revisión individual de documentos, deuda y cuota verificadas, exposición total del
 * socio, garantía autoliquidable, solicitudes equivalentes y correspondencia entre la ficha y la cédula.
 */
class ControlesDecisionTest {

    static final String CEDULA = '1145525752'
    static final Map CONSUMO = [idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo', tasaReferencial: 15.20G,
                                montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60, requiereAhorro: false].asImmutable()
    static final Map CREDIAHORRO = (CONSUMO + [idProducto: 4L, nombre: 'Crediahorro', requiereAhorro: true,
                                               descripcion: 'Crédito respaldado con ahorro programado']).asImmutable()
    static final Map SOBRE_DPF = (CONSUMO + [idProducto: 22L, nombre: 'Credit on Demand',
                                             descripcion: 'Hasta el 90 % del depósito a plazo fijo']).asImmutable()

    static class BdControles extends Bd {
        Map producto = CONSUMO
        Map solicitud = [idSolicitud: 9L, idSocio: 7L, idProducto: 1L, idEtapa: 3, idSubetapa: '3.1', estado: 'EN_PROCESO', dictamen: null,
                         idConsentimiento: 3L, montoSolicitado: 5000.0G, plazoMeses: 24, tipoOperacion: 'NUEVA']
        List<Map> documentos = [doc(1L, 'CEDULA', 'VALIDADO'), doc(2L, 'PLANILLA_SERVICIO', 'VALIDADO'), doc(3L, 'ROL_PAGOS', 'VALIDADO')]
        Map garantia
        Map condicion
        Map decision
        Map evaluacion
        Map situacion = [totalIngresos: 1800.0G, sueldo: 1800.0G, totalEgresos: 500.0G, gastosFinancieros: 0.0G, totalActivos: 60000.0G, totalPasivos: 1000.0G]
        Map internos = [antiguedadMeses: 60, saldoAhorros: 800.0G, saldoCertificados: 100.0G, saldoPlazoFijo: 0.0G, creditosCancelados: 3, maxDiasMoraHistorico: 0]
        Map buro = [fuente: 'BURO_CREDITO', fechaConsulta: java.time.LocalDateTime.now(), scoreBuro: 850, deudaTotal: 0.0G, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G, peorCalificacion: 'A1',
                    maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N']
        Map central = [fuente: 'CENTRAL_RIESGOS_SEPS', fechaConsulta: java.time.LocalDateTime.now(), deudaTotal: 0.0G, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G, peorCalificacion: 'A1', maxDiasMora24m: 0]
        BigDecimal saldoPropio = 0.0G, saldoReciente = 0.0G, cuotaPropia = 0.0G, cuotaReciente = 0.0G
        BigDecimal enTramite = 0.0G, cuotaOfertas = 0.0G, pignorado = 0.0G
        BigDecimal capitalNano = 0.0G
        /** Operación de origen, ya reportada a las fuentes externas. */
        Map origen
        int equivalentes = 0
        /** Estado de la otra solicitud del socio: solo cuenta en las consultas que lo incluyen. */
        String estadoOtra = 'APROBADA'
        boolean conSocio = true
        volatile boolean suspendida, autorizada = true
        Map ficha = [:]
        final List<List> escrituras = []
        final List<String> etapas = []
        final List<String> auditorias = []

        BdControles() { super(null) }

        static Map doc(Long id, String tipo, String estado, String cargadoPor = 'asesor.uno') {
            [idDocumento: id, idSolicitud: 9L, tipo: tipo, nombreArchivo: "${tipo}.pdf".toString(), estado: estado, cargadoPor: cargadoPor]
        }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM v_tarifario')) return [producto]
            if (sql.contains('declara_licitud')) return [[esPep: false, declaraLicitud: true]]
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) return [suspendida ? solicitud + [estado: 'SUSPENDIDA'] : solicitud]
            if (sql.contains('FROM v_bandeja_solicitudes') || sql.contains('FROM v_expediente_solicitud')) return [solicitud]
            if (sql.contains('FROM tb_socio')) {
                return conSocio ? [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', agencia: 'Loja Centro', fechaNacimiento: LocalDate.of(1985, 5, 10),
                                    estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA'] + ficha] : []
            }
            if (sql.contains('tb_consentimiento_lopdp')) return autorizada ? [[idConsentimiento: 3L]] : []
            if (sql.contains('FROM tb_credito') && p.c != null) return origen ? [origen] : []
            if (sql.contains('garantia AS codigo')) return garantia ? [garantia] : []
            if (sql.contains('FROM tb_documento')) return p.d ? documentos.findAll { it.idDocumento == p.d } : documentos
            if (sql.contains('FROM tb_condicion_credito')) return condicion ? [condicion] : []
            if (sql.contains('FROM tb_decision')) return decision ? [decision] : []
            if (sql.contains('FROM tb_evaluacion')) return evaluacion ? [evaluacion] : []
            if (sql.contains('FROM tb_situacion_financiera')) return [situacion]
            if (sql.contains('FROM tb_datos_internos')) return [internos]
            if (sql.contains('FROM tb_consulta_externa')) return [buro, central]
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM tb_actividad_economica')) return [[condicion: 'EMPLEADO_PUBLICO', afiliacion: 'IESS', tiempoTrabajoMeses: 96]]
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 96
            if (sql.contains("evento = 'Expediente validado'")) return 0
            if (sql.contains('COUNT(*) FROM tb_credito')) return 0
            boolean cuenta = sql.contains("'${estadoOtra}'")
            if (sql.contains('COUNT(*) FROM tb_solicitud_credito')) return cuenta ? equivalentes : 0
            if (sql.contains('SUM(c.monto_aprobado)')) return cuenta ? capitalNano : 0.0G
            if (sql.contains('SUM(c.cuota_mensual)')) return cuenta ? cuotaOfertas : 0.0G
            if (sql.contains('NVL(c.monto_aprobado, s.monto_solicitado)')) return !cuenta || sql.contains('id_producto = :p') ? 0.0G : enTramite
            boolean reciente = sql.contains('fecha_desembolso')
            if (sql.contains('SUM(saldo_capital)')) return sql.contains('id_producto = :p') ? pignorado : reciente ? saldoReciente : saldoPropio
            if (sql.contains('SUM(cuota_mensual)')) return reciente ? cuotaReciente : cuotaPropia
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { escrituras << [sql, p]; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { escrituras << ["INSERT ${tabla}".toString(), fila]; 15L }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String evento, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) { etapas << evento }

        @Override
        void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) { auditorias << accion }
    }

    BdControles bd
    EvaluacionServicio evaluaciones
    SolicitudServicio servicio

    @BeforeEach
    void iniciar() {
        bd = new BdControles()
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
            @Override Map seguroDesgravamen(Long id) { [:] }
        }
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def catalogo = new CatalogoRepositorio(bd)
        evaluaciones = new EvaluacionServicio(bd, repo, socios, catalogo, new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(),
                new ScoringMlCliente(''), null, new ValidacionesServidorTest.TxSinOp(), parametros, entorno)
        def core = new CoreBancarioCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override Map socio(String cedula) { [estado: 'ACTIVO', antiguedadMeses: 60, cuentas: [], historial: [:]] }
        }
        servicio = new SolicitudServicio(bd, repo, socios, catalogo, evaluaciones, core, null, null, new ConsentimientoServicio(bd, socios), null, null)
        servicio.segundoFactor = new SegundoFactorFalso()
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void autenticar(String usuario, String rol) {
        Jwt jwt = Jwt.withTokenValue('tok').header('alg', 'RS256').subject(usuario).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol).claim('nombre', usuario).claim('idUsuario', 11L).build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt, [new SimpleGrantedAuthority("ROLE_${rol}")])
    }

    @Test
    void sinDatosPersonalesNoSeSuponeNingunoYSinEdadDecideUnaPersona() {
        bd.ficha = [estadoCivil: null, sexo: null, provincia: null]
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals([null, null, null], [e.estadoCivil, e.sexo, e.provincia])
        assertEquals('APROBADO', evaluaciones.evaluarMotor(e, CONSUMO, false).dictamen)
        bd.ficha = [fechaNacimiento: null]
        e = armar().entrada as MotorScoring.Entrada
        assertNull(e.edad)
        Map ev = evaluaciones.evaluarMotor(e, CONSUMO, false)
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertTrue((ev.motivo as String).contains('edad'), ev.motivo as String)
    }

    private Map armar() { evaluaciones.armarEntrada(9L, bd.solicitud, new SocioRepositorio(bd).porId(7L)) }

    private Map evaluar() {
        Map datos = armar()
        evaluaciones.evaluarMotor(datos.entrada as MotorScoring.Entrada, datos.producto as Map, false)
    }

    private static int estado(Closure accion) { assertThrows(ErrorNegocio, accion).estado.value() }

    // ------------------------------------------------------------------ revisión de documentos
    /** Mientras el socio no firme de nuevo, nadie mueve la solicitud; solo él puede retirarla. */
    @Test
    void unaSolicitudSuspendidaNoSeDecideNiAvanza() {
        bd.suspendida = true
        Map<String, Closure> acciones = [
            comite    : { servicio.derivarComite(9L, [:]) },
            fallo     : { servicio.resolverComite(9L, [dictamen: 'APROBADO', motivo: 'Cumple la política', acta: 'A-1']) },
            condicion : { servicio.definirCondiciones(9L, [:]) },
            aceptacion: { servicio.aceptarOferta(9L, 7L, 1) },
            validar   : { servicio.validarExpediente(9L) },
            formalizar: { servicio.formalizar(9L, [version: 1]) },
            internos  : { servicio.validarDatosInternos(9L) },
            externos  : { servicio.validarDatosExternos(9L) },
            revision  : { servicio.revisarDocumento(9L, 1L, [resultado: 'VALIDADO']) },
        ]
        acciones.each { String nombre, Closure accion ->
            def e = assertThrows(ErrorNegocio, { accion.call() }, nombre)
            assertEquals([409, 'SOLICITUD_SUSPENDIDA'], [e.estado.value(), e.codigo], nombre)
        }
        assertEquals([], bd.escrituras)
        servicio.desistir(9L, [estado: 'DESISTIDA'], 7L)
        assertTrue(bd.escrituras.any { (it[0] as String).contains("estado = 'DESISTIDA', estado_previo = NULL") })
    }

    @Test
    void consultarLosDatosInternosNoValidaDocumentos() {
        bd.documentos*.estado = 'RECIBIDO'
        bd.solicitud += [idSubetapa: '1.3']
        autenticar('analista.uno', 'ANALISTA')
        servicio.validarDatosInternos(9L)
        assertTrue(bd.escrituras.every { !(it[0] as String).contains('tb_documento') })
    }

    @Test
    void otraPersonaValidaORechazaCadaDocumentoYQuedaRegistrado() {
        bd.documentos = [BdControles.doc(1L, 'CEDULA', 'RECIBIDO')]
        autenticar('analista.uno', 'ANALISTA')
        servicio.revisarDocumento(9L, 1L, [resultado: 'VALIDADO'])
        def (String sql, Map p) = bd.escrituras.last()
        assertTrue(sql.contains('UPDATE tb_documento') && sql.contains('fecha_revision'))
        assertEquals(['VALIDADO', 'analista.uno', null, 1L, 9L], [p.r, p.u, p.o, p.d, p.id])
        servicio.revisarDocumento(9L, 1L, [resultado: 'RECHAZADO', observacion: ' Ilegible '])
        assertEquals(['RECHAZADO', 'Ilegible'], [bd.escrituras.last()[1].r, bd.escrituras.last()[1].o])
        assertEquals(['REVISAR_DOCUMENTO'] * 2, bd.auditorias)
    }

    @Test
    void laRevisionTieneCondiciones() {
        autenticar('ASESOR.UNO', 'ANALISTA')
        assertEquals(403, estado { servicio.revisarDocumento(9L, 1L, [resultado: 'VALIDADO']) }, 'quien lo cargó')
        autenticar('operaciones.uno', 'OPERACIONES')
        assertEquals(404, estado { servicio.revisarDocumento(9L, 77L, [resultado: 'VALIDADO']) }, 'no es de esta solicitud')
        assertEquals(422, estado { servicio.revisarDocumento(9L, 1L, [resultado: 'RECIBIDO']) })
        assertEquals(422, estado { servicio.revisarDocumento(9L, 1L, [resultado: 'RECHAZADO', observacion: '  ']) })
        ['RECHAZADA', 'DESISTIDA', 'ACREDITANDO', 'DESEMBOLSADA', 'BLOQUEADA'].each { String cerrado ->
            bd.solicitud += [estado: cerrado]
            assertEquals(409, estado { servicio.revisarDocumento(9L, 1L, [resultado: 'VALIDADO']) }, cerrado)
        }
        bd.solicitud += [estado: 'APROBADA', idSubetapa: '5.2']
        bd.condicion = [contratoFirmado: true, pagareFirmado: true]
        assertEquals(409, estado { servicio.revisarDocumento(9L, 1L, [resultado: 'RECHAZADO', observacion: 'Tarde']) }, 'ya formalizada')
        assertEquals([], bd.escrituras)
    }

    @Test
    void elEndpointDeRevisionEsDeAnalistaYOperaciones() {
        def m = SolicitudController.declaredMethods.find { it.getAnnotation(PutMapping)?.value()?.toList() == ['/{id}/documentos/{idDocumento}/revision'] }
        assertNotNull(m)
        assertEquals("hasAnyRole('ANALISTA','OPERACIONES')", m.getAnnotation(PreAuthorize).value())
    }

    @Test
    void ingresoSinRespaldoValidadoNoSeApruebaSolo() {
        assertEquals('APROBADO', evaluar().dictamen)
        ['RECIBIDO', 'RECHAZADO'].each { String e ->
            bd.documentos[2].estado = e
            Map ev = evaluar()
            assertEquals('SUJETO_VERIFICACION', ev.dictamen, e)
            assertTrue((ev.motivo as String).contains('respaldo de ingresos'))
        }
    }

    @Test
    void elBienSoloDeclaradoNoPuntuaComoGarantia() {
        bd.situacion += [bienesInmuebles: 90000.0G, vehiculos: 20000.0G]
        bd.solicitud += [montoSolicitado: 25000.0G, plazoMeses: 60]
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals(['NINGUNA', 0], [e.garantia, e.valorGarantia as int])
        bd.garantia = [codigo: 'A13', valor: 60000.0G]
        e = armar().entrada as MotorScoring.Entrada
        assertEquals(['A13', 60000], [e.garantia, e.valorGarantia as int])
    }

    @Test
    void sinLosDocumentosExigidosValidadosNoSeFormaliza() {
        bd.solicitud += [estado: 'APROBADA', dictamen: 'APROBADO', idSubetapa: '5.1']
        bd.condicion = [montoAprobado: 5000.0G, plazoMeses: 24, tasaNominal: 15.2G, cuotaMensual: 243.0G, aceptadaSocio: true, contratoFirmado: false, version: 1]
        bd.decision = [instancia: 'MATRIZ_AUTOMATICA', veredictoMaestro: 'APROBADO', montoAprobado: 5000.0G, plazo: 24]
        autenticar('operaciones.uno', 'OPERACIONES')
        servicio.validarExpediente(9L)
        ['CEDULA': 0, 'PLANILLA_SERVICIO': 1, 'ROL_PAGOS': 2].each { String tipo, int i ->
            bd.documentos[i].estado = 'RECIBIDO'
            def ex = assertThrows(ErrorDevolucionExpediente) { servicio.formalizar(9L, [version: 1]) }
            assertEquals(409, ex.estado.value(), tipo)
            bd.documentos[i].estado = 'VALIDADO'
        }
        // La garantía que contó en la evaluación debe seguir respaldada
        bd.evaluacion = [detalle: [garantia: [codigo: 'A13', valor: 60000.0G]]]
        assertThrows(ErrorDevolucionExpediente) { servicio.validarExpediente(9L) }
        bd.documentos << BdControles.doc(4L, 'RESPALDO_GARANTIA', 'VALIDADO') + [garantia: 'A13', valorGarantia: 59999.0G]
        assertThrows(ErrorDevolucionExpediente) { servicio.validarExpediente(9L) }
        bd.documentos[3].valorGarantia = 60000.0G
        servicio.validarExpediente(9L)
        // Se evaluó con prenda y después se validó también una hipoteca: la prenda sigue respaldada
        bd.evaluacion = [detalle: [garantia: [codigo: 'A12', valor: 9000.0G]]]
        bd.documentos << BdControles.doc(5L, 'RESPALDO_GARANTIA', 'VALIDADO') + [garantia: 'A12', valorGarantia: 9000.0G]
        servicio.validarExpediente(9L)
    }

    // ------------------------------------------------------------------ deuda y cuota verificadas
    @Test
    void laDeudaYLaCuotaSonLasMayoresEntreLoDeclaradoYLoVerificado() {
        bd.buro += [deudaTotal: 9000.0G, cuotaMensualSfn: 150.0G]
        bd.central += [deudaTotal: 12000.0G, cuotaMensualSfn: 210.0G]
        Map datos = armar()
        def e = datos.entrada as MotorScoring.Entrada
        assertEquals([12000, 210], [e.pasivos as int, e.cuotaSfn as int])
        assertEquals(['deuda total', 'cuota mensual'], datos.inconsistencias*.campo)
        assertEquals([11000, 210], datos.inconsistencias*.diferencia.collect { it as int })

        bd.situacion += [totalPasivos: 15000.0G, gastosFinancieros: 400.0G]
        datos = armar()
        e = datos.entrada as MotorScoring.Entrada
        assertEquals([15000, 400], [e.pasivos as int, e.cuotaSfn as int], 'lo declarado es mayor')
        assertEquals([], datos.inconsistencias)
    }

    @Test
    void laDeudaPropiaNoSeCuentaDosVeces() {
        bd.buro += [deudaTotal: 9000.0G, cuotaMensualSfn: 300.0G]
        bd.saldoPropio = 4000.0G; bd.cuotaPropia = 120.0G
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals([9000, 300], [e.pasivos as int, e.cuotaSfn as int], 'las fuentes externas ya la incluyen')
        // Un crédito recién desembolsado todavía no consta en las fuentes externas
        bd.saldoReciente = 1500.0G; bd.cuotaReciente = 50.0G
        e = armar().entrada as MotorScoring.Entrada
        assertEquals([10500, 350], [e.pasivos as int, e.cuotaSfn as int])
    }

    @Test
    void alNovarNoSeCuentaLaOperacionQueSeCancela() {
        bd.buro += [deudaTotal: 9000.0G, cuotaMensualSfn: 300.0G]
        bd.situacion += [totalPasivos: 8000.0G, gastosFinancieros: 280.0G]
        bd.origen = [saldoCapital: 5000.0G, cuotaMensual: 240.0G]
        def socio = new SocioRepositorio(bd).porId(7L)
        def con = { Long origen -> evaluaciones.armarEntrada(9L, bd.solicitud, socio, origen).entrada as MotorScoring.Entrada }
        assertEquals([9000, 300], [con(null).pasivos as int, con(null).cuotaSfn as int])
        assertEquals([4000, 60], [con(31L).pasivos as int, con(31L).cuotaSfn as int])
        // Una fuente que informa menos que la operación no la incluye: ahí no se resta
        Map buro = bd.buro
        bd.buro += [deudaTotal: 0.0G, cuotaMensualSfn: 0.0G]
        bd.situacion += [totalPasivos: 4000.0G, gastosFinancieros: 100.0G]
        assertEquals([4000, 100], [con(31L).pasivos as int, con(31L).cuotaSfn as int])
        bd.buro = buro
        bd.situacion += [totalPasivos: 8000.0G, gastosFinancieros: 280.0G]
        // Nunca por debajo de los demás créditos propios
        bd.saldoPropio = 4500.0G; bd.cuotaPropia = 90.0G
        assertEquals([4500, 90], [con(31L).pasivos as int, con(31L).cuotaSfn as int])
        // Desembolsada hace poco: las fuentes externas aún no la incluyen y no se resta
        bd.origen = null
        assertEquals([9000, 300], [con(31L).pasivos as int, con(31L).cuotaSfn as int])
    }

    @Test
    void lasInconsistenciasSeGuardanConLaEvaluacion() {
        bd.central += [deudaTotal: 12000.0G, cuotaMensualSfn: 210.0G]
        evaluaciones.evaluar(9L)
        Map fila = bd.escrituras.find { it[0] == 'INSERT tb_evaluacion' }[1] as Map
        assertEquals(2, fila.inconsistencias_depuradas)
        assertTrue((fila.detalle as String).contains('"inconsistencias"'))
    }

    // ------------------------------------------------------------------ exposición total
    @Test
    void elUmbralAutomaticoMideLaExposicionTotal() {
        bd.situacion += [totalIngresos: 6000.0G, sueldo: 6000.0G]
        bd.solicitud += [montoSolicitado: 15000.0G, plazoMeses: 60]
        assertEquals('APROBADO', evaluar().dictamen)
        bd.saldoPropio = 5000.0G
        assertEquals('APROBADO', evaluar().dictamen, 'justo en el umbral')
        bd.enTramite = 15000.0G
        Map ev = evaluar()
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertTrue((ev.motivo as String).contains('exposición'))
        assertEquals(20000, (armar().entrada as MotorScoring.Entrada).pasivos as int, 'saldo propio y aprobado sin desembolsar')
    }

    @Test
    void laAceptacionVuelveAMedirLaExposicion() {
        bd.situacion += [totalIngresos: 6000.0G, sueldo: 6000.0G]
        bd.solicitud += [estado: 'APROBADA', dictamen: 'APROBADO', idSubetapa: '5.1', montoSolicitado: 15000.0G, plazoMeses: 60]
        bd.condicion = [montoAprobado: 15000.0G, plazoMeses: 60, tasaNominal: 15.2G, cuotaMensual: 358.0G, aceptadaSocio: false, version: 1]
        bd.decision = [instancia: 'MATRIZ_AUTOMATICA', veredictoMaestro: 'APROBADO', montoAprobado: 15000.0G, plazo: 60]
        bd.enTramite = 15000.0G
        assertEquals(409, estado { servicio.aceptarOferta(9L, 7L, 1) })
        assertFalse(bd.etapas.contains('Oferta aceptada por el socio'))
        // La salida es una persona: se deriva al comité y, con su fallo, el socio puede aceptar
        autenticar('analista.uno', 'ANALISTA')
        servicio.derivarComite(9L, [:])
        assertTrue(bd.etapas.contains('Derivado a revisión de comité'))
        bd.decision += [instancia: 'COMITE']
        servicio.aceptarOferta(9L, 7L, 1)
        assertTrue(bd.etapas.contains('Oferta aceptada por el socio'))
        // Nunca por más de lo que dice el dictamen final
        bd.decision += [montoAprobado: 10000.0G]
        assertEquals(409, estado { servicio.aceptarOferta(9L, 7L, 1) })
    }

    @Test
    void laSolicitudActivaEquivalenteSeRechazaEnTodosLosProductos() {
        Map f = [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo', situacion: [sueldo: 1200]]
        bd.equivalentes = 1
        assertEquals(409, estado { servicio.crear(f, 'AGENCIA') })
        assertTrue(bd.escrituras.empty)
        bd.equivalentes = 0
        assertNotNull(servicio.crear(f, 'AGENCIA'))
    }

    @Test
    void laSolicitudQueSeEstaAcreditandoCuentaComoActivaYComprometida() {
        bd.estadoOtra = 'ACREDITANDO'
        bd.equivalentes = 1
        Map f = [cedula: CEDULA, idProducto: 1, monto: 300, plazoMeses: 4, destino: 'Capital de trabajo', situacion: [sueldo: 1200]]
        assertEquals(409, estado { servicio.crear(f, 'AGENCIA') })
        bd.enTramite = 4000.0G; bd.cuotaOfertas = 130.0G
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals([4000, 5000, 130], [e.exposicionPrevia as int, e.pasivos as int, e.cuotaSfn as int])

        // Nanocrédito: otra solicitud activa y el cupo conjunto de $500
        bd.enTramite = 0.0G; bd.cuotaOfertas = 0.0G
        bd.producto = MotorScoringTest.producto25() + [idProducto: 25L, nombre: 'Nanocrédito', montoMinimo: 50.0G, montoMaximo: 500.0G, plazoMaximoMeses: 6]
        assertEquals(409, estado { servicio.crear(f + [idProducto: 25], 'MOVIL') })
        bd.solicitud += [idProducto: 25L, estado: 'APROBADA', dictamen: 'APROBADO', idSubetapa: '5.1', montoSolicitado: 300.0G, plazoMeses: 4]
        Map oferta = [montoAprobado: 300.0G, plazoMeses: 4, cuotaMensual: 77.45G]
        evaluaciones.validarCapacidadAlAceptar(9L, bd.solicitud, oferta)
        bd.capitalNano = 300.0G
        assertEquals(409, estado { evaluaciones.validarCapacidadAlAceptar(9L, bd.solicitud, oferta) })
    }

    // ------------------------------------------------------------------ garantía autoliquidable
    @Test
    void elAhorroALaVistaSoloCuentaPorElEncajeYExigeCapacidad() {
        bd.producto = CREDIAHORRO
        bd.solicitud += [idProducto: 4L]
        bd.internos += [saldoAhorros: 9000.0G, saldoCertificados: 3000.0G]
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals(['NINGUNA', 500], [e.garantia, e.valorGarantia as int])
        bd.internos += [saldoAhorros: 200.0G]
        assertEquals(200, (armar().entrada as MotorScoring.Entrada).valorGarantia as int)
        bd.internos += [saldoAhorros: 9000.0G]
        bd.situacion += [totalIngresos: 230.0G, sueldo: 230.0G, totalEgresos: 100.0G]
        Map ev = evaluar()
        assertEquals('RECHAZADO', ev.dictamen)
        assertFalse((ev.filtros as Map).capacidad as boolean)
    }

    @Test
    void elDepositoAPlazoYaPignoradoNoRespaldaOtroCredito() {
        bd.producto = SOBRE_DPF
        bd.solicitud += [idProducto: 22L, montoSolicitado: 3000.0G, plazoMeses: 12]
        bd.internos += [saldoPlazoFijo: 6000.0G]
        def e = armar().entrada as MotorScoring.Entrada
        assertEquals(['A17', 6000], [e.garantia, e.valorGarantia as int])
        bd.pignorado = 4500.0G
        assertEquals(1000, (armar().entrada as MotorScoring.Entrada).valorGarantia as int)
    }

    // ------------------------------------------------------------------ ficha y cédula
    @Test
    void elSocioIndicadoDebeCorresponderALaCedula() {
        Map f = [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo', situacion: [sueldo: 1200],
                 actividades: [[condicion: 'EMPLEADO_PUBLICO']], socio: [telefono: '0991234567']]
        [8, 'otro', 7.5].each { Object ajeno ->
            assertEquals(422, estado { servicio.crear(f + [idSocio: ajeno], 'AGENCIA') }, ajeno.toString())
        }
        bd.conSocio = false
        assertEquals(422, estado { servicio.crear(f + [idSocio: 7], 'AGENCIA') }, 'la cédula no tiene ficha')
        assertEquals([], bd.escrituras)

        bd.conSocio = true
        servicio.crear(f + [idSocio: 7], 'AGENCIA')
        assertEquals(2, bd.escrituras.count { (it[0] as String).startsWith('UPDATE tb_socio') })
        assertNull(bd.escrituras.find { it[0] == 'INSERT tb_socio' })
    }

    @Test
    void enAgenciaSinElSocioConfirmadoLaFichaNoCambia() {
        Map f = [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo', situacion: [sueldo: 1200],
                 actividades: [[condicion: 'EMPLEADO_PUBLICO']], socio: [telefono: '0991234567']]
        servicio.crear(f, 'AGENCIA')
        assertTrue(bd.escrituras.any { it[0] == 'INSERT tb_solicitud_credito' })
        assertTrue(bd.escrituras.every { !(it[0] as String).startsWith('UPDATE tb_socio') })
    }
}
