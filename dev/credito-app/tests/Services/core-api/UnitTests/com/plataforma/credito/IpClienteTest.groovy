package com.plataforma.credito

import com.plataforma.credito.comun.UsuarioActual
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

import static org.junit.jupiter.api.Assertions.*

/** A1: un X-Forwarded-For enviado por el cliente no cambia la IP registrada. */
class IpClienteTest {

    @AfterEach
    void limpiar() { RequestContextHolder.resetRequestAttributes() }

    @Test
    void ignoraXForwardedForDelCliente() {
        def req = new MockHttpServletRequest()
        req.remoteAddr = '203.0.113.7' // ya resuelta por RemoteIpValve
        req.addHeader('X-Forwarded-For', '1.2.3.4')
        RequestContextHolder.requestAttributes = new ServletRequestAttributes(req)
        assertEquals('203.0.113.7', UsuarioActual.ip())
    }

    @Test
    void sinPeticionNoHayIp() {
        assertNull(UsuarioActual.ip())
    }
}
