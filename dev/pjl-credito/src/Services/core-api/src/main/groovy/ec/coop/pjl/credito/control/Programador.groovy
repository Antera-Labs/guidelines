package ec.coop.pjl.credito.control

import groovy.util.logging.Slf4j
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

import java.time.YearMonth

/**
 * Scheduler de core-api (SD-06): al cierre diario dispara el monitoreo de la cartera activa (CU-6.1:
 * días de mora, categoría, score de comportamiento y alertas tempranas) y el cálculo de provisiones
 * PD × LGD × EAD del período (CU-6.3). Se desactiva con pjl.programador.activo=false.
 */
@Slf4j
@Component
@EnableScheduling
@ConditionalOnProperty(name = 'pjl.programador.activo', havingValue = 'true', matchIfMissing = true)
class Programador {

    final CarteraServicio cartera

    Programador(CarteraServicio cartera) { this.cartera = cartera }

    @Scheduled(cron = '${pjl.programador.monitoreo:0 0 2 * * *}', zone = '${pjl.programador.zona:America/Guayaquil}')
    void monitoreoDiario() {
        try {
            cartera.monitorear()
            log.info('Monitoreo diario de cartera ejecutado (CU-6.1).')
        } catch (Exception e) {
            log.error('Falló el monitoreo diario de cartera', e)
        }
    }

    @Scheduled(cron = '${pjl.programador.provisiones:0 30 2 * * *}', zone = '${pjl.programador.zona:America/Guayaquil}')
    void provisionesDiarias() {
        try {
            cartera.calcularProvisiones(YearMonth.now().toString())
            log.info('Provisiones del período calculadas (CU-6.3).')
        } catch (Exception e) {
            log.error('Falló el cálculo diario de provisiones', e)
        }
    }
}
