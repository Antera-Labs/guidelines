package com.plataforma.credito

import com.plataforma.credito.config.SeguridadConfig
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.frontera.PanelController
import com.plataforma.credito.integracion.CoreBancarioCliente
import groovy.json.JsonSlurper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

import java.time.Instant

import static org.junit.jupiter.api.Assertions.*

/**
 * Bloque 1 (pendiente): los desembolsos y pagos que el core no confirmó y la conciliación no resolvió
 * aparecen en el panel de Operaciones, Cartera y Admin; el resto de roles no los recibe.
 */
@WebMvcTest(controllers = [PanelController],
        properties = ['credito.jwt.secreto=prueba-panel-sin-confirmar-clave-hs256-32-bytes', 'credito.cors=http://localhost',
                      'credito.alertas.minutos-sin-confirmar=20'])
@Import(SeguridadConfig)
class PanelSinConfirmarTest {
    @MockitoBean Bd bd

    @Autowired MockMvc mvc
    @Autowired JwtEncoder jwt

    @MockitoBean CatalogoRepositorio catalogo
    @MockitoBean CarteraRepositorio cartera
    @MockitoBean SolicitudRepositorio solicitudes
    @MockitoBean CoreBancarioCliente core
    @MockitoBean SocioRepositorio socios

    @BeforeEach
    void datos() {
        Mockito.when(cartera.operacionesSinConfirmar(20)).thenReturn([
            [tipo: 'DESEMBOLSO', idSolicitud: 4, numero: 'SC-2026-000004', monto: 1500, estado: 'DESEMBOLSANDO'],
            [tipo: 'PAGO', idCredito: 9, numero: 'OP-00000009', monto: 80, estado: 'REVERSO_PENDIENTE'],
        ])
    }

    private List sinConfirmar(String rol) {
        Instant ahora = Instant.now()
        def claims = JwtClaimsSet.builder().subject("prueba-${rol}".toString()).issuedAt(ahora).expiresAt(ahora.plusSeconds(600))
                .claim('rol', rol).claim('nombre', 'Prueba').claim('idUsuario', 1).build()
        String token = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
        def r = mvc.perform(MockMvcRequestBuilders.get('/api/v1/panel').header('Authorization', "Bearer ${token}")).andReturn().response
        assertEquals(200, r.status)
        (new JsonSlurper().parseText(r.contentAsString) as Map).sinConfirmar as List
    }

    @Test
    void operacionesCarteraYAdminVenLasOperacionesSinConfirmar() {
        ['OPERACIONES', 'CARTERA', 'ADMIN'].each { String rol ->
            assertEquals(['DESEMBOLSANDO', 'REVERSO_PENDIENTE'], sinConfirmar(rol)*.estado, rol)
        }
        // usa el umbral configurado (20), no el de la conciliación
        Mockito.verify(cartera, Mockito.times(3)).operacionesSinConfirmar(20)
    }

    @Test
    void losDemasRolesNoLasReciben() {
        ['ASESOR', 'ANALISTA', 'RIESGO', 'COMITE', 'COBRANZA'].each { String rol ->
            assertEquals([], sinConfirmar(rol), rol)
        }
        Mockito.verify(cartera, Mockito.never()).operacionesSinConfirmar(Mockito.anyInt())
    }
}
