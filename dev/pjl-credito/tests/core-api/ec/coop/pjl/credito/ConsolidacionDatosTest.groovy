package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.config.EjecucionConfig
import ec.coop.pjl.credito.control.DatosConsolidados
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.mock.env.MockEnvironment
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/**
 * US-06 · CU-2.3 (AL-41): consolidación del vector en tb_feature_vector_local, imputación contada (12 meses sin
 * tiempo de actividad), publicación de DatosConsolidados, evaluación idempotente (una evaluación y una decisión por
 * solicitud, también tras cinco repeticiones) y recuperación de la evaluación pendiente tras una caída.
 * La exclusión mutua entre réplicas la da Oracle (FOR UPDATE y uk_eval_solicitud), que aquí está simulado.
 */
class ConsolidacionDatosTest {

    static final Long ID = 52L

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class ExternosFijos extends ServiciosExternosCliente {
        ExternosFijos() { super('http://127.0.0.1:9', new PoliticaIntegracion(100, 100, 0, 0)) }

        @Override
        Map buro(String cedula) {
            [score: 700, operacionesActivas: 1, deudaTotal: 500.0, deudaVencida: 0.0, cuotaMensual: 40.0, peorCalificacion: 'A1',
             maxDiasMora24m: 0, demandaJudicial: false, consultas30d: 1]
        }

        @Override
        Map centralRiesgos(String cedula) {
            [operacionesActivas: 1, deudaTotal: 500.0, deudaVencida: 0.0, cuotaMensual: 40.0, peorCalificacion: 'A1',
             maxDiasMora24m: 0, demandaJudicial: false]
        }
    }

    static class BdConsolidacion extends Bd {
        volatile String subetapa = '2.2'
        Integer tiempoTrabajo = null
        final List<Map<String, Object>> decisiones = new CopyOnWriteArrayList<>()
        final List<Map<String, Object>> consultas = new CopyOnWriteArrayList<>()
        final Map<String, Integer> inserciones = Collections.synchronizedMap([:])
        volatile Map<String, Object> vector
        volatile String sqlPendientes

        BdConsolidacion() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('SELECT s.id_solicitud FROM tb_solicitud_credito s')) {
                sqlPendientes = sql
                return decisiones.isEmpty() ? [[idSolicitud: ID]] : []
            }
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: ID, idSocio: 7L, idProducto: 1L, idEtapa: 2, idSubetapa: subetapa, estado: 'EN_PROCESO',
                         dictamen: null, idConsentimiento: 9L, montoSolicitado: 4000.0G, plazoMeses: 24]]
            }
            if (sql.contains('FROM tb_decision')) return decisiones
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: '1145525752', estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1990, 5, 14),
                         estadoCivil: 'CASADO', sexo: 'F', cargasFamiliares: 1, provincia: 'LOJA']]
            }
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 9L]]
            if (sql.contains('FROM tb_consulta_externa')) {
                return consultas.collect { Map f ->
                    [fuente: f.fuente, scoreBuro: f.score_buro, deudaVencida: f.deuda_vencida, cuotaMensualSfn: f.cuota_mensual_sfn,
                     peorCalificacion: f.peor_calificacion, maxDiasMora24m: f.max_dias_mora_24m, consultas30d: f.consultas_30d,
                     enDemandaJudicial: f.en_demanda_judicial]
                }
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[totalIngresos: 1500.0G, sueldo: 1500.0G, totalEgresos: 550.0G, gastosFinancieros: 100.0G,
                         totalActivos: 12000.0G, totalPasivos: 2000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 48, saldoAhorros: 500.0G, saldoCertificados: 120.0G, saldoPlazoFijo: 0.0G,
                         creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo Ordinario', segmento: 'CONSUMO', subsegmento: 'ORDINARIO',
                         tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_actividad_economica')) return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: tiempoTrabajo]]
            if (sql.contains('FROM v_bandeja_solicitudes')) return [[idSolicitud: ID, idSubetapa: subetapa, estado: 'EN_PROCESO']]
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return tiempoTrabajo ?: 0
            if (sql.contains('FROM tb_credito')) return 0
            if (sql.contains('COUNT(*) FROM tb_decision')) return decisiones.size()
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('DELETE FROM tb_consulta_externa')) consultas.clear()
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            synchronized (inserciones) { inserciones[tabla] = (inserciones[tabla] ?: 0) + 1 }
            if (tabla == 'tb_consulta_externa') consultas << new LinkedHashMap<String, Object>(fila)
            if (tabla == 'tb_feature_vector_local') vector = new LinkedHashMap<String, Object>(fila)
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
        }

        int veces(String tabla) { inserciones[tabla] ?: 0 }
    }

    BdConsolidacion bd
    ThreadPoolTaskExecutor ejecutor
    List<DatosConsolidados> eventos
    SolicitudServicio servicio
    EvaluacionServicio evaluaciones

    @BeforeEach
    void iniciar() {
        bd = new BdConsolidacion()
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
        evaluaciones = new EvaluacionServicio(bd, repo, socios, catalogo, new MotorScoring(new MotorScoring.Parametros()),
                new MotorNanocredito(), null, null, new TxSinOp(), parametros, entorno)
        ejecutor = (ThreadPoolTaskExecutor) new EjecucionConfig().integraciones()
        eventos = new CopyOnWriteArrayList<>()
        ApplicationEventPublisher publicador = new ApplicationEventPublisher() {
            @Override
            void publishEvent(Object ev) {
                if (ev instanceof DatosConsolidados) eventos << (DatosConsolidados) ev
            }
        }
        servicio = new SolicitudServicio(bd, repo, socios, catalogo, evaluaciones, null, new ExternosFijos(), null, null, publicador, ejecutor)
    }

    @AfterEach
    void detener() { ejecutor?.destroy() }

    private Map variables() {
        assertNotNull(bd.vector, 'Debe existir el vector en tb_feature_vector_local')
        new JsonSlurper().parseText(bd.vector.variables as String) as Map
    }

    @Test
    void sinTiempoEnLaActividadSeAsumen12MesesYSeCuentaComoImputado() {
        bd.tiempoTrabajo = null
        servicio.validarDatosExternos(ID)
        assertEquals('3.1', bd.subetapa)
        assertEquals(12, variables().tiempoTrabajoMeses)
        assertEquals(1, bd.vector.valores_imputados, 'El valor imputado queda contado')
        assertEquals([ID], eventos*.idSolicitud, 'DatosConsolidados se publica una vez al consolidar')
    }

    @Test
    void conTiempoDeclaradoNoSeImputaNada() {
        bd.tiempoTrabajo = 36
        servicio.validarDatosExternos(ID)
        assertEquals(36, variables().tiempoTrabajoMeses)
        assertEquals(0, bd.vector.valores_imputados)
    }

    @Test
    void repetirLaConsolidacionCincoVecesNoDuplicaVectorNiConsultas() {
        servicio.validarDatosExternos(ID)
        4.times { servicio.validarDatosExternos(ID) }
        assertEquals(1, bd.veces('tb_feature_vector_local'), 'Un solo vector por solicitud')
        assertEquals(2, bd.veces('tb_consulta_externa'), 'Una consulta por fuente: no se vuelve a llamar al buró')
        assertEquals(5, eventos.size(), 'El evento se republica (recuperación); su consumidor es idempotente')
    }

    @Test
    void evaluarUnaSolicitudYaDecididaNoCreaOtraEvaluacionNiOtraDecision() {
        bd.subetapa = '3.1'
        bd.decisiones << [idDecision: 1L, veredictoMaestro: 'APROBADO']
        5.times { evaluaciones.evaluar(ID) }
        assertEquals(0, bd.veces('tb_decision'))
        assertEquals(0, bd.veces('tb_evaluacion'))
    }

    @Test
    void trasUnaCaidaLaRecuperacionEvaluaUnaSolaVez() {
        bd.subetapa = '3.1'
        bd.decisiones << [idDecision: 1L, veredictoMaestro: 'APROBADO']
        2.times { assertEquals(0, evaluaciones.recuperarPendientes(2), 'Una solicitud ya decidida no vuelve a la cola de recuperación') }
        assertEquals(0, bd.veces('tb_decision'), 'La solicitud ya decidida no se evalúa de nuevo')
        assertNotNull(bd.sqlPendientes)
        assertTrue(bd.sqlPendientes.contains('NOT EXISTS (SELECT 1 FROM tb_decision d'), bd.sqlPendientes)
        assertTrue(bd.sqlPendientes.contains('MATRIZ_AUTOMATICA'), bd.sqlPendientes)
        assertTrue(bd.sqlPendientes.contains("s.id_subetapa = '3.1'"), bd.sqlPendientes)
    }
}
