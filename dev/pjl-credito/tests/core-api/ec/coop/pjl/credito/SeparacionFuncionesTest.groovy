package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.DesembolsoServicio
import ec.coop.pjl.credito.control.EvaluacionServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.security.core.context.SecurityContextHolder

/** Una misma persona no reúne pasos incompatibles de un crédito, ni interviene en uno propio o de su cónyuge o garantizado. */
class SeparacionFuncionesTest {

    static final Long ID = 9L
    static final String SOCIO = '1145525752', CONYUGE = '1104680135', GARANTE = '1102345675', PROPIA = '1103456780'
    /** Acciones de negocio: ADMIN administra cuentas y parámetros, no interviene en el crédito. */
    static final List<String> SIN_ADMIN = [
        'post /solicitudes', 'patch /solicitudes/{id}', 'post /solicitudes/{id}/kyc', 'post /solicitudes/{id}/documentos',
        'put /solicitudes/{id}/documentos/{idDocumento}/revision', 'post /solicitudes/{id}/datos-internos', 'post /solicitudes/{id}/datos-externos',
        'post /decisiones/{id}/comite', 'put /decisiones/{id}/comite/fallo', 'put /decisiones/{id}/condiciones',
        'post /formalizaciones/validar', 'post /formalizaciones', 'post /desembolsos', 'put /desembolsos/{id}/legalizacion',
        'post /cartera/{id}/pagos', 'post /cobranzas', 'put /cobranzas/{id}', 'post /alertas/{id}/atencion',
    ]

    static class BdActores extends Bd {
        /** Lo que guardan la solicitud, la decisión, la oferta y la bitácora sobre quién hizo cada paso. */
        List<Map> actores = [[paso: 'CREACION', idUsuario: 11L], [paso: 'FALLO', idUsuario: 12L], [paso: 'CONDICIONES', idUsuario: 13L]]
        List<Map> desembolso = [[idUsuario: 14L]]
        String cedulaPropia = PROPIA
        String estado = 'EN_COMITE'
        final List<List> auditorias = []
        final List<String> escrituras = []

        BdActores() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains("AS paso")) return actores
            if (sql.contains("a.accion = 'DESEMBOLSO'")) return desembolso
            if (sql.contains('AS cedula_propia')) return [[cedulaPropia: cedulaPropia]]
            if (sql.contains('AS cedula_socio')) return [[cedulaSocio: SOCIO, cedulaConyuge: CONYUGE, detalleGarantia: "Garante: Ana Vega, C.I. ${GARANTE}."]]
            if (sql.contains('tb_consentimiento_lopdp')) return [[idConsentimiento: 3L]]
            if (sql.contains('FROM tb_documento')) return [[tipo: 'CONTRATO', estado: 'RECIBIDO'], [tipo: 'PAGARE', estado: 'RECIBIDO']]
            if (sql =~ /FROM (tb_solicitud_credito|v_bandeja_solicitudes|v_expediente_solicitud)/) {
                return [[idSolicitud: ID, idSocio: 7L, agencia: 'Loja Centro', estado: estado, idSubetapa: '4.2', dictamen: 'APROBADO', montoSolicitado: 1000.0G, plazoMeses: 12]]
            }
            []
        }

        @Override
        Object valor(String sql, Map p = [:]) { sql.contains('id_evaluacion') ? 3L : 0 }

        @Override
        int ejecutar(String sql, Map p = [:]) { escrituras << sql; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            tabla == 'tb_auditoria' ? auditorias << [fila.accion, fila.detalle] : escrituras << tabla
            1L
        }

        @Override
        Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) { escrituras << procedimiento; [:] }
    }

    final BdActores bd = new BdActores()
    final List<Long> desembolsados = []
    int aprobacionesValidadas = 0
    SolicitudServicio servicio

    @BeforeEach
    void iniciar() {
        def evaluaciones = new EvaluacionServicio(null, null, null, null, null, null, null, null, null, null, null) {
            @Override
            boolean consultasVencidas(Long id) { false }

            @Override
            void validarAprobacion(Long id, Map s, BigDecimal monto, int plazo) { aprobacionesValidadas++ }
        }
        servicio = new SolicitudServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd), null, evaluaciones, null, null, null, null, null, null)
        servicio.desembolsos = new DesembolsoServicio(bd, null, null, null, null, null) {
            @Override
            Map desembolsar(Long id, Closure comprobar) {
                if (bd.estado == 'APROBADA') comprobar([idSolicitud: id, estado: bd.estado])
                desembolsados << id
                [idCredito: 1L]
            }
        }
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private void entrar(String rol, Long id) { AlcancePersonalTest.entrar(rol, 'Loja Centro', id) }

    private static List rechazo(Closure accion) {
        def e = assertThrows(ErrorNegocio, accion)
        [e.estado.value(), e.codigo]
    }

    private void fallar() { servicio.resolverComite(ID, [dictamen: 'RECHAZADO', motivo: 'Capacidad de pago insuficiente', acta: 'AC-1', votosFavor: 0, votosContra: 3]) }

    @Test
    void quienCreoLaSolicitudNoLaFalla() {
        entrar('COMITE', 11L)
        assertEquals([409, 'MISMA_PERSONA'], rechazo { fallar() })
        assertEquals([], bd.escrituras)
        entrar('COMITE', 12L)
        fallar()
        assertTrue(bd.escrituras.contains('tb_decision'))
    }

    private void fallarCon(String dictamen, Object favor, Object contra) {
        servicio.resolverComite(ID, [dictamen: dictamen, motivo: 'Resolución motivada del comité', acta: 'AC-1', votosFavor: favor, votosContra: contra])
    }

    @Test
    void elFalloDelComiteExigeLaMayoriaQueDiceElDictamen() {
        entrar('COMITE', 12L)
        [['APROBADO', 0, 3], ['APROBADO', 1, 2], ['APROBADO', 2, 2], ['RECHAZADO', 3, 0], ['RECHAZADO', 2, 2],
         ['APROBADO', null, null], ['APROBADO', 3, null], ['RECHAZADO', null, 3],             // sin todos los votos
         ['APROBADO', 1, 0], ['RECHAZADO', 0, 2]].each { String dictamen, Object favor, Object contra ->     // menos de tres
            assertEquals(422, rechazo { fallarCon(dictamen, favor, contra) }[0], "${dictamen} ${favor}-${contra}")
        }
        assertEquals([[], 0], [bd.escrituras, aprobacionesValidadas])
        [['APROBADO', 2, 1], ['APROBADO', 3, 0], ['RECHAZADO', 1, 2]].each { String dictamen, int favor, int contra ->
            bd.escrituras.clear()
            fallarCon(dictamen, favor, contra)
            assertTrue(bd.escrituras.contains('tb_decision'), "${dictamen} ${favor}-${contra}")
        }
    }

    @Test
    void elMinimoDeVotosDelComiteSeConfigura() {
        entrar('COMITE', 12L)
        servicio.votosMinimosComite = 5
        assertEquals(422, rechazo { fallarCon('APROBADO', 4, 0) }[0])
        fallarCon('APROBADO', 3, 2)
        assertTrue(bd.escrituras.contains('tb_decision'))
    }

    @Test
    void quienCreoFalloOFijoCondicionesNoDesembolsa() {
        ['APROBADA', 'ACREDITANDO'].each { estado ->
            bd.estado = estado
            [11L, 12L, 13L].each { id ->
                entrar('OPERACIONES', id)
                assertEquals([409, 'MISMA_PERSONA'], rechazo { servicio.desembolsar(ID) }, "${estado} ${id}")
            }
        }
        assertEquals([], desembolsados)
        entrar('OPERACIONES', 14L)
        servicio.desembolsar(ID)
        assertEquals([ID], desembolsados)
    }

    @Test
    void quienIntervinoAntesNoDefineCondicionesNiFormaliza() {
        bd.estado = 'APROBADA'
        [11L, 12L].each { id ->
            entrar('ANALISTA', id)
            assertEquals([409, 'MISMA_PERSONA'], rechazo { servicio.definirCondiciones(ID, [:]) }, "condiciones ${id}")
        }
        [11L, 12L, 13L].each { id ->
            entrar('OPERACIONES', id)
            assertEquals([409, 'MISMA_PERSONA'], rechazo { servicio.validarExpediente(ID) }, "validar ${id}")
            assertEquals([409, 'MISMA_PERSONA'], rechazo { servicio.formalizar(ID, [version: 1]) }, "formalizar ${id}")
        }
    }

    @Test
    void quienDesembolsoNoLegaliza() {
        bd.estado = 'DESEMBOLSADA'
        entrar('JEFE_AGENCIA', 14L)
        assertEquals([409, 'MISMA_PERSONA'], rechazo { servicio.legalizar(ID) })
        entrar('JEFE_AGENCIA', 15L)
        servicio.legalizar(ID)
        assertTrue(bd.escrituras.contains('pkg_credito.legalizar_pagare'))
        assertFalse(bd.auditorias.any { it[0] == 'SEGREGACION_SIN_DATO' })
        // Un desembolso anterior sin autor en la bitácora: se legaliza y queda constancia
        bd.desembolso = []
        servicio.legalizar(ID)
        assertEquals(1, bd.auditorias.count { it[0] == 'SEGREGACION_SIN_DATO' })
    }

    /** Un dato histórico que falta no se da por bueno en silencio ni detiene el trámite: queda en la bitácora. */
    @Test
    void siFaltaQuienHizoUnPasoQuedaConstancia() {
        bd.actores = [[paso: 'CREACION', idUsuario: null], [paso: 'FALLO', idUsuario: 12L]]
        entrar('COMITE', 30L)
        fallar()
        List aviso = bd.auditorias.findAll { it[0] == 'SEGREGACION_SIN_DATO' }
        assertEquals(1, aviso.size())
        assertTrue((aviso[0][1] as String).contains('CREACION'))
    }

    @Test
    void unaSesionSinCuentaEnlazadaNoFallaNiDesembolsa() {
        entrar('COMITE', null)
        assertEquals([403, 'PROHIBIDO'], rechazo { fallar() })
        bd.estado = 'APROBADA'
        entrar('OPERACIONES', null)
        assertEquals([403, 'PROHIBIDO'], rechazo { servicio.desembolsar(ID) })
    }

    @Test
    void nadieIntervieneEnUnCreditoPropioDeSuConyugeOQueGarantiza() {
        [SOCIO, CONYUGE, GARANTE].each { cedula ->
            bd.cedulaPropia = cedula
            Map<String, List> acciones = [
                fallo   : ['COMITE', 'EN_COMITE', { fallar() }], derivar: ['ANALISTA', 'APROBADA', { servicio.derivarComite(ID, [:]) }],
                condiciones: ['ANALISTA', 'APROBADA', { servicio.definirCondiciones(ID, [:]) }],
                validar : ['OPERACIONES', 'APROBADA', { servicio.validarExpediente(ID) }],
                formalizar: ['OPERACIONES', 'APROBADA', { servicio.formalizar(ID, [version: 1]) }],
                desembolso: ['OPERACIONES', 'APROBADA', { servicio.desembolsar(ID) }], legalizar: ['JEFE_AGENCIA', 'DESEMBOLSADA', { servicio.legalizar(ID) }],
                desistir: ['ASESOR', 'EN_PROCESO', { servicio.desistir(ID, [estado: 'DESISTIDA']) }],
                internos: ['ANALISTA', 'EN_PROCESO', { servicio.validarDatosInternos(ID) }], externos: ['ANALISTA', 'EN_PROCESO', { servicio.validarDatosExternos(ID) }],
            ]
            acciones.each { nombre, caso ->
                entrar(caso[0] as String, 40L)
                bd.estado = caso[1]
                assertEquals([409, 'CONFLICTO_INTERES'], rechazo(caso[2] as Closure), "${nombre} con ${cedula}")
            }
        }
        assertEquals([[], []], [bd.escrituras, desembolsados])
    }

    @Test
    void nadieRegistraSuPropiaSolicitud() {
        entrar('ASESOR', 40L)
        [SOCIO, CONYUGE].each { cedula ->
            bd.cedulaPropia = cedula
            assertEquals([409, 'CONFLICTO_INTERES'], rechazo {
                servicio.crear([cedula: SOCIO, idProducto: 1, monto: 500, plazoMeses: 12, destino: 'Estudios',
                                conyuge: [nombres: 'Ana', apellidos: 'Vega', cedula: CONYUGE]], 'AGENCIA')
            })
        }
    }

    @Test
    void sinCedulaDelPersonalSeAdvierteUnaVezPorDecision() {
        bd.cedulaPropia = null
        entrar('COMITE', 40L)
        fallar()
        assertEquals(1, bd.auditorias.count { it[0] == 'CONFLICTO_NO_VERIFICABLE' })
        bd.auditorias.clear()
        bd.estado = 'APROBADA'
        entrar('OPERACIONES', 41L)
        servicio.desembolsar(ID)
        assertEquals(1, bd.auditorias.count { it[0] == 'CONFLICTO_NO_VERIFICABLE' })
        bd.auditorias.clear()
        bd.estado = 'EN_PROCESO'
        entrar('ASESOR', 42L)
        servicio.desistir(ID, [estado: 'DESISTIDA'])
        assertEquals(0, bd.auditorias.count { it[0] == 'CONFLICTO_NO_VERIFICABLE' }, 'solo en las decisiones')
    }

    @Test
    void adminNoIntervieneEnElCreditoPeroConservaLaAdministracion() {
        def roles = AccesoLecturasTest.rolesDelCodigo()
        SIN_ADMIN.each { ruta ->
            assertTrue(roles[ruta] as boolean, ruta)
            assertFalse('ADMIN' in roles[ruta], ruta)
        }
        assertEquals(['OPERACIONES'] as Set, roles['post /cartera/{id}/pagos'])
        ['get /parametros', 'post /parametros/{codigo}/versiones', 'put /parametros/versiones/{id}/aprobacion', 'put /parametros/versiones/{id}/retiro',
         'get /solicitudes', 'get /cartera'].each { assertTrue('ADMIN' in roles[it], it) }
        // Ninguna escritura nueva con ADMIN pasa inadvertida: solo la sesión propia y los parámetros
        assertEquals([], roles.findAll { ruta, r -> !ruta.startsWith('get ') && r && 'ADMIN' in r && !ruta.contains(' /auth/') && !ruta.contains(' /parametros') }.keySet().toList())
    }
}
