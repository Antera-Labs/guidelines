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

/**
 * US-23 · CU-3.3 (AL-49): verifica que un socio sin historial en buró (score 0 o null) nunca reciba
 * un puntaje imputado, derive a SUJETO_VERIFICACION en KISS (con PD maestra = PD interna) y en
 * Nanocrédito (modelo nano-digital-v2-sin-pd, relleno SIN_PD enmascarado a null en resultado(),
 * puntaje parcial sobre 60 y cupo.flujo), y sea rechazado si incumple filtros o capacidad incluso
 * con póliza A17.
 */
class SinHistorialBuroTest {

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

    static class BdSinPd extends Bd {
        Map<String, Object> evaluacionGuardada

        BdSinPd() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_evaluacion') && evaluacionGuardada) {
                return [[
                    idEvaluacion            : 1L,
                    scoreNum                : evaluacionGuardada.score_num,
                    categoria               : evaluacionGuardada.categoria,
                    pdMaestra               : evaluacionGuardada.pd_maestra,
                    pdInterna               : evaluacionGuardada.pd_interna,
                    pdBuro                  : evaluacionGuardada.pd_buro,
                    tasaRaroc               : evaluacionGuardada.tasa_raroc,
                    ratioCuotaIngreso       : evaluacionGuardada.ratio_cuota_ingreso,
                    filtroEdad              : evaluacionGuardada.filtro_edad,
                    filtroCapacidadMinima   : evaluacionGuardada.filtro_capacidad_minima,
                    filtroMoraVigente       : evaluacionGuardada.filtro_mora_vigente,
                    filtroSobreendeudamiento: evaluacionGuardada.filtro_sobreendeudamiento,
                    filtroListas            : evaluacionGuardada.filtro_listas,
                    factoresJson            : evaluacionGuardada.factores_json,
                    modelo                  : evaluacionGuardada.modelo,
                    detalle                 : [:],
                ]]
            }
            if (sql.contains('FROM tb_decision')) {
                return [[veredictoMaestro: 'SUJETO_VERIFICACION', motivo: MotorNanocredito.MOTIVO_SIN_PD]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) { null }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_evaluacion') evaluacionGuardada = new LinkedHashMap<String, Object>(fila)
            1L
        }
    }

    private MotorScoring.Entrada kissSinBuro(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 5000.0G, plazo: 24, tasa: 15.20G, segmento: 'CONSUMO', subsegmento: 'Consumo',
            perfil: 1, estadoCivil: 'CASADO', cargasFamiliares: 1, edad: 36,
            ingresos: 1800.0G, ingresosFormales: 1800.0G, egresos: 600.0G, cuotaSfn: 0.0G,
            activos: 30000.0G, pasivos: 4000.0G, garantia: 'A11', opsCanceladas: 2,
            scoreBuro: null, pdBuro: null, deudaVencida: 0.0G, tiempoTrabajoMeses: 48, listasOk: true,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    private MotorScoring.Entrada nanoSinBuro(Map cambios = [:]) {
        def e = new MotorScoring.Entrada(
            monto: 200.0G, plazo: 4, tasa: 15.60G, segmento: 'MICROCREDITO', subsegmento: MotorNanocredito.SUBSEGMENTO,
            perfil: 1, estadoCivil: 'CASADO', sexo: 'M', cargasFamiliares: 0, edad: 30,
            ingresos: 900.0G, egresos: 350.0G, cuotaSfn: 0.0G, scoreBuro: null, pdBuro: null,
            tiempoTrabajoMeses: 24, listasOk: true, identidadValidada: true, socioActivo: true,
            consentimientoVigente: true, antiguedadMeses: 6,
        )
        cambios.each { k, v -> e[k] = v }
        e
    }

    @Test
    void normalizaScoreCeroYNullSinImputar() {
        [[scoreBuro: 0], [scoreBuro: null], [:], null].each { Map consulta ->
            assertNull(EvaluacionServicio.puntajeBuro(consulta))
        }
        assertEquals(745, EvaluacionServicio.puntajeBuro([scoreBuro: 745]))

        assertTrue(MotorScoring.sinHistorialBuro(kissSinBuro()))
        assertFalse(MotorScoring.sinHistorialBuro(kissSinBuro(scoreBuro: 700)))
        assertFalse(MotorScoring.sinHistorialBuro(kissSinBuro(pdBuro: 0.12G)))
    }

    @Test
    void productoKissSinHistorialUsaSoloPdInternaYDerivaAVerificacion() {
        Map ev = motor.evaluar(kissSinBuro())
        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertEquals(MotorScoring.VEREDICTO_SIN_BURO, (ev.detalle as Map).veredicto)
        assertEquals(ev.pdInterna, ev.pd)
        assertEquals(ev.pdInterna, ev.pdBuro)
        Map riesgo = (ev.detalle as Map).riesgo as Map
        assertEquals('SIN_HISTORIAL', riesgo.fuentePdBuro)
        assertEquals([interna: 1.0d, buro: 0.0d], riesgo.pesos)
    }

    @Test
    void nanocreditoSinHistorialGuardaRellenoMarcadoYResultadoEnmascaraANull() {
        def e = nanoSinBuro()
        Map ev = nano.evaluar(e, MotorScoringTest.producto25())

        assertEquals('SUJETO_VERIFICACION', ev.dictamen)
        assertEquals(MotorNanocredito.MODELO_SIN_PD, ev.modelo)
        assertNull(ev.pd)
        assertNull(ev.pdInterna)
        assertNull(ev.pdBuro)
        assertNull(ev.score)
        assertNull(ev.categoria)
        assertNull(ev.puntoCorte)
        assertNull(((ev.detalle as Map).pricing as Map).tnaOptima)
        assertEquals(60, ((ev.detalle as Map).puntaje as Map).maximo)
        assertNull(((ev.detalle as Map).cupo as Map).final)
        assertTrue((((ev.detalle as Map).cupo as Map).flujo as BigDecimal) >= 50.0G)

        def bd = new BdSinPd()
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno)
        def servicio = new EvaluacionServicio(
            bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
            motor, nano, new ScoringMlCliente(''), null, new TxSinOp(), parametros, entorno,
        )

        servicio.guardarEvaluacion(73L, ev, e, [imputados: 0])
        assertNotNull(bd.evaluacionGuardada)
        assertEquals(MotorNanocredito.MODELO_SIN_PD, bd.evaluacionGuardada.modelo)
        assertEquals(EvaluacionServicio.SIN_PD.pd_maestra, bd.evaluacionGuardada.pd_maestra)
        assertEquals(EvaluacionServicio.SIN_PD.score_num, bd.evaluacionGuardada.score_num)
        assertEquals(EvaluacionServicio.SIN_PD.categoria, bd.evaluacionGuardada.categoria)

        // resultado(id) oculta el relleno SIN_PD devolviendo null en los campos de riesgo
        Map res = servicio.resultado(73L)
        assertEquals('SUJETO_VERIFICACION', res.dictamen)
        assertEquals(MotorNanocredito.MODELO_SIN_PD, res.modelo)
        assertNull(res.pd)
        assertNull(res.pdInterna)
        assertNull(res.pdBuro)
        assertNull(res.score)
        assertNull(res.categoria)
    }

    @Test
    void sinHistorialFallaDeCapacidadRechazaInclusoConPolizaA17YEnNanocreditoBajoMinimo() {
        // KISS sin historial + póliza A17 back-to-back pero sin capacidad → RECHAZADO
        Map kissRech = motor.evaluar(kissSinBuro(
            garantia: 'A17', valorGarantia: 10000.0G, monto: 5000.0G, ingresos: 500.0G, egresos: 450.0G,
        ))
        assertEquals('RECHAZADO', kissRech.dictamen)
        assertEquals('NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD', (kissRech.detalle as Map).veredicto)

        // Nanocrédito sin historial cuyo cupo.flujo < $50 → RECHAZADO por capacidad
        Map nanoRech = nano.evaluar(nanoSinBuro(monto: 50.0G, plazo: 1, ingresos: 220.0G), MotorScoringTest.producto25())
        assertEquals('RECHAZADO', nanoRech.dictamen)
        assertEquals('RECHAZO POR CAPACIDAD', (nanoRech.detalle as Map).veredicto)
    }
}
