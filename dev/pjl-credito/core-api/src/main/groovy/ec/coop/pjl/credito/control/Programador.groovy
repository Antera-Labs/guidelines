package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Candado distribuido del programador en Oracle (SD-06), sin tablas nuevas: la fila de la subetapa automática
 * (6.1 monitoreo, 6.3 provisiones) se bloquea con SELECT … FOR UPDATE SKIP LOCKED. Con varias réplicas de core-api
 * (HPA 2–4) solo una ejecuta el proceso; tb_subetapa.ultima_ejecucion lo vuelve idempotente en el día y
 * ejecutado_por deja la traza de qué réplica lo hizo. Si la tarea falla, se revierte también la marca del día.
 */
@Slf4j
@Component
class CandadoProgramador {

    final Bd bd
    final TransactionTemplate tx
    final ZoneId zona
    final String nodo

    CandadoProgramador(Bd bd, PlatformTransactionManager tm, @Value('${pjl.programador.zona:America/Guayaquil}') String zona) {
        this.bd = bd
        this.tx = new TransactionTemplate(tm)
        this.zona = ZoneId.of(zona)
        this.nodo = (System.getenv('HOSTNAME') ?: InetAddress.localHost.hostName).take(120)
    }

    /** @return true si esta réplica ejecutó la tarea; false si otra la tiene o ya se hizo hoy. */
    boolean unaVezAlDia(String subetapa, Closure tarea) {
        LocalDate hoy = LocalDate.now(zona)
        tx.execute {
            Map fila = bd.uno('SELECT id_subetapa, ultima_ejecucion FROM tb_subetapa WHERE id_subetapa = :s FOR UPDATE SKIP LOCKED', [s: subetapa])
            if (!fila) {
                log.debug("Programador: la subetapa ${subetapa} está tomada por otra réplica en este instante; se omite.")
                return false
            }
            if (fila.ultimaEjecucion == hoy) return false
            tarea.call()
            bd.ejecutar('UPDATE tb_subetapa SET ultima_ejecucion = :hoy, ejecutado_por = :nodo WHERE id_subetapa = :s',
                    [hoy: hoy, nodo: nodo, s: subetapa])
            true
        } as boolean
    }
}

/**
 * Scheduler de core-api (SD-06): al cierre diario dispara el monitoreo de la cartera activa (CU-6.1: días de mora,
 * categoría, score de comportamiento, alertas tempranas y mora crítica) y el cálculo de provisiones PD × LGD × EAD
 * del período con su reporte diario (CU-6.3) vía PKG_CREDITO; cada cinco minutos recupera las evaluaciones SD-03 pendientes.
 * Ninguno expone endpoints (SAD §7.4). Se desactiva con pjl.programador.activo=false.
 */
@Slf4j
@Component
@EnableScheduling
@ConditionalOnProperty(name = 'pjl.programador.activo', havingValue = 'true', matchIfMissing = true)
class Programador {

    final CarteraServicio cartera
    final EvaluacionServicio evaluaciones
    final CandadoProgramador candado

    final ReporteServicio reportes
    @Autowired(required = false) OperacionCoreServicio operaciones
    @Autowired(required = false) SolicitudServicio solicitudes

    Programador(CarteraServicio cartera, EvaluacionServicio evaluaciones, CandadoProgramador candado, ReporteServicio reportes) {
        this.cartera = cartera; this.evaluaciones = evaluaciones; this.candado = candado; this.reportes = reportes
    }

    @Scheduled(cron = '${pjl.programador.monitoreo:0 0 2 * * *}', zone = '${pjl.programador.zona:America/Guayaquil}')
    void monitoreoDiario() {
        try {
            if (candado.unaVezAlDia('6.1') { cartera.monitorear() }) log.info('Monitoreo diario de cartera ejecutado (CU-6.1).')
        } catch (Exception e) {
            log.error('Falló el monitoreo diario de cartera', e)
        }
    }

    @Scheduled(cron = '${pjl.programador.provisiones:0 30 2 * * *}', zone = '${pjl.programador.zona:America/Guayaquil}')
    void provisionesDiarias() {
        try {
            LocalDate hoy = LocalDate.now(candado.zona)
            boolean hecho = candado.unaVezAlDia('6.3') {
                cartera.calcularProvisiones(YearMonth.from(hoy).toString())
                reportes.generarDiario(hoy.minusDays(1), YearMonth.from(hoy))      // el cierre es el del día que terminó
            }
            if (hecho) log.info('Provisiones del período y reporte diario generados (CU-6.3).')
        } catch (Exception e) {
            log.error('Falló el cálculo diario de provisiones', e)
        }
    }

    /** Recuperación: consultas externas que no llegaron a consolidarse (2.2) y evaluaciones de SD-03 que no terminaron (3.1). */
    @Scheduled(fixedDelayString = '${pjl.programador.recuperacion-ms:300000}', initialDelayString = '${pjl.programador.recuperacion-inicio-ms:60000}')
    void recuperarEvaluaciones() {
        try {
            int n = evaluaciones.recuperarPendientes(2)
            if (n) log.info("Recuperación SD-03: ${n} solicitud(es) evaluadas.")
        } catch (Exception e) {
            log.error('Falló la recuperación de evaluaciones pendientes', e)
        }
        try {
            int n = solicitudes?.recuperarConsultas(2) ?: 0
            if (n) log.info("Recuperación SD-02: ${n} solicitud(es) consolidadas.")
        } catch (Exception e) {
            log.error('Falló la recuperación de consultas externas interrumpidas', e)
        }
    }

    /** Conciliación con el core: deja a la vista las acreditaciones y débitos sin resultado. Nunca los reintenta. */
    @Scheduled(fixedDelayString = '${pjl.programador.operaciones-core-ms:60000}', initialDelayString = '${pjl.programador.operaciones-core-inicio-ms:30000}')
    void revisarOperacionesCore() {
        try {
            operaciones?.revisarAbiertas()
        } catch (Exception e) {
            log.error('Falló la revisión de operaciones con el core', e)
        }
    }
}
