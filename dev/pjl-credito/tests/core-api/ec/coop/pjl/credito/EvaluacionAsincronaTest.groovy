package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.EjecucionConfig
import ec.coop.pjl.credito.control.DatosConsolidados
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.Programador
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import org.junit.jupiter.api.Test
import org.springframework.core.task.TaskRejectedException
import org.springframework.mock.env.MockEnvironment
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** La evaluación automática no retiene conexiones: corre en su propio ejecutor acotado y llama al modelo sin transacción abierta. */
class EvaluacionAsincronaTest {

    static class TxContada implements PlatformTransactionManager {
        volatile int abiertas = 0

        @Override
        synchronized TransactionStatus getTransaction(TransactionDefinition d) { abiertas++; new SimpleTransactionStatus() }

        @Override
        synchronized void commit(TransactionStatus s) { abiertas-- }

        @Override
        synchronized void rollback(TransactionStatus s) { abiertas-- }
    }

    final ControlesDecisionTest.BdControles bd = new ControlesDecisionTest.BdControles()
    final TxContada tx = new TxContada()

    private EvaluacionServicio servicio(Closure alEvaluar) {
        def entorno = new Entorno(new MockEnvironment().withProperty('pjl.entorno', 'uat'))
        def parametros = new ParametroServicio(bd, entorno) {
            @Override Map<String, Object> paraEvaluacion(Long idProducto, boolean esNano) { [:] }
            @Override List<String> faltantesOficiales(Long idProducto, boolean esNano, boolean exigirRaroc) { [] }
        }
        new EvaluacionServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), new CatalogoRepositorio(bd),
                new MotorScoring(new MotorScoring.Parametros()), new MotorNanocredito(), new ScoringMlCliente(''), null, tx, parametros, entorno) {
            @Override
            Map evaluarMotor(MotorScoring.Entrada e, Map producto, boolean explicar) {
                alEvaluar(e)
                super.evaluarMotor(e, producto, explicar)
            }
        }
    }

    /** El socio revoca mientras responde el modelo: la solicitud ya está suspendida cuando se va a guardar. */
    @Test
    void siElSocioRevocaDuranteLaEvaluacionNoHayDictamenNiCuentaComoFallo() {
        def s = servicio { bd.suspendida = true }
        s.evaluarAislada(9L)
        assertEquals([0, 0], [decisiones(), tx.abiertas])
        assertFalse(bd.auditorias.contains('EVALUACION_FALLA'))
        def e = assertThrows(ErrorNegocio) { s.evaluar(9L) }
        assertEquals([409, 'SOLICITUD_SUSPENDIDA'], [e.estado.value(), e.codigo])
    }

    @Test
    void sinAutorizacionVigenteNoHayDictamen() {
        bd.autorizada = false
        def e = assertThrows(ErrorNegocio) { servicio { }.evaluar(9L) }
        assertEquals(403, e.estado.value())
        assertEquals(0, decisiones())
    }

    private int decisiones() { bd.escrituras.count { it[0] == 'INSERT tb_decision' } as int }

    @Test
    void elModeloSeConsultaSinTransaccionAbierta() {
        List<Integer> abiertas = []
        servicio { abiertas << tx.abiertas }.evaluar(9L)
        assertEquals([0], abiertas)
        assertEquals([1, 0], [decisiones(), tx.abiertas])
    }

    @Test
    void siLosDatosCambianDuranteLaConsultaSeEvaluaDeNuevo() {
        List<BigDecimal> exposiciones = []
        servicio { MotorScoring.Entrada e ->
            exposiciones << e.exposicionPrevia
            bd.enTramite = 19000.0G                  // otra solicitud del socio se aprobó mientras tanto
        }.evaluar(9L)
        assertEquals([0, 19000], exposiciones.collect { it as int })
        assertEquals(1, decisiones())
        assertEquals('SUJETO_VERIFICACION', bd.escrituras.find { it[0] == 'INSERT tb_decision' }[1].veredicto_maestro)
    }

    @Test
    void elEventoSeProcesaEnElEjecutorDeEvaluaciones() {
        def ejecutor = new EjecucionConfig().evaluaciones(2, 5, 10) as ThreadPoolTaskExecutor
        def listo = new CountDownLatch(1)
        String hilo = null
        def s = servicio { hilo = Thread.currentThread().name; listo.countDown() }
        s.ejecutor = ejecutor
        try {
            s.alConsolidar(new DatosConsolidados(9L))
            assertTrue(listo.await(10, TimeUnit.SECONDS))
            assertTrue(hilo.startsWith('evaluacion-'), hilo)
            assertNotEquals(Thread.currentThread().name, hilo)
        } finally {
            ejecutor.destroy()
        }
    }

    @Test
    void conLaColaLlenaLaSolicitudQuedaParaElProgramador() {
        def s = servicio { }
        s.ejecutor = { Runnable r -> throw new TaskRejectedException('llena') } as Executor
        s.alConsolidar(new DatosConsolidados(9L))
        assertEquals(0, decisiones())
        assertFalse(bd.auditorias.contains('EVALUACION_FALLA'), 'no es un fallo del motor')
    }

    @Test
    void elEjecutorEsMenorQueElPoolDeConexiones() {
        def e = new EjecucionConfig().evaluaciones(50, 7, 10) as ThreadPoolTaskExecutor
        try {
            assertTrue(e.maxPoolSize < 10)
            assertEquals(7, e.queueCapacity)
        } finally {
            e.destroy()
        }
        String yml = new File('src/main/resources/application.yml').getText('UTF-8')
        assertTrue(yml.contains('connection-timeout: 5000'))
    }

    @Test
    void elProgramadorTambienRecuperaLasConsultasExternasInterrumpidas() {
        List<Integer> minutos = []
        def solicitudes = new SolicitudServicio(null, null, null, null, null, null, null, null, null, null, null) {
            @Override int recuperarConsultas(int m) { minutos << m; 1 }
        }
        def evaluaciones = new EvaluacionServicio(null, null, null, null, null, null, null, null, tx, null, null) {
            @Override int recuperarPendientes(int m) { 0 }
        }
        def p = new Programador(null, evaluaciones, null, null)
        p.solicitudes = solicitudes
        p.recuperarEvaluaciones()
        assertEquals([2], minutos)
    }
}
