package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.control.DatosConsolidados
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
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import java.time.LocalDate

/**
 * US-07 · CU-3.1 (AL-43): verifica filtros de política y elegibilidad (KISS GLM v15 y Nanocrédito Digital v2),
 * cierre inmediato sin comité guardando filtros y motivo en tb_evaluacion/tb_decision, precedencia sin historial
 * en buró y con póliza A17, bloqueo de aprobación automática en producción si faltan parámetros oficiales, y
 * ausencia de endpoint REST en CU-03.
 */
class FiltrosPoliticaTest {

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

    static class BdFiltros extends Bd {
        String subetapa = '3.1'
        String estado = 'EN_PROCESO'
        String dictamenSolicitud
        boolean fechaCierreRegistrada
        int moraPropia
        Map<String, Object> evaluacionGuardada
        Map<String, Object> decisionGuardada
        final List<String> subetapasAvanzadas = []

        BdFiltros() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 70L, idSocio: 10L, idProducto: 1L, idEtapa: 3, idSubetapa: subetapa, estado: estado,
                         dictamen: dictamenSolicitud, idConsentimiento: 5L, montoSolicitado: 5000.0G, plazoMeses: 24]]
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
                return [[idSocio: 10L, cedula: '1145525752', estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1988, 3, 10),
                         estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 1, provincia: 'LOJA']]
            }
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 5L]]
            if (sql.contains('FROM tb_consulta_externa')) {
                return [[fuente: 'BURO_CREDITO', scoreBuro: 800, deudaVencida: 0.0G, cuotaMensualSfn: 0.0G,
                         peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 1, enDemandaJudicial: 'N']]
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                return [[totalIngresos: 1800.0G, sueldo: 1800.0G, totalEgresos: 600.0G, gastosFinancieros: 0.0G,
                         totalActivos: 30000.0G, totalPasivos: 4000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 36, saldoAhorros: 800.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
                         creditosCancelados: 2, maxDiasMoraHistorico: 0, comportamiento: 'EXCELENTE']]
            }
            if (sql.contains('FROM tb_validacion_kyc')) {
                return [[resultado: 'APROBADO', listaUafe: 'SATISFACTORIO', listaOfac: 'SATISFACTORIO', listaOnu: 'SATISFACTORIO']]
            }
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', subsegmento: 'Consumo',
                         tasaReferencial: 15.20G, montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_actividad_economica')) {
                return [[condicion: 'EMPLEADO_PRIVADO', afiliacion: 'IESS', tiempoTrabajoMeses: 48]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_credito')) return moraPropia
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 48
            null
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains("estado = 'RECHAZADA'")) {
                estado = 'RECHAZADA'
                dictamenSolicitud = 'RECHAZADO'
                fechaCierreRegistrada = sql.contains('fecha_cierre')
            }
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_evaluacion') evaluacionGuardada = new LinkedHashMap<String, Object>(fila)
            if (tabla == 'tb_decision') decisionGuardada = new LinkedHashMap<String, Object>(fila)
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {
            subetapa = sub
            subetapasAvanzadas << sub
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {}
    }

    private MotorScoring.Entrada kissBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 5000.0G, plazo: 24, tasa: 14.90G, segmento: 'CONSUMO', subsegmento: 'Consumo',
            perfil: 1, estadoCivil: 'CASADO', cargasFamiliares: 1, edad: 35,
            ingresos: 1800.0G, ingresosFormales: 1800.0G, egresos: 600.0G, cuotaSfn: 0.0G,
            activos: 30000.0G, pasivos: 4000.0G, garantia: 'A11', opsCanceladas: 2,
            scoreBuro: 800, deudaVencida: 0.0G, tiempoTrabajoMeses: 48, listasOk: true,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    private MotorScoring.Entrada nanoBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 300.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'SOLTERO', sexo: 'F', cargasFamiliares: 1, edad: 30,
            ingresos: 900.0G, egresos: 400.0G, cuotaSfn: 0.0G, scoreBuro: 820, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true,
            moraVigenteInterna: false, antiguedadMeses: 6,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void cadaFiltroDuroDeMotorScoringTieneResultadoCumpleYNoCumple() {
        Map pasa = motor.evaluar(kissBase())
        assertTrue(pasa.superaFiltros as boolean)
        assertEquals([edad: true, capacidad: true, mora: true, sobreendeudamiento: true, listas: true, socioActivo: true], pasa.filtros)
        assertEquals('APROBADO', pasa.dictamen)

        // Edad < 18 y edad + plazo > 75
        [17, 74].each { int edadInvalida ->
            Map r = motor.evaluar(kissBase(edad: edadInvalida, plazo: 24))
            assertFalse((r.filtros as Map).edad as boolean)
            assertFalse(r.superaFiltros as boolean)
            assertEquals('RECHAZADO', r.dictamen)
            assertTrue((r.motivo as String).contains('edad'))
        }

        // Capacidad
        Map sinCap = motor.evaluar(kissBase(ingresos: 500.0G, egresos: 450.0G))
        assertFalse((sinCap.filtros as Map).capacidad as boolean)
        assertEquals('RECHAZADO', sinCap.dictamen)

        // Mora: deuda vencida externa, demanda judicial y mora propia interna
        [
            [deudaVencida: 100.0G],
            [demandaJudicial: true],
            [moraVigenteInterna: true],
        ].each { Map caso ->
            Map r = motor.evaluar(kissBase(caso))
            assertFalse((r.filtros as Map).mora as boolean)
            assertEquals('RECHAZADO', r.dictamen)
            assertTrue((r.motivo as String).contains('mora'))
        }

        // Sobreendeudamiento (> 70 %)
        Map sobre = motor.evaluar(kissBase(activos: 10000.0G, pasivos: 4000.0G, monto: 5000.0G))
        assertFalse((sobre.filtros as Map).sobreendeudamiento as boolean)
        assertEquals('RECHAZADO', sobre.dictamen)

        // Listas PLA/FT
        Map listas = motor.evaluar(kissBase(listasOk: false))
        assertFalse((listas.filtros as Map).listas as boolean)
        assertEquals('RECHAZADO', listas.dictamen)
        assertTrue((listas.motivo as String).contains('listas'))
    }

    @Test
    void elegibilidadYReglasDurasDeNanocreditoCumpleYNoCumple() {
        Map prod = MotorScoringTest.producto25(antiguedadMinimaMeses: 3)

        Map ok = nano.evaluar(nanoBase(), prod)
        assertTrue(ok.superaFiltros as boolean)
        assertEquals('APROBADO', ok.dictamen)
        assertTrue((ok.filtros as Map).values().every())

        // Cada regla dura de elegibilidad rechaza sin comité
        Map<String, Map> fallos = [
            socioActivo       : [socioActivo: false],
            identidad         : [identidadValidada: false],
            listas            : [listasOk: false],
            moraInterna       : [moraVigenteInterna: true],
            moraBuroDeuda     : [deudaVencida: 10.0G],
            moraBuroDemanda   : [demandaJudicial: true],
            moraBuroCalifE    : [peorCalificacion: 'E'],
            edadMin           : [edad: 17],
            edadMax           : [edad: 76],
            capacidad         : [ingresos: 150.0G],
            sobreendeudamiento: [cuotaSfn: 520.0G],
        ]
        fallos.each { String caso, Map cambio ->
            Map r = nano.evaluar(nanoBase(cambio), prod)
            assertEquals('RECHAZADO', r.dictamen, "Debe rechazar caso ${caso}")
            assertEquals('RECHAZO POR ELEGIBILIDAD', (r.detalle as Map).veredicto, "Veredicto en caso ${caso}")
            assertFalse(r.superaFiltros as boolean, "superaFiltros debe ser false en ${caso}")
            assertNull(r.oferta, "No debe emitir oferta en ${caso}")
        }

        // Sin autorización vigente no se decide: ni se aprueba ni se rechaza
        Map sinAutorizacion = nano.evaluar(nanoBase(consentimientoVigente: false), prod)
        assertEquals('SUJETO_VERIFICACION', sinAutorizacion.dictamen)
        assertNull(sinAutorizacion.oferta)

        // Antigüedad oficial incumplida rechaza; sin parametrizar (null) va a zona gris
        Map antBaja = nano.evaluar(nanoBase(antiguedadMeses: 1), prod)
        assertEquals('RECHAZADO', antBaja.dictamen)
        assertTrue((antBaja.motivo as String).contains('antigüedad'))

        Map sinParam = nano.evaluar(nanoBase(antiguedadMeses: 1), MotorScoringTest.producto25(antiguedadMinimaMeses: null))
        assertEquals('SUJETO_VERIFICACION', sinParam.dictamen)
        assertEquals('NO_PARAMETRIZADA', ((sinParam.detalle as Map).elegibilidad as Map).antiguedadMinima)
    }

    @Test
    void rechazoPorFiltroSePersisteYCierraSolicitudSinComite() {
        def bd = new BdFiltros(moraPropia: 1)
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override
            Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

            @Override
            List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        def servicio = new EvaluacionServicio(
            bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
            motor, nano, new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno,
        )

        Map res = servicio.evaluar(70L)

        assertEquals('RECHAZADO', res.dictamen)
        assertFalse((res.filtros as Map).mora as boolean)
        assertTrue((res.motivo as String).contains('mora'))
        assertNotNull(res.rci)
        assertNotNull(bd.evaluacionGuardada)
        assertFalse(bd.evaluacionGuardada.filtro_mora_vigente as boolean)
        assertFalse(bd.evaluacionGuardada.supera_filtros as boolean)
        assertEquals('RECHAZADO', bd.decisionGuardada.veredicto_maestro)
        assertFalse(bd.decisionGuardada.cumple_politica as boolean)
        assertEquals('RECHAZADA', bd.estado)
        assertTrue(bd.fechaCierreRegistrada)
        assertFalse(bd.subetapasAvanzadas.contains('4.2'), 'Un rechazo por filtro no debe pasar a comité (4.2)')
    }

    @Test
    void unSocioInactivoSeNiegaPorPoliticaTambienConPolizaOSinBuro() {
        [[:], [garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G], [scoreBuro: null, pdBuro: null]].each { Map caso ->
            Map r = motor.evaluar(kissBase(caso + [socioActivo: false]))
            assertEquals(['RECHAZADO', 'NEGADO POR POLÍTICA'], [r.dictamen, (r.detalle as Map).veredicto], "${caso}")
            assertTrue((r.motivo as String).contains('socio inactivo'), r.motivo as String)
            assertFalse(r.superaFiltros as boolean)
        }
    }

    @Test
    void precedenciaDeFiltrosSinHistorialEnBuroYConPolizaA17() {
        // Póliza A17 back-to-back (cubre > 111 % del monto) pero con mora vigente → RECHAZADO
        Map conPolizaYMora = motor.evaluar(kissBase(
            garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G, moraVigenteInterna: true,
        ))
        assertEquals('RECHAZADO', conPolizaYMora.dictamen)
        assertEquals('NEGADO POR POLÍTICA', (conPolizaYMora.detalle as Map).veredicto)

        // Sin historial en buró + póliza A17 + incumple listas → RECHAZADO
        Map sinBuroPolizaListas = motor.evaluar(kissBase(
            scoreBuro: null, pdBuro: null, garantia: 'A17', valorGarantia: 10000.0G, listasOk: false,
        ))
        assertEquals('RECHAZADO', sinBuroPolizaListas.dictamen)

        // Sin historial en buró + póliza A17 + sin capacidad de pago → RECHAZADO (no exime sin buró)
        Map sinBuroPolizaSinCap = motor.evaluar(kissBase(
            scoreBuro: null, pdBuro: null, garantia: 'A17', valorGarantia: 10000.0G, ingresos: 400.0G, egresos: 380.0G,
        ))
        assertEquals('RECHAZADO', sinBuroPolizaSinCap.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (sinBuroPolizaSinCap.detalle as Map).veredicto)
    }

    @Test
    void enProduccionBloqueaAprobacionAutomaticaSiFaltanParametrosOficiales() {
        def bd = new BdFiltros()
        def entornoProd = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'produccion'))
        def parametros = new ParametroServicio(bd, entornoProd) {
            @Override
            Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }

            @Override
            List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) {
                [ParametroServicio.ANTIGUEDAD]
            }
        }
        def servicio = new EvaluacionServicio(
            bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
            motor, nano, new ScoringMlCliente(''), null, new TxSinOp(), parametros, entornoProd,
        )

        Map producto = [idProducto: 1L, segmento: 'CONSUMO', subsegmento: 'Consumo']
        Map aprobado = motor.evaluar(kissBase())
        assertEquals('APROBADO', aprobado.dictamen)

        Map bloqueado = servicio.aplicarParametros(aprobado, producto)
        assertEquals('SUJETO_VERIFICACION', bloqueado.dictamen)
        assertTrue(((bloqueado.detalle as Map).parametrosInstitucionales as Map).bloqueoProduccion as boolean)
        assertTrue((bloqueado.motivo as String).contains(ParametroServicio.ANTIGUEDAD))

        // Un rechazo por política no se convierte en verificación manual aunque falten parámetros
        Map rechazado = motor.evaluar(kissBase(listasOk: false))
        Map sigueRechazado = servicio.aplicarParametros(rechazado, producto)
        assertEquals('RECHAZADO', sigueRechazado.dictamen)
        assertFalse(((sigueRechazado.detalle as Map).parametrosInstitucionales as Map).bloqueoProduccion as boolean)
    }

    @Test
    void cu03NoExponeEndpointRestYSeDisparaPorEventoTrasCommit() {
        assertNull(EvaluacionServicio.getAnnotation(RestController))
        assertNull(EvaluacionServicio.getAnnotation(RequestMapping))

        def metodo = EvaluacionServicio.getDeclaredMethod('alConsolidar', DatosConsolidados)
        def listener = metodo.getAnnotation(TransactionalEventListener)
        assertNotNull(listener, 'CU-03 debe dispararse por TransactionalEventListener')
        assertEquals(TransactionPhase.AFTER_COMMIT, listener.phase())
    }
}
