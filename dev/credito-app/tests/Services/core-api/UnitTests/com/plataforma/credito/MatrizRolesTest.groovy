package com.plataforma.credito

import com.plataforma.credito.config.SeguridadConfig
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.control.CarteraServicio
import com.plataforma.credito.control.SolicitudServicio
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.frontera.CarteraController
import com.plataforma.credito.frontera.PanelController
import com.plataforma.credito.frontera.SolicitudController
import com.plataforma.credito.integracion.CoreBancarioCliente
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.RequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping

import java.time.Instant

import static org.junit.jupiter.api.Assertions.*

/**
 * T05: matriz rol × endpoint del personal. Cada rol recibe 403 donde no corresponde y pasa la
 * autorización donde sí. Es la misma matriz que documenta docs/ARQUITECTURA.md.
 */
@WebMvcTest(controllers = [SolicitudController, CarteraController, PanelController],
        properties = ['credito.jwt.secreto=prueba-matriz-de-roles-clave-hs256-32-bytes-o-mas', 'credito.cors=http://localhost'])
@Import(SeguridadConfig)
class MatrizRolesTest {
    @MockitoBean Bd bd

    static final List<String> PERSONAL = ['ASESOR', 'ANALISTA', 'RIESGO', 'COMITE', 'OPERACIONES', 'CARTERA', 'COBRANZA', 'ADMIN']

    /** [método, ruta, roles permitidos] (ADMIN se incluye explícitamente). */
    static final List<List> MATRIZ = [
        ['GET', '/api/v1/panel', PERSONAL],
        ['GET', '/api/v1/catalogos/etapas', PERSONAL],
        ['GET', '/api/v1/catalogos/productos', PERSONAL],
        ['GET', '/api/v1/core/socios/1710034065', ['ASESOR', 'ANALISTA', 'ADMIN']],
        ['GET', '/api/v1/solicitudes', PERSONAL],
        ['GET', '/api/v1/solicitudes/1', PERSONAL],
        ['POST', '/api/v1/solicitudes', ['ASESOR', 'ANALISTA', 'ADMIN']],
        ['POST', '/api/v1/solicitudes/1/identidad', ['ASESOR', 'ANALISTA', 'ADMIN']],
        ['MULTIPART', '/api/v1/solicitudes/1/documentos', ['ASESOR', 'ANALISTA', 'ADMIN']],
        ['GET', '/api/v1/solicitudes/1/documentos/2/archivo', ['ASESOR', 'ANALISTA', 'RIESGO', 'COMITE', 'OPERACIONES', 'COBRANZA', 'ADMIN']],
        ['POST', '/api/v1/solicitudes/1/procesamiento', ['ASESOR', 'ANALISTA', 'RIESGO', 'ADMIN']],
        ['POST', '/api/v1/solicitudes/1/resolucion-comite', ['COMITE', 'ADMIN']],
        ['PUT', '/api/v1/solicitudes/1/condiciones', ['ANALISTA', 'RIESGO', 'COMITE', 'ADMIN']],
        ['POST', '/api/v1/solicitudes/1/formalizacion', ['OPERACIONES', 'ADMIN']],
        ['POST', '/api/v1/solicitudes/1/desembolso', ['OPERACIONES', 'ADMIN']],
        ['GET', '/api/v1/cartera', PERSONAL],
        ['GET', '/api/v1/cartera/1', PERSONAL],
        ['POST', '/api/v1/cartera/1/pagos', ['OPERACIONES', 'CARTERA', 'COBRANZA', 'ADMIN']],
        ['POST', '/api/v1/cartera/1/gestiones', ['COBRANZA', 'CARTERA', 'ADMIN']],
        ['POST', '/api/v1/cartera/monitoreo', ['CARTERA', 'RIESGO', 'ADMIN']],
        ['GET', '/api/v1/alertas', ['CARTERA', 'COBRANZA', 'RIESGO', 'ADMIN']],
        ['POST', '/api/v1/alertas/1/atencion', ['COBRANZA', 'CARTERA', 'RIESGO', 'ADMIN']],
        ['GET', '/api/v1/provisiones', ['CARTERA', 'RIESGO', 'COMITE', 'ADMIN']],
        ['POST', '/api/v1/provisiones/calculo', ['CARTERA', 'RIESGO', 'ADMIN']],
    ]

    @Autowired MockMvc mvc
    @Autowired JwtEncoder jwt

    @MockitoBean SolicitudServicio solicitudServicio
    @MockitoBean SolicitudRepositorio solicitudRepositorio
    @MockitoBean CarteraServicio carteraServicio
    @MockitoBean CarteraRepositorio carteraRepositorio
    @MockitoBean CatalogoRepositorio catalogoRepositorio
    @MockitoBean CoreBancarioCliente coreBancarioCliente
    @MockitoBean SocioRepositorio socioRepositorio

    private String token(String rol) {
        Instant ahora = Instant.now()
        def claims = JwtClaimsSet.builder().subject("prueba-${rol}".toString()).issuedAt(ahora).expiresAt(ahora.plusSeconds(600))
                .claim('rol', rol).claim('nombre', 'Prueba').claim('idUsuario', 1).build()
        jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
    }

    private RequestBuilder peticion(String metodo, String ruta, String rol) {
        def b = metodo == 'MULTIPART'
                ? MockMvcRequestBuilders.multipart(ruta).file('archivo', 'pdf'.bytes).param('tipo', 'CEDULA')
                : MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), ruta).contentType(MediaType.APPLICATION_JSON).content('{}')
        rol ? b.header('Authorization', "Bearer ${token(rol)}") : b
    }

    /** Estado HTTP; null si la petición pasó la autorización y falló dentro del controlador (servicios simulados). */
    private Integer estado(String metodo, String ruta, String rol) {
        try {
            mvc.perform(peticion(metodo, ruta, rol)).andReturn().response.status
        } catch (Exception ignorada) {
            null
        }
    }

    @Test
    void cadaRolRecibe403DondeNoCorrespondeYPasaDondeSi() {
        List<String> errores = []
        MATRIZ.each { List fila ->
            String metodo = fila[0], ruta = fila[1]
            List<String> permitidos = fila[2] as List<String>
            (PERSONAL + ['SOCIO']).each { String rol ->
                Integer s = estado(metodo, ruta, rol)
                boolean debe = rol in permitidos
                if (debe && s in [401, 403]) errores << "${rol} ${metodo} ${ruta}: ${s}, debía pasar".toString()
                if (!debe && s != 403) errores << "${rol} ${metodo} ${ruta}: ${s}, debía ser 403".toString()
            }
            if (estado(metodo, ruta, null) != 401) errores << "anónimo ${metodo} ${ruta}: debía ser 401".toString()
        }
        assertEquals([], errores)
    }

    @Test
    void todosLosEndpointsDelPersonalDeclaranSusRolesYEstanEnLaMatriz() {
        int endpoints = 0
        [SolicitudController, CarteraController, PanelController].each { Class c ->
            c.declaredMethods.findAll { m ->
                [GetMapping, PostMapping, PutMapping, PatchMapping, DeleteMapping].any { m.isAnnotationPresent(it) }
            }.each { m ->
                endpoints++
                assertNotNull(m.getAnnotation(PreAuthorize), "${c.simpleName}.${m.name} sin @PreAuthorize")
            }
        }
        assertEquals(MATRIZ.size(), endpoints, 'Un endpoint nuevo debe agregarse a la matriz')
    }
}
