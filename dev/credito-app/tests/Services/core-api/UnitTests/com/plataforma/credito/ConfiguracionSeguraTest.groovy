package com.plataforma.credito

import com.plataforma.credito.config.SeguridadConfig
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment

import static org.junit.jupiter.api.Assertions.*

/** A2 + T07: sin perfil ni secretos por defecto fuera de desarrollo. */
class ConfiguracionSeguraTest {

    private static Properties yaml(String archivo) {
        def f = new YamlPropertiesFactoryBean()
        f.resources = new ClassPathResource(archivo)
        f.object
    }

    @Test
    void applicationYmlNoTraePerfilNiSecretosPorDefecto() {
        Properties p = yaml('application.yml')
        assertNull(p.getProperty('spring.profiles.default'))
        assertEquals('${CREDITO_JWT_SECRET}', p.getProperty('credito.jwt.secreto'))
        assertEquals('${CREDITO_DB_PASSWORD}', p.getProperty('spring.datasource.password'))
        assertEquals('never', p.getProperty('server.error.include-message'))
    }

    @Test
    void elSecretoDeDesarrolloSoloSirveConElPerfilSimulador() {
        def config = new SeguridadConfig()
        def produccion = new MockEnvironment()
        produccion.setActiveProfiles('produccion')
        assertThrows(IllegalStateException) { config.claveJwt(SeguridadConfig.SECRETO_DESARROLLO, produccion) }

        def simulador = new MockEnvironment()
        simulador.setActiveProfiles('simulador')
        assertNotNull(config.claveJwt(SeguridadConfig.SECRETO_DESARROLLO, simulador))
        assertNotNull(config.claveJwt('x' * 40, produccion))
    }

    @Test
    void secretoCortoSeRechaza() {
        assertThrows(IllegalStateException) { new SeguridadConfig().claveJwt('corto', new MockEnvironment()) }
    }
}
