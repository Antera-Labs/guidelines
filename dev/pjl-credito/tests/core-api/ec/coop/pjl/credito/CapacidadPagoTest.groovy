package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertTrue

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

/**
 * US-08 · CU-3.2 (AL-44): analiza la capacidad de pago con piso INEC y amortización francesa,
 * guarda indicadores en tb_evaluacion, valida contraoferta y rechazo bajo el mínimo en Nanocrédito,
 * y comprueba la excepción provisional de póliza A17 (con y sin historial en buró) y el rechazo
 * por política financiera cuando no hay capacidad.
 */
class CapacidadPagoTest {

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

    static class BdCapacidad extends Bd {
        Map<String, Object> evaluacionGuardada
        Map<String, Object> decisionGuardada

        BdCapacidad() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 71L, idSocio: 11L, idProducto: 1L, idEtapa: 3, idSubetapa: '3.1',
                         estado: 'EN_PROCESO', dictamen: null, idConsentimiento: 6L,
                         montoSolicitado: 4000.0G, plazoMeses: 24]]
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
                return [[idSocio: 11L, cedula: '1145525752', estado: 'ACTIVO', fechaNacimiento: LocalDate.of(1989, 7, 15),
                         estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 3, provincia: 'LOJA']]
            }
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 6L]]
            if (sql.contains('FROM tb_documento')) return [[tipo: 'ROL_PAGOS', estado: 'VALIDADO']]
            if (sql.contains('FROM tb_consulta_externa')) {
                return [[fuente: 'BURO_CREDITO', scoreBuro: 810, deudaVencida: 0.0G, cuotaMensualSfn: 120.0G,
                         peorCalificacion: 'A1', maxDiasMora24m: 0, consultas30d: 0, enDemandaJudicial: 'N']]
            }
            if (sql.contains('FROM tb_situacion_financiera')) {
                // Gasto declarado 300 < piso INEC para 4 miembros (558.50)
                return [[totalIngresos: 1600.0G, sueldo: 1600.0G, totalEgresos: 420.0G, gastosFinancieros: 120.0G,
                         totalActivos: 25000.0G, totalPasivos: 3000.0G]]
            }
            if (sql.contains('FROM tb_datos_internos')) {
                return [[antiguedadMeses: 40, saldoAhorros: 700.0G, saldoCertificados: 0.0G, saldoPlazoFijo: 0.0G,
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
            if (sql.contains('FROM tb_credito')) return 0
            if (sql.contains('MAX(tiempo_trabajo_meses)')) return 48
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

    private MotorScoring.Entrada kissBase(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 5000.0G, plazo: 24, tasa: 15.20G, segmento: 'CONSUMO', subsegmento: 'Consumo',
            perfil: 1, estadoCivil: 'CASADO', cargasFamiliares: 3, edad: 36,
            ingresos: 1600.0G, ingresosFormales: 1600.0G, egresos: 300.0G, cuotaSfn: 100.0G,
            activos: 30000.0G, pasivos: 4000.0G, garantia: 'A11', opsCanceladas: 2,
            scoreBuro: 800, deudaVencida: 0.0G, tiempoTrabajoMeses: 48, listasOk: true,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void aplicaPisoInecCuandoGastoDeclaradoEsMenorYUsaAmortizacionFrancesa() {
        // 3 cargas → 4 miembros → piso INEC = 558.50 > gasto declarado 300.00
        Map evPiso = motor.evaluar(kissBase(egresos: 300.0G, cuotaSfn: 100.0G))
        Map cap = (evPiso.detalle as Map).capacidad as Map
        BigDecimal cuotaEsperada = MotorScoring.cuotaFrancesa(5000.0G, 15.20G, 24)

        assertEquals(0, 558.50G.compareTo(evPiso.gastoFamiliar as BigDecimal))
        assertEquals(0, 558.50G.compareTo(cap.pisoInec as BigDecimal))
        assertEquals(0, 558.50G.compareTo(cap.gastoFamiliarEfectivo as BigDecimal))
        assertEquals(cuotaEsperada, evPiso.cuota)
        // ingresoLiquido = 1600 - 558.50 - 100 = 941.50; consumo 60 % → cuotaMax = 564.90
        assertEquals(0, 941.50G.compareTo(cap.ingresoLiquido as BigDecimal))
        assertEquals(0, 564.90G.compareTo(cap.cuotaMaxima as BigDecimal))
        assertEquals(0, (941.50G - cuotaEsperada).compareTo(evPiso.flujo as BigDecimal))

        // Cuando el gasto declarado supera el piso INEC, se usa el declarado; en microcrédito factor = 50 %
        Map evMicro = motor.evaluar(kissBase(segmento: 'MICROCREDITO', subsegmento: 'Acumulación simple', egresos: 700.0G, cuotaSfn: 0.0G))
        Map capMicro = (evMicro.detalle as Map).capacidad as Map
        assertEquals(0, 700.00G.compareTo(evMicro.gastoFamiliar as BigDecimal))
        assertEquals(0, 900.00G.compareTo(capMicro.ingresoLiquido as BigDecimal))
        assertEquals(0, 450.00G.compareTo(capMicro.cuotaMaxima as BigDecimal))
    }

    @Test
    void guardaIndicadoresDeCapacidadEnTbEvaluacion() {
        def bd = new BdCapacidad()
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

        Map res = servicio.evaluar(71L)
        assertEquals('APROBADO', res.dictamen)
        assertNotNull(bd.evaluacionGuardada)
        assertEquals(0, 1600.00G.compareTo(bd.evaluacionGuardada.ingreso_mensual as BigDecimal))
        assertEquals(0, 558.50G.compareTo(bd.evaluacionGuardada.gasto_mensual as BigDecimal))
        assertEquals(0, 120.00G.compareTo(bd.evaluacionGuardada.cuotas_sfn as BigDecimal))
        assertEquals(MotorScoring.cuotaFrancesa(4000.0G, 15.20G, 24), bd.evaluacionGuardada.cuota_propuesta)
        assertTrue((bd.evaluacionGuardada.ratio_cuota_ingreso as BigDecimal) > 0)
        assertTrue((bd.evaluacionGuardada.nivel_endeudamiento as BigDecimal) > 0)
        assertTrue((bd.evaluacionGuardada.flujo_disponible as BigDecimal) > 0)
    }

    @Test
    void nanocreditoAjustaContraofertaYRechazaSiQuedaBajoElMinimo() {
        Map prod = MotorScoringTest.producto25()

        // Caso A: al plazo del nivel (4 meses) la cuota supera el tope de carga → contraoferta menor que cumple mínimos
        def entradaContra = new MotorScoring.Entrada(
            monto: 300.0G, plazo: 6, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 0, edad: 32,
            ingresos: 500.0G, egresos: 200.0G, cuotaSfn: 240.0G, scoreBuro: 760, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )
        Map contra = nano.evaluar(entradaContra, prod)
        assertEquals('APROBADO', contra.dictamen)
        assertEquals('CONTRAOFERTA AUTOMÁTICA', (contra.detalle as Map).veredicto)
        assertNotNull(contra.oferta)
        BigDecimal montoContra = (contra.oferta as Map).monto as BigDecimal
        assertTrue(montoContra >= 50.0G && montoContra < 300.0G)
        assertEquals(4, (contra.oferta as Map).plazo)

        // Caso B: el monto que cabe al plazo del nivel (Bronce: 3 meses) cae debajo de $50 → RECHAZO POR CAPACIDAD
        def entradaBajoMin = new MotorScoring.Entrada(
            monto: 80.0G, plazo: 6, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 0, edad: 32,
            ingresos: 500.0G, egresos: 200.0G, cuotaSfn: 286.0G, scoreBuro: 620, tiempoTrabajoMeses: 24,
            listasOk: true, identidadValidada: true, socioActivo: true, consentimientoVigente: true, antiguedadMeses: 6,
        )
        Map rechazado = nano.evaluar(entradaBajoMin, prod)
        assertEquals('RECHAZADO', rechazado.dictamen)
        assertEquals('RECHAZO POR CAPACIDAD', (rechazado.detalle as Map).veredicto)
        assertNull(rechazado.oferta)
    }

    @Test
    void excepcionBackToBackOperaConHistorialYNoOperaSinHistorialNiAnteFiltrosObjetivos() {
        // Con historial y póliza A17 cubriendo >= 111 % del monto: falla capacidad pero se aprueba por back-to-back
        Map conHist = motor.evaluar(kissBase(
            garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G, ingresos: 700.0G, egresos: 650.0G,
        ))
        assertFalse((conHist.filtros as Map).capacidad as boolean)
        assertEquals('APROBADO', conHist.dictamen)
        assertEquals('APROBACIÓN AUTÓNOMA / BACK-TO-BACK PÓLIZA', (conHist.detalle as Map).veredicto)

        // Sin historial en buró y misma póliza A17: la excepción no opera y se rechaza por capacidad
        Map sinHist = motor.evaluar(kissBase(
            scoreBuro: null, pdBuro: null, garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G,
            ingresos: 700.0G, egresos: 650.0G,
        ))
        assertEquals('RECHAZADO', sinHist.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (sinHist.detalle as Map).veredicto)

        // Con historial y póliza A17, pero incumple filtro objetivo (listas) → RECHAZADO por política
        Map filtroObj = motor.evaluar(kissBase(
            garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G, listasOk: false,
        ))
        assertEquals('RECHAZADO', filtroObj.dictamen)
        assertEquals('NEGADO POR POLÍTICA', (filtroObj.detalle as Map).veredicto)
    }

    @Test
    void sinCapacidadNiExcepcionRechazaPorPoliticaFinancieraConAlternativa() {
        Map r = motor.evaluar(kissBase(monto: 12000.0G, plazo: 24, ingresos: 1200.0G, egresos: 600.0G, cuotaSfn: 200.0G))
        assertFalse((r.filtros as Map).capacidad as boolean)
        assertEquals('RECHAZADO', r.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (r.detalle as Map).veredicto)
        assertTrue((r.motivo as String).contains('Alternativa:'))
    }
}
