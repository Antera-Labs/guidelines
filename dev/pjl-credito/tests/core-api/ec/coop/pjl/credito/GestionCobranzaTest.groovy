package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.frontera.Acceso
import ec.coop.pjl.credito.frontera.CarteraController
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.ResponseStatus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * US-18 · CU-6.2 (AL-61): verifica asignación de cobranzas (201/404/409/422), ejecución de gestiones
 * (auditoría con usuario, exigencia de fecha en PROMESA_PAGO, atención de alertas, paso a JUDICIAL con
 * DEMANDA), rechazo 403/409 ante caso ajeno o repetido, y anotaciones de control de acceso y visitas.
 */
class GestionCobranzaTest {

    static class BdCobranza extends Bd {
        Map<Long, Map<String, Object>> creditos = [
            1L: [idCredito: 1L, estado: 'VIGENTE', faseCobranza: 'TEMPRANA', diasMora: 25],
            2L: [idCredito: 2L, estado: 'CANCELADO', faseCobranza: 'PREVENTIVA', diasMora: 0],
            3L: [idCredito: 3L, estado: 'VENCIDO', faseCobranza: 'JUDICIAL', diasMora: 120],
        ]
        Map<Long, Map<String, Object>> gestiones = [:]
        Map<Long, Map<String, Object>> alertas = [
            50L: [idAlerta: 50L, idCredito: 1L, atendida: 'N'],
            51L: [idAlerta: 51L, idCredito: 1L, atendida: 'N'],
        ]
        final List<Map<String, Object>> auditorias = []
        long siguienteId = 100L

        BdCobranza() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_credito WHERE id_credito = :id FOR UPDATE')) {
                Map cr = creditos[p.id as Long]
                return cr ? [[idCredito: cr.idCredito]] : []
            }
            if (sql.contains('FROM v_cartera') && p.id) {
                Map cr = creditos[p.id as Long]
                return cr ? [cr] : []
            }
            if (sql.contains('FROM tb_usuario') && sql.contains('MIN(id_usuario)')) {
                return [[id: 20L]]
            }
            if (sql.contains('FROM tb_usuario') && p.u) {
                return (p.u as Long) in [20L, 21L] ? [[ok: 1]] : []
            }
            if (sql.contains('FROM tb_alerta_cartera') && p.a) {
                Map al = alertas[p.a as Long]
                return al && al.idCredito == (p.c as Long) ? [[ok: 1]] : []
            }
            if (sql.contains('FROM tb_gestion_cobranza') && p.c) {
                return gestiones.values().any { it.idCredito == p.c && it.idUsuario == p.u && it.estado == 'ASIGNADA' } ? [[ok: 1]] : []
            }
            if (sql.contains('FROM tb_gestion_cobranza') && p.id) {
                Map g = gestiones[p.id as Long]
                return g ? [g] : []
            }
            []
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') {
                auditorias << new LinkedHashMap<String, Object>(fila)
                return 1L
            }
            if (tabla == 'tb_gestion_cobranza') {
                Long id = siguienteId++
                gestiones[id] = [
                    idGestion: id, idCredito: fila.id_credito, idAlerta: fila.id_alerta,
                    fase: fila.fase, estado: fila.estado, idUsuario: fila.id_usuario,
                    observacion: fila.observacion,
                ]
                return id
            }
            1L
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('UPDATE tb_gestion_cobranza')) {
                Map g = gestiones[p.id as Long]
                g.estado = 'EJECUTADA'
                g.fase = p.f
                g.accion = p.a
                g.resultado = p.r
                g.fechaCompromiso = p.fc
                return 1
            }
            if (sql.contains("UPDATE tb_credito SET estado = 'JUDICIAL'")) {
                creditos[p.id as Long].estado = 'JUDICIAL'
                return 1
            }
            if (sql.contains("UPDATE tb_alerta_cartera SET atendida = 'S'") && p.a) {
                alertas[p.a as Long].atendida = 'S'
                return 1
            }
            if (sql.contains("UPDATE tb_alerta_cartera SET atendida = 'S'") && p.id) {
                alertas.values().findAll { it.idCredito == (p.id as Long) }.each { it.atendida = 'S' }
                return 1
            }
            1
        }
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void autenticar(String usuario, String rol, Long idUsuario) {
        Jwt jwt = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject(usuario)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol)
                .claim('nombre', usuario)
                .claim('idUsuario', idUsuario)
                .build()
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt)
    }

    @Test
    void asignacionDeCobranzaValidaDatosEstadoYAudita() {
        def bd = new BdCobranza()
        def servicio = new CarteraServicio(bd, new CarteraRepositorio(bd), new CatalogoRepositorio(bd), null, null)
        autenticar('analista.cartera', 'CARTERA', 10L)

        Map asignada = servicio.asignarCobranza([idCredito: 1L, idGestor: 20L, idAlerta: 50L, observacion: 'Mora temprana'])
        assertEquals('ASIGNADA', asignada.estado)
        assertEquals(20L, asignada.idUsuario)
        assertEquals('TEMPRANA', asignada.fase)
        assertEquals(1, bd.auditorias.count { it.accion == 'ASIGNAR_COBRANZA' && it.usuario == 'analista.cartera' })

        // 422 sin idCredito, gestor inválido o fase inválida
        assertEquals(422, assertThrows(ErrorNegocio) { servicio.asignarCobranza([:]) }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) { servicio.asignarCobranza([idCredito: 1L, idGestor: 99L]) }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) { servicio.asignarCobranza([idCredito: 1L, fase: 'OTRA']) }.estado.value())

        // 404 crédito o alerta inexistente; 409 crédito cancelado
        assertEquals(404, assertThrows(ErrorNegocio) { servicio.asignarCobranza([idCredito: 999L]) }.estado.value())
        assertEquals(404, assertThrows(ErrorNegocio) { servicio.asignarCobranza([idCredito: 1L, idAlerta: 999L]) }.estado.value())
        assertEquals(409, assertThrows(ErrorNegocio) { servicio.asignarCobranza([idCredito: 2L]) }.estado.value())
    }

    @Test
    void ejecucionDeGestionPromesaDemandaYAcessoIndebido() {
        def bd = new BdCobranza()
        def servicio = new CarteraServicio(bd, new CarteraRepositorio(bd), new CatalogoRepositorio(bd), null, null)

        autenticar('analista.cartera', 'CARTERA', 10L)
        Map g1 = servicio.asignarCobranza([idCredito: 1L, idGestor: 20L, idAlerta: 50L])
        Map g2 = servicio.asignarCobranza([idCredito: 3L, idGestor: 20L])

        // Gestor ajeno (21L intentando gestionar caso de 20L) → 404, como si no existiera
        autenticar('otro.gestor', 'COBRANZA', 21L)
        assertEquals(404, assertThrows(ErrorNegocio) {
            servicio.ejecutarCobranza(g1.idGestion as Long, [accion: 'LLAMADA', resultado: 'CONTACTADO'])
        }.estado.value())

        // Gestor asignado (20L): PROMESA_PAGO exige fechaCompromiso (422 si falta)
        autenticar('gestor.uno', 'COBRANZA', 20L)
        assertEquals(422, assertThrows(ErrorNegocio) {
            servicio.ejecutarCobranza(g1.idGestion as Long, [accion: 'ACUERDO_PAGO', resultado: 'PROMESA_PAGO'])
        }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) {
            servicio.ejecutarCobranza(g1.idGestion as Long, [accion: 'INVALIDA', resultado: 'CONTACTADO'])
        }.estado.value())

        // Con fechaCompromiso futura y monto positivo ejecuta, atiende alertas del crédito y audita con usuario
        String fechaFutura = "${LocalDate.now(ZoneId.of('America/Guayaquil')).plusDays(15)}"
        Map ejecutada = servicio.ejecutarCobranza(g1.idGestion as Long, [
            accion: 'ACUERDO_PAGO', resultado: 'PROMESA_PAGO', fechaCompromiso: fechaFutura, montoCompromiso: 250.0G,
        ])
        assertEquals('EJECUTADA', ejecutada.estado)
        assertEquals('S', bd.alertas[50L].atendida)
        assertEquals('S', bd.alertas[51L].atendida)
        assertEquals(1, bd.auditorias.count { it.accion == 'EJECUTAR_COBRANZA' && it.usuario == 'gestor.uno' })

        // Repetir sobre gestión ya ejecutada → 409
        assertEquals(409, assertThrows(ErrorNegocio) {
            servicio.ejecutarCobranza(g1.idGestion as Long, [accion: 'LLAMADA', resultado: 'CONTACTADO'])
        }.estado.value())

        // DEMANDA sobre crédito vencido en fase JUDICIAL pasa el estado del crédito a JUDICIAL (sin afectar al de fase temprana)
        Map judicial = servicio.ejecutarCobranza(g2.idGestion as Long, [accion: 'DEMANDA', resultado: 'RENUENTE'])
        assertEquals('JUDICIAL', judicial.fase)
        assertEquals('JUDICIAL', bd.creditos[3L].estado)
        assertEquals('VIGENTE', bd.creditos[1L].estado)
    }

    @Test
    void controladorExponeEndpointsYPermisosDeCobranzaYVisitas() {
        def mAsignar = CarteraController.getDeclaredMethod('asignar', Map)
        assertEquals(['/cobranzas'], mAsignar.getAnnotation(PostMapping).value() as List)
        assertEquals(HttpStatus.CREATED, mAsignar.getAnnotation(ResponseStatus).value())
        assertTrue(mAsignar.getAnnotation(PreAuthorize).value().contains('CARTERA'))

        def mEjecutar = CarteraController.getDeclaredMethod('ejecutar', Long, Map)
        assertEquals(['/cobranzas/{id}'], mEjecutar.getAnnotation(PutMapping).value() as List)
        assertTrue(mEjecutar.getAnnotation(PreAuthorize).value().contains('COBRANZA'))

        def mVisitas = CarteraController.getDeclaredMethod('visitas')
        assertEquals(['/cobranzas/visitas'], mVisitas.getAnnotation(GetMapping).value() as List)
        assertEquals(Acceso.COBRANZA, mVisitas.getAnnotation(PreAuthorize).value())
        assertNotNull(mVisitas)
    }
}
