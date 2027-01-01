package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.DesembolsoServicio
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
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DuplicateKeyException
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.web.bind.annotation.PutMapping

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Controles de la decisión posteriores al dictamen: vigencia de las consultas, datos admisibles del solicitante,
 * revisión de Cumplimiento, fuentes que no informan, cuentas activas, firmas con documentos y salida al comité.
 */
class DecisionVigenteTest {

    static final String CEDULA = '1145525752'
    static final Long ID = 9L

    static class BdDecision extends Bd {
        Map solicitud = [idSolicitud: ID, idSocio: 7L, agencia: 'Loja Centro', idProducto: 1L, idEtapa: 5, idSubetapa: '5.1', estado: 'APROBADA', dictamen: 'APROBADO',
                         idConsentimiento: 3L, montoSolicitado: 5000.0G, plazoMeses: 24, tipoOperacion: 'NUEVA']
        Map socio = [idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', agencia: 'Loja Centro', nombres: 'María', apellidoPaterno: 'Jiménez',
                     fechaNacimiento: LocalDate.of(1985, 5, 10), estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA']
        Map condicion = [montoAprobado: 5000.0G, plazoMeses: 24, tasaNominal: 15.2G, cuotaMensual: 243.0G, aceptadaSocio: false,
                         contratoFirmado: false, pagareFirmado: false, version: 1]
        /** Dictamen de la matriz cuando además falló el comité; null si es el mismo de «decision». */
        Map automatica
        Map decision = [instancia: 'MATRIZ_AUTOMATICA', veredictoMaestro: 'APROBADO', montoAprobado: 5000.0G, plazo: 24,
                        fecha: LocalDateTime.now().minusDays(40)]
        List<Map> consultas = [consulta('BURO_CREDITO') + [scoreBuro: 850], consulta('CENTRAL_RIESGOS_SEPS')]
        List<Map> documentos = ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { [tipo: it, estado: 'VALIDADO'] }
        Map kyc = [resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO', idUsuario: 11L]
        boolean consentimiento = true
        Map evaluacion
        Map situacion = [totalIngresos: 1800.0G, sueldo: 1800.0G, totalEgresos: 500.0G, gastosFinancieros: 0.0G, totalActivos: 60000.0G, totalPasivos: 1000.0G]
        int kycAprobados = 0
        BigDecimal enTramite = 0.0G
        BigDecimal parametroVigencia
        boolean origenRepetido = false
        final List<List> escrituras = []
        final List<String> eventos = []
        final List<String> detalles = []
        final List<String> auditorias = []
        final List<String> llamadas = []
        final List<String> detallesAuditoria = []

        BdDecision() { super(null) }

        static Map consulta(String fuente, int diasAtras = 0) {
            [fuente: fuente, deudaTotal: 0.0G, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G, peorCalificacion: 'A1', maxDiasMora24m: 0,
             consultas30d: 0, enDemandaJudicial: false, informado: true, fechaConsulta: LocalDateTime.now().minusDays(diasAtras)]
        }

        void envejecer(int dias) { consultas.each { it.fechaConsulta = LocalDateTime.now().minusDays(dias) } }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo', tasaReferencial: 15.20G,
                         montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60, requiereAhorro: false]]
            }
            if (sql.contains('declara_licitud')) return [[esPep: false, declaraLicitud: true]]
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) return [solicitud]
            if (sql.contains('FROM v_bandeja_solicitudes') || sql.contains('FROM v_expediente_solicitud')) return [solicitud]
            if (sql.contains('FROM tb_socio')) return [socio]
            if (sql.contains('tb_consentimiento_lopdp')) return consentimiento ? [[idConsentimiento: 3L]] : []
            if (sql.contains('garantia AS codigo')) return []
            if (sql.contains('FROM tb_documento')) return documentos
            if (sql.contains('FROM tb_condicion_credito')) return condicion ? [condicion] : []
            if (sql.contains("instancia = 'MATRIZ_AUTOMATICA'") && automatica) return [automatica]
            if (sql.contains('FROM tb_decision')) return decision ? [decision] : []
            if (sql.contains('FROM tb_evaluacion')) return evaluacion ? [evaluacion] : []
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [situacion]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 60, saldoAhorros: 800.0G, saldoCertificados: 100.0G, saldoPlazoFijo: 0.0G, creditosCancelados: 3, maxDiasMoraHistorico: 0]]
            }
            if (sql.contains('FROM tb_consulta_externa')) return consultas
            if (sql.contains('FROM tb_validacion_kyc')) return kyc ? [kyc] : []
            if (sql.contains('FROM tb_actividad_economica')) return [[condicion: 'EMPLEADO_PUBLICO', afiliacion: 'IESS', tiempoTrabajoMeses: 96]]
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('pkg_credito.parametro_origen')) return null
            if (sql.contains('pkg_credito.parametro(')) return p.c == 'VIGENCIA_CONSULTAS_DIAS' ? parametroVigencia : null
            if (sql.contains("k.resultado = 'APROBADO'")) return kycAprobados
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 96
            if (sql.contains("evento = 'Expediente validado'")) return 1
            if (sql.contains('NVL(c.monto_aprobado, s.monto_solicitado)')) return enTramite
            0
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (origenRepetido && sql.contains('id_credito_origen = :o')) {
                throw new DuplicateKeyException('ORA-00001: unique constraint (SCORE_PJL.UK_SOL_ORIGEN_EN_CURSO) violated')
            }
            escrituras << [sql, p]
            if (sql.contains('DELETE FROM tb_consulta_externa')) consultas = []
            def delSocio = sql =~ /UPDATE tb_socio SET estado = '(\w+)'/
            if (delSocio && p.previo == socio.estado) socio = socio + [estado: delSocio[0][1]]
            if (sql.contains("estado = 'EN_PROCESO'")) solicitud = solicitud + [estado: 'EN_PROCESO']
            if (sql.contains("estado = 'BLOQUEADA'")) solicitud = solicitud + [estado: 'BLOQUEADA']
            if (sql.contains("estado = 'RECHAZADA'")) solicitud = solicitud + [estado: 'RECHAZADA']
            if (sql.contains("estado = 'EN_COMITE'")) solicitud = solicitud + [estado: 'EN_COMITE']
            if (sql.contains("contrato_firmado = 'N'")) condicion = condicion + [contratoFirmado: false, pagareFirmado: false]
            if (sql.contains("tipo IN ('CONTRATO','PAGARE')")) documentos = documentos.collect { it + (it.tipo in ['CONTRATO', 'PAGARE'] ? [estado: 'RECHAZADO'] : [:]) }
            if (sql.contains("aceptada_socio = 'N'")) condicion = condicion + [aceptadaSocio: false]
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            escrituras << ["INSERT ${tabla}".toString(), fila]
            if (tabla == 'tb_consulta_externa') {
                consultas << [fuente: fila.fuente, scoreBuro: fila.score_buro, deudaTotal: fila.deuda_total, deudaVencida: fila.deuda_vencida,
                              cuotaMensualSfn: fila.cuota_mensual_sfn, peorCalificacion: fila.peor_calificacion, maxDiasMora24m: fila.max_dias_mora_24m,
                              consultas30d: fila.consultas_30d, enDemandaJudicial: fila.en_demanda_judicial == 'S', informado: fila.informado != 'N',
                              fechaConsulta: LocalDateTime.now()]
            }
            if (tabla == 'tb_validacion_kyc') {
                kyc = [resultado: fila.resultado, listaUafe: fila.lista_uafe, listaOfac: fila.lista_ofac, listaOnu: fila.lista_onu,
                       idUsuario: fila.id_usuario, revisionListas: fila.revision_listas]
            }
            1L
        }

        @Override
        void avanzarEtapa(Long id, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            eventos << titulo
            if (detalle) detalles << detalle
            solicitud = solicitud + [idSubetapa: sub]
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) {
            auditorias << accion
            if (detalle) detallesAuditoria << detalle
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            llamadas << procedimiento
            [:]
        }
    }

    static class Externos extends ServiciosExternosCliente {
        Map bureau = [score: 850, deudaTotal: 0, deudaVencida: 0, cuotaMensual: 0, peorCalificacion: 'A1', maxDiasMora24m: 0, demandaJudicial: false]
        Map centralRespuesta = [deudaTotal: 0, deudaVencida: 0, cuotaMensual: 0, peorCalificacion: 'A1', maxDiasMora24m: 0, demandaJudicial: false]
        Map rc = [cedula: CEDULA, nombre: 'JIMENEZ MARIA', fechaNacimiento: '1985-05-10', estadoCedula: 'VIGENTE', codigoDactilar: 'V1234E5678']
        Map listas = [uafe: 'SATISFACTORIO', ofac: 'SATISFACTORIO', onu: 'SATISFACTORIO']
        final List<String> consultadas = Collections.synchronizedList([])

        Externos() { super('http://127.0.0.1:1', new PoliticaIntegracion(100, 100, 0, 0)) }

        @Override Map buro(String cedula) { consultadas << 'buro'; bureau }

        @Override Map centralRiesgos(String cedula) { consultadas << 'central'; centralRespuesta }

        @Override Map registroCivil(String cedula) { rc }

        @Override Map listasRestrictivas(String cedula) { listas }
    }

    static class TxSinOp implements PlatformTransactionManager {
        @Override TransactionStatus getTransaction(TransactionDefinition definicion) { new SimpleTransactionStatus() }

        @Override void commit(TransactionStatus estado) {}

        @Override void rollback(TransactionStatus estado) {}
    }

    BdDecision bd = new BdDecision()
    Externos externos = new Externos()
    EvaluacionServicio evaluaciones
    SolicitudServicio servicio
    List<Long> desembolsados = []
    List<Map> cuentas = []
    String estadoCore = 'ACTIVO'

    @BeforeEach
    void armar() {
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def catalogo = new CatalogoRepositorio(bd)
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        evaluaciones = new EvaluacionServicio(bd, repo, socios, catalogo, new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(),
                new ScoringMlCliente(''), null, new TxSinOp(), new ParametroServicio(bd, entorno), entorno)
        def core = new CoreBancarioCliente('http://127.0.0.1:1', new PoliticaIntegracion(100, 100, 0, 0)) {
            @Override
            Map socio(String cedula) { [estado: estadoCore, antiguedadMeses: 60, cuentas: cuentas, historial: [:]] }
        }
        servicio = new SolicitudServicio(bd, repo, socios, catalogo, evaluaciones, core, externos, null, null, { Object evento -> } as org.springframework.context.ApplicationEventPublisher,
                { it.run() } as java.util.concurrent.Executor)
        servicio.segundoFactor = new SegundoFactorFalso()
        servicio.desembolsos = new DesembolsoServicio(bd, repo, socios, evaluaciones, core, null) {
            @Override
            Map desembolsar(Long id, Closure comprobar) {
                if (bd.solicitud.estado == 'APROBADA') comprobar(bd.solicitud)
                desembolsados << id
                [idCredito: 1L]
            }
        }
        autenticar('analista.uno', 'ANALISTA', 12L)
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void autenticar(String usuario, String rol, Long idUsuario) {
        Jwt jwt = Jwt.withTokenValue('tok').header('alg', 'RS256').subject(usuario).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol).claim('nombre', usuario).claim('idUsuario', idUsuario).claim('agencia', 'Loja Centro').build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt, [new SimpleGrantedAuthority("ROLE_${rol}")])
    }

    private static int estado(Closure accion) { assertThrows(ErrorNegocio, accion).estado.value() }

    private static String rechazo(Closure accion) {
        def e = assertThrows(ErrorNegocio, accion)
        assertEquals(422, e.estado.value(), e.message)
        e.message
    }

    // ------------------------------------------------------------------ vigencia de las consultas
    @Test
    void conConsultasVigentesNoSeVuelveAConsultar() {
        servicio.aceptarOferta(ID, 7L, 1)
        assertEquals([], externos.consultadas)
    }

    @Test
    void conConsultasVencidasUnDatoAdversoImpideDefinirCondicionesYAceptar() {
        bd.envejecer(31)
        externos.centralRespuesta += [deudaVencida: 5000, demandaJudicial: true]
        assertEquals(409, estado { servicio.aceptarOferta(ID, 7L, 1) })
        assertEquals(['buro', 'central'], externos.consultadas.sort())
        assertFalse(bd.eventos.contains('Oferta aceptada por el socio'))
        assertEquals(409, estado { servicio.definirCondiciones(ID, [:]) })
    }

    @Test
    void laVigenciaLaFijaElParametro() {
        bd.envejecer(10)
        bd.parametroVigencia = 5.0G
        servicio.aceptarOferta(ID, 7L, 1)
        assertEquals(2, externos.consultadas.size())
    }

    @Test
    void sinConsentimientoVigenteNoSeConsultaOtraVez() {
        bd.envejecer(31)
        bd.consentimiento = false
        assertEquals(403, estado { servicio.aceptarOferta(ID, 7L, 1) })
        assertEquals([], externos.consultadas)
    }

    @Test
    void elDesembolsoRevisaLosFiltrosYNoBloqueaUnaAcreditacionEnCurso() {
        bd.documentos += ['CONTRATO', 'PAGARE'].collect { [tipo: it, estado: 'RECIBIDO'] }
        bd.condicion += [aceptadaSocio: true, contratoFirmado: true, pagareFirmado: true]
        bd.envejecer(31)
        externos.centralRespuesta += [demandaJudicial: true]
        assertEquals(409, estado { servicio.desembolsar(ID) })
        assertEquals([], desembolsados)
        bd.solicitud += [estado: 'ACREDITANDO']
        bd.envejecer(31)
        externos.consultadas.clear()
        servicio.desembolsar(ID)
        assertEquals([ID], desembolsados)
        assertEquals([], externos.consultadas)
    }

    // ------------------------------------------------------------------ estado del socio en el core
    @Test
    void unSocioInactivoNoAceptaNiRecibeUnaOfertaHastaQueElCoreLoReactive() {
        bd.socio += [estado: 'INACTIVO']
        estadoCore = 'INACTIVO'
        [{ servicio.aceptarOferta(ID, 7L, 1) }, { servicio.definirCondiciones(ID, [:]) }].each { Closure c ->
            def e = assertThrows(ErrorNegocio, c)
            assertEquals(409, e.estado.value())
            assertTrue(e.message.contains('inactivo'), e.message)
        }
        estadoCore = 'ACTIVO'
        servicio.aceptarOferta(ID, 7L, 1)
        assertEquals('ACTIVO', bd.socio.estado)
        assertTrue(bd.eventos.contains('Oferta aceptada por el socio'))
    }

    @Test
    void unSocioBloqueadoNoSeReactivaPorElCore() {
        bd.socio += [estado: 'BLOQUEADO']
        assertEquals(409, estado { servicio.aceptarOferta(ID, 7L, 1) })
        assertEquals('BLOQUEADO', bd.socio.estado)
    }

    // ------------------------------------------------------------------ fuentes que no informan
    @Test
    void laCentralSinDatosQuedaNoInformadaYNoSeApruebaSola() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '2.2', dictamen: null]
        externos.centralRespuesta = null
        servicio.validarDatosExternos(ID)
        assertFalse(bd.consultas.find { it.fuente == 'CENTRAL_RIESGOS_SEPS' }.informado)
        assertTrue(bd.eventos.any { it.contains('sin información') }, bd.eventos.toString())
        assertFalse(bd.eventos.contains('Buró y central de riesgos consultados'))
        String vector = bd.escrituras.find { it[0] == 'INSERT tb_feature_vector_local' }[1].variables
        assertTrue(vector.contains('"centralInformada":false'), vector)
        def datos = evaluaciones.armarEntrada(ID, bd.solicitud, bd.socio)
        Map ev = evaluaciones.evaluarMotor(datos.entrada as MotorScoring.Entrada, datos.producto as Map, false)
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
    }

    // ------------------------------------------------------------------ datos admisibles
    private Map formulario(Map cambios) {
        bd.solicitud += [estado: 'EN_PROCESO']
        [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo', situacion: [sueldo: 1200],
         actividades: [[condicion: 'EMPLEADO_PUBLICO', tiempoTrabajoMeses: 48]], autorizacion: [:]] + cambios
    }

    @Test
    void cadaDatoImposibleSeRechazaConElNombreDelCampo() {
        Map conyuge = [nombres: 'Ana', apellidos: 'Vega']
        [
            [[actividades: [[condicion: 'OTROS', tiempoTrabajoMeses: 9999]]], 'tiempo de trabajo'],
            [[socio: [correo: 'x@y.zz\r\nBcc: z@y.zz']], 'correo del socio'],
            [[socio: [correo: 'a b@y.zz']], 'correo del socio'],
            [[conyuge: conyuge + [correo: 'x@y.zz\n']], 'correo del cónyuge'],
            [[conyuge: conyuge + [cedula: '123']], 'cédula del cónyuge'],
            [[conyuge: conyuge + [fechaNacimiento: '2999-01-01']], 'fecha de nacimiento del cónyuge'],
            [[socio: [fechaNacimiento: LocalDate.now().minusYears(17).toString()]], 'fecha de nacimiento del socio'],
            [[croquis: [casaLat: 999]], 'latitud de la casa'],
            [[croquis: [negocioLng: -10]], 'longitud del negocio'],
            [[situacion: [sueldo: 999999999]], 'ingresos mensuales'],
        ].each { List caso ->
            String mensaje = rechazo { servicio.crear(formulario(caso[0] as Map), 'AGENCIA') }
            assertTrue(mensaje.contains(caso[1] as String), "${caso[1]}: ${mensaje}")
        }
        assertFalse(bd.escrituras.any { it[0] == 'INSERT tb_solicitud_credito' })
    }

    @Test
    void galapagosEstaDentroDelEcuador() {
        servicio.crear(formulario([croquis: [casaLat: -0.74, casaLng: -90.31]]), 'AGENCIA')
        assertTrue(bd.escrituras.any { it[0] == 'INSERT tb_solicitud_credito' })
    }

    @Test
    void unValorFueraDeEscalaNoBajaLaProbabilidadDelModelo() {
        def motor = new MotorScoring(new MotorScoring.Parametros())
        def con = { BigDecimal ingresos, int meses ->
            motor.glm(new MotorScoring.Entrada(monto: 5000.0G, plazo: 24, tasa: 15.2G, edad: 40, ingresos: ingresos, egresos: 0.0G,
                    tiempoTrabajoMeses: meses)).pd as double
        }
        assertEquals(con(20000.0G, 300), con(999999999.0G, 9999), 1e-12d)
    }

    @Test
    void laFechaDeNacimientoSeCorrigeConLaDelRegistroCivil() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.2']
        externos.rc.fechaNacimiento = '1986-05-10'
        autenticar('jefe.uno', 'JEFE_AGENCIA', 13L)
        rechazo { servicio.corregirFechaNacimiento(ID, [motivo: 'corto']) }
        servicio.corregirFechaNacimiento(ID, [motivo: 'En la cédula 1145525752 consta 10/05/1986 y no 1985-05-10', fechaNacimiento: '1900-01-01'])
        def cambio = bd.escrituras.find { (it[0] as String).contains('fecha_nacimiento = :f') }
        assertEquals(LocalDate.of(1986, 5, 10), cambio[1].f)
        assertTrue(bd.auditorias.contains('CORREGIR_FECHA_NACIMIENTO'))
        String rastro = bd.detallesAuditoria.last()
        assertTrue(rastro.contains('fechaNacimiento') && rastro.contains('En la cédula'), rastro)
        ['1986', '1985', '10/05', '05-10', CEDULA].each { assertFalse(rastro.contains(it), "la bitácora nombra el campo, no su valor: ${rastro}") }
        bd.kycAprobados = 1
        assertEquals(409, estado { servicio.corregirFechaNacimiento(ID, [motivo: 'Otra corrección posterior']) })
        externos.rc = [:]
        bd.kycAprobados = 0
        assertThrows(ErrorIntegracion) { servicio.corregirFechaNacimiento(ID, [motivo: 'Se digitó mal el año en el alta']) }
    }

    // ------------------------------------------------------------------ revisión de Cumplimiento
    private void bloqueada() {
        bd.solicitud += [estado: 'BLOQUEADA', idSubetapa: '1.2', dictamen: null]
        bd.kyc = [resultado: 'RECHAZADO', listaUafe: 'SATISFACTORIO', listaOfac: 'NO_SATISFACTORIO', listaOnu: 'SATISFACTORIO', idUsuario: 11L]
        externos.listas = [uafe: 'SATISFACTORIO', ofac: 'NO_SATISFACTORIO', onu: 'SATISFACTORIO']
    }

    @Test
    void cumplimientoDescartaUnHomonimoYElKycSeRepite() {
        bloqueada()
        autenticar('cumplimiento.uno', 'CUMPLIMIENTO', 14L)
        servicio.resolverCumplimiento(ID, [resultado: 'DESCARTADA', motivo: 'Homónimo: otra fecha de nacimiento'])
        assertEquals(['EN_PROCESO', '1.2'], [bd.solicitud.estado, bd.solicitud.idSubetapa])
        assertTrue(bd.auditorias.contains('REVISION_LISTAS'))
        bd.kyc += [revisionListas: 'DESCARTADA', revisadoPor: 'cumplimiento.uno', motivoRevision: 'Homónimo', fechaRevision: LocalDateTime.now()]
        autenticar('asesor.uno', 'ASESOR', 11L)
        assertEquals('APROBADO', servicio.validarIdentidad(ID, [codigoDactilar: 'V1234E5678']).resultado)
        assertEquals('DESCARTADA', bd.kyc.revisionListas)
    }

    @Test
    void unaCoincidenciaDistintaVuelveABloquear() {
        bloqueada()
        bd.solicitud += [estado: 'EN_PROCESO']
        bd.kyc += [revisionListas: 'DESCARTADA']
        externos.listas += [onu: 'NO_SATISFACTORIO']
        assertTrue(servicio.validarIdentidad(ID, [codigoDactilar: 'V1234E5678']).bloqueada as boolean)
    }

    @Test
    void cumplimientoConfirmaYLaSolicitudQuedaRechazada() {
        bloqueada()
        autenticar('cumplimiento.uno', 'CUMPLIMIENTO', 14L)
        rechazo { servicio.resolverCumplimiento(ID, [resultado: 'CONFIRMADA']) }
        rechazo { servicio.resolverCumplimiento(ID, [resultado: 'OTRA', motivo: 'Motivo suficiente']) }
        servicio.resolverCumplimiento(ID, [resultado: 'CONFIRMADA', motivo: 'Coincide con la persona listada'])
        assertEquals('RECHAZADA', bd.solicitud.estado)
    }

    @Test
    void elMotivoDeLaRevisionSoloLoLeeCumplimiento() {
        bloqueada()
        autenticar('cumplimiento.uno', 'CUMPLIMIENTO', 14L)
        servicio.resolverCumplimiento(ID, [resultado: 'CONFIRMADA', motivo: 'Coincide con la persona listada'])
        assertFalse(bd.detalles.any { it.contains('persona listada') }, 'el historial lo lee todo el personal')
        bd.kyc += [motivoRevision: 'Coincide con la persona listada']
        ['ASESOR', 'JEFE_AGENCIA', 'ADMIN'].each { String rol ->
            autenticar('otra.persona', rol, 20L)
            assertNull(servicio.expedienteCompleto(ID).motivoRevision, rol)
        }
        autenticar('cumplimiento.uno', 'CUMPLIMIENTO', 14L)
        assertEquals('Coincide con la persona listada', servicio.expedienteCompleto(ID).motivoRevision)
    }

    @Test
    void quienHizoElKycNoLoResuelveYSoloCumplimientoTieneLaAccion() {
        bloqueada()
        autenticar('cumplimiento.uno', 'CUMPLIMIENTO', 11L)
        assertEquals(403, estado { servicio.resolverCumplimiento(ID, [resultado: 'DESCARTADA', motivo: 'Motivo suficiente']) })
        def m = SolicitudController.declaredMethods.find { it.getAnnotation(PutMapping)?.value()?.toList() == ['/{id}/cumplimiento'] }
        assertNotNull(m)
        assertEquals("hasRole('CUMPLIMIENTO')", m.getAnnotation(PreAuthorize).value())
        def f = SolicitudController.declaredMethods.find { it.getAnnotation(PutMapping)?.value()?.toList() == ['/{id}/fecha-nacimiento'] }
        assertEquals("hasRole('JEFE_AGENCIA')", f.getAnnotation(PreAuthorize).value())
    }

    @Test
    void sinRespuestaDeLasListasNoHayNiCoincidenciaNiDescarte() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.2']
        externos.listas = null
        assertThrows(ErrorIntegracion) { servicio.validarIdentidad(ID, [codigoDactilar: 'V1234E5678']) }
        assertEquals('EN_PROCESO', bd.solicitud.estado)
        assertFalse(bd.escrituras.any { it[0] == 'INSERT tb_validacion_kyc' })
    }

    // ------------------------------------------------------------------ cuentas
    @Test
    void soloLasCuentasActivasCuentanComoAhorro() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '2.1']
        cuentas = ['ACTIVA', 'BLOQUEADA', 'CERRADA'].collect { [tipo: 'AHORRO_VISTA', numero: it, estado: it, saldo: 100] }
        servicio.validarDatosInternos(ID)
        assertEquals(0, (bd.escrituras.find { it[0] == 'INSERT tb_datos_internos' }[1].saldo_ahorros as BigDecimal) <=> 100.0G)
    }

    // ------------------------------------------------------------------ firmas y documentos
    @Test
    void lasFirmasSonBooleanasYNoSeDeshacen() {
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        ['false', 1, null].each { Object v ->
            assertTrue(rechazo { servicio.formalizar(ID, [version: 1, contratoFirmado: v]) }.contains('contratoFirmado'))
        }
        bd.condicion += [aceptadaSocio: true, contratoFirmado: true, pagareFirmado: true]
        assertEquals(409, estado { servicio.formalizar(ID, [version: 1, contratoFirmado: false]) })
        assertEquals(409, estado { servicio.formalizar(ID, [version: 1, pagareFirmado: false]) })
        servicio.formalizar(ID, [version: 1])
        def cambio = bd.escrituras.find { (it[0] as String).contains('contrato_firmado = :c') }
        assertEquals([true, true], [cambio[1].c, cambio[1].p])
    }

    @Test
    void sinContratoYPagareNoSeDesembolsaNiSeLegaliza() {
        bd.condicion += [aceptadaSocio: true, contratoFirmado: true, pagareFirmado: true]
        bd.documentos << [tipo: 'CONTRATO', estado: 'RECIBIDO']
        bd.documentos << [tipo: 'PAGARE', estado: 'RECHAZADO']
        def e = assertThrows(ErrorNegocio) { servicio.desembolsar(ID) }
        assertEquals([409, 'FALTA_DOCUMENTO'], [e.estado.value(), e.codigo])
        bd.solicitud += [estado: 'DESEMBOLSADA']
        assertEquals('FALTA_DOCUMENTO', assertThrows(ErrorNegocio) { servicio.legalizar(ID) }.codigo)
        assertEquals([[], []], [desembolsados, bd.llamadas])
        bd.documentos << [tipo: 'PAGARE', estado: 'RECIBIDO']
        servicio.legalizar(ID)
        assertEquals(['pkg_credito.legalizar_pagare'], bd.llamadas)
    }

    // ------------------------------------------------------------------ oferta aceptada que pasa al comité
    @Test
    void laOfertaAceptadaQueSuperaElUmbralPasaAlComiteYSeAnulaLaAceptacion() {
        bd.condicion += [aceptadaSocio: true]
        assertEquals(409, estado { servicio.derivarComite(ID, [:]) })
        bd.enTramite = 18000.0G
        servicio.derivarComite(ID, [:])
        assertEquals('EN_COMITE', bd.solicitud.estado)
        assertFalse(bd.condicion.aceptadaSocio as boolean)
        assertTrue(bd.eventos.contains('Aceptación anterior anulada'))
        assertTrue(bd.auditorias.contains('ANULAR_ACEPTACION'))
    }

    @Test
    void unCasoFirmadoSoloVuelveAlComiteSiLaInformacionActualImpideDesembolsar() {
        bd.condicion += [aceptadaSocio: true, contratoFirmado: true, pagareFirmado: true]
        bd.documentos += ['CONTRATO', 'PAGARE'].collect { [tipo: it, estado: 'VALIDADO'] }
        assertEquals(409, estado { servicio.derivarComite(ID, [:]) })
        bd.consultas = bd.consultas.collect { it.fuente == 'CENTRAL_RIESGOS_SEPS' ? it + [enDemandaJudicial: true] : it }
        assertEquals(409, estado { servicio.desembolsar(ID) })
        servicio.derivarComite(ID, [:])
        assertEquals(['EN_COMITE', false, false], [bd.solicitud.estado, bd.condicion.contratoFirmado, bd.condicion.aceptadaSocio])
        assertTrue(bd.documentos.findAll { it.tipo in ['CONTRATO', 'PAGARE'] }.every { it.estado == 'RECHAZADO' })
        assertTrue(bd.auditorias.contains('ANULAR_FIRMAS'))
    }

    @Test
    void conSoloElPagareFirmadoNoSeDesisteYElComiteLoAnula() {
        bd.condicion += [aceptadaSocio: true, contratoFirmado: false, pagareFirmado: true, garantiasConstituidas: true]
        assertEquals(409, estado { servicio.desistir(ID, [estado: 'DESISTIDA']) })
        bd.consultas = bd.consultas.collect { it.fuente == 'CENTRAL_RIESGOS_SEPS' ? it + [enDemandaJudicial: true] : it }
        servicio.derivarComite(ID, [:])
        assertEquals(['EN_COMITE', false], [bd.solicitud.estado, bd.condicion.pagareFirmado])
        assertNotNull(bd.escrituras.find { (it[0] as String).contains("garantias_constituidas = 'N'") })
    }

    @Test
    void noSeFirmaLoQueConLaInformacionActualNoSePodriaDesembolsar() {
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        bd.condicion += [aceptadaSocio: true]
        bd.consultas = bd.consultas.collect { it.fuente == 'CENTRAL_RIESGOS_SEPS' ? it + [enDemandaJudicial: true] : it }
        assertEquals(409, estado { servicio.formalizar(ID, [version: 1, contratoFirmado: true, pagareFirmado: true, firmasValidadas: true]) })
        assertNull(bd.escrituras.find { (it[0] as String).contains('contrato_firmado = :c') })
    }

    @Test
    void elDictamenSeMideSobreLaOfertaYNoSobreLoSolicitado() {
        bd.solicitud += [montoSolicitado: 45000.0G, plazoMeses: 60]
        bd.decision += [instancia: 'COMITE']
        Map loSolicitado = bd.condicion + [montoAprobado: 45000.0G, plazoMeses: 60]
        assertEquals(409, estado { evaluaciones.exigirSinImpedimentos(ID, bd.solicitud, loSolicitado, null, bd.decision) })
        evaluaciones.exigirSinImpedimentos(ID, bd.solicitud, bd.condicion, null, bd.decision)
    }

    @Test
    void elComiteApruebaUnRechazoPorRiesgoImpugnadoPeroNoUnFiltroObjetivo() {
        bd.evaluacion = [pdInterna: 0.9G, modelo: 'xgb+glm-v15', detalle: [veredicto: MotorScoring.RECHAZO_RIESGO]]
        bd.consultas = bd.consultas.collect { it.fuente == 'BURO_CREDITO' ? it + [scoreBuro: 300] : it }
        def exige = { evaluaciones.exigirSinImpedimentos(ID, bd.solicitud, bd.condicion, null, bd.decision) }
        bd.decision += [instancia: 'COMITE']
        assertEquals(409, estado(exige))                            // el dictamen que vio el comité no era un rechazo
        bd.decision += [instancia: 'MATRIZ_AUTOMATICA', veredictoMaestro: 'RECHAZADO']
        assertEquals(409, estado(exige))                            // no lo decidió el comité
        bd.automatica = bd.decision
        bd.decision += [instancia: 'COMITE']
        assertEquals(409, estado(exige))                            // el comité también lo rechazó
        bd.decision += [veredictoMaestro: 'APROBADO']
        exige()
        bd.evaluacion += [detalle: [veredicto: 'RECHAZO POR CAPACIDAD']]
        assertEquals(409, estado(exige))                            // el comité revisó otra causa, no el riesgo
        bd.evaluacion += [detalle: [veredicto: MotorScoring.RECHAZO_RIESGO]]
        bd.consultas = bd.consultas.collect { it.fuente == 'CENTRAL_RIESGOS_SEPS' ? it + [enDemandaJudicial: true] : it }
        assertEquals(409, estado(exige))
    }

    @Test
    void sinAutorizacionVigenteNoSeAceptaNiSeDefinenCondiciones() {
        bd.consentimiento = false
        [{ servicio.aceptarOferta(ID, 7L, 1) }, { servicio.definirCondiciones(ID, [:]) }].each { Closure c ->
            assertEquals(403, estado(c))
        }
        assertEquals([], desembolsados)
    }

    @Test
    void siFaltaUnaDeLasDosFuentesLasConsultasNoEstanVigentes() {
        assertFalse(evaluaciones.consultasVencidas(ID))
        bd.consultas = bd.consultas.findAll { it.fuente == 'BURO_CREDITO' }
        assertTrue(evaluaciones.consultasVencidas(ID))
    }

    @Test
    void unaFechaIlegibleDelRegistroCivilEsUnFalloDeIntegracion() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.2']
        externos.rc += [fechaNacimiento: '10/05/1986']
        autenticar('jefe.uno', 'JEFE_AGENCIA', 13L)
        assertThrows(ErrorIntegracion) { servicio.corregirFechaNacimiento(ID, [motivo: 'Cédula revisada en ventanilla']) }
    }

    @Test
    void dosSolicitudesEnCursoNoCancelanLaMismaOperacion() {
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        bd.condicion += [aceptadaSocio: true]
        bd.origenRepetido = true
        def e = assertThrows(ErrorNegocio) { servicio.formalizar(ID, [version: 1]) }
        assertEquals(409, e.estado.value())
        assertTrue(e.message.contains('operación de origen'), e.message)
        assertNull(bd.escrituras.find { (it[0] as String).contains('contrato_firmado = :c') })
    }

    // ------------------------------------------------------------------ estructura del cuerpo y respaldos tardíos
    @Test
    void unaSeccionConOtroTipoSeRechazaConSuNombre() {
        [
            [actividades: ['texto']], [actividades: 'texto'], [referencias: [:]], [bienes: [1]], [socio: 'x'], [conyuge: []],
            [situacion: 'x'], [croquis: [1]], [autorizacion: 'si'], [declaraciones: []],
        ].each { Map caso ->
            String campo = caso.keySet().first()
            assertTrue(rechazo { servicio.crear(formulario(caso), 'AGENCIA') }.contains(campo), campo)
        }
        assertEquals([], bd.escrituras)
    }

    @Test
    void unCampoConUnObjetoOUnaListaSeRechazaConSuNombre() {
        Map actividad = [condicion: 'EMPLEADO_PUBLICO', tiempoTrabajoMeses: 48]
        [
            destino    : [destino: [a: 1]], observaciones: [observaciones: ['x']], cedula: [cedula: [CEDULA]],
            empresa    : [actividades: [actividad + [empresa: [a: 1]]]], barrio: [socio: [barrio: ['x']]],
            apellidos  : [conyuge: [nombres: 'Ana', apellidos: [a: 1]]], descripcion: [bienes: [[tipo: 'CASA', descripcion: [1], valorComercial: 1]]],
            nombre     : [referencias: [[tipo: 'PERSONAL', nombre: [a: 1]]]], sueldo: [situacion: [sueldo: [1]]],
            casaLat    : [croquis: [casaLat: [1]]], esPep: [declaraciones: [esPep: [a: 1]]],
        ].each { String campo, Map caso ->
            String mensaje = rechazo { servicio.crear(formulario(caso), 'AGENCIA') }
            assertTrue(mensaje.contains(campo), "${campo}: ${mensaje}")
        }
        assertEquals([], bd.escrituras)
    }

    @Test
    void laGarantiaDeLaOfertaEsUnaDeLasAdmitidas() {
        ['OTRA', '', 'x' * 30, [a: 1]].each { Object tipo ->
            assertTrue(rechazo { servicio.definirCondiciones(ID, [tipoGarantia: tipo]) }.contains('garantía'), "${tipo}")
        }
        assertEquals([], bd.escrituras)
    }

    @Test
    void lasGarantiasConstituidasSeDeclaranConUnBooleano() {
        autenticar('operaciones.uno', 'OPERACIONES', 15L)
        ['false', 'N', 1].each { Object v ->
            assertTrue(rechazo { servicio.formalizar(ID, [version: 1, garantiasConstituidas: v]) }.contains('garantiasConstituidas'), "${v}")
        }
    }

    @Test
    void trasElDesembolsoSoloEntranContratoYPagareMientrasNoSeLegalice() {
        autenticar('asesor.uno', 'ASESOR', 11L)
        bd.solicitud += [estado: 'DESEMBOLSADA', idSubetapa: '6.1']
        def archivo = new org.springframework.mock.web.MockMultipartFile('archivo', 'd.pdf', 'application/pdf', '%PDF-1.7'.bytes)
        servicio = conNube()
        servicio.registrarDocumento(ID, 'PAGARE', archivo)
        assertTrue(bd.escrituras.any { it[0] == 'INSERT tb_documento' })
        assertEquals(409, estado { servicio.registrarDocumento(ID, 'CEDULA', archivo) })
        bd.condicion += [fechaLegalizacion: LocalDateTime.now()]
        assertEquals(409, estado { servicio.registrarDocumento(ID, 'CONTRATO', archivo) })
    }

    private static final Map<String, byte[]> CABECERAS = [
        'application/pdf': '%PDF-1.7\n'.bytes, 'image/jpeg': [0xFF, 0xD8, 0xFF, 0xE0, 0, 16] as byte[],
        'image/png': [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0] as byte[], 'image/webp': 'RIFF\0\0\0\0WEBPVP8 '.bytes]

    private static archivo(String nombre, String mime, byte[] contenido) {
        new org.springframework.mock.web.MockMultipartFile('archivo', nombre, mime, contenido)
    }

    private ErrorNegocio rechazoDe(String tipo, Object archivo) { assertThrows(ErrorNegocio) { servicio.registrarDocumento(ID, tipo, archivo) } }

    @Test
    void elContenidoDelDocumentoDebeCorresponderASuTipo() {
        autenticar('asesor.uno', 'ASESOR', 11L)
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.3']
        servicio = conNube()
        CABECERAS.each { String mime, byte[] real ->
            [archivo('a.png', mime, 'MZ\u0090\0'.getBytes('ISO-8859-1')), archivo('a.png', mime, 'x'.bytes),
             archivo('a.png', mime, CABECERAS.find { it.key != mime }.value)].each {
                def e = rechazoDe('CEDULA', it)
                assertEquals([422, 'ARCHIVO_NO_VALIDO'], [e.estado.value(), e.codigo], mime)
            }
        }
        assertFalse(bd.escrituras.any { it[0] == 'INSERT tb_documento' })
        CABECERAS.each { String mime, byte[] real -> servicio.registrarDocumento(ID, 'CEDULA', archivo('foto.v2.exe', mime, real)) }
        assertEquals(['foto_v2.pdf', 'foto_v2.jpg', 'foto_v2.png', 'foto_v2.webp'],
                bd.escrituras.findAll { it[0] == 'INSERT tb_documento' }.collect { (it[1] as Map).nombre_archivo })
    }

    @Test
    void laAppNoSubeDocumentosInternos() {
        autenticar('1145525752', 'SOCIO', 40L)
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.3']
        servicio = conNube()
        ['CONTRATO', 'PAGARE', 'RESPALDO_GARANTIA'].each {
            def e = rechazoDe(it, archivo('d.pdf', 'application/pdf', CABECERAS['application/pdf']))
            assertEquals([422, 'TIPO_NO_PERMITIDO'], [e.estado.value(), e.codigo], it)
        }
        servicio.registrarDocumento(ID, 'ROL_PAGOS', archivo('d.pdf', 'application/pdf', CABECERAS['application/pdf']))
        assertEquals(1, bd.escrituras.count { it[0] == 'INSERT tb_documento' })
    }

    @Test
    void unArchivoConAmenazaOSinRevisarNoSeGuarda() {
        autenticar('asesor.uno', 'ASESOR', 11L)
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.3']
        servicio = conNube()
        def pdf = archivo('d.pdf', 'application/pdf', ('%PDF-1.7 ' + new String(AntivirusTest.eicar())).bytes)
        servicio.antivirus = { byte[] b -> new String(b).contains('EICAR') ? 'Eicar-Test-Signature' : null } as ec.coop.pjl.credito.integracion.Antivirus
        assertEquals('ARCHIVO_NO_VALIDO', rechazoDe('CEDULA', pdf).codigo)
        servicio.antivirus = new ec.coop.pjl.credito.integracion.ClamAv('127.0.0.1', new ServerSocket(0).withCloseable { it.localPort }, 500)
        assertEquals([503, 'ANTIVIRUS_NO_DISPONIBLE'], rechazoDe('CEDULA', pdf).with { [it.estado.value(), it.codigo] })
        assertFalse(bd.escrituras.any { it[0] == 'INSERT tb_documento' })
    }

    private SolicitudServicio conNube() {
        def nube = new ec.coop.pjl.credito.integracion.NubePrivadaCliente('http://127.0.0.1:1', new PoliticaIntegracion(100, 100, 0, 0)) {
            @Override
            String guardarDocumento(String cedula, Long id, String nombre, byte[] contenido, String mime) { 'nube-privada://x' }
        }
        new SolicitudServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), null, evaluaciones, null, externos, nube, null, null, null)
    }

    @Test
    void elKycDiceSiLoQueNoCoincideEsLaFechaDeNacimiento() {
        bd.solicitud += [estado: 'EN_PROCESO', idSubetapa: '1.2']
        externos.rc.fechaNacimiento = '1986-05-10'
        assertTrue(servicio.validarIdentidad(ID, [codigoDactilar: 'V1234E5678']).fechaNacimientoDifiere as boolean)
        externos.rc.fechaNacimiento = '1985-05-10'
        assertFalse(servicio.validarIdentidad(ID, [codigoDactilar: 'V1234E5678']).fechaNacimientoDifiere as boolean)
    }
}
