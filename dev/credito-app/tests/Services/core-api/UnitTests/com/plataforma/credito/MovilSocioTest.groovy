package com.plataforma.credito

import com.plataforma.credito.config.SeguridadConfig
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.control.CarteraServicio
import com.plataforma.credito.control.ConsentimientoServicio
import com.plataforma.credito.control.InformacionServicio
import com.plataforma.credito.control.SolicitudServicio
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.frontera.MovilController
import com.plataforma.credito.integracion.CoreBancarioCliente
import groovy.json.JsonOutput
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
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
import static org.mockito.ArgumentMatchers.any
import static org.mockito.ArgumentMatchers.anyLong
import static org.mockito.ArgumentMatchers.eq

/**
 * Canal móvil. T04: un socio no ve ni opera las solicitudes ni los créditos de otro socio
 * (404, sin tocar los servicios). A5: el balance que envía la app llega al formulario del motor.
 */
@WebMvcTest(controllers = [MovilController],
        properties = ['credito.jwt.secreto=prueba-canal-movil-clave-hs256-de-32-bytes-o-mas', 'credito.cors=http://localhost'])
@Import(SeguridadConfig)
class MovilSocioTest {
    @MockitoBean Bd bd

    static final long YO = 7
    static final long OTRO = 9

    @Autowired MockMvc mvc
    @Autowired JwtEncoder jwt

    @MockitoBean SolicitudServicio solicitudes
    @MockitoBean SolicitudRepositorio repoSolicitudes
    @MockitoBean CarteraServicio cartera
    @MockitoBean CarteraRepositorio repoCartera
    @MockitoBean SocioRepositorio socios
    @MockitoBean ConsentimientoServicio consentimientos
    @MockitoBean InformacionServicio info
    @MockitoBean CoreBancarioCliente core

    @BeforeEach
    void datos() {
        Mockito.when(repoSolicitudes.cabecera(1L)).thenReturn([idSolicitud: 1, idSocio: OTRO])
        Mockito.when(cartera.detalle(5L)).thenReturn([idCredito: 5, idSocio: OTRO, gestiones: [], alertas: []])
        Mockito.when(socios.porId(YO)).thenReturn([idSocio: YO, cedula: '1710034065'])
    }

    private String token(long idSocio) {
        Instant ahora = Instant.now()
        def claims = JwtClaimsSet.builder().subject('socio').issuedAt(ahora).expiresAt(ahora.plusSeconds(600))
                .claim('rol', 'SOCIO').claim('nombre', 'Socio').claim('idSocio', idSocio).build()
        jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
    }

    private int estado(def peticion) {
        mvc.perform(peticion.header('Authorization', "Bearer ${token(YO)}")).andReturn().response.status
    }

    @Test
    void unSocioNoVeNiOperaLaSolicitudDeOtro() {
        assertEquals(404, estado(MockMvcRequestBuilders.get('/api/v1/movil/solicitudes/1')))
        assertEquals(404, estado(MockMvcRequestBuilders.post('/api/v1/movil/solicitudes/1/identidad')))
        assertEquals(404, estado(MockMvcRequestBuilders.multipart('/api/v1/movil/solicitudes/1/documentos')
                .file('archivo', 'pdf'.bytes).param('tipo', 'CEDULA')))
        assertEquals(404, estado(MockMvcRequestBuilders.post('/api/v1/movil/solicitudes/1/envio')))
        assertEquals(404, estado(MockMvcRequestBuilders.post('/api/v1/movil/solicitudes/1/aceptacion')))
        Mockito.verifyNoInteractions(solicitudes)
        Mockito.verify(repoSolicitudes, Mockito.never()).condicion(anyLong())
    }

    @Test
    void unSocioNoVeElCreditoDeOtro() {
        assertEquals(404, estado(MockMvcRequestBuilders.get('/api/v1/movil/creditos/5')))
    }

    @Test
    void elPagoLlevaElSocioDelTokenNoUnoDelCuerpo() {
        estado(MockMvcRequestBuilders.post('/api/v1/movil/creditos/5/pagos').contentType(MediaType.APPLICATION_JSON)
                .header('Idempotency-Key', 'k1').content(JsonOutput.toJson([monto: 10, idSocio: OTRO])))
        // CarteraServicio.pagar rechaza el crédito ajeno con ese socio (M4, PagoIdempotenteTest)
        Mockito.verify(cartera).pagar(eq(5L), eq(new BigDecimal('10')), eq('MOVIL'), eq(YO), eq('k1'))
    }

    @Test
    void elBalanceDeLaAppLlegaAlFormularioDelMotor() {
        Map cuerpo = [idProducto: 1, monto: 3000, plazoMeses: 12, destino: 'Capital de trabajo', autorizacion: [acepta: true],
                      actividad: [condicion: 'COMERCIANTE'], ingresos: [principal: 900], egresos: [alimentacion: 200, deudas: 80],
                      ahorros: 500, bienesInmuebles: 20000, vehiculos: 6000, deudas: 4000]
        Mockito.when(solicitudes.crear(any(Map), eq('MOVIL'))).thenReturn([idSolicitud: 2, numero: 'S-2'])

        assertEquals(201, estado(MockMvcRequestBuilders.post('/api/v1/movil/solicitudes')
                .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(cuerpo))))

        ArgumentCaptor<Map> f = ArgumentCaptor.forClass(Map)
        Mockito.verify(solicitudes).crear(f.capture(), eq('MOVIL'))
        Map situacion = f.value.situacion as Map
        assertEquals('1710034065', f.value.cedula, 'la cédula sale de la ficha del socio del token')
        assertEquals(0, (situacion.bancos as BigDecimal).compareTo(500.0G))
        assertEquals(0, (situacion.bienesInmuebles as BigDecimal).compareTo(20000.0G))
        assertEquals(0, (situacion.vehiculos as BigDecimal).compareTo(6000.0G))
        assertEquals(0, (situacion.deudasSfnConsumo as BigDecimal).compareTo(4000.0G), 'saldo total de deudas, no la cuota del mes')
        assertEquals(80, situacion.gastosFinancieros, 'la cuota del mes va a egresos')
    }
}
