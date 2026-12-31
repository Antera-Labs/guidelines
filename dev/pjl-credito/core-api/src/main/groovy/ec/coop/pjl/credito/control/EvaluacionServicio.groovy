package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.ScoringMlCliente
import groovy.json.JsonOutput
import groovy.transform.CompileStatic
import groovy.transform.TupleConstructor
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.dao.NonTransientDataAccessResourceException
import org.springframework.dao.RecoverableDataAccessException
import org.springframework.dao.TransientDataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionException
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate

import java.time.LocalDate

/** Evento de dominio de SD-02 (CU-2.3): los datos de la solicitud quedaron consolidados y confirmados en Oracle. */
@CompileStatic
@TupleConstructor
class DatosConsolidados {
    final Long idSolicitud
}

/**
 * SD-03 Evaluación y cálculo del score (CU-3.1 … CU-3.4) y CU-4.1 Matriz de decisión.
 *
 * No expone endpoints (SAD §7.4): se dispara con el evento {@link DatosConsolidados} después del commit de la
 * consolidación (SD-02), en una transacción propia. Si falla (p. ej. scoring-ml y el respaldo no responden o Oracle
 * se interrumpe), la solicitud queda en 3.1 «Datos integrados y depurados» y el programador la recupera. Los fallos
 * transitorios se reintentan sin límite; los demás, hasta {@link #MAX_FALLOS} veces (ADR 0003).
 * Es idempotente: una solicitud tiene a lo sumo una evaluación (uk_eval_solicitud) y una decisión de la matriz.
 */
@Slf4j
@Service
class EvaluacionServicio {

    static final String ACTOR = 'Motor de decisión'
    /** Intentos fallidos por una causa no transitoria antes de dejar la solicitud para una persona. */
    static final int MAX_FALLOS = 3
    /** Fallos no transitorios desde la última consolidación: volver a validar los datos externos reinicia la cuenta. */
    private static final String SQL_FALLOS = '''(SELECT COUNT(*) FROM tb_auditoria f
        WHERE f.entidad = 'SOLICITUD' AND f.id_entidad = TO_CHAR(s.id_solicitud) AND f.accion = 'EVALUACION_FALLA' AND f.fecha >= s.fecha_etapa
          AND NOT EXISTS (SELECT 1 FROM tb_auditoria c WHERE c.entidad = 'SOLICITUD' AND c.id_entidad = f.id_entidad
                             AND c.accion = 'DATOS_CONSOLIDADOS' AND c.fecha > f.fecha))'''
    /**
     * Relleno de las columnas obligatorias (SAD §10.3) cuando no hay PD. No es una estimación: estas filas llevan el modelo
     * {@link MotorNanocredito#MODELO_SIN_PD} y ni {@link #resultado} ni las vistas V_* muestran estos valores.
     */
    static final Map SIN_PD = [pd_interna: 1.0G, pd_buro: 1.0G, pd_maestra: 1.0G, score_num: 0, categoria: 'E', punto_corte: 0].asImmutable()

    final Bd bd
    final SolicitudRepositorio repo
    final SocioRepositorio socios
    final CatalogoRepositorio catalogo
    final MotorScoring motor
    final MotorNanocredito nano
    final ScoringMlCliente ml
    final CoreBancarioCliente core
    final TransactionTemplate nuevaTransaccion
    final ParametroServicio parametros
    final Entorno entorno
    /** [Objetivo] eventos al ESB (bandeja de salida) e indicadores de los ASR: opcionales, sin efecto si faltan. */
    @Autowired(required = false) BandejaSalida bandeja
    @Autowired(required = false) IndicadoresAsr indicadores

    EvaluacionServicio(Bd bd, SolicitudRepositorio repo, SocioRepositorio socios, CatalogoRepositorio catalogo,
                       MotorScoring motor, MotorNanocredito nano, ScoringMlCliente ml, CoreBancarioCliente core,
                       PlatformTransactionManager tm, ParametroServicio parametros, Entorno entorno) {
        this.bd = bd; this.repo = repo; this.socios = socios; this.catalogo = catalogo
        this.motor = motor; this.nano = nano; this.ml = ml; this.core = core
        this.parametros = parametros; this.entorno = entorno
        this.nuevaTransaccion = new TransactionTemplate(tm)
        this.nuevaTransaccion.propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /**
     * DatosConsolidados → SD-03 automático, después del commit de SD-02 y en una transacción nueva: si la evaluación
     * falla se revierte completa (sin escrituras parciales) y la solicitud queda en 3.1 para la recuperación.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void alConsolidar(DatosConsolidados evento) {
        try {
            nuevaTransaccion.execute { evaluar(evento.idSolicitud) }
        } catch (Exception ex) {
            log.error("SD-03 falló para la solicitud ${evento.idSolicitud}; queda pendiente de recuperación (programador)", ex)
            registrarFallo(evento.idSolicitud, ex)
        }
    }

    /** Oracle, la red o una integración no respondieron: repetir la misma evaluación puede dar otro resultado. */
    static boolean esTransitorio(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.cause) {
            if (t instanceof TransientDataAccessException || t instanceof RecoverableDataAccessException || t instanceof NonTransientDataAccessResourceException
                    || t instanceof CannotCreateTransactionException || t instanceof ErrorIntegracion) return true
        }
        false
    }

    /**
     * Deja constancia de un fallo que repetir no arregla (la evaluación ya se revirtió). Al llegar a {@link #MAX_FALLOS} el
     * programador deja de intentarlo: el analista corrige la causa y vuelve a validar los datos externos.
     */
    private void registrarFallo(Long id, Exception ex) {
        if (esTransitorio(ex)) return
        try {
            nuevaTransaccion.execute {
                Map s = repo.bloquear(id)
                if (s.estado != 'EN_PROCESO' || s.idSubetapa != '3.1') return      // otra réplica o una persona ya la resolvió
                int fallos = 1 + (bd.valor("SELECT ${SQL_FALLOS} FROM tb_solicitud_credito s WHERE s.id_solicitud = :id".toString(), [id: id]) as int)
                if (fallos > MAX_FALLOS) return                                    // otra réplica ya agotó los intentos
                bd.auditar('MOTOR_SCORING', 'EVALUACION_FALLA', 'SOLICITUD', id,
                        "${ex.class.simpleName}: ${AuditoriaIntegracion.enmascarar(ex.message)}".toString(), null)
                if (fallos < MAX_FALLOS) return
                bd.avanzarEtapa(id, '3.1', 'Evaluación detenida',
                        'El motor falló varias veces por la misma causa. Corrígela y vuelve a validar los datos externos.', ACTOR, false)
                log.error("SD-03 detenido para la solicitud ${id} tras ${fallos} fallos: requiere intervención. Causa: ${ex.message}")
            }
        } catch (DataAccessException | TransactionException otro) {     // Oracle no respondió: el próximo intento lo registra
            log.warn("No se pudo registrar el fallo de SD-03 de la solicitud ${id}", otro)
        }
    }

    /** Recuperación: repite SD-03, cada una aislada de las demás, y devuelve cuántas quedaron con decisión. */
    int recuperarPendientes(int minutos) {
        List<Long> ids = pendientes(minutos)
        ids.each { Long id -> alConsolidar(new DatosConsolidados(id)) }
        ids ? bd.valor("SELECT COUNT(*) FROM tb_decision WHERE instancia = 'MATRIZ_AUTOMATICA' AND id_solicitud IN (:ids)", [ids: ids]) as int : 0
    }

    /** Solicitudes consolidadas (3.1) sin decisión de la matriz desde hace más de {@code minutos} y con intentos disponibles. */
    List<Long> pendientes(int minutos) {
        bd.lista("""SELECT s.id_solicitud FROM tb_solicitud_credito s
                     WHERE s.estado = 'EN_PROCESO' AND s.id_subetapa = '3.1'
                       AND s.fecha_etapa < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                       AND NOT EXISTS (SELECT 1 FROM tb_decision d WHERE d.id_solicitud = s.id_solicitud AND d.instancia = 'MATRIZ_AUTOMATICA')
                       AND ${SQL_FALLOS} < :max
                     ORDER BY s.fecha_etapa FETCH FIRST 50 ROWS ONLY""".toString(), [m: minutos, max: MAX_FALLOS]).collect { (it.idSolicitud as Number).longValue() }
    }

    /** CU-3.1 → CU-4.1 para una solicitud consolidada. Idempotente. */
    @Transactional
    Map evaluar(Long id) {
        Map s = repo.bloquear(id)
        Map previa = bd.uno("SELECT id_decision FROM tb_decision WHERE id_solicitud = :id AND instancia = 'MATRIZ_AUTOMATICA'", [id: id])
        if (previa) return resultado(id)                                 // ya evaluada: no se duplica
        if (s.estado != 'EN_PROCESO' || s.idSubetapa != '3.1') {
            throw ErrorNegocio.conflicto('La solicitud no tiene los datos consolidados (CU-2.3) para evaluarse.')
        }
        Map socio = socios.porId(s.idSocio as Long)
        Map entradaYCalidad = armarEntrada(id, s, socio)
        MotorScoring.Entrada e = entradaYCalidad.entrada as MotorScoring.Entrada
        Map ev = evaluarMotor(e, entradaYCalidad.producto as Map, true)
        Long idEvaluacion = guardarEvaluacion(id, ev, e, entradaYCalidad)
        Map det = ev.detalle as Map
        boolean sinBuro = MotorScoring.sinHistorialBuro(e), sinPd = ev.pd == null
        bd.avanzarEtapa(id, '3.2', 'Filtros de política', ev.superaFiltros ? 'Supera los filtros de política.' : ev.motivo as String, ACTOR)
        bd.avanzarEtapa(id, '3.3', 'Capacidad de pago analizada', det.cincoC
                ? String.format('Ingreso líquido $%,.2f; cuota $%,.2f de una máxima de $%,.2f; endeudamiento proyectado %.1f %%.',
                    det.capacidad.ingresoLiquido, ev.cuota, det.capacidad.cuotaMaxima, (ev.endeudamiento as BigDecimal) * 100)
                : String.format('Cuota/ingreso %.1f %%; carga financiera total %.1f %%.', (ev.rci as BigDecimal) * 100, (ev.endeudamiento as BigDecimal) * 100), ACTOR)
        bd.avanzarEtapa(id, '3.4', sinPd ? 'Score no determinado' : 'Score calculado', det.cincoC
                ? String.format('PD maestra %.2f %% (%s), score %d, 5 C\'s %.1f.',
                    (ev.pd as BigDecimal) * 100, sinBuro ? "solo interna ${ev.modelo}: sin historial en el buró" : "60 % interna ${ev.modelo} + 40 % buró", ev.score, det.cincoC.indice)
                : sinPd ? String.format('Puntaje %d de %d, sin la dimensión del buró. PD, score y nivel no determinados.', det.puntaje.total, det.puntaje.maximo)
                : String.format('Puntaje %d, nivel %s, PD maestra %.2f %% (60/40).', det.puntaje.total, det.puntaje.nivel, (ev.pd as BigDecimal) * 100), ACTOR, false)
        bd.avanzarEtapa(id, '4.1', sinPd ? 'Categoría de riesgo no determinada' : 'Categoría de riesgo asignada',
                "${sinPd ? '' : "Categoría ${ev.categoria} (corte ${ev.puntoCorte}). "}${det.veredicto}.".toString(), ACTOR, false)

        // CU-4.1 Matriz de decisión: veredicto maestro trazable
        bd.insertar('tb_decision', [
            id_evaluacion    : idEvaluacion, id_solicitud: id, instancia: 'MATRIZ_AUTOMATICA', veredicto_maestro: ev.dictamen,
            monto_aprobado   : ev.dictamen == 'APROBADO' ? ((ev.oferta as Map)?.monto ?: e.monto) : null,
            plazo            : ev.dictamen == 'APROBADO' ? ((ev.oferta as Map)?.plazo ?: e.plazo) : null,
            cruce_score_monto: String.format('Score %s / $%,.2f', sinPd ? 'no determinado' : ev.score, e.monto), cumple_politica: ev.superaFiltros,
            motivo           : (ev.motivo as String).take(600), usuario_dec: 'MOTOR_SCORING',
        ])
        switch (ev.dictamen) {
            case 'APROBADO':
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'APROBADA', dictamen = 'APROBADO' WHERE id_solicitud = :id", [id: id])
                if (ev.oferta) {
                    // Nanocrédito: condiciones automáticas por nivel (Oracle) y oferta al socio, sin intervención manual
                    bd.avanzarEtapa(id, '4.3', 'Dictamen automático: aprobado', ev.motivo as String, ACTOR)
                    Map o = ev.oferta as Map
                    guardarCondiciones(id, ev, e, s, [montoAprobado: o.monto, plazoMeses: o.plazo], ACTOR)
                } else {
                    bd.avanzarEtapa(id, '4.3', 'Dictamen automático: aprobado', "${ev.motivo} El analista define las condiciones.".toString(), ACTOR)
                }
                break
            case 'SUJETO_VERIFICACION':
                bd.ejecutar("UPDATE tb_solicitud_credito SET dictamen = 'SUJETO_VERIFICACION' WHERE id_solicitud = :id", [id: id])
                bd.avanzarEtapa(id, '4.2', 'Dictamen automático: sujeto a verificación',
                        "${ev.motivo} El analista deriva el caso al comité.".toString(), ACTOR)
                break
            default:
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'RECHAZADA', dictamen = 'RECHAZADO', fecha_cierre = LOCALTIMESTAMP WHERE id_solicitud = :id", [id: id])
                bd.avanzarEtapa(id, '4.1', 'Dictamen automático: rechazado', ev.motivo as String, ACTOR)
        }
        bd.auditar(UsuarioActual.usuario(), 'MOTOR_EVALUACION', 'SOLICITUD', id, "Dictamen ${ev.dictamen}, score ${sinPd ? 'no determinado' : ev.score}, modelo ${ev.modelo}", UsuarioActual.ip())
        bandeja?.registrar('DictamenEmitido', id, [idSolicitud: id, dictamen: ev.dictamen, instancia: 'MATRIZ_AUTOMATICA',
                                                   categoria: ev.categoria, modelo: ev.modelo])
        indicadores?.dictamen(ev.dictamen as String, 'MATRIZ_AUTOMATICA', ev.superaFiltros as boolean)
        resultado(id)
    }

    /** Resultado de la evaluación y la matriz tal como quedó en Oracle (respuesta de SD-02 y lectura posterior). */
    Map resultado(Long id) {
        Map ev = bd.uno('SELECT * FROM tb_evaluacion WHERE id_solicitud = :id', [id: id])
        if (!ev) return null
        Map d = bd.uno('''SELECT veredicto_maestro, motivo FROM tb_decision WHERE id_solicitud = :id AND instancia = 'MATRIZ_AUTOMATICA'
                           ORDER BY id_decision DESC FETCH FIRST 1 ROWS ONLY''', [id: id])
        Map det = (ev.detalle ?: [:]) as Map
        if (ev.modelo == MotorNanocredito.MODELO_SIN_PD) ev += [scoreNum: null, categoria: null, pdMaestra: null, pdInterna: null, pdBuro: null]
        [dictamen : d?.veredictoMaestro, motivo: d?.motivo, score: ev.scoreNum, categoria: ev.categoria,
         pd       : ev.pdMaestra, pdInterna: ev.pdInterna, pdBuro: ev.pdBuro, tasaRaroc: ev.tasaRaroc, rci: ev.ratioCuotaIngreso,
         filtros  : [edad: ev.filtroEdad, capacidad: ev.filtroCapacidadMinima, mora: ev.filtroMoraVigente,
                     sobreendeudamiento: ev.filtroSobreendeudamiento, listas: ev.filtroListas],
         factores : ev.factoresJson, modelo: ev.modelo, detalle: det, explicacion: det.explicacion]
    }

    // ------------------------------------------------------------------ CU-2.3 vector y motor
    /** El proveedor puede entregar 0. Se conserva en la consulta, pero no se imputa al vector (ADR 0008). */
    static Integer puntajeBuro(Map buro) { (buro?.scoreBuro ?: null) as Integer }

    Map armarEntrada(Long id, Map s, Map socio) {
        Map sf = repo.situacion(id) ?: [:]
        Map di = repo.datosInternos(id) ?: [:]
        List<Map> ext = bd.lista('SELECT * FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id])
        Map buro = ext.find { it.fuente == 'BURO_CREDITO' } ?: [:]
        Map central = ext.find { it.fuente == 'CENTRAL_RIESGOS_SEPS' } ?: [:]
        Map kyc = repo.kyc(id) ?: [:]
        Map producto = catalogo.producto(s.idProducto as Long)
        boolean esNano = MotorNanocredito.esNanocredito(producto)
        // Parámetros institucionales versionados vigentes (OFICIAL; en UAT también SINTETICO_UAT)
        Map par = parametros.paraEvaluacion(s.idProducto as Long, esNano)
        if (esNano && par[ParametroServicio.ANTIGUEDAD] != null) {
            producto = producto + [antiguedadMinimaMeses: (par[ParametroServicio.ANTIGUEDAD] as BigDecimal).intValue()]
        }
        List<Map> actividades = bd.lista('SELECT condicion, afiliacion, tiempo_trabajo_meses FROM tb_actividad_economica WHERE id_solicitud = :id ORDER BY orden', [id: id])
        int imputados = 0
        def n = { Object v -> (v ?: 0) as BigDecimal }
        BigDecimal ingresos = n(sf.totalIngresos)
        if (ingresos <= 0.0G) { imputados++; ingresos = 0.0G }
        // Gasto familiar declarado sin las cuotas de deudas (las cuotas se restan aparte, como en el módulo v15)
        BigDecimal egresos = sf.totalEgresos != null ? n(sf.totalEgresos) - n(sf.gastosFinancieros) : 0.0G
        BigDecimal cuotasOtras = cuotasComprometidas(s.idSocio as Long, id)
        Integer tiempo = repo.tiempoTrabajo(id)
        if (!tiempo) { imputados++; tiempo = 12 }
        List<String> calificaciones = [buro.peorCalificacion, central.peorCalificacion]
                .findAll { it != null && it.toString().trim() }
                .collect { it.toString().trim().take(1) }
        def peor = calificaciones ? calificaciones.max() : null
        BigDecimal cuotaExterna = [n(buro.cuotaMensualSfn), n(central.cuotaMensualSfn)].max()
        LocalDate nacimiento = SolicitudServicio.fechaLocal(socio.fechaNacimiento)
        int edad = java.time.Period.between(nacimiento, LocalDate.now()).years
        int perfil = perfilLaboral(actividades)
        BigDecimal depositos = n(di.saldoPlazoFijo)
        // Activos: los declarados o, si son menos, los ahorros que la cooperativa ya conoce (vista, certificados y DPF)
        BigDecimal activos = [n(sf.totalActivos), n(di.saldoAhorros) + n(di.saldoCertificados) + depositos].max()
        Map gar = motor.garantiaPropuesta(s.montoSolicitado as BigDecimal, producto, depositos, n(di.saldoAhorros) + n(di.saldoCertificados),
                [inmueble: n(sf.bienesInmuebles), vehiculo: n(sf.vehiculos)], repo.garantiaRespaldada(id))
        boolean nanocredito = MotorNanocredito.esNanocredito(producto)
        Integer moraPropia = bd.valor('SELECT COUNT(*) FROM tb_credito WHERE id_socio = :s AND estado <> \'CANCELADO\' AND dias_mora > 0',
                [s: s.idSocio]) as Integer
        boolean consentimiento = socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO) != null
        def e = new MotorScoring.Entrada(
            monto: s.montoSolicitado as BigDecimal, plazo: s.plazoMeses as Integer,
            tasa: nanocredito ? MotorNanocredito.tasaPara(producto, perfil) : producto.tasaReferencial as BigDecimal,
            segmento: producto.segmento, subsegmento: producto.subsegmento, perfil: perfil,
            estadoCivil: socio.estadoCivil ?: 'SOLTERO', sexo: socio.sexo ?: 'M', cargasFamiliares: (socio.cargasFamiliares ?: 0) as Integer,
            edad: edad, provincia: socio.provincia ?: '',
            ingresos: ingresos, ingresosFormales: n(sf.sueldo) + n(sf.sueldoConyuge) + n(sf.pensionJubilacion),
            ingresosNegocio: n(sf.ingresoVentas) + n(sf.ingresoVentasConyuge) + n(sf.comisiones) + n(sf.otrosIngresos),
            egresos: egresos, cuotaSfn: ((cuotaExterna > 0 ? cuotaExterna : (sf.gastosFinancieros ?: 0)) as BigDecimal) + cuotasOtras,
            activos: activos, pasivos: n(sf.totalPasivos), fortaleceActivos: producto.segmento == 'MICROCREDITO',
            garantia: gar.codigo, valorGarantia: gar.valor as BigDecimal, opsCanceladas: (di.creditosCancelados ?: 0) as Integer,
            scoreBuro: puntajeBuro(buro),
            deudaVencida: [n(buro.deudaVencida), n(central.deudaVencida)].max(),
            moraBuro24m: [(buro.maxDiasMora24m ?: 0) as Integer, (central.maxDiasMora24m ?: 0) as Integer].max(),
            consultasBuro30d: buro.consultas30d as Integer,
            demandaJudicial: (buro.enDemandaJudicial in ['S', true]) || (central.enDemandaJudicial in ['S', true]),
            moraHistorica: (di.maxDiasMoraHistorico ?: 0) as Integer, antiguedadMeses: (di.antiguedadMeses ?: 0) as Integer,
            tiempoTrabajoMeses: tiempo, ahorro: n(di.saldoAhorros), peorCalificacion: peor,
            listasOk: kyc ? (kyc.listaUafe == 'SATISFACTORIO' && kyc.listaOfac == 'SATISFACTORIO' && kyc.listaOnu == 'SATISFACTORIO') : true,
            identidadValidada: kyc ? kyc.resultado == 'APROBADO' : false,
            socioActivo: socio.estado == 'ACTIVO', consentimientoVigente: consentimiento, moraVigenteInterna: (moraPropia ?: 0) > 0,
            capitalEconomico: par[ParametroServicio.CAPITAL_ECONOMICO] as BigDecimal, costoCapital: par[ParametroServicio.COSTO_CAPITAL] as BigDecimal)
        if (!socio.estadoCivil) imputados++
        [entrada: e, imputados: imputados, producto: producto]
    }

    /**
     * Perfil laboral del módulo v15: 1 dependiente formal (con afiliación o jubilado), 2 dependiente informal,
     * 3 independiente o microempresario, 4 mixto formal + microempresa, 5 mixto informal + microempresa.
     */
    static int perfilLaboral(List<Map> actividades) {
        boolean formal = false, informal = false, micro = false
        actividades.each { Map a ->
            String c = a.condicion
            if (c in ['NEGOCIO_PROPIO', 'COMERCIANTE', 'HONORARIOS']) micro = true
            else if (c == 'JUBILADO' || (c in ['EMPLEADO_PUBLICO', 'EMPLEADO_PRIVADO'] && a.afiliacion && a.afiliacion != 'NINGUNO')) formal = true
            else informal = true
        }
        if (micro) return formal ? 4 : informal ? 5 : 3
        formal ? 1 : 2
    }

    /** Motor que corresponde al producto; el KISS GLM v15 pide la PD interna a scoring-ml (respaldo: GLM v15). */
    Map evaluarMotor(MotorScoring.Entrada e, Map producto, boolean explicar) {
        Map ev = aplicarParametros(MotorNanocredito.esNanocredito(producto) ? nano.evaluar(e, producto) : evaluarKiss(e, explicar), producto)
        if (e.ingresos <= 0.0G && ev.dictamen == 'APROBADO') {
            ev.dictamen = 'SUJETO_VERIFICACION'
            ev.motivo = "Ingreso mensual no declarado o en cero: requiere verificación manual. ${ev.motivo}".toString()
        }
        ev
    }

    /** Cuotas mensuales vigentes del socio en la cooperativa (créditos activos y ofertas aceptadas pendientes de desembolso). */
    BigDecimal cuotasComprometidas(Long idSocio, Long excluirSolicitud = null, Long excluirCredito = null) {
        BigDecimal creditos = (bd.valor('''SELECT NVL(SUM(cuota_mensual), 0) FROM tb_credito
                                            WHERE id_socio = :s AND estado <> 'CANCELADO'
                                              AND (:exCr IS NULL OR id_credito <> :exCr)''',
                [s: idSocio, exCr: excluirCredito]) ?: 0.0G) as BigDecimal
        BigDecimal ofertas = (bd.valor('''SELECT NVL(SUM(c.cuota_mensual), 0) FROM tb_condicion_credito c
                                           JOIN tb_solicitud_credito s ON s.id_solicitud = c.id_solicitud
                                          WHERE s.id_socio = :s AND s.estado = 'APROBADA' AND c.aceptada_socio = 'S'
                                            AND (:ex IS NULL OR s.id_solicitud <> :ex)''',
                [s: idSocio, ex: excluirSolicitud]) ?: 0.0G) as BigDecimal
        creditos + ofertas
    }

    /** Revalida capacidad y cupo conjunto al aceptar una oferta (considera obligaciones ya comprometidas del socio). */
    void validarCapacidadAlAceptar(Long id, Map s, Map condicion, Long excluirCredito = null) {
        Map socio = socios.porId(s.idSocio as Long)
        Map datos = armarEntrada(id, s, socio)
        MotorScoring.Entrada e = datos.entrada as MotorScoring.Entrada
        if (excluirCredito != null) {
            BigDecimal cuotaExcluida = (bd.valor("SELECT NVL(SUM(cuota_mensual), 0) FROM tb_credito WHERE id_credito = :c AND id_socio = :s AND estado <> 'CANCELADO'",
                    [c: excluirCredito, s: s.idSocio]) ?: 0.0G) as BigDecimal
            e.cuotaSfn = (e.cuotaSfn - cuotaExcluida).max(0.0G)
        }
        Map producto = datos.producto as Map
        e.monto = condicion.montoAprobado as BigDecimal
        e.plazo = (condicion.plazoMeses as Number).intValue()
        boolean esNano = MotorNanocredito.esNanocredito(producto)
        if (esNano) {
            BigDecimal capitalComprometido = ((bd.valor('''SELECT NVL(SUM(c.monto_aprobado), 0) FROM tb_condicion_credito c
                                                            JOIN tb_solicitud_credito s ON s.id_solicitud = c.id_solicitud
                                                           WHERE s.id_socio = :s AND s.id_producto = :p AND s.estado = 'APROBADA'
                                                             AND c.aceptada_socio = 'S' AND s.id_solicitud <> :ex''',
                    [s: s.idSocio, p: s.idProducto, ex: id]) ?: 0.0G) as BigDecimal) +
                    ((bd.valor('''SELECT NVL(SUM(saldo_capital), 0) FROM tb_credito
                                   WHERE id_socio = :s AND id_producto = :p AND estado <> 'CANCELADO'
                                     AND (:exCr IS NULL OR id_credito <> :exCr)''',
                            [s: s.idSocio, p: s.idProducto, exCr: excluirCredito]) ?: 0.0G) as BigDecimal)
            BigDecimal montoMax = producto.montoMaximo as BigDecimal
            if (montoMax != null && capitalComprometido + e.monto > montoMax) {
                throw ErrorNegocio.conflicto('El cupo conjunto de Nanocrédito del socio supera el límite permitido.')
            }
            Map evNano = nano.evaluar(e, producto)
            Map filtros = (evNano.filtros ?: [:]) as Map
            if (!filtros.capacidad || !filtros.sobreendeudamiento) {
                throw ErrorNegocio.conflicto('Las obligaciones vigentes del socio superan el límite de cuota para aceptar esta oferta.')
            }
            return
        }
        Map ev = motor.evaluar(e)
        Map filtros = (ev.filtros ?: [:]) as Map
        if (!filtros.capacidad || !filtros.sobreendeudamiento) {
            throw ErrorNegocio.conflicto('Las obligaciones vigentes del socio superan la capacidad de pago para aceptar esta oferta.')
        }
    }

    /**
     * Registra en el detalle qué parámetros institucionales usó la evaluación y su origen. En producción, si falta un
     * parámetro OFICIAL obligatorio la decisión financiera no es automática: un APROBADO pasa a verificación manual.
     */
    Map aplicarParametros(Map ev, Map producto) {
        boolean esNano = MotorNanocredito.esNanocredito(producto)
        Long idProducto = producto.idProducto as Long
        Map par = parametros.paraEvaluacion(idProducto, esNano)
        List<String> faltantes = parametros.faltantesOficiales(idProducto, esNano, false)
        boolean bloqueo = entorno.produccion && faltantes && ev.dictamen == 'APROBADO'
        if (bloqueo) {
            ev.dictamen = 'SUJETO_VERIFICACION'
            ev.motivo = "Aprobación automática bloqueada: faltan los parámetros oficiales ${faltantes.join(', ')}. ${ev.motivo}".toString()
        }
        Map det = (ev.detalle ?: [:]) as Map
        det.parametrosInstitucionales = [entorno: entorno.nombre, valores: par, faltantesOficiales: faltantes, bloqueoProduccion: bloqueo]
        ev.detalle = det
        ev
    }

    private Map evaluarKiss(MotorScoring.Entrada e, boolean explicar) {
        Map respuestaMl = ml.pd([
            edad: e.edad, monto: e.monto, plazoMeses: e.plazo, cuota: MotorScoring.cuotaFrancesa(e.monto, e.tasa, e.plazo),
            segmento: e.segmento, estadoCivil: e.estadoCivil, garantia: e.garantia,
            dependencia: e.perfil in [1, 2] ? 'DEPENDIENTE' : 'INDEPENDIENTE', provincia: e.provincia,
        ])
        // Un modelo experimental (cartera sintética o sin validar) no interviene en decisiones de producción: rige el GLM v15
        String modeloIgnorado = null
        if (respuestaMl && entorno.produccion && respuestaMl.aptoProduccion != true) {
            modeloIgnorado = respuestaMl.modelo ?: 'sin versión'
            log.warn('El modelo {} no está aprobado para producción: la PD interna sale del GLM v15', respuestaMl.modelo)
            respuestaMl = null
        }
        Map ev = motor.evaluar(e, respuestaMl)
        if (modeloIgnorado) ((ev.detalle as Map).riesgo as Map).modeloIgnorado = modeloIgnorado
        if (explicar && respuestaMl) {
            Map x = ml.explicacion(ev.dictamen as String, ev.motivo as String, ev.factores as List<Map>)
            if (x) ev.explicacion = x
        }
        ev
    }

    /** CU-2.3: vector de variables consolidado (BD de Datos Consolidados); un vector por solicitud. */
    void guardarVector(Long id, MotorScoring.Entrada e, Map extra) {
        Map variables = e.properties.findAll { k, v -> k != 'class' }.sort()
        bd.ejecutar('DELETE FROM tb_feature_vector_local WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_feature_vector_local', [
            id_solicitud: id, version_variables: MotorScoring.VERSION_VARIABLES, variables: JsonOutput.toJson(variables),
            valores_imputados: extra.imputados,
        ])
    }

    /** CU-3.x: persiste la evaluación sin duplicados (una por solicitud, se actualiza en su lugar). */
    Long guardarEvaluacion(Long id, Map ev, MotorScoring.Entrada e, Map extra) {
        Map f = ev.filtros as Map
        int imputados = extra.imputados as int
        Map fila = [
            calidad_datos_pct: Math.max(70, 100 - imputados * 6), valores_imputados: imputados, inconsistencias_depuradas: 0,
            filtro_edad: f.edad, filtro_capacidad_minima: f.capacidad, filtro_mora_vigente: f.mora,
            filtro_sobreendeudamiento: f.sobreendeudamiento, filtro_listas: f.listas, supera_filtros: ev.superaFiltros,
            ingreso_mensual: e.ingresos, gasto_mensual: ev.gastoFamiliar ?: e.egresos, cuota_propuesta: ev.cuota, cuotas_sfn: e.cuotaSfn,
            ratio_cuota_ingreso: ev.rci, nivel_endeudamiento: ev.endeudamiento, flujo_disponible: ev.flujo,
            pd_interna: ev.pdInterna, pd_buro: ev.pdBuro, pd_maestra: ev.pd, score_num: ev.score, modelo: ev.modelo,
            categoria: ev.categoria, punto_corte: ev.puntoCorte, tasa_raroc: ev.tasaRaroc,
            factores_json: JsonOutput.toJson(ev.factores),
            detalle: JsonOutput.toJson((ev.detalle as Map) + (ev.explicacion ? [explicacion: ev.explicacion] : [:])),
        ] + (ev.pd == null ? SIN_PD : [:])
        Long existente = bd.valor('SELECT id_evaluacion FROM tb_evaluacion WHERE id_solicitud = :id', [id: id]) as Long
        if (existente) {
            bd.ejecutar("UPDATE tb_evaluacion SET ${fila.keySet().collect { "${it} = :${it}" }.join(', ')}, fecha_evaluacion = LOCALTIMESTAMP WHERE id_evaluacion = :idEvaluacion",
                    fila + [idEvaluacion: existente])
            return existente
        }
        bd.insertar('tb_evaluacion', fila + [id_solicitud: id], 'ID_EVALUACION')
    }

    /** Valida el fallo con la evaluación guardada, antes de registrar el acta. */
    void validarAprobacion(Long id, Map s, BigDecimal monto, int plazo) {
        Map datos = armarEntrada(id, s, socios.porId(s.idSocio as Long))
        MotorScoring.Entrada e = datos.entrada as MotorScoring.Entrada
        e.monto = monto
        e.plazo = plazo
        calcularCondiciones(id, resultado(id), e, s)
    }

    private Map calcularCondiciones(Long id, Map ev, MotorScoring.Entrada e, Map s) {
        Map producto = catalogo.producto(s.idProducto as Long)
        if (e.monto > (s.montoSolicitado as BigDecimal)) throw ErrorNegocio.regla('El monto aprobado no puede superar el solicitado.')
        if (e.monto < (producto.montoMinimo as BigDecimal)) throw ErrorNegocio.regla('El monto es menor al mínimo del producto.')
        if (e.plazo < 1 || e.plazo > (producto.plazoMaximoMeses as Integer)) throw ErrorNegocio.regla("El plazo máximo es ${producto.plazoMaximoMeses} meses.")
        motor.condiciones(ev, e, producto, repo.tiposBien(id))
    }

    /** 4.3 Definición de condiciones y oferta al socio (5.1). */
    Map guardarCondiciones(Long id, Map ev, MotorScoring.Entrada e, Map s, Map ajuste, String actor = null) {
        if (ajuste.montoAprobado != null) e.monto = Montos.leer(ajuste.montoAprobado, 'monto aprobado')
        if (ajuste.plazoMeses != null) e.plazo = Montos.entero(ajuste.plazoMeses, 'plazo')
        Map c = calcularCondiciones(id, ev, e, s)
        Number previa = bd.valor('SELECT version FROM tb_condicion_credito WHERE id_solicitud = :id', [id: id]) as Number
        int version = (previa ? previa.intValue() : 0) + 1
        bd.ejecutar('DELETE FROM tb_condicion_credito WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_condicion_credito', [
            id_solicitud: id, monto_aprobado: c.monto, plazo_meses: c.plazo, tasa_nominal: c.tasa, tasa_efectiva: c.tea,
            cuota_mensual: c.cuota, tipo_garantia: ajuste?.tipoGarantia ?: c.garantia,
            detalle_garantia: (ajuste?.detalleGarantia as String)?.take(250) ?: c.detalle, encaje_ahorro_pct: c.encaje,
            definido_por: actor ? null : UsuarioActual.idUsuario(), version: version,
        ])
        String justificacion = (ajuste?.justificacion as String)?.trim()
        bd.avanzarEtapa(id, '4.3', 'Condiciones definidas',
                String.format('$%,.2f a %d meses, tasa %s %%, cuota $%,.2f.', c.monto, c.plazo, (c.tasa as BigDecimal).toPlainString().replace('.', ','), c.cuota) +
                        (justificacion ? " Justificación: ${justificacion.take(300)}" : ''),
                actor ?: UsuarioActual.nombre())
        bd.avanzarEtapa(id, '5.1', 'Oferta enviada al socio', 'Revisa y acepta las condiciones para continuar.', 'Sistema')
        c
    }
}
