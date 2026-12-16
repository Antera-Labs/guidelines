package ec.coop.pjl.credito.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

import java.util.concurrent.Executor

/** Hilos para las consultas externas en paralelo de SD-02 (buró y central de riesgos SB/SEPS). */
@Configuration
class EjecucionConfig {

    @Bean(name = 'integraciones')
    Executor integraciones() {
        def e = new ThreadPoolTaskExecutor()
        e.corePoolSize = 4
        e.maxPoolSize = 16
        e.queueCapacity = 100
        e.threadNamePrefix = 'integracion-'
        e.waitForTasksToCompleteOnShutdown = true
        e.awaitTerminationSeconds = 10
        e.initialize()
        e
    }
}
