package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.RecaudoServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.frontera.CarteraController
import ec.coop.pjl.credito.frontera.RecaudoController
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders

import java.nio.charset.StandardCharsets

/** Pagos que registra el personal: con comprobante único y sin duplicar al reenviar; lo recaudado en el campo lo confirma otra persona. */
class PagosPersonalTest {

    static final String CLAVE = '3f0c2a4e-7b1d-4c58-9a36-0d5e8f7b2c11', OTRA = '9b7e61d2-05c4-4f3a-8e90-c1a2b3d4e5f6'
    static final String SOCIO = '1145525752'
    static final Long GESTOR = 20L, CAJERO = 50L

    static class BdPagos extends Bd {
        List<Map> pagos = []
        List<Map> recaudos = []
        List<Map> auditorias = []
        int turnos
        String cedulaPropia
        /** Otro pago con el mismo comprobante se confirma justo antes que este. */
        boolean carrera
        String restriccion = 'UK_PAGO_COMPROBANTE'

        BdPagos() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('AS cedula_propia')) return [[cedulaPropia: cedulaPropia]]
            if (sql.contains('AS cedula_socio')) return [[cedulaSocio: SOCIO]]
            if (sql.contains('UNION ALL')) {
                boolean usado = pagos.any { it.comprobante == p.comprobante } ||
                        recaudos.any { it.comprobante == p.comprobante && it.estado != 'RECHAZADO' && it.idRecaudo != p.propio }
                return usado ? [[ok: 1]] : []
            }
            if (sql.contains('WHERE clave_idempotencia = :clave')) return pagos.findAll { it.claveIdempotencia == p.clave }
            if (sql.contains('FROM tb_gestion_cobranza')) return p.c in [5L, 6L] && p.u == GESTOR ? [[ok: 1]] : []
            if (sql.contains('FROM cob_recaudo r') && sql.contains('ORDER BY')) {
                return recaudos.findAll { (!p.estado || it.estado == p.estado) && (!p.propios || it.propuestoPor == p.propios) }.collect { presentar(it) }
            }
            if (sql.contains('FROM cob_recaudo r')) return recaudos.findAll { it.idRecaudo == p.id }.collect { presentar(it) }
            if (sql.contains('FROM cob_recaudo')) return recaudos.findAll { it.idRecaudo == p.id }.collect { new HashMap(it) }
            if (sql.contains('FROM v_cartera')) return p.id in [5L, 6L] ? [[idCredito: p.id, idSocio: 7L, agencia: 'Loja Centro', estado: 'VIGENTE']] : []
            if (sql.contains('FROM tb_credito')) return [[idCredito: p.id]]
            []
        }

        private static Map presentar(Map r) {
            [motivo: null] + r.subMap(['idRecaudo', 'idCredito', 'monto', 'comprobante', 'estado', 'motivo']) + [propuestoPor: "Usuario ${r.propuestoPor}".toString(), fecha: 'hoy']
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.startsWith('LOCK TABLE cob_recaudo')) turnos++
            if (sql.contains('UPDATE tb_pago')) {
                if (carrera) throw new DuplicateKeyException("ORA-00001: ${restriccion}")
                pagos = pagos.collect { it.idPago == p.id ? it + [comprobante: p.comprobante, claveIdempotencia: p.clave] : it }
            }
            if (sql.contains('UPDATE cob_recaudo')) {
                assert p.u != recaudos.find { it.idRecaudo == p.id }.propuestoPor: 'ck_cob_recaudo_resuelto'
                recaudos = recaudos.collect { it.idRecaudo == p.id ? it + [estado: p.e, resueltoPor: p.u, motivo: p.m, idPago: p.p] : it }
            }
            1
        }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') auditorias = auditorias + [fila]
            if (tabla != 'cob_recaudo') return 1L
            if (recaudos.any { it.comprobante == fila.comprobante && it.estado != 'RECHAZADO' }) throw new DuplicateKeyException('ORA-00001: UK_COB_RECAUDO_COMPROBANTE')
            recaudos = recaudos + [[idRecaudo: recaudos.size() + 1L, idCredito: fila.id_credito, monto: fila.monto, comprobante: fila.comprobante,
                                    estado: 'PROPUESTO', propuestoPor: fila.propuesto_por]]
            recaudos.size() as Long
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
            if (procedimiento != 'pkg_credito.registrar_pago') return [:]
            pagos = pagos + [[idPago: pagos.size() + 1L, idCredito: entrada[0], monto: entrada[1], canal: entrada[2], referencia: entrada[3].toString()]]
            [(0): pagos.size() as Long]
        }
    }

    final BdPagos bd = new BdPagos()
    final OperacionesCoreFalsas.Transacciones tm = new OperacionesCoreFalsas.Transacciones(
            { [bd.pagos, bd.recaudos, bd.auditorias] }, { List f -> bd.pagos = f[0]; bd.recaudos = f[1]; bd.auditorias = f[2] })
    final CarteraRepositorio repo = new CarteraRepositorio(bd)
    final CarteraServicio cartera = new CarteraServicio(bd, repo, null, null, null)
    RecaudoServicio recaudos
    MockMvc mvc

    @BeforeEach
    void iniciar() {
        cartera.operaciones = OperacionesCoreFalsas.servicio(bd, tm)
        recaudos = new RecaudoServicio(bd, repo, cartera, cartera.operaciones)
        mvc = MockMvcBuilders.standaloneSetup(new CarteraController(cartera, repo), new RecaudoController(recaudos)).setControllerAdvice(new ManejoErrores()).build()
        operaciones()
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void operaciones(Long id = CAJERO) { AlcancePersonalTest.entrar('OPERACIONES', 'Loja Centro', id) }

    private static void cobranza(Long id = GESTOR) { AlcancePersonalTest.entrar('COBRANZA', 'Loja Centro', id) }

    private List enviar(String ruta, Map cuerpo = [:]) {
        def r = mvc.perform(post("/api/v1${ruta}").contentType(MediaType.APPLICATION_JSON).content(JsonOutput.toJson(cuerpo))).andReturn().response
        [r.status, new JsonSlurper().parseText(r.getContentAsString(StandardCharsets.UTF_8))]
    }

    private List pagar(Map cambios = [:], long credito = 5L) { enviar("/cartera/${credito}/pagos", [monto: 25, comprobante: 'A-100', clave: CLAVE] + cambios) }

    private static List corto(List r) { [r[0], r[1].codigo] }

    @Test
    void sinComprobanteOSinClaveNoSeRegistra() {
        [[comprobante: null], [comprobante: ' '], [comprobante: 'A 1'], [comprobante: 'X' * 41], [clave: null], [clave: 'corta'], [monto: 0]].each {
            assertEquals(422, pagar(it)[0], it.toString())
        }
        assertEquals([], bd.pagos)
    }

    @Test
    void reenviarLaMismaClaveDevuelveElMismoPago() {
        List primero = pagar(), segundo = pagar()
        assertEquals([200, 200], [primero[0], segundo[0]])
        assertEquals(primero[1].subMap(['idPago', 'referencia', 'comprobante']), segundo[1].subMap(['idPago', 'referencia', 'comprobante']))
        assertEquals([[1L, 'VENTANILLA', 'A-100', CLAVE]], bd.pagos.collect { [it.idPago, it.canal, it.comprobante, it.claveIdempotencia] })
        // La misma clave no sirve para otro pago
        assertEquals([422, 'CLAVE_REUTILIZADA'], corto(pagar([monto: 30])))
        assertEquals([409, 'ESTADO_INVALIDO'], corto(pagar([comprobante: 'A-101'])))
        assertEquals(409, pagar([:], 6L)[0])
        assertEquals(1, bd.pagos.size())
    }

    @Test
    void ventanillaYRecaudoReservanElTurnoAntesDeMirarElComprobante() {
        pagar()
        assertEquals(1, bd.turnos)
        cobranza()
        enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        assertEquals(2, bd.turnos)
        operaciones()
        enviar('/recaudos/1/confirmacion')
        assertEquals(3, bd.turnos)
    }

    @Test
    void unComprobanteRespaldaUnSoloPago() {
        pagar()
        assertEquals([409, 'COMPROBANTE_REPETIDO'], corto(pagar([clave: OTRA])))
        assertEquals([409, 'COMPROBANTE_REPETIDO'], corto(pagar([clave: OTRA, comprobante: ' a-100 '], 6L)), 'en otro crédito y en minúsculas')
        bd.carrera = true
        assertEquals([409, 'COMPROBANTE_REPETIDO'], corto(pagar([clave: OTRA, comprobante: 'A-200'])))
        bd.restriccion = 'UK_PAGO_CLAVE'
        assertEquals([409, 'ESTADO_INVALIDO'], corto(pagar([clave: OTRA, comprobante: 'A-200'])), 'la misma clave entró a la vez en otro crédito')
        assertEquals(1, bd.pagos.size(), 'el que pierde la carrera se deshace')
    }

    @Test
    void loRecaudadoEsUnPagoSoloCuandoLoConfirmaOtraPersona() {
        cobranza()
        List r = enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        assertEquals(201, r[0])
        assertEquals(['idRecaudo', 'idCredito', 'monto', 'comprobante', 'estado', 'propuestoPor', 'fecha', 'motivo'] as Set, r[1].keySet())
        assertEquals('PROPUESTO', r[1].estado)
        assertEquals([], bd.pagos, 'proponer no cambia el crédito')
        operaciones(GESTOR)
        ['confirmacion', 'rechazo'].each {
            assertEquals([409, 'MISMA_PERSONA'], corto(enviar("/recaudos/1/${it}", [motivo: 'No corresponde al crédito'])))
        }
        operaciones()
        assertEquals([409, 'COMPROBANTE_REPETIDO'], corto(pagar([comprobante: 'R-1'])), 'ya respalda un recaudo')
        assertEquals([200, 'CONFIRMADO'], enviar('/recaudos/1/confirmacion').with { [it[0], it[1].estado] })
        assertEquals([[5L, 40, 'R-1']], bd.pagos.collect { [it.idCredito, it.monto as int, it.comprobante] })
        assertEquals([1L, CAJERO], [bd.recaudos[0].idPago, bd.recaudos[0].resueltoPor])
        assertEquals([409, 'ESTADO_INVALIDO'], corto(enviar('/recaudos/1/confirmacion')))
        assertEquals(1, bd.pagos.size())
        assertEquals(404, enviar('/recaudos/99/confirmacion')[0])
    }

    @Test
    void elRechazoExigeMotivoYNoRegistraNada() {
        cobranza()
        enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        operaciones()
        assertEquals(422, enviar('/recaudos/1/rechazo', [motivo: 'corto'])[0])
        assertEquals([200, 'RECHAZADO'], enviar('/recaudos/1/rechazo', [motivo: 'El depósito no aparece en caja']).with { [it[0], it[1].estado] })
        assertEquals([], bd.pagos)
        assertEquals(200, pagar([comprobante: 'R-1'])[0], 'un recaudo rechazado libera el comprobante para la ventanilla')
    }

    @Test
    void cobranzaSoloProponeYVeSusCasos() {
        cobranza(21L)
        assertEquals([404, 'NO_ENCONTRADO'], corto(enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])))
        cobranza()
        assertEquals(enviar('/cartera/99/recaudos', [monto: 40, comprobante: 'R-1']).with { [it[0], it[1].codigo, it[1].detail] }, [404, 'NO_ENCONTRADO', 'El crédito no existe.'])
        assertEquals(422, enviar('/cartera/5/recaudos', [monto: 40])[0])
        enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        assertEquals([409, 'COMPROBANTE_REPETIDO'], corto(enviar('/cartera/6/recaudos', [monto: 10, comprobante: 'R-1'])))
        assertEquals(1, recaudos.listar(null).size())
        cobranza(21L)
        assertEquals([], recaudos.listar(null))
        cobranza(null)
        assertEquals(403, assertThrows(ErrorNegocio) { recaudos.listar(null) }.estado.value(), 'sin cuenta enlazada no ve los de todos')
        operaciones()
        assertEquals([1, 0], [recaudos.listar('PROPUESTO').size(), recaudos.listar('CONFIRMADO').size()])
        assertThrows(ErrorNegocio) { recaudos.listar("X' OR 1=1") }
    }

    @Test
    void nadieRegistraNiResuelvePagosDeSuPropioCredito() {
        cobranza()
        enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        bd.cedulaPropia = SOCIO
        assertEquals([409, 'CONFLICTO_INTERES'], corto(enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-2'])))
        operaciones()
        assertEquals([409, 'CONFLICTO_INTERES'], corto(pagar()))
        assertEquals([409, 'CONFLICTO_INTERES'], corto(enviar('/recaudos/1/confirmacion')))
        assertEquals([], bd.pagos)
    }

    @Test
    void cadaPasoQuedaEnLaBitacora() {
        cobranza()
        enviar('/cartera/5/recaudos', [monto: 40, comprobante: 'R-1'])
        operaciones()
        enviar('/recaudos/1/confirmacion')
        assertEquals(['CONFLICTO_NO_VERIFICABLE', 'PROPONER_RECAUDO', 'CONFLICTO_NO_VERIFICABLE', 'PAGO', 'CONFIRMAR_RECAUDO'], bd.auditorias*.accion,
                'sin la cédula del personal queda constancia de que no se comprobó')
        assertTrue(bd.auditorias.every { it.entidad == 'CREDITO' && it.id_entidad == '5' })
        def roles = AccesoLecturasTest.rolesDelCodigo()
        assertFalse(roles['post /cartera/{id}/pagos'].contains('COBRANZA'))
        assertEquals(['COBRANZA'] as Set, roles['post /cartera/{id}/recaudos'])
        assertEquals(['OPERACIONES'] as Set, roles['post /recaudos/{id}/confirmacion'])
    }
}
