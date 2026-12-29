package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.config.EjecucionConfig
import ec.coop.pjl.credito.control.DatosConsolidados
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.Programador
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.QueryTimeoutException
import org.springframework.mock.env.MockEnvironment
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/**
 * US-16 (AL-42): recuperación de evaluaciones interrumpidas cada 300 s mediante Programador,
 * separación de fallos transitorios vs. permanentes con tope de 3 intentos (EVALUACION_FALLA
 * enmascarado y aviso «Evaluación detenida» en el expediente) y reanudación al volver a validar
 * los datos externos.
 */
class RecuperacionEvaluacionTest {

    static final Long ID = 81L
    static final String CEDULA = '1145525752'
    static final String CEDULA_MASCARA = '11******52'

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class BdRecuperacion extends Bd {
        volatile String subetapa = '3.1'
        volatile String estado = 'EN_PROCESO'
        volatile String dictamen = null
        volatile int fallosDesdeConsolidacion = 0
        final List<Map<String, Object>> evaluaciones = new CopyOnWriteArrayList<>()
        final List<Map<String, Object>> decisiones = new CopyOnWriteArrayList<>()
        final List<Map<String, Object>> auditorias = new CopyOnWriteArrayList<>()
        final List<Map<String, Object>> eventosHistorial = new CopyOnWriteArrayList<>()

        BdRecuperacion() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('SELECT s.id_solicitud FROM tb_solicitud_credito s')) {
                boolean pendiente = estado == 'EN_PROCESO' && subetapa == '3.1' &&
                        decisiones.isEmpty() && fallosDesdeConsolidacion < EvaluacionServicio.MAX_FALLOS
                return pendiente ? [[idSolicitud: ID]] : []
            }
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: ID, idSocio: 7L, idProducto: 1L, idEtapa: 3, idSubetapa: subetapa,
                         estado: estado, dictamen: dictamen, idConsentimiento: 9L, montoSolicitado: 4000.0G, plazoMeses: 24]]
            }
            if (sql.contains('FROM tb_decision')) return decisiones
            if (sql.contains('FROM tb_evaluacion')) return evaluaciones
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1990, 5, 14),
                         estadoCivil: 'CASADO', sexo: 'F', cargasFamiliares: 1, provincia: 'LOJA']]
            }
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 9L]]
            if (sql.contains('FROM tb_consulta_externa')) {
                return [[fuente: 'BURO_CREDITO', scoreBuro: 760, deudaVencida: 0.0G, cuotaMensualSfn: 100.0G,
                         peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 1, enDemandaJudicial: 'N']]
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[totalIngresos: 1800.0G, sueldo: 1800.0G, totalEgresos: 600.0G, gastosFinancieros: 100.0G,
                         totalActivos: 25000.0G, totalPasivos: 2000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 48, saldoAhorros: 800.0G, saldoCertificados: 150.0G, saldoPlazoFijo: 0.0G,
                         creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo Ordinario', segmento: 'CONSUMO', subsegmento: 'ORDINARIO',
                         tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_actividad_economica')) {
                return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 36]]
            }
            if (sql.contains('FROM v_bandeja_solicitudes')) {
                return [[idSolicitud: ID, idSubetapa: subetapa, estado: estado, dictamen: dictamen]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('EVALUACION_FALLA')) return fallosDesdeConsolidacion
            if (sql.contains('COUNT(*) FROM tb_decision')) return decisiones.size()
            if (sql.contains('SELECT id_evaluacion FROM tb_evaluacion')) return evaluaciones ? 1L : null
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 36
            if (sql.contains('FROM tb_credito')) return 0
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains("estado = 'APROBADA'")) { estado = 'APROBADA'; dictamen = 'APROBADO' }
            if (sql.contains("estado = 'RECHAZADA'")) { estado = 'RECHAZADA'; dictamen = 'RECHAZADO' }
            if (sql.contains("dictamen = 'SUJETO_VERIFICACION'")) { dictamen = 'SUJETO_VERIFICACION' }
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_evaluacion') evaluaciones << new LinkedHashMap<String, Object>(fila + [idEvaluacion: 1L, detalle: [:]])
            if (tabla == 'tb_decision') {
                decisiones << new LinkedHashMap<String, Object>(fila + [
                    idDecision      : 1L,
                    veredictoMaestro: fila.veredicto_maestro,
                ])
            }
            if (tabla == 'tb_auditoria') {
                auditorias << new LinkedHashMap<String, Object>(fila)
                if (fila.accion == 'EVALUACION_FALLA') fallosDesdeConsolidacion++
                if (fila.accion == 'DATOS_CONSOLIDADOS') fallosDesdeConsolidacion = 0
            }
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
            eventosHistorial << [subetapa: sub, titulo: titulo, detalle: detalle, actor: actor, visibleSocio: visibleSocio]
        }
    }

    BdRecuperacion bd
    ThreadPoolTaskExecutor ejecutor
    List<DatosConsolidados> eventosPublicados
    volatile RuntimeException errorInyectado
    EvaluacionServicio evaluaciones
    Programador programador
    SolicitudServicio solicitudes

    @BeforeEach
    void iniciar() {
        bd = new BdRecuperacion()
        def repo = new SolicitudRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def catalogo = new CatalogoRepositorio(bd)
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override
            Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

            @Override
            List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        evaluaciones = new EvaluacionServicio(bd, repo, socios, catalogo,
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(),
                new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno) {
            @Override
            Map evaluarMotor(MotorScoring.Entrada e, Map producto, boolean explicar) {
                if (errorInyectado) throw errorInyectado
                super.evaluarMotor(e, producto, explicar)
            }
        }
        programador = new Programador(null, evaluaciones, null, null)
        ejecutor = (ThreadPoolTaskExecutor) new EjecucionConfig().integraciones()
        eventosPublicados = new CopyOnWriteArrayList<>()
        ApplicationEventPublisher publicador = new ApplicationEventPublisher() {
            @Override
            void publishEvent(Object ev) {
                if (ev instanceof DatosConsolidados) eventosPublicados << (DatosConsolidados) ev
            }
        }
        def externos = new ServiciosExternosCliente('http://127.0.0.1:9', new PoliticaIntegracion(100, 100, 0, 0))
        solicitudes = new SolicitudServicio(bd, repo, socios, catalogo, evaluaciones, null, externos, null, null, publicador, ejecutor)
    }

    @AfterEach
    void detener() { ejecutor?.destroy() }

    @Test
    void trasCaidaElProgramadorRecuperaLaEvaluacionPendienteUnaSolaVezCada300Segundos() {
        Scheduled anotacion = Programador.getDeclaredMethod('recuperarEvaluaciones').getAnnotation(Scheduled)
        assertNotNull(anotacion)
        assertEquals('${pjl.programador.recuperacion-ms:300000}', anotacion.fixedDelayString())

        programador.recuperarEvaluaciones()
        assertEquals(1, bd.evaluaciones.size(), 'La solicitud pendiente en 3.1 se evalúa al volver a arrancar')
        assertEquals(1, bd.decisiones.size(), 'Queda una sola decisión MATRIZ_AUTOMATICA')

        programador.recuperarEvaluaciones()
        assertEquals(1, bd.evaluaciones.size(), 'Una segunda vuelta del programador no duplica la evaluación')
        assertEquals(1, bd.decisiones.size(), 'Una segunda vuelta del programador no duplica la decisión')
    }

    @Test
    void falloTransitorioNoCuentaComoPermanenteYNuncaDetieneLaRecuperacion() {
        [new ErrorIntegracion('scoring-ml', 'timeout'), new QueryTimeoutException('Oracle ocupado')].each { RuntimeException ex ->
            errorInyectado = ex
            evaluaciones.alConsolidar(new DatosConsolidados(ID))
        }
        assertEquals(0, bd.auditorias.count { it.accion == 'EVALUACION_FALLA' })
        assertTrue(bd.eventosHistorial.every { it.titulo != 'Evaluación detenida' })
        assertEquals([ID], evaluaciones.pendientes(2), 'Sigue elegible para recuperación automática')
    }

    @Test
    void alTercerFalloNoTransitorioSeDetieneYSeReanudaAlVolverAValidarDatosExternos() {
        errorInyectado = new IllegalStateException("Regla incompatible para socio ${CEDULA}")

        // Intentos 1 y 2: auditan EVALUACION_FALLA enmascarado, aún sin detener
        2.times {
            evaluaciones.alConsolidar(new DatosConsolidados(ID))
            assertTrue(bd.eventosHistorial.every { it.titulo != 'Evaluación detenida' })
        }
        assertEquals(2, bd.auditorias.count { it.accion == 'EVALUACION_FALLA' })

        // Intento 3 (MAX_FALLOS = 3): audita 3er fallo y deja aviso «Evaluación detenida» en el expediente
        evaluaciones.alConsolidar(new DatosConsolidados(ID))
        assertEquals(3, bd.auditorias.count { it.accion == 'EVALUACION_FALLA' })
        List<Map> avisos = bd.eventosHistorial.findAll { it.titulo == 'Evaluación detenida' }
        assertEquals(1, avisos.size(), 'El expediente debe mostrar el aviso de evaluación detenida al tercer fallo')
        assertEquals(false, avisos[0].visibleSocio, 'El aviso técnico de detención es interno del expediente')
        assertTrue(evaluaciones.pendientes(2).isEmpty(), 'Al llegar a 3 fallos el programador deja de reintentarla')

        // Intento 4 concurrente: no añade otro EVALUACION_FALLA ni duplica el aviso
        evaluaciones.alConsolidar(new DatosConsolidados(ID))
        assertEquals(3, bd.auditorias.count { it.accion == 'EVALUACION_FALLA' })
        assertEquals(1, bd.eventosHistorial.count { it.titulo == 'Evaluación detenida' })

        // La cédula queda enmascarada en todos los registros de EVALUACION_FALLA
        bd.auditorias.findAll { it.accion == 'EVALUACION_FALLA' }.each { Map a ->
            assertTrue((a.detalle as String).contains(CEDULA_MASCARA), a.detalle as String)
            assertFalse((a.detalle as String).contains(CEDULA), a.detalle as String)
        }

        // Reanudación: corregida la causa, validar de nuevo datos externos reinicia la cuenta y evalúa una vez
        errorInyectado = null
        solicitudes.validarDatosExternos(ID)
        assertEquals(0, bd.fallosDesdeConsolidacion, 'DATOS_CONSOLIDADOS reinicia la cuenta de fallos')
        assertEquals([ID], eventosPublicados*.idSolicitud)

        evaluaciones.alConsolidar(eventosPublicados.first())
        assertEquals(1, bd.evaluaciones.size())
        assertEquals(1, bd.decisiones.size())
    }
}
