package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.frontera.ParametroController
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt

import java.time.Instant
import java.time.LocalDate

/** El retiro de un parámetro lo propone una persona y lo aprueba otra; ninguna aprobación tiene efecto hacia atrás. */
class RetiroParametroTest {

    /** Aplica a las filas los UPDATE por id_valor; los demás solo se anotan. */
    static class BdParametros extends Bd {
        final Map<Long, Map> filas = [:]
        final List<List> escrituras = []
        Map insertada

        BdParametros() { super(null) }

        Map poner(Map cambios = [:]) {
            Map v = [idValor: 1L, codigo: 'TASA_DESGRAVAMEN', idProducto: null, version: 2, valor: 0.005G, origen: 'OFICIAL', estado: 'VIGENTE',
                     vigenteDesde: LocalDate.now().minusDays(30), vigenteHasta: null, propuestoPor: 'riesgo.uno', aprobadoPor: 'admin.uno'] + cambios
            filas[v.idValor as Long] = v
        }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM par_definicion')) return [[codigo: p.c, minimo: 0.0G, maximo: 1.0G, unidad: 'fracción', ambito: 'GLOBAL']]
            sql.contains('FROM par_valor WHERE id_valor') && filas[p.id as Long] ? [filas[p.id as Long]] : []
        }

        @Override Object valor(String sql, Map p = [:]) { 0 }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            escrituras << [sql, p]
            if (sql =~ /WHERE id_valor = :id/) {
                sql.findAll(/(\w+) = (?::(\w+)|'(\w+)'|(NULL))/) { List m ->
                    String campo = (m[1] as String).replaceAll(/_(\w)/) { List g -> (g[1] as String).toUpperCase() }
                    if (campo != 'idValor') filas[p.id as Long] = filas[p.id as Long] + [(campo): m[2] ? p[m[2]] : m[3]]
                }
            }
            1
        }

        @Override Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { insertada = fila; 1L }
    }

    final BdParametros bd = new BdParametros()
    final ParametroServicio servicio = new ParametroServicio(bd, new Entorno(new MockEnvironment()))

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void entrar(String usuario, String rol = 'ADMIN') {
        def jwt = Jwt.withTokenValue('t').header('alg', 'RS256').subject(usuario).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol).claim('nombre', usuario).claim('idUsuario', 1L).build()
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt)
    }

    private static List error(Closure c) { assertThrows(ErrorNegocio, c).with { [it.estado.value(), it.codigo] } }

    @Test
    void proponerElRetiroNoCambiaElValorVigente() {
        bd.poner()
        entrar('riesgo.dos', 'RIESGO')
        assertEquals(422, error { servicio.retirar(1L, [motivo: ' ']) }[0])
        Map v = servicio.retirar(1L, [motivo: 'Cambió la póliza'])
        assertEquals(['VIGENTE', 'riesgo.dos', null, 'Cambió la póliza'], [v.estado, v.retiroPropuestoPor, v.retiroResueltoPor, v.motivoRetiro])
        assertEquals(409, error { servicio.retirar(1L, [motivo: 'Otra vez']) }[0], 'ya hay un retiro por resolver')
    }

    @Test
    void elRetiroLoApruebaOtraPersona() {
        bd.poner()
        entrar('admin.dos')
        servicio.retirar(1L, [motivo: 'Cambió la póliza'])
        assertEquals(403, error { servicio.resolver(1L, [decision: 'APROBAR']) }[0])
        assertEquals('VIGENTE', bd.filas[1L].estado)
        entrar('admin.tres')
        assertEquals(422, error { servicio.resolver(1L, [decision: 'TAL VEZ']) }[0])
        Map v = servicio.resolver(1L, [decision: 'APROBAR'])
        assertEquals(['RETIRADO', 'admin.tres', 'admin.uno'], [v.estado, v.retiroResueltoPor, v.aprobadoPor])
        assertEquals(409, error { servicio.resolver(1L, [decision: 'APROBAR']) }[0])
    }

    @Test
    void unRetiroRechazadoDejaElValorVigenteYSePuedeProponerDeNuevo() {
        bd.poner()
        entrar('admin.dos')
        servicio.retirar(1L, [motivo: 'Cambió la póliza'])
        entrar('admin.tres')
        assertEquals(['VIGENTE', 'admin.tres'], servicio.resolver(1L, [decision: 'RECHAZAR']).with { [it.estado, it.retiroResueltoPor] })
        assertEquals(409, error { servicio.resolver(1L, [decision: 'APROBAR']) }[0], 'ya no hay nada por resolver')
        servicio.retirar(1L, [motivo: 'Nueva póliza aprobada'])
        assertEquals(['admin.tres', null], [bd.filas[1L].retiroPropuestoPor, bd.filas[1L].retiroResueltoPor])
    }

    @Test
    void aprobarTardeNoDaVigenciaHaciaAtras() {
        LocalDate hoy = LocalDate.now()
        bd.poner(estado: 'PROPUESTO', aprobadoPor: null, vigenteDesde: hoy.minusDays(10))
        entrar('admin.dos')
        assertEquals(['VIGENTE', hoy], servicio.resolver(1L, [decision: 'APROBAR']).with { [it.estado, it.vigenteDesde] })
        assertTrue(bd.escrituras.findAll { (it[1] as Map).containsKey('desde') }.every { it[1].desde == hoy }, 'la versión anterior cierra ayer, no antes')

        bd.poner(estado: 'PROPUESTO', aprobadoPor: null, vigenteDesde: hoy.plusDays(5))
        assertEquals(hoy.plusDays(5), servicio.resolver(1L, [decision: 'APROBAR']).vigenteDesde)
    }

    @Test
    void unaPropuestaCuyaVigenciaYaTerminoSoloSeRechaza() {
        LocalDate hoy = LocalDate.now()
        bd.poner(estado: 'PROPUESTO', aprobadoPor: null, vigenteDesde: hoy.minusDays(10), vigenteHasta: hoy.minusDays(1))
        entrar('admin.dos')
        assertEquals(409, error { servicio.resolver(1L, [decision: 'APROBAR']) }[0])
        assertEquals([], bd.escrituras)
        Map v = servicio.resolver(1L, [decision: 'RECHAZAR'])
        assertEquals(['RECHAZADO', hoy.minusDays(10)], [v.estado, v.vigenteDesde])
    }

    @Test
    void unaFechaDeVigenciaIlegibleEsUnDatoNoValido() {
        entrar('riesgo.uno', 'RIESGO')
        Map propuesta = [origen: 'OFICIAL', documentoRespaldo: 'Acta 1', valor: 0.01G]
        ['vigenteDesde', 'vigenteHasta'].each { String campo ->
            ['ayer', '2030-02-30', '01/01/2030', [a: 1], 20300101].each { Object fecha ->
                assertEquals([400, 'DATO_NO_VALIDO'], error { servicio.proponer('TASA_DESGRAVAMEN', propuesta + [(campo): fecha]) }, "${campo} ${fecha}")
            }
        }
        assertNull(bd.insertada)
        servicio.proponer('TASA_DESGRAVAMEN', propuesta + [vigenteDesde: LocalDate.now().plusDays(1).toString()])
        assertEquals(LocalDate.now().plusDays(1), bd.insertada.vigente_desde)
    }

    @Test
    void proponenLosMismosRolesQueEnUnAltaYApruebaAdministracion() {
        def rol = { String metodo -> ParametroController.declaredMethods.find { it.name == metodo && it.isAnnotationPresent(PreAuthorize) }.getAnnotation(PreAuthorize).value() }
        assertEquals([rol('proponer'), "hasRole('ADMIN')"], [rol('retirar'), rol('resolver')])
    }
}
