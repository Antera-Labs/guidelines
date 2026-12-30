package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.integracion.PublicadorMensajes
import ec.coop.pjl.credito.integracion.RelevoBandejaSalida
import ec.coop.pjl.credito.simulador.SimuladorController
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.MDC
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.nio.file.Path

/**
 * US-58 (AL-84): verifica la bandeja de salida transaccional (int_mensaje_salida) para los 5 tipos
 * de eventos CloudEvents 1.0 en UTC sin PII, el relevo distribuido con FOR UPDATE SKIP LOCKED,
 * reintentos exponenciales, transición a FALLIDO auditada al agotar intentos, e idempotencia por id.
 */
class BandejaSalidaEventosTest {

    static class TxSinOp implements PlatformTransactionManager {
        @Override
        TransactionStatus getTransaction(TransactionDefinition definition) { new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus status) {}

        @Override
        void rollback(TransactionStatus status) {}
    }

    static class BdOutbox extends Bd {
        final List<Map<String, Object>> mensajes = []
        final List<Map<String, Object>> auditorias = []
        String sqlSeleccion
        long seq = 1L

        BdOutbox() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM int_mensaje_salida')) {
                sqlSeleccion = sql
                return mensajes.findAll { it.estado == 'PENDIENTE' }.collect { Map m ->
                    [idMensaje: m.idMensaje, carga: new JsonSlurper().parseText(m.carga as String), intentos: m.intentos]
                }
            }
            []
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'int_mensaje_salida') {
                mensajes << (new LinkedHashMap<String, Object>(fila) + [idMensaje: seq++, estado: 'PENDIENTE', intentos: 0])
                return seq - 1
            }
            if (tabla == 'tb_auditoria') {
                auditorias << new LinkedHashMap<String, Object>(fila)
                return 1L
            }
            1L
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('UPDATE int_mensaje_salida')) {
                Map m = mensajes.find { it.idMensaje == (p.id as Long) }
                if (m) {
                    if (sql.contains("estado = 'PUBLICADO'")) {
                        m.estado = 'PUBLICADO'
                        m.intentos = p.i
                        m.ultimoError = null
                    } else {
                        m.estado = p.e
                        m.intentos = p.i
                        m.ultimoError = p.err
                        m.esperaSegundos = p.s
                    }
                }
            }
            1
        }
    }

    @Test
    void registraLosCincoEventosCloudEventsEnUtcSinDatosPersonales() {
        def bd = new BdOutbox()
        def bandeja = new BandejaSalida(bd, true)
        MDC.put('correlacion', 'corr-al84-outbox')
        try {
            Map<String, Map> cargas = [
                DatosConsolidados  : [idSolicitud: 10],
                DictamenEmitido    : [idSolicitud: 10, dictamen: 'APROBADO', instancia: 'MATRIZ_AUTOMATICA', categoria: 'A', modelo: 'glm-kiss-v15'],
                CreditoDesembolsado: [idSolicitud: 10, idCredito: 20, numeroOperacion: 'OP-2026-001', montoAcreditado: 4500.00, tipoOperacion: 'NUEVA'],
                MovimientoContable : [movimiento: 'DESEMBOLSO', referencia: 'OP-2026-001', idCredito: 20, fecha: '2026-12-29',
                                      moneda: 'USD', planCuentas: 'PENDIENTE_INSTITUCIONAL',
                                      partidas: [[concepto: 'CARTERA_DE_CREDITO', naturaleza: 'DEBE', valor: 4500.00]]],
                ProvisionCalculada : [periodo: '2026-12', fecha: '2026-12-29', moneda: 'USD', planCuentas: 'PENDIENTE_INSTITUCIONAL',
                                      categorias: [[categoria: 'A', creditos: 5, exposicion: 20000.00, perdidaEsperada: 200.00]],
                                      total: 200.00],
            ]

            Set<String> ids = [] as Set
            cargas.each { String tipo, Map datos ->
                String idEvento = bandeja.registrar(tipo, 10L, datos)
                assertNotNull(UUID.fromString(idEvento))
                ids << idEvento
            }

            assertEquals(5, ids.size(), 'Cada evento debe tener un id UUID único')
            assertEquals(5, bd.mensajes.size())
            bd.mensajes.each { Map m ->
                assertEquals('corr-al84-outbox', m.id_correlacion)
                Map sobre = new JsonSlurper().parseText(m.carga as String) as Map
                assertEquals('1.0', sobre.specversion)
                assertTrue((sobre.time as String).endsWith('Z'), "Instante debe guardarse en UTC: ${sobre.time}")
                String texto = m.carga as String
                ['cedula', 'nombres', 'correo', 'telefono'].each { String pii ->
                    assertFalse(texto.contains(pii), "El evento no debe incluir PII (${pii}): ${texto}")
                }
            }
        } finally {
            MDC.clear()
        }
    }

    @Test
    void relevoUsaSkipLockedReintentaConEsperaCrecienteYAuditaFallidoAlAgotarIntentos() {
        def bd = new BdOutbox()
        def tx = new TxSinOp()
        def bandeja = new BandejaSalida(bd, true)
        bandeja.registrar('DatosConsolidados', 33L, [idSolicitud: 33])

        boolean esbCaido = true
        def publicador = new PublicadorMensajes() {
            @Override
            void publicar(Map sobre) {
                if (esbCaido) throw new ErrorIntegracion('el ESB', 'Timeout para socio 1145525752')
            }
        }
        def relevo = new RelevoBandejaSalida(bd, publicador, tx, new AuditoriaIntegracion(bd, tx), true, 3)

        // Intentos 1 y 2 fallan: queda PENDIENTE con espera exponencial (2 s, 4 s) y error enmascarado
        assertEquals(0, relevo.relevar(10))
        assertTrue(bd.sqlSeleccion.contains('FOR UPDATE SKIP LOCKED'))
        assertTrue(bd.sqlSeleccion.contains('SYS_EXTRACT_UTC'))
        assertEquals('PENDIENTE', bd.mensajes[0].estado)
        assertEquals(2L, bd.mensajes[0].esperaSegundos)
        assertTrue((bd.mensajes[0].ultimoError as String).contains('11******52'))
        assertFalse((bd.mensajes[0].ultimoError as String).contains('1145525752'))

        assertEquals(0, relevo.relevar(10))
        assertEquals('PENDIENTE', bd.mensajes[0].estado)
        assertEquals(4L, bd.mensajes[0].esperaSegundos)

        // Intento 3 (maxIntentos = 3): pasa a FALLIDO y queda auditado MENSAJE_FALLIDO
        assertEquals(0, relevo.relevar(10))
        assertEquals('FALLIDO', bd.mensajes[0].estado)
        assertEquals(1, bd.auditorias.count { it.accion == 'MENSAJE_FALLIDO' })

        // Nuevo evento cuando el ESB responde: queda PUBLICADO
        esbCaido = false
        bandeja.registrar('DatosConsolidados', 34L, [idSolicitud: 34])
        assertEquals(1, relevo.relevar(10))
        assertEquals('PUBLICADO', bd.mensajes[1].estado)
    }

    @Test
    void consumidorEsbDescartaDuplicadosPorId(@TempDir Path tempDir) {
        def sim = new SimuladorController(tempDir.toString())
        Map sobre = BandejaSalida.sobre('DatosConsolidados', '50', [idSolicitud: 50], 'corr-dup')

        def r1 = sim.recibirEvento(sobre, sobre.id as String)
        def r2 = sim.recibirEvento(sobre, sobre.id as String)

        assertEquals(202, r1.statusCode.value())
        assertFalse(r1.body.duplicado as boolean)
        assertEquals(200, r2.statusCode.value())
        assertTrue(r2.body.duplicado as boolean)
        assertEquals(1, sim.eventosRecibidos('50').size())
    }
}
