package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertThrows

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.MovilController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt

/**
 * El socio solo ve y opera lo suyo (OWASP A01, IDOR): lo ajeno responde igual que lo inexistente y no tiene efectos.
 * Los repositorios son los reales, sobre un Oracle simulado donde solo existe el registro 1, del socio DUENO.
 */
class PropiedadSocioTest {

    static final Long DUENO = 2L
    static final Long OTRO = 1L
    static final Long AJENO = 1L
    static final Long INEXISTENTE = 999L
    static final String CLAVE = '3f0c2a4e-7b1d-4c58-9a36-0d5e8f7b2c11'

    static class BdFalsa extends Bd {
        final List<String> efectos = []

        BdFalsa() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (p.id != AJENO) return []
            if (sql.contains('FROM v_bandeja_solicitudes WHERE id_solicitud') || sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: AJENO, idSocio: DUENO, estado: 'EN_PROCESO', idSubetapa: '1.1']]
            }
            sql.contains('FROM v_cartera WHERE id_credito') ? [[idCredito: AJENO, idSocio: DUENO, estado: 'VIGENTE']] : []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { efectos << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { efectos << "INSERT ${tabla}".toString(); 1L }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { efectos << procedimiento; [(0): 1L] }
    }

    final BdFalsa bd = new BdFalsa()
    final SolicitudRepositorio repoSolicitudes = new SolicitudRepositorio(bd)
    final CarteraRepositorio repoCartera = new CarteraRepositorio(bd)
    final SocioRepositorio socios = new SocioRepositorio(bd) {
        @Override
        Map porId(Long id) { [cedula: '1100000000'] }
    }
    final CoreBancarioCliente core = new CoreBancarioCliente('http://core.test', new PoliticaIntegracion(1000, 1000, 0, 10)) {
        @Override
        Map socio(String cedula) { [cuentas: [[tipo: 'AHORRO_VISTA', numero: '2001', estado: 'ACTIVA']]] }

        @Override
        Map debitar(String cuenta, BigDecimal monto, String referencia) { bd.efectos << 'debito'; [comprobante: 'CB-1'] }
    }
    final SolicitudServicio solicitudes = new SolicitudServicio(bd, repoSolicitudes, socios, null, null, core, null, null, null, null, null)
    final CarteraServicio cartera = new CarteraServicio(bd, repoCartera, null, socios, core)
    final MovilController movil = new MovilController(solicitudes, repoSolicitudes, cartera, repoCartera, socios, null, null, core)

    private static void sesion(Long idSocio) {
        Jwt jwt = Jwt.withTokenValue('t').header('alg', 'none').claim('rol', 'SOCIO').claim('idSocio', idSocio).build()
        SecurityContextHolder.context.authentication = new TestingAuthenticationToken(jwt, null)
    }

    @BeforeEach
    void operacionesConElCore() {
        cartera.segundoFactor = new SegundoFactorFalso()
        cartera.operaciones = OperacionesCoreFalsas.servicio(bd, new OperacionesCoreFalsas.Transacciones({ null }, { }))
    }

    @AfterEach
    void cerrarSesion() { SecurityContextHolder.clearContext() }

    private static List respuesta(Closure accion) {
        ErrorNegocio e = assertThrows(ErrorNegocio) { accion() }
        [e.estado.value(), e.codigo, e.message]
    }

    @Test
    void pagarYDesistirLoAjenoDan404SinEfectos() {
        sesion(OTRO)
        assertEquals([404, 'NO_ENCONTRADO'], respuesta { movil.pagar(AJENO, [monto: 5], CLAVE) }.take(2))
        assertEquals([404, 'NO_ENCONTRADO'], respuesta { movil.desistir(AJENO, [estado: 'DESISTIDA']) }.take(2))
        assertEquals([], bd.efectos)
    }

    @Test
    void leerLoAjenoDa404() {
        sesion(OTRO)
        assertEquals([404, 'NO_ENCONTRADO'], respuesta { movil.solicitud(AJENO) }.take(2))
        assertEquals([404, 'NO_ENCONTRADO'], respuesta { movil.credito(AJENO) }.take(2))
    }

    @Test
    void loAjenoYLoInexistenteRespondenIgual() {
        sesion(OTRO)
        [
            'leer solicitud': { Long id -> movil.solicitud(id) },
            'desistir'      : { Long id -> movil.desistir(id, [estado: 'DESISTIDA']) },
            'enviar'        : { Long id -> movil.enviar(id) },
            'leer crédito'  : { Long id -> movil.credito(id) },
            'pagar'         : { Long id -> movil.pagar(id, [monto: 5], CLAVE) },
        ].each { nombre, accion ->
            assertEquals(respuesta { accion(INEXISTENTE) }, respuesta { accion(AJENO) }, nombre)
        }
    }

    /** Control de los dobles: con el dueño las mismas operaciones sí llegan al core y a Oracle. */
    @Test
    void elDuenoSiPagaYDesiste() {
        sesion(DUENO)
        movil.pagar(AJENO, [monto: 5], CLAVE)
        movil.desistir(AJENO, [estado: 'DESISTIDA'])
        assertEquals(['pkg_credito.validar_pago', 'debito', 'pkg_credito.registrar_pago'], bd.efectos.findAll { it == 'debito' || it.startsWith('pkg_credito.') && it.endsWith('_pago') })
        assertEquals(1, bd.efectos.count { it.contains("estado = 'DESISTIDA'") })
    }
}
