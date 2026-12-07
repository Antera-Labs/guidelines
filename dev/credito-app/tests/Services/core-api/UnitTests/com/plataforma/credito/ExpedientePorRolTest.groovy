package com.plataforma.credito

import com.plataforma.credito.control.MotorScoring
import com.plataforma.credito.control.SolicitudServicio
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken

import static org.junit.jupiter.api.Assertions.*

/** T05: lectura del expediente auditada y filtrada según el rol. */
class ExpedientePorRolTest {

    BdFalsa bd = new BdFalsa()
    SolicitudServicio servicio = new SolicitudServicio(bd, new SolicitudesFalsas(), new SociosFalsos(), new CatalogoFalso(),
            new MotorScoring(20000.0G, 'logit-credito-v1.2'), null, null, null, null, new TxFalsa())

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private void como(String rol) {
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'HS256').subject('prueba').claim('rol', rol).build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt)
    }

    @Test
    void cobranzaNoRecibeElDetalleDelBuro() {
        como('COBRANZA')
        Map e = servicio.consultarExpediente(10L)
        assertFalse(e.containsKey('externos'))
        assertTrue(e.containsKey('documentos'))
    }

    @Test
    void analistaRecibeElExpedienteCompletoYLaLecturaSeAudita() {
        como('ANALISTA')
        assertTrue(servicio.consultarExpediente(10L).containsKey('externos'))
        assertEquals(1, bd.auditorias.count { it == 'LECTURA_EXPEDIENTE' })
    }
}
