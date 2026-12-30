package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.CandadoProgramador
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.Programador
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.frontera.CarteraController
import org.junit.jupiter.api.Test
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import java.time.LocalDate
import java.time.ZoneId

/**
 * US-17 · CU-6.1 (AL-60): verifica el programador diario de monitoreo de cartera (02:00 America/Guayaquil),
 * la ejecución única diaria entre varias réplicas mediante CandadoProgramador (FOR UPDATE SKIP LOCKED),
 * los filtros de consulta de cartera, la atención de alertas y la ausencia de endpoint REST que dispare CU-6.1.
 */
class MonitoreoCarteraTest {

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class BdMonitoreo extends Bd {
        boolean bloqueadaPorOtraReplica
        LocalDate ultimaEjecucion
        String ejecutadoPor
        String sqlCandado
        String ultimoSqlCartera
        Map<String, Object> ultimosParamsCartera
        int llamadasActualizarCartera
        final List<Map<String, Object>> auditorias = []
        final Map<Long, Boolean> alertasAtendidas = [10L: false]

        BdMonitoreo() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_subetapa')) {
                sqlCandado = sql
                return bloqueadaPorOtraReplica ? [] : [[idSubetapa: p.s, ultimaEjecucion: ultimaEjecucion]]
            }
            if (sql.contains('FROM lst_cartera_activa') || sql.contains('FROM v_cartera')) {
                ultimoSqlCartera = sql
                ultimosParamsCartera = new LinkedHashMap<String, Object>(p)
                return [[idCredito: 1L, estado: 'VIGENTE', faseCobranza: 'TEMPRANA', categoriaRiesgo: 'C', diasMora: 95]]
            }
            if (sql.contains('FROM tb_alerta_cartera')) {
                Long id = p.id as Long
                if (!alertasAtendidas.containsKey(id)) return []
                return [[idAlerta: id, idCredito: 1L, atendida: alertasAtendidas[id] ? 'S' : 'N']]
            }
            if (sql.contains('v_indicadores_cartera')) {
                return [[creditosActivos: 5, saldoTotal: 25000.0G]]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('UPDATE tb_subetapa')) {
                ultimaEjecucion = p.hoy as LocalDate
                ejecutadoPor = p.nodo as String
                return 1
            }
            if (sql.contains('UPDATE tb_alerta_cartera')) {
                Long id = p.id as Long
                if (!alertasAtendidas.containsKey(id) || alertasAtendidas[id]) return 0
                alertasAtendidas[id] = true
                return 1
            }
            1
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            if (procedimiento == 'pkg_credito.actualizar_cartera') llamadasActualizarCartera++
            [:]
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') auditorias << new LinkedHashMap<String, Object>(fila)
            1L
        }
    }

    @Test
    void programadorMonitoreoDiarioCorreALasDosDeLaMadrugadaSinEndpointPublico() {
        Scheduled anotacion = Programador.getDeclaredMethod('monitoreoDiario').getAnnotation(Scheduled)
        assertNotNull(anotacion)
        assertEquals('${pjl.programador.monitoreo:0 0 2 * * *}', anotacion.cron())
        assertEquals('${pjl.programador.zona:America/Guayaquil}', anotacion.zone())

        assertNull(Programador.getAnnotation(RestController))
        assertNull(Programador.getAnnotation(RequestMapping))

        // Ningún método POST/PUT en CarteraController dispara monitorear()
        List<String> rutasEscritura = CarteraController.declaredMethods.collectMany { m ->
            List<String> rutas = []
            PostMapping post = m.getAnnotation(PostMapping)
            PutMapping put = m.getAnnotation(PutMapping)
            if (post) rutas.addAll(post.value() as List<String>)
            if (put) rutas.addAll(put.value() as List<String>)
            rutas
        }
        assertFalse(rutasEscritura.any { it.contains('monitore') || it.contains('actualizar') },
                "CU-6.1 no debe exponer endpoint de monitoreo: ${rutasEscritura}")
    }

    @Test
    void candadoDistribuidoGarantizaUnaSolaEjecucionDiariaEntreVariasReplicas() {
        def bd = new BdMonitoreo()
        def cartera = new CarteraServicio(bd, new CarteraRepositorio(bd), new CatalogoRepositorio(bd), null, null)
        def candado = new CandadoProgramador(bd, new TxSinOp(), 'America/Guayaquil')
        def programador = new Programador(cartera, null, candado, null)

        // Réplica 1: ejecuta el cierre diario una vez, marca ultima_ejecucion = hoy y audita MONITOREO_CARTERA
        programador.monitoreoDiario()
        assertTrue(bd.sqlCandado.contains('FOR UPDATE SKIP LOCKED'))
        assertEquals(1, bd.llamadasActualizarCartera)
        assertEquals(LocalDate.now(ZoneId.of('America/Guayaquil')), bd.ultimaEjecucion)
        assertNotNull(bd.ejecutadoPor)
        assertEquals(1, bd.auditorias.count { it.accion == 'MONITOREO_CARTERA' })

        // Réplica 2 (mismo día): ultimaEjecucion == hoy → omite la ejecución
        assertFalse(candado.unaVezAlDia('6.1') { cartera.monitorear() })
        assertEquals(1, bd.llamadasActualizarCartera)

        // Réplica 3 (concurrente, fila bloqueada por SKIP LOCKED → sin fila): omite la ejecución
        bd.ultimaEjecucion = null
        bd.bloqueadaPorOtraReplica = true
        assertFalse(candado.unaVezAlDia('6.1') { cartera.monitorear() })
        assertEquals(1, bd.llamadasActualizarCartera)
    }

    @Test
    void filtrosDeCarteraYAtencionDeAlertasFuncionanCorrectamente() {
        def bd = new BdMonitoreo()
        def repo = new CarteraRepositorio(bd)
        def servicio = new CarteraServicio(bd, repo, new CatalogoRepositorio(bd), null, null)
        def controlador = new CarteraController(servicio, repo)

        // Cartera activa con todos los filtros aplicados en CarteraRepositorio real (incluido filtro por asesor)
        List<Map> res = controlador.cartera([
            estado: 'VIGENTE', fase: 'TEMPRANA', categoria: 'C', asesor: ' luis ', q: ' 1145525752 ', enMora: 'true', incluirCancelados: 'false',
        ])
        assertEquals(1, res.size())
        assertTrue(bd.ultimoSqlCartera.contains('FROM lst_cartera_activa'))
        assertTrue(bd.ultimoSqlCartera.contains('estado = :estado'))
        assertTrue(bd.ultimoSqlCartera.contains('fase_cobranza = :fase'))
        assertTrue(bd.ultimoSqlCartera.contains('categoria_riesgo = :cat'))
        assertTrue(bd.ultimoSqlCartera.contains('UPPER(asesor) LIKE :asesor'))
        assertTrue(bd.ultimoSqlCartera.contains('dias_mora > 0'))
        assertTrue(bd.ultimoSqlCartera.contains('(UPPER(socio) LIKE :q OR cedula LIKE :q OR numero_operacion LIKE :q)'))
        assertEquals([estado: 'VIGENTE', fase: 'TEMPRANA', cat: 'C', asesor: '%LUIS%', q: '%1145525752%'], bd.ultimosParamsCartera)

        // Con incluirCancelados = true y filtro por asesor consulta v_cartera con subconsulta sobre tb_solicitud_credito/tb_usuario
        controlador.cartera([incluirCancelados: 'true', asesor: ' luis '])
        assertTrue(bd.ultimoSqlCartera.contains('FROM v_cartera'))
        assertTrue(bd.ultimoSqlCartera.contains('tb_solicitud_credito s JOIN tb_usuario u'))
        assertEquals([asesor: '%LUIS%'], bd.ultimosParamsCartera)

        // Con incluirCancelados = true sin filtros opcionales consulta v_cartera y omite filtros vacíos
        controlador.cartera([incluirCancelados: 'true'])
        assertTrue(bd.ultimoSqlCartera.contains('FROM v_cartera'))
        assertFalse(bd.ultimoSqlCartera.contains('dias_mora > 0'))
        assertFalse(bd.ultimoSqlCartera.contains('fase_cobranza'))
        assertFalse(bd.ultimoSqlCartera.contains('LIKE :asesor'))
        assertFalse(bd.ultimoSqlCartera.contains('LIKE :q'))
        assertEquals([:], bd.ultimosParamsCartera)

        // Atender alerta existente la marca atendida; inexistente responde 404
        servicio.atenderAlerta(10L)
        assertTrue(bd.alertasAtendidas[10L])
        ErrorNegocio noEncontrada = assertThrows(ErrorNegocio) { servicio.atenderAlerta(999L) }
        assertEquals(404, noEncontrada.estado.value())
    }
}
