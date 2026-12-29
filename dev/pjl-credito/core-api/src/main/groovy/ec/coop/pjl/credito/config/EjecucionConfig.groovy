package ec.coop.pjl.credito.config

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestAttributes
import org.springframework.web.context.request.RequestContextHolder

import java.util.concurrent.Executor

/** Hilos para las consultas externas en paralelo de SD-02 (buró y central de riesgos SB/SEPS). */
@Configuration
class EjecucionConfig {

    /** Propaga usuario JWT, IP de la petición y X-Correlation-Id (MDC) a los hilos paralelos de integración. */
    static TaskDecorator propagarContexto() {
        { Runnable tarea ->
            Authentication auth = SecurityContextHolder.context.authentication
            RequestAttributes req = RequestContextHolder.requestAttributes
            Map<String, String> mdc = MDC.copyOfContextMap
            Runnable envuelta = {
                SecurityContext previo = SecurityContextHolder.createEmptyContext()
                previo.authentication = auth
                SecurityContextHolder.context = previo
                RequestContextHolder.requestAttributes = req
                if (mdc) MDC.setContextMap(mdc) else MDC.clear()
                try {
                    tarea.run()
                } finally {
                    SecurityContextHolder.clearContext()
                    RequestContextHolder.resetRequestAttributes()
                    MDC.clear()
                }
            }
            envuelta
        } as TaskDecorator
    }

    @Bean(name = 'integraciones')
    Executor integraciones() {
        def e = new ThreadPoolTaskExecutor()
        e.corePoolSize = 4
        e.maxPoolSize = 16
        e.queueCapacity = 100
        e.threadNamePrefix = 'integracion-'
        e.taskDecorator = propagarContexto()
        e.waitForTasksToCompleteOnShutdown = true
        e.awaitTerminationSeconds = 10
        e.initialize()
        e
    }
}
