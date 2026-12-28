package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt

/** La declaración de licitud de fondos la hace el socio: nunca se registra una que no hizo (CU-1.1 y control de CU-5.1). */
class LicitudFondosTest {

    static final String CEDULA = '1145525752'

    static class BdFalsa extends Bd {
        final List<String> efectos = []
        Map solicitud

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM v_tarifario')) {
                return [[idProducto: 1L, nombre: 'Consumo', segmento: 'CONSUMO', montoMinimo: 300.0G, montoMaximo: 50000.0G, plazoMaximoMeses: 60]]
            }
            if (sql.contains('FROM tb_socio')) return [[idSocio: 7L, cedula: CEDULA, agencia: 'Loja Centro']]
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 3L]]
            sql.contains('FROM v_bandeja_solicitudes') ? [[idSolicitud: 15L, idSubetapa: '1.2', estado: 'EN_PROCESO']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { efectos << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            efectos << "INSERT ${tabla}".toString()
            if (tabla == 'tb_solicitud_credito') solicitud = fila
            15L
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { efectos << procedimiento; [:] }
    }

    final BdFalsa bd = new BdFalsa()
    final SocioRepositorio socios = new SocioRepositorio(bd)
    final SolicitudRepositorio repo = new SolicitudRepositorio(bd)
    final SolicitudServicio servicio = new SolicitudServicio(bd, repo, socios, new CatalogoRepositorio(bd),
            null, null, null, null, new ConsentimientoServicio(bd, socios), null, null)
    final MovilController movil = new MovilController(servicio, repo, null, null, socios, null, null, null)

    private static Map desdeLaApp(Map cambios = [:]) {
        [idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo', actividad: [condicion: 'EMPLEADO_PUBLICO'], ingresos: [principal: 1200]] + cambios
    }

    private void sesionDelSocio() {
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'none').claim('rol', 'SOCIO').claim('idSocio', 7L).build()
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(jwt, null)
    }

    @AfterEach
    void cerrarSesion() { SecurityContextHolder.clearContext() }

    @Test
    void desdeLaAppSinDeclararResponde422YNoSeRegistra() {
        sesionDelSocio()
        [[:], [declaraLicitud: false], [declaraLicitud: null]].each { Map cambios ->
            ErrorNegocio e = assertThrows(ErrorNegocio) { movil.crear(desdeLaApp(cambios)) }
            assertEquals([422, 'REGLA_DE_NEGOCIO'], [e.estado.value(), e.codigo])
            assertTrue(e.message.contains('origen lícito'), e.message)
        }
        assertEquals([], bd.efectos)
    }

    @Test
    void desdeLaAppConLaDeclaracionSeRegistra() {
        sesionDelSocio()
        assertEquals(15L, movil.crear(desdeLaApp(declaraLicitud: true)).idSolicitud)
        assertEquals('S', bd.solicitud.declara_licitud)
    }

    /** En agencia se registra lo que llegó: sin la declaración, CU-5.1 detiene el expediente. */
    @Test
    void enAgenciaUnaDeclaracionOmitidaNoCuentaComoHecha() {
        Map formulario = [cedula: CEDULA, idProducto: 1, monto: 5000, plazoMeses: 24, destino: 'Capital de trabajo',
                          actividades: [[condicion: 'EMPLEADO_PUBLICO']], situacion: [sueldo: 1200]]
        [[null, 'N'], [[esPep: false], 'N'], [[declaraLicitud: false], 'N'], [[declaraLicitud: true], 'S']].each { decl, esperado ->
            servicio.crear(formulario + [declaraciones: decl], 'AGENCIA')
            assertEquals(esperado, bd.solicitud.declara_licitud, "declaraciones=${decl}")
        }
    }
}
