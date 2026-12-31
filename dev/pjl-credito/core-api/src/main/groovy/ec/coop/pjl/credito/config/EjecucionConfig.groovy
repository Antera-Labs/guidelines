package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.UsuarioActual
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder

import java.util.concurrent.Executor

/** Hilos para las consultas externas en paralelo de SD-02 (buró y central de riesgos SB/SEPS) y para la evaluación de SD-03. */
@Configuration
class EjecucionConfig {

    /**
     * Propaga usuario JWT, IP del cliente (copiada como texto inmutable antes de lanzar la tarea para evitar
     * leer un HttpServletRequest reciclado por Tomcat) y X-Correlation-Id (MDC) a los hilos paralelos.
     */
    static TaskDecorator propagarContexto() {
        { Runnable tarea ->
            Authentication auth = SecurityContextHolder.context.authentication
            String ip = UsuarioActual.ip()
            Map<String, String> mdc = MDC.copyOfContextMap
            Runnable envuelta = {
                SecurityContext previo = SecurityContextHolder.createEmptyContext()
                previo.authentication = auth
                SecurityContextHolder.context = previo
                UsuarioActual.fijarIp(ip)
                if (mdc) MDC.setContextMap(mdc) else MDC.clear()
                try {
                    tarea.run()
                } finally {
                    SecurityContextHolder.clearContext()
                    UsuarioActual.limpiarIp()
                    MDC.clear()
                }
            }
            envuelta
        } as TaskDecorator
    }

    @Bean(name = 'integraciones')
    Executor integraciones() {
        new ThreadPoolTaskExecutor().tap {
            corePoolSize = 20
            maxPoolSize = 32
            queueCapacity = 100
            allowCoreThreadTimeOut = true
            threadNamePrefix = 'integracion-'
            taskDecorator = propagarContexto()
            waitForTasksToCompleteOnShutdown = true
            awaitTerminationSeconds = 10
            initialize()
        }
    }

    /**
     * Evaluación automática (SD-03). Siempre menos hilos que conexiones tiene el pool de Hikari: una ráfaga de evaluaciones
     * no deja sin conexiones a las peticiones. Con la cola llena, la tarea se rechaza y la toma el programador.
     */
    @Bean(name = 'evaluaciones')
    Executor evaluaciones(@Value('${pjl.evaluacion.hilos:4}') int hilos, @Value('${pjl.evaluacion.cola:100}') int cola,
                          @Value('${spring.datasource.hikari.maximum-pool-size:10}') int conexiones) {
        int tamano = Math.max(1, Math.min(hilos, conexiones - 1))
        new ThreadPoolTaskExecutor().tap {
            corePoolSize = tamano
            maxPoolSize = tamano
            queueCapacity = cola
            allowCoreThreadTimeOut = true
            threadNamePrefix = 'evaluacion-'
            taskDecorator = propagarContexto()
            waitForTasksToCompleteOnShutdown = true
            awaitTerminationSeconds = 10
            initialize()
        }
    }
}
