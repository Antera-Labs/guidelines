package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Valida reglas de negocio en servidor para recepción de solicitudes (agencia y móvil), evaluación con ingresos
 * nulos o ausentes, límite por socio en Nanocrédito y aceptación de ofertas versionadas, control de plazo contra
 * dictamen, y reglas de cobranza (demanda, acuerdos de pago, alertas, concurrencia y visitas).
 */
class ValidacionesServidorTest {

    static final String CEDULA = '1145525752'
    static final String CEDULA_MASCARA = '******5752'

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void autenticar(String usuario, String rol, Long idUsuario, Long idSocio = null) {
        def builder = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject(usuario)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol)
                .claim('nombre', usuario)
                .claim('idUsuario', idUsuario)
        if (idSocio != null) builder.claim('idSocio', idSocio)
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(builder.build())
    }

    // =========================================================================
    // 1. Importes negativos devuelven 422 en agencia y móvil (croquis sigue admitiendo negativos)
    // =========================================================================
    @Test
    void importesNegativosDevuelven422EnAgenciaYMovil() {
        def bd = new RecepcionSolicitudTest.BdFalsa()
        def socios = new SocioRepositorio(bd)
        def solicitudes = new SolicitudServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
                null, null, null, null, new ConsentimientoServicio(bd, socios), null, null)
        MockMvc mvcAgencia = MockMvcBuilders.standaloneSetup(new SolicitudController(solicitudes, new SolicitudRepositorio(bd)))
                .setControllerAdvice(new ManejoErrores()).build()
        MockMvc mvcMovil = MockMvcBuilders.standaloneSetup(
                new MovilController(solicitudes, new SolicitudRepositorio(bd), null, null, socios, null, null, null))
                .setControllerAdvice(new ManejoErrores()).build()

        // Agencia: cada importe negativo en situación financiera responde 422
        ['gastosFinancieros', 'sueldo', 'alimentacion', 'deudasSfnConsumo', 'bancos'].each { String campo ->
            Map body = [
                cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital',
                actividades: [[condicion: 'EMPLEADO_PRIVADO']],
                situacion: [(campo): -100],
            ]
            def resp = mvcAgencia.perform(post('/api/v1/solicitudes').contentType(MediaType.APPLICATION_JSON)
                    .content(JsonOutput.toJson(body))).andReturn().response
            assertEquals(422, resp.status, "Agencia debe rechazar ${campo} negativo")
        }

        // Móvil: importes negativos en ingresos, egresos, ahorros o deudas responden 422
        autenticar(CEDULA, 'SOCIO', 50L, 7L)
        List<Map> casosMovil = [
            [ingresos: [principal: -500]],
            [egresos: [deudas: -80]],
            [egresos: [alimentacion: -10]],
            [ahorros: -1],
            [deudas: -200],
        ]
        casosMovil.each { Map cambio ->
            Map body = [
                idProducto: 1, monto: 1000, plazoMeses: 12, destino: 'Personal', declaraLicitud: true,
                actividad: [condicion: 'EMPLEADO_PRIVADO', tiempoTrabajoMeses: 24],
                ingresos: [principal: 1200], egresos: [alimentacion: 200, deudas: 50],
            ] + cambio
            def resp = mvcMovil.perform(post('/api/v1/movil/solicitudes').contentType(MediaType.APPLICATION_JSON)
                    .content(JsonOutput.toJson(body))).andReturn().response
            Map json = new JsonSlurper().parseText(resp.getContentAsString(StandardCharsets.UTF_8)) as Map
            assertEquals(422, resp.status, "Móvil debe rechazar ${cambio}: ${json}")
        }
        assertEquals([], bd.efectos)
    }

    // =========================================================================
    // 2. Ingreso en cero o ausente nunca termina en APROBADO y el envío del socio no marca VALIDADO
    // =========================================================================
    @Test
    void ingresoEnCeroOAusenteNuncaApruebaYEnvioSocioNoMarcaDocumentosValidados() {
        BigDecimal sueldoDeclarado = 0.0G
        boolean documentosValidados = false
        def bd = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map p = [:]) {
                if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                    return [[idSolicitud: 80L, idSocio: 7L, idProducto: 1L, idEtapa: 1, idSubetapa: '1.3',
                             estado: 'EN_PROCESO', dictamen: null, idConsentimiento: 3L,
                             montoSolicitado: 2000.0G, plazoMeses: 12]]
                }
                if (sql.contains('FROM v_bandeja_solicitudes')) {
                    return [[idSolicitud: 80L, idSubetapa: '2.2', estado: 'EN_PROCESO']]
                }
                if (sql.contains('FROM tb_socio')) {
                    return [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1990, 5, 10),
                             estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA']]
                }
                if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 3L]]
                if (sql.contains('FROM tb_validacion_kyc')) {
                    return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
                }
                if (sql.contains('FROM tb_documento')) {
                    return ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { String t ->
                        [idDocumento: 1L, tipo: t, nombreArchivo: "${t}.pdf".toString(), estado: 'RECIBIDO']
                    }
                }
                if (sql.contains('FROM tb_situacion_financiera')) {
                    return [[totalIngresos: sueldoDeclarado, sueldo: sueldoDeclarado, totalEgresos: 0.0G, gastosFinancieros: 0.0G,
                             totalActivos: 15000.0G, totalPasivos: 0.0G]]
                }
                if (sql.contains('FROM tb_datos_internos')) {
                    return [[antiguedadMeses: 36, saldoAhorros: 500.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 10000.0G,
                             creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
                }
                if (sql.contains('FROM tb_consulta_externa')) {
                    return [[fuente: 'BURO_CREDITO', fechaConsulta: java.time.LocalDateTime.now(), scoreBuro: 850, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G,
                             peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N'],
                            [fuente: 'CENTRAL_RIESGOS_SEPS', fechaConsulta: java.time.LocalDateTime.now(), deudaVencida: 0.0G, cuotaMensualSfn: 0.0G]]
                }
                if (sql.contains('FROM v_tarifario')) {
                    return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo',
                             tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
                }
                if (sql.contains('FROM tb_actividad_economica')) {
                    return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 36]]
                }
                []
            }

            @Override
            Object valor(String sql, Map p = [:]) {
                if (sql.contains('FROM tb_credito')) return 0
                if (sql.contains('FROM tb_condicion_credito')) return 0
                if (sql.contains('MAX(tiempo_trabajo_meses)')) return 36
                null
            }

            @Override
            int ejecutar(String sql, Map p = [:]) {
                if (sql.contains("UPDATE tb_documento SET estado = 'VALIDADO'")) documentosValidados = true
                1
            }

            @Override
            Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { 1L }

            @Override
            void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {}

            @Override
            void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {}
        }

        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def eval = new EvaluacionServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(), new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno)

        // Incluso con depósito a plazo de $10,000 (póliza A17), ingreso en cero no imputa $460 ni aprueba automáticamente
        Map sol = [idSolicitud: 80L, idSocio: 7L, idProducto: 1L, montoSolicitado: 2000.0G, plazoMeses: 12]
        Map socio = [idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1990, 5, 10),
                     estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA']
        Map datos = eval.armarEntrada(80L, sol, socio)
        MotorScoring.Entrada e = datos.entrada as MotorScoring.Entrada
        assertEquals(0, 0.0G.compareTo(e.ingresos))
        Map ev = eval.evaluarMotor(e, datos.producto as Map, false)
        assertNotEquals('APROBADO', ev.dictamen)

        // Envío desde rol SOCIO en CU-2.1 no marca tb_documento como VALIDADO
        def coreStub = new CoreBancarioCliente('http://localhost', new PoliticaIntegracion(1000, 2000, 0, 0)) {
            @Override Map socio(String cedula) { [estado: 'ACTIVO', antiguedadMeses: 36, cuentas: [], historial: [comportamiento: 'EXCELENTE']] }
        }
        def solServ = new SolicitudServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
                eval, coreStub, null, null, null, null, null)
        autenticar(CEDULA, 'SOCIO', 50L, 7L)
        solServ.validarDatosInternos(80L)
        assertFalse(documentosValidados, 'El autoservicio del socio no debe marcar documentos como VALIDADO')
    }

    // =========================================================================
    // 3, 5 y 6. Límite de Nanocrédito por socio, revalidación al aceptar, versión de oferta y plazo máximo
    // =========================================================================
    @Test
    void limiteNanocreditoPorSocioVersionOfertaYPlazoMaximoDelDictamen() {
        int activasNano = 0
        BigDecimal cuotaOtrasAceptadas = 0.0G
        BigDecimal capitalOtrasNano = 0.0G
        int versionCondicion = 2
        boolean bloqueadoSocio = false
        final List<String> ordenBloqueos = []
        final List<Map<String, Object>> auditorias = []

        def bd = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map p = [:]) {
                if (sql.contains('FROM v_tarifario')) {
                    return [[idProducto: 25L, nombre: 'Nanocrédito Digital', segmento: 'MICROCREDITO',
                             subsegmento: MotorNanocredito.SUBSEGMENTO, tasaReferencial: 15.60G,
                             montoMinimo: 50.0G, montoMaximo: 500.0G, plazoMaximoMeses: 6,
                             parametrosJson: MotorScoringTest.producto25().parametrosJson]]
                }
                if (sql.contains('FROM tb_socio WHERE id_socio = :id FOR UPDATE')) {
                    bloqueadoSocio = true
                    ordenBloqueos << 'SOCIO'
                    return [[idSocio: 7L]]
                }
                if (sql.contains('FROM tb_socio')) {
                    return [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', agencia: 'Loja Centro',
                             fechaNacimiento: LocalDate.of(1992, 6, 15), estadoCivil: 'CASADO', sexo: 'M',
                             cargasFamiliares: 0, provincia: 'LOJA']]
                }
                if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 3L]]
                if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                    if (sql.contains('FOR UPDATE')) ordenBloqueos << 'SOLICITUD'
                    return [[idSolicitud: 91L, idSocio: 7L, idProducto: 25L, idEtapa: 5, idSubetapa: '5.1',
                             estado: 'APROBADA', dictamen: 'APROBADO', idConsentimiento: 3L,
                             montoSolicitado: 300.0G, plazoMeses: 4]]
                }
                if (sql.contains('FROM v_bandeja_solicitudes') || sql.contains('FROM v_expediente_solicitud')) {
                    return [[idSolicitud: 91L, estado: 'APROBADA', idSubetapa: '5.1']]
                }
                if (sql.contains('FROM tb_condicion_credito')) {
                    return [[idSolicitud: 91L, montoAprobado: 300.0G, plazoMeses: 4, tasaNominal: 15.60G,
                             cuotaMensual: 77.45G, aceptadaSocio: false, contratoFirmado: false, version: versionCondicion]]
                }
                if (sql.contains("evento = 'Expediente validado'")) {
                    return [[n: 1]]
                }
                if (sql.contains('FROM tb_decision')) {
                    // Sin antigüedad mínima parametrizada el Nanocrédito solo se aprueba en comité
                    return [[instancia: 'COMITE', veredictoMaestro: 'APROBADO', montoAprobado: 300.0G, plazo: 4]]
                }
                if (sql.contains('FROM tb_documento')) return ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { [tipo: it, estado: 'VALIDADO'] }
                if (sql.contains('FROM tb_situacion_financiera')) {
                    return [[totalIngresos: 600.0G, sueldo: 600.0G, totalEgresos: 200.0G, gastosFinancieros: 0.0G,
                             totalActivos: 5000.0G, totalPasivos: 0.0G]]
                }
                if (sql.contains('FROM tb_datos_internos')) {
                    return [[antiguedadMeses: 12, saldoAhorros: 200.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
                             creditosCancelados: 1, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
                }
                if (sql.contains('FROM tb_consulta_externa')) {
                    return [[fuente: 'BURO_CREDITO', fechaConsulta: java.time.LocalDateTime.now(), scoreBuro: 820, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G,
                             peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N'],
                            [fuente: 'CENTRAL_RIESGOS_SEPS', fechaConsulta: java.time.LocalDateTime.now(), deudaVencida: 0.0G, cuotaMensualSfn: 0.0G]]
                }
                if (sql.contains('FROM tb_validacion_kyc')) {
                    return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
                }
                if (sql.contains('FROM tb_actividad_economica')) {
                    return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 24]]
                }
                []
            }

            @Override
            Object valor(String sql, Map p = [:]) {
                if (sql.contains("evento = 'Expediente validado'")) return 1
                if (sql.contains('FROM tb_solicitud_credito') && sql.contains("estado IN ('EN_PROCESO'")) return activasNano
                if (sql.contains('SUM(c.cuota_mensual)')) return cuotaOtrasAceptadas
                if (sql.contains('SUM(c.monto_aprobado)')) return capitalOtrasNano
                if (sql.contains('FROM tb_credito')) return 0.0G
                if (sql.contains('MAX(tiempo_trabajo_meses)')) return 24
                null
            }

            @Override
            int ejecutar(String sql, Map p = [:]) { 1 }

            @Override
            Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
                if (tabla == 'tb_solicitud_credito') activasNano++
                91L
            }

            @Override
            void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {}

            @Override
            void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {
                auditorias << [usuario: usuario, accion: accion, entidad: entidad, idEntidad: idEntidad, detalle: detalle]
            }
        }

        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def socios = new SocioRepositorio(bd)
        def eval = new EvaluacionServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(), new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno)
        def serv = new SolicitudServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
                eval, null, null, null, new ConsentimientoServicio(bd, socios), null, null)

        // Punto 3a: primera solicitud de Nanocrédito se crea y bloquea al socio; segunda simultánea responde 409
        Map form = [cedula: CEDULA, idProducto: 25, monto: 300, plazoMeses: 4, destino: 'Capital',
                    actividades: [[condicion: 'EMPLEADO_PRIVADO']], situacion: [sueldo: 600]]
        serv.crear(form, 'MOVIL')
        assertTrue(bloqueadoSocio)
        assertEquals(409, assertThrows(ErrorNegocio) { serv.crear(form, 'MOVIL') }.estado.value())

        // Punto 6: definirCondiciones rechaza plazo mayor al del dictamen final (4 meses)
        autenticar('analista.uno', 'ANALISTA', 10L)
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.definirCondiciones(91L, [montoAprobado: 300, plazoMeses: 6])
        }.estado.value())

        def factor = new SegundoFactorFalso()
        serv.segundoFactor = factor

        // Punto 5: aceptarOferta sin versión → 422; versión anterior (1 vs 2) → 409
        autenticar(CEDULA, 'SOCIO', 50L, 7L)
        assertEquals(422, assertThrows(ErrorNegocio) { serv.aceptarOferta(91L, 7L, null) }.estado.value())
        assertEquals(409, assertThrows(ErrorNegocio) { serv.aceptarOferta(91L, 7L, 1) }.estado.value())

        assertEquals([], factor.pedidos, 'una oferta que no se puede aceptar no gasta la confirmación')
        // Sin el segundo factor no se acepta; se pide por el monto aprobado de esta versión
        factor.rechaza = true
        assertEquals('SEGUNDO_FACTOR_REQUERIDO', assertThrows(ErrorNegocio) { serv.aceptarOferta(91L, 7L, 2, [idReto: 'r']) }.codigo)
        assertEquals([7L, 'ACEPTACION', 91L, 300.0G, [idReto: 'r']], factor.pedidos.last())
        assertTrue(!auditorias.any { it.accion == 'ACEPTAR_OFERTA' })
        factor.rechaza = false

        // Punto 3b: si otra oferta ya compromete $300 de cupo Nanocrédito, aceptar $300 adicionales excede el tope ($500) → 409
        capitalOtrasNano = 300.0G
        assertEquals(409, assertThrows(ErrorNegocio) { serv.aceptarOferta(91L, 7L, 2) }.estado.value())

        // Con cupo disponible y versión vigente (2): acepta y audita monto, plazo, tasa y cuota
        capitalOtrasNano = 0.0G
        ordenBloqueos.clear()
        serv.aceptarOferta(91L, 7L, 2)
        assertEquals(['SOCIO', 'SOLICITUD'], ordenBloqueos)
        Map auditAceptar = auditorias.find { it.accion == 'ACEPTAR_OFERTA' }
        assertNotNull(auditAceptar)
        String det = auditAceptar.detalle as String
        assertTrue(det.contains('v2') && det.contains('monto=300.0') && det.contains('plazo=4')
                && det.contains('tasa=15.60') && det.contains('cuota=77.45'), det)

        // Formalización alineada: sin versión → 422; versión obsoleta → 409; mismo orden de bloqueo (SOCIO -> SOLICITUD)
        auditorias.clear()
        bloqueadoSocio = false
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.formalizar(91L, [contratoFirmado: false, pagareFirmado: false])
        }.estado.value())
        assertEquals(409, assertThrows(ErrorNegocio) {
            serv.formalizar(91L, [contratoFirmado: false, pagareFirmado: false, version: 1])
        }.estado.value())
        capitalOtrasNano = 300.0G
        assertEquals(409, assertThrows(ErrorNegocio) {
            serv.formalizar(91L, [contratoFirmado: false, pagareFirmado: false, version: 2])
        }.estado.value())
        assertTrue(bloqueadoSocio)
        capitalOtrasNano = 0.0G
        ordenBloqueos.clear()
        serv.formalizar(91L, [contratoFirmado: false, pagareFirmado: false, version: 2])
        assertEquals(['SOCIO', 'SOLICITUD'], ordenBloqueos)
        Map auditFormAceptar = auditorias.find { it.accion == 'ACEPTAR_OFERTA' }
        assertNotNull(auditFormAceptar)
        assertTrue((auditFormAceptar.detalle as String).contains('v2')
                && (auditFormAceptar.detalle as String).contains('monto=300.0'))
    }

    // =========================================================================
    // 4, 7, 8, 9 y 10. Cobranza: DEMANDA, alertas, doble ejecución, visitas y ACUERDO_PAGO
    // =========================================================================
    @Test
    void controlesDeCobranzaAlertasYVisitas() {
        boolean forzarUpdateCero = false
        String sqlVisitas = null
        Map paramsVisitas = null
        final List<Map<String, Object>> auditorias = []
        final Map<Long, Map<String, Object>> creditos = [
            1L: [idCredito: 1L, estado: 'VIGENTE', faseCobranza: 'TEMPRANA', diasMora: 45],
            2L: [idCredito: 2L, estado: 'CANCELADO', faseCobranza: 'JUDICIAL', diasMora: 120],
            3L: [idCredito: 3L, estado: 'VENCIDO', faseCobranza: 'JUDICIAL', diasMora: 110],
        ]
        final Map<Long, Map<String, Object>> gestiones = [
            101L: [idGestion: 101L, idCredito: 1L, estado: 'ASIGNADA', fase: 'TEMPRANA', idUsuario: 20L],
            102L: [idGestion: 102L, idCredito: 2L, estado: 'ASIGNADA', fase: 'JUDICIAL', idUsuario: 20L],
            103L: [idGestion: 103L, idCredito: 3L, estado: 'ASIGNADA', fase: 'JUDICIAL', idUsuario: 20L],
        ]
        final Map<Long, Map<String, Object>> alertas = [
            50L: [idAlerta: 50L, idCredito: 1L, atendida: 'N', atendidaPor: null],
            51L: [idAlerta: 51L, idCredito: 3L, atendida: 'N', atendidaPor: null],
        ]

        def bd = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map p = [:]) {
                if (sql.contains('FROM tb_credito WHERE id_credito = :id FOR UPDATE')) {
                    Map cr = creditos[p.id as Long]
                    return cr ? [[idCredito: cr.idCredito]] : []
                }
                if (sql.contains('FROM v_cartera') && p.id) {
                    Map cr = creditos[p.id as Long]
                    return cr ? [cr] : []
                }
                if (sql.contains('FROM tb_gestion_cobranza') && p.id) {
                    Map g = gestiones[p.id as Long]
                    return g ? [g] : []
                }
                if (sql.contains('FROM tb_gestion_cobranza') && p.c && p.u) {
                    // Gestor 20L tiene asignado crédito 1L y 3L; gestor 21L no tiene ninguno
                    return (p.u as Long) == 20L ? [[ok: 1]] : []
                }
                if (sql.contains('FROM tb_alerta_cartera')) {
                    Map a = alertas[p.id as Long]
                    return a ? [a] : []
                }
                if (sql.contains('FROM lst_mora_4m')) {
                    sqlVisitas = sql
                    paramsVisitas = p
                    return [[idCredito: 3L, cedula: CEDULA, socio: 'SOCIO DEMO', diasMora: 110]]
                }
                []
            }

            @Override
            int ejecutar(String sql, Map p = [:]) {
                if (sql.contains('UPDATE tb_gestion_cobranza')) {
                    if (forzarUpdateCero) return 0
                    Map g = gestiones[p.id as Long]
                    if (g.estado != 'ASIGNADA') return 0
                    g.estado = 'EJECUTADA'
                    g.fase = p.f
                    return 1
                }
                if (sql.contains("UPDATE tb_credito SET estado = 'JUDICIAL'")) {
                    creditos[p.id as Long].estado = 'JUDICIAL'
                    return 1
                }
                if (sql.contains('UPDATE tb_alerta_cartera') && p.id) {
                    Map a = alertas[p.id as Long]
                    if (!a || a.atendida == 'S') return 0
                    a.atendida = 'S'
                    a.atendidaPor = p.u
                    return 1
                }
                1
            }

            @Override
            void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {
                auditorias << [usuario: usuario, accion: accion, entidad: entidad, idEntidad: idEntidad, detalle: detalle]
            }
        }

        def repo = new CarteraRepositorio(bd)
        def serv = new CarteraServicio(bd, repo, new CatalogoRepositorio(bd), null, null)
        autenticar('gestor.uno', 'COBRANZA', 20L)

        // Punto 4: DEMANDA sobre crédito con mora <= 90 días → 422; sobre crédito CANCELADO → 409
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(101L, [accion: 'DEMANDA', resultado: 'RENUENTE'])
        }.estado.value())
        assertEquals(409, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(102L, [accion: 'DEMANDA', resultado: 'RENUENTE'])
        }.estado.value())

        // Punto 10: ACUERDO_PAGO exige fecha futura y monto positivo
        LocalDate hoy = LocalDate.now(ZoneId.of('America/Guayaquil'))
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(101L, [accion: 'ACUERDO_PAGO', resultado: 'CONTACTADO'])
        }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(101L, [accion: 'ACUERDO_PAGO', resultado: 'CONTACTADO', fechaCompromiso: hoy.toString(), montoCompromiso: 100])
        }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(101L, [accion: 'ACUERDO_PAGO', resultado: 'CONTACTADO', fechaCompromiso: hoy.plusDays(10).toString(), montoCompromiso: 0])
        }.estado.value())

        // Punto 8: doble ejecución concurrente cuando el UPDATE condicional afecta 0 filas → 409 sin auditar
        forzarUpdateCero = true
        assertEquals(409, assertThrows(ErrorNegocio) {
            serv.ejecutarCobranza(103L, [accion: 'DEMANDA', resultado: 'RENUENTE'])
        }.estado.value())
        assertEquals(0, auditorias.count { it.accion == 'EJECUTAR_COBRANZA' })
        forzarUpdateCero = false

        // DEMANDA válida sobre crédito 3L (> 90 días mora) pasa a JUDICIAL
        Map jud = serv.ejecutarCobranza(103L, [accion: 'DEMANDA', resultado: 'RENUENTE'])
        assertEquals('JUDICIAL', jud.fase)
        assertEquals('JUDICIAL', creditos[3L].estado)

        // Punto 7: alerta ajena para rol COBRANZA → 404; asignada → registra atendidaPor y audita; repetida → 409
        autenticar('gestor.dos', 'COBRANZA', 21L)
        assertEquals(404, assertThrows(ErrorNegocio) { serv.atenderAlerta(50L) }.estado.value())
        autenticar('gestor.uno', 'COBRANZA', 20L)
        serv.atenderAlerta(50L)
        assertEquals('S', alertas[50L].atendida)
        assertEquals(20L, alertas[50L].atendidaPor)
        assertEquals(1, auditorias.count { it.accion == 'ATENDER_ALERTA' && it.usuario == 'gestor.uno' })
        assertEquals(409, assertThrows(ErrorNegocio) { serv.atenderAlerta(50L) }.estado.value())

        // Punto 9: visitas acota por gestiones vigentes (ASIGNADA) del gestor (COBRANZA), enmascara cédula y audita CONSULTA_VISITAS
        List<Map> visitas = serv.visitasCobranza()
        assertEquals(1, visitas.size())
        assertEquals(CEDULA_MASCARA, visitas[0].cedula)
        assertTrue(sqlVisitas.contains('EXISTS (SELECT 1 FROM tb_gestion_cobranza g'))
        assertTrue(sqlVisitas.contains("g.estado = 'ASIGNADA'"))
        assertEquals([u: 20L], paramsVisitas)
        assertEquals(1, auditorias.count { it.accion == 'CONSULTA_VISITAS' && it.usuario == 'gestor.uno' })
    }

    @Test
    void formalizarRevalidaCapacidadSiCambiaTipoOperacionOOrigen() {
        String tipoActual = 'NUEVA'
        Long origenActual = null
        boolean aceptada = false

        def bd = new Bd(null) {
            @Override
            List<Map<String, Object>> lista(String sql, Map p = [:]) {
                if (sql.contains('FROM v_tarifario')) {
                    return [[idProducto: 25L, nombre: 'Nanocrédito Digital', segmento: 'MICROCREDITO',
                             subsegmento: MotorNanocredito.SUBSEGMENTO, tasaReferencial: 15.60G,
                             montoMinimo: 50.0G, montoMaximo: 500.0G, plazoMaximoMeses: 6,
                             parametrosJson: MotorScoringTest.producto25().parametrosJson]]
                }
                if (sql.contains('FROM tb_socio WHERE id_socio = :id FOR UPDATE')) return [[idSocio: 7L]]
                if (sql.contains('FROM tb_socio')) {
                    return [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', agencia: 'Loja Centro',
                             fechaNacimiento: LocalDate.of(1992, 6, 15), estadoCivil: 'CASADO', sexo: 'M',
                             cargasFamiliares: 0, provincia: 'LOJA']]
                }
                if (sql.contains('FROM tb_credito WHERE id_credito = :c')) {
                    return p.c == 33L ? [[idSocio: 7L, estado: 'VIGENTE']] : []
                }
                if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                    return [[idSolicitud: 91L, idSocio: 7L, idProducto: 25L, idEtapa: 5, idSubetapa: '5.1',
                             estado: 'APROBADA', dictamen: 'APROBADO', idConsentimiento: 3L,
                             montoSolicitado: 300.0G, plazoMeses: 4,
                             tipoOperacion: tipoActual, idCreditoOrigen: origenActual]]
                }
                if (sql.contains('FROM v_bandeja_solicitudes') || sql.contains('FROM v_expediente_solicitud')) {
                    return [[idSolicitud: 91L, estado: 'APROBADA', idSubetapa: '5.1', tipoOperacion: tipoActual]]
                }
                if (sql.contains('FROM tb_condicion_credito')) {
                    return [[idSolicitud: 91L, montoAprobado: 300.0G, plazoMeses: 4, tasaNominal: 15.60G,
                             cuotaMensual: 77.45G, aceptadaSocio: aceptada, contratoFirmado: false, version: 2]]
                }
                if (sql.contains("evento = 'Expediente validado'")) return [[n: 1]]
                if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 3L]]
                if (sql.contains('FROM tb_validacion_kyc')) {
                    return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
                }
                if (sql.contains('FROM tb_decision')) {
                    return [[instancia: 'COMITE', veredictoMaestro: 'APROBADO', montoAprobado: 300.0G, plazo: 4]]
                }
                if (sql.contains('FROM tb_documento')) return ['CEDULA', 'PLANILLA_SERVICIO', 'ROL_PAGOS'].collect { [tipo: it, estado: 'VALIDADO'] }
                if (sql.contains('FROM tb_situacion_financiera')) {
                    return [[totalIngresos: 600.0G, sueldo: 600.0G, totalEgresos: 200.0G, gastosFinancieros: 0.0G,
                             totalActivos: 5000.0G, totalPasivos: 0.0G]]
                }
                if (sql.contains('FROM tb_datos_internos')) {
                    return [[antiguedadMeses: 12, saldoAhorros: 200.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
                             creditosCancelados: 1, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
                }
                if (sql.contains('FROM tb_consulta_externa')) {
                    return [[fuente: 'BURO_CREDITO', fechaConsulta: java.time.LocalDateTime.now(), scoreBuro: 820, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G,
                             peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N'],
                            [fuente: 'CENTRAL_RIESGOS_SEPS', fechaConsulta: java.time.LocalDateTime.now(), deudaVencida: 0.0G, cuotaMensualSfn: 0.0G]]
                }
                if (sql.contains('FROM tb_actividad_economica')) {
                    return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 24]]
                }
                []
            }

            @Override
            Object valor(String sql, Map p = [:]) {
                if (sql.contains("evento = 'Expediente validado'")) return 1
                if (sql.contains('FROM tb_credito') && sql.contains('SUM(saldo_capital)')) {
                    return p.exCr == 33L ? 0.0G : 300.0G
                }
                if (sql.contains('FROM tb_credito') && sql.contains('SUM(cuota_mensual)')) {
                    return p.c == 33L ? 250.0G : 0.0G
                }
                if (sql.contains('FROM tb_condicion_credito')) return 0.0G
                if (sql.contains('MAX(tiempo_trabajo_meses)')) return 24
                0.0G
            }

            @Override
            int ejecutar(String sql, Map p = [:]) {
                if (sql.contains('UPDATE tb_solicitud_credito SET tipo_operacion')) {
                    tipoActual = p.t as String
                    origenActual = p.o as Long
                }
                if (sql.contains('UPDATE tb_condicion_credito SET')) {
                    aceptada = true
                }
                1
            }

            @Override
            void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {}

            @Override
            void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {}
        }

        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def socios = new SocioRepositorio(bd)
        def eval = new EvaluacionServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(), new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno)
        def serv = new SolicitudServicio(bd, new SolicitudRepositorio(bd), socios, new CatalogoRepositorio(bd),
                eval, null, null, null, null, null, null)

        autenticar('operaciones.uno', 'OPERACIONES', 15L)

        // 1. Formalizar como NOVACION sin firmar excluye crédito 33L y marca aceptada_socio = 'S'
        serv.formalizar(91L, [version: 2, tipoOperacion: 'NOVACION', idCreditoOrigen: 33L,
                              contratoFirmado: false, pagareFirmado: false])
        assertTrue(aceptada)
        assertEquals('NOVACION', tipoActual)
        assertEquals(33L, origenActual)

        // 2. Cambiar luego a NUEVA (sin origen) revalida aunque la oferta ya esté aceptada → 409
        assertEquals(409, assertThrows(ErrorNegocio) {
            serv.formalizar(91L, [version: 2, tipoOperacion: 'NUEVA', contratoFirmado: false, pagareFirmado: false])
        }.estado.value())
        assertEquals('NOVACION', tipoActual)
        assertEquals(33L, origenActual)

        // 3. Repetir con el mismo tipo y origen para registrar firmas continúa normalmente
        serv.formalizar(91L, [version: 2, tipoOperacion: 'NOVACION', idCreditoOrigen: 33L,
                              contratoFirmado: true, pagareFirmado: true, firmasValidadas: true])
    }
}
