package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate

/**
 * AL-30 (US-04): evita autorizaciones LOPDP duplicadas por socio y versión vigente,
 * serializa por socio y registra/expone el método de verificación controlado por el servidor.
 */
class ConsentimientoLopdpTest {

    @AfterEach
    void limpiarContexto() { SecurityContextHolder.clearContext() }

    private static void autenticarSocio(Long idSocio) {
        Jwt jwt = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject('1145525752')
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', 'SOCIO')
                .claim('nombre', 'María Fernanda')
                .claim('idUsuario', 50L)
                .claim('idSocio', idSocio)
                .build()
        SecurityContextHolder.context.authentication = new JwtAuthenticationToken(jwt, [new SimpleGrantedAuthority('ROLE_SOCIO')])
    }

    static class BdConsentimientos extends Bd {
        final List<Map<String, Object>> filas = []
        final List<Map<String, Object>> auditorias = []
        int bloqueosSocio = 0
        long secuencia = 100L

        BdConsentimientos() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_socio WHERE id_socio = :id FOR UPDATE')) {
                bloqueosSocio++
                return [[idSocio: p.id]]
            }
            if (sql.contains('FROM tb_socio s WHERE s.id_socio = :id')) {
                return [[idSocio: p.id, cedula: '1145525752', nombres: 'María', apellidoPaterno: 'Fernanda',
                         apellidoMaterno: 'López', celular: '0991112222', correo: 'maria@coop.ec']]
            }
            if (sql.contains('FROM tb_consentimiento_lopdp')) {
                List<Map<String, Object>> res = filas.findAll { (it.idSocio as Long) == (p.id as Long) }
                if (sql.contains("revocado = 'N'")) {
                    res = res.findAll { it.revocado == 'N' && !(it.vigenteHasta as LocalDate).isBefore(LocalDate.now()) }
                }
                if (sql.contains('version_texto = :v')) {
                    res = res.findAll { it.versionTexto == p.v }
                }
                return res.reverse()
            }
            []
        }

        @Override
        Long insertar(String tabla, Map<String, Object> vals, String columnaId = null) {
            if (tabla == 'tb_consentimiento_lopdp') {
                long id = ++secuencia
                filas << [
                    idConsentimiento   : id,
                    idSocio            : vals.id_socio,
                    tipo               : 'CENTRAL_RIESGOS_Y_DATOS',
                    canal              : vals.canal,
                    versionTexto       : vals.version_texto,
                    fechaOtorgamiento  : LocalDate.now(),
                    vigenteHasta       : vals.vigente_hasta,
                    verificadoBiometria: vals.verificado_biometria,
                    metodoVerificacion : vals.metodo_verificacion,
                    revocado           : 'N',
                    fechaRevocacion    : null,
                ]
                return id
            }
            1L
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('UPDATE tb_consentimiento_lopdp SET revocado')) {
                Map f = filas.find { it.idConsentimiento == p.c && it.idSocio == p.s && it.revocado == 'N' }
                if (!f) return 0
                f.revocado = 'S'
                f.fechaRevocacion = LocalDate.now()
                return 1
            }
            0
        }

        @Override
        void auditar(String u, String accion, String entidad, Object idEnt, String det, String ip) {
            auditorias << [usuario: u, accion: accion, entidad: entidad, idEntidad: idEnt, detalle: det]
        }
    }

    @Test
    void dobleEnvioGuardaUnaSolaVezYRegistraMetodoDeVerificacion() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)

        Long primero = servicio.firmar(7L, 'MOVIL', [acepta: true, verificadoBiometria: true, metodoVerificacion: 'WEBAUTHN_PLATAFORMA'])
        Long segundo = servicio.firmar(7L, 'MOVIL', [acepta: true])

        assertEquals(primero, segundo)
        assertEquals(1, bd.filas.size())
        assertEquals(2, bd.bloqueosSocio)
        assertEquals('N', bd.filas[0].verificadoBiometria)
        assertEquals('CREDENCIALES', bd.filas[0].metodoVerificacion)
        assertEquals(1, bd.auditorias.count { it.accion == 'CONSENTIMIENTO_LOPDP' })
        assertTrue((bd.auditorias[0].detalle as String).contains('CREDENCIALES'))
    }

    @Test
    void permiteFirmarDeNuevoTrasRevocacionOVersioAnteriorYRegistraCanalAgencia() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)

        // Una autorización vigente de una versión anterior no bloquea firmar la versión vigente (2026.1)
        bd.filas << [
            idConsentimiento: 50L, idSocio: 7L, tipo: 'CENTRAL_RIESGOS_Y_DATOS', canal: 'MOVIL',
            versionTexto: '2025.1', fechaOtorgamiento: LocalDate.now().minusMonths(6),
            vigenteHasta: LocalDate.now().plusMonths(12), verificadoBiometria: 'N',
            metodoVerificacion: 'CREDENCIALES', revocado: 'N', fechaRevocacion: null,
        ]
        Long idActual = servicio.firmar(7L, 'MOVIL', [acepta: true])
        assertNotEquals(50L, idActual)
        assertEquals(2, bd.filas.size())

        // Tras revocar, permite emitir una nueva autorización (por ejemplo, presencial en agencia)
        servicio.revocar(7L, idActual)
        Long idNuevo = servicio.firmar(7L, 'AGENCIA', [acepta: true])
        assertNotEquals(idActual, idNuevo)
        assertEquals('PRESENCIAL', bd.filas.last().metodoVerificacion)
        assertEquals('N', bd.filas.last().verificadoBiometria)
    }

    @Test
    void endpointsMovilSonIdempotentesYExponenMetodoDeVerificacion() {
        autenticarSocio(7L)
        BdConsentimientos bd = new BdConsentimientos()
        SocioRepositorio socios = new SocioRepositorio(bd)
        ConsentimientoServicio servicio = new ConsentimientoServicio(bd, socios)
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MovilController(null, null, null, null, socios, servicio, null, null))
                .setControllerAdvice(new ManejoErrores()).build()

        def r1 = mvc.perform(post('/api/v1/movil/consentimientos')
                .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson([acepta: true]))).andReturn().response
        def r2 = mvc.perform(post('/api/v1/movil/consentimientos')
                .contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson([acepta: true]))).andReturn().response
        def rGet = mvc.perform(get('/api/v1/movil/consentimientos')).andReturn().response

        assertEquals(201, r1.status)
        assertEquals(201, r2.status)
        assertEquals(200, rGet.status)

        List<Map> lista = new JsonSlurper().parseText(rGet.getContentAsString(StandardCharsets.UTF_8)) as List<Map>
        assertEquals(1, lista.size())
        assertEquals('2026.1', lista[0].versionTexto)
        assertEquals('N', lista[0].verificadoBiometria)
        assertEquals('CREDENCIALES', lista[0].metodoVerificacion)
    }
}
