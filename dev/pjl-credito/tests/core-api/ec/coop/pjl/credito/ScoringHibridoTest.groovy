package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

import com.sun.net.httpserver.HttpServer
import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * US-09 · CU-3.3 (AL-45): verifica la combinación híbrida 60/40 (<= 2e-5) y persistencia de las 3 PD + modelo,
 * respaldo automático a KISS GLM v15 cuando scoring-ml falla o no es aptoProduccion en producción, independencia
 * del Producto 25 frente a GLM y scoring-ml, manejo sin historial en buró y bloqueo de aprobación automática en
 * producción cuando faltan parámetros oficiales (SINTETICO_UAT no permitido).
 */
class ScoringHibridoTest {

    MotorScoring motor = new MotorScoring(new MotorScoring.Parametros())
    MotorNanocredito nano = new MotorNanocredito()

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class BdScoring extends Bd {
        Map<String, Object> evaluacionGuardada
        Map<String, Object> decisionGuardada

        BdScoring() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 72L, idSocio: 12L, idProducto: 1L, idEtapa: 3, idSubetapa: '3.1',
                         estado: 'EN_PROCESO', dictamen: null, idConsentimiento: 7L,
                         montoSolicitado: 5000.0G, plazoMeses: 24]]
            }
            if (sql.contains('FROM tb_decision')) {
                return decisionGuardada ? [[idDecision: 1L, veredictoMaestro: decisionGuardada.veredicto_maestro,
                                            motivo: decisionGuardada.motivo]] : []
            }
            if (sql.contains('FROM tb_evaluacion')) {
                if (!evaluacionGuardada) return []
                return [[idEvaluacion: 1L, scoreNum: evaluacionGuardada.score_num, categoria: evaluacionGuardada.categoria,
                         pdMaestra: evaluacionGuardada.pd_maestra, pdInterna: evaluacionGuardada.pd_interna,
                         pdBuro: evaluacionGuardada.pd_buro, tasaRaroc: evaluacionGuardada.tasa_raroc,
                         ratioCuotaIngreso: evaluacionGuardada.ratio_cuota_ingreso,
                         filtroEdad: evaluacionGuardada.filtro_edad,
                         filtroCapacidadMinima: evaluacionGuardada.filtro_capacidad_minima,
                         filtroMoraVigente: evaluacionGuardada.filtro_mora_vigente,
                         filtroSobreendeudamiento: evaluacionGuardada.filtro_sobreendeudamiento,
                         filtroListas: evaluacionGuardada.filtro_listas,
                         factoresJson: evaluacionGuardada.factores_json, modelo: evaluacionGuardada.modelo,
                         detalle: [:]]]
            }
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 12L, cedula: '1145525752', estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1987, 4, 20),
                         estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA']]
            }
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 7L]]
            if (sql.contains('FROM tb_documento')) return [[tipo: 'ROL_PAGOS', estado: 'VALIDADO']]
            if (sql.contains('FROM tb_consulta_externa')) {
                return [[fuente: 'BURO_CREDITO', scoreBuro: 820, deudaVencida: 0.0G, cuotaMensualSfn: 50.0G,
                         peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 1, enDemandaJudicial: 'N']]
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[totalIngresos: 1900.0G, sueldo: 1900.0G, totalEgresos: 650.0G, gastosFinancieros: 50.0G,
                         totalActivos: 32000.0G, totalPasivos: 3000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 48, saldoAhorros: 900.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
                         creditosCancelados: 3, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo',
                         tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_actividad_economica')) {
                return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 60]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_credito')) return 0
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 60
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_evaluacion') evaluacionGuardada = new LinkedHashMap<String, Object>(fila)
            if (tabla == 'tb_decision') decisionGuardada = new LinkedHashMap<String, Object>(fila)
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {}

        @Override
        void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {}
    }

    private EvaluacionServicio crearServicio(Bd bd, String nombreEntorno, ScoringMlCliente ml, List<String> faltantes = []) {
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', nombreEntorno))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override
            Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

            @Override
            List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { faltantes }
        }
        new EvaluacionServicio(
            bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
            motor, nano, ml, null, new TxSinOp(), parametros, entorno,
        )
    }

    private MotorScoring.Entrada kissBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 5000.0G, plazo: 24, tasa: 15.20G, segmento: 'CONSUMO', subsegmento: 'Consumo',
            perfil: 1, estadoCivil: 'CASADO', cargasFamiliares: 1, edad: 38,
            ingresos: 1900.0G, ingresosFormales: 1900.0G, egresos: 600.0G, cuotaSfn: 50.0G,
            activos: 32000.0G, pasivos: 3000.0G, garantia: 'A11', opsCanceladas: 3,
            scoreBuro: 820, deudaVencida: 0.0G, tiempoTrabajoMeses: 60, listasOk: true,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void pdHibridaCombina6040YPersisteLasTresPdsYElModelo() {
        def bd = new BdScoring()
        def mlApto = new ScoringMlCliente('') {
            @Override
            Map pd(Map solicitud) {
                [pd: 0.03d, modelo: 'xgb-pjl-real-20261227', aptoProduccion: true,
                 factores: [[factor: 'Garantía', valor: 'A11', aporte: -0.15d, efecto: 'reduce el riesgo']]]
            }

            @Override
            Map explicacion(String dictamen, String motivo, List<Map> factores) {
                [explicacion: 'Explicación RAG sin modificar dictamen', fuentes: ['Politica_v15.md']]
            }
        }
        def servicio = crearServicio(bd, 'produccion', mlApto)

        Map res = servicio.evaluar(72L)
        assertEquals('APROBADO', res.dictamen)
        assertNotNull(bd.evaluacionGuardada)

        double pdInterna = (bd.evaluacionGuardada.pd_interna as BigDecimal).doubleValue()
        double pdBuro = (bd.evaluacionGuardada.pd_buro as BigDecimal).doubleValue()
        double pdMaestra = (bd.evaluacionGuardada.pd_maestra as BigDecimal).doubleValue()
        double esperada = 0.6d * pdInterna + 0.4d * pdBuro

        assertEquals(0.03d, pdInterna, 0.00001d)
        assertEquals(MotorScoring.pdDesdeScoreBuro(820), pdBuro, 0.00005d)
        assertTrue(Math.abs(pdMaestra - esperada) <= 2e-5d, "Diferencia 60/40 supera 2e-5: ${pdMaestra} vs ${esperada}")
        assertTrue((bd.evaluacionGuardada.modelo as String).startsWith('xgb-pjl-real-20261227'))
    }

    @Test
    void respaldoGlmCuandoScoringMlFallaONoEsAptoProduccion() {
        def bd = new BdScoring()
        Map prod = [idProducto: 1L, segmento: 'CONSUMO', subsegmento: 'Consumo']

        // 1a) scoring-ml no configurado → GLM v15
        def sinMl = crearServicio(bd, 'produccion', new ScoringMlCliente(''))
        Map evCaido = sinMl.evaluarMotor(kissBase(), prod, true)
        assertEquals(MotorScoring.MODELO_GLM, evCaido.modelo)
        assertEquals('GLM', ((evCaido.detalle as Map).riesgo as Map).fuentePdInterna)

        // 1b) scoring-ml excede el límite de 3 s → corta por readTimeout y respalda con GLM v15
        def liberar = new CountDownLatch(1)
        def pool = Executors.newSingleThreadExecutor()
        HttpServer srv = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        srv.executor = pool
        srv.createContext('/v1/pd') { ex ->
            try {
                liberar.await(6, TimeUnit.SECONDS)
            } finally {
                ex.close()
            }
        }
        srv.start()
        try {
            def mlLento = new ScoringMlCliente("http://127.0.0.1:${srv.address.port}")
            def servicioTimeout = crearServicio(bd, 'produccion', mlLento)
            long inicioNs = System.nanoTime()
            Map evTimeout = servicioTimeout.evaluarMotor(kissBase(), prod, true)
            long transcurridoMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioNs)
            assertEquals(MotorScoring.MODELO_GLM, evTimeout.modelo)
            assertEquals('GLM', ((evTimeout.detalle as Map).riesgo as Map).fuentePdInterna)
            assertTrue(transcurridoMs >= 2500L && transcurridoMs < 5500L,
                    "El respaldo por timeout debe ejecutarse cerca de 3 s, pero tardó ${transcurridoMs} ms")
        } finally {
            liberar.countDown()
            srv.stop(0)
            pool.shutdownNow()
        }

        // 2) En producción con aptoProduccion = false → ignora XGBoost y usa GLM v15
        def mlCandidato = new ScoringMlCliente('') {
            @Override
            Map pd(Map solicitud) { [pd: 0.01d, modelo: 'xgb-candidato', aptoProduccion: false] }
        }
        def servicioProd = crearServicio(bd, 'produccion', mlCandidato)
        Map evBloq = servicioProd.evaluarMotor(kissBase(), prod, true)
        assertEquals(MotorScoring.MODELO_GLM, evBloq.modelo)
        assertEquals('GLM', ((evBloq.detalle as Map).riesgo as Map).fuentePdInterna)

        // 3) En producción con aptoProduccion = true → usa XGBoost y RAG solo explica sin alterar dictamen
        def mlOficial = new ScoringMlCliente('') {
            @Override
            Map pd(Map solicitud) { [pd: 0.025d, modelo: 'xgb-pjl-real-20261227', aptoProduccion: true] }

            @Override
            Map explicacion(String dictamen, String motivo, List<Map> factores) {
                [explicacion: 'Texto explicativo RAG', fuentes: ['SAD.md']]
            }
        }
        def servicioOficial = crearServicio(bd, 'produccion', mlOficial)
        Map evOficial = servicioOficial.evaluarMotor(kissBase(), prod, true)
        assertEquals('XGBOOST', ((evOficial.detalle as Map).riesgo as Map).fuentePdInterna)
        assertEquals('Texto explicativo RAG', (evOficial.explicacion as Map).explicacion)
        assertEquals('APROBADO', evOficial.dictamen)
    }

    @Test
    void producto25EvaluaNivelSinInvocarScoringMlNiGlm() {
        def bd = new BdScoring()
        def llamadas = new AtomicInteger(0)
        def mlEspia = new ScoringMlCliente('') {
            @Override
            Map pd(Map solicitud) {
                llamadas.incrementAndGet()
                [pd: 0.02d, modelo: 'xgb', aptoProduccion: true]
            }
        }
        def servicio = crearServicio(bd, 'produccion', mlEspia)
        Map prod25 = MotorScoringTest.producto25()
        def e = new MotorScoring.Entrada(
            monto: 300.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'SOLTERO', sexo: 'F', cargasFamiliares: 1, edad: 30,
            ingresos: 900.0G, egresos: 400.0G, cuotaSfn: 0.0G, scoreBuro: 820, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )

        Map ev = servicio.evaluarMotor(e, prod25, true)
        assertEquals(0, llamadas.get(), 'Producto 25 no debe invocar scoring-ml')
        assertEquals(MotorNanocredito.MODELO, ev.modelo)
        assertEquals('ORO', ((ev.detalle as Map).puntaje as Map).nivel)
        assertEquals('APROBADO', ev.dictamen)
    }

    @Test
    void sinHistorialEnBuroDerivaAVerificacionEnKissYNanocredito() {
        // KISS conserva PD interna
        Map evKiss = motor.evaluar(kissBase(scoreBuro: null, pdBuro: null))
        assertEquals('SUJETO_VERIFICACION', evKiss.dictamen)
        assertEquals(evKiss.pdInterna, evKiss.pd)
        assertEquals('SIN_HISTORIAL', ((evKiss.detalle as Map).riesgo as Map).fuentePdBuro)

        // Nanocrédito deja PD/score/categoría/TNA óptima nulos, puntaje parcial sobre 60 y cupo.flujo
        def eNano = new MotorScoring.Entrada(
            monto: 200.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 0, edad: 30,
            ingresos: 900.0G, egresos: 350.0G, cuotaSfn: 0.0G, scoreBuro: null, pdBuro: null, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )
        Map evNano = nano.evaluar(eNano, MotorScoringTest.producto25())
        assertEquals('SUJETO_VERIFICACION', evNano.dictamen)
        assertEquals(MotorNanocredito.MODELO_SIN_PD, evNano.modelo)
        assertNull(evNano.pd)
        assertNull(evNano.score)
        assertNull(evNano.categoria)
        assertNull(((evNano.detalle as Map).pricing as Map).tnaOptima)
        assertEquals(60, ((evNano.detalle as Map).puntaje as Map).maximo)
        assertTrue((((evNano.detalle as Map).cupo as Map).flujo as BigDecimal) >= 50.0G)
    }

    @Test
    void produccionNoAdmiteSinteticoYBloqueaAprobacionSiFaltanParametrosOficiales() {
        def prod = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'produccion'))
        def uat = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        assertEquals('N', prod.admiteSintetico())
        assertEquals('S', uat.admiteSintetico())
        assertTrue(prod.produccion)
        assertFalse(uat.produccion)

        def bd = new BdScoring()
        def servicio = crearServicio(bd, 'produccion', new ScoringMlCliente(''), [ParametroServicio.CAPITAL_ECONOMICO])
        Map ev = servicio.evaluarMotor(kissBase(), [idProducto: 1L, segmento: 'CONSUMO', subsegmento: 'Consumo'], false)
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertTrue((((ev.detalle as Map).parametrosInstitucionales as Map).bloqueoProduccion as boolean))
    }
}
