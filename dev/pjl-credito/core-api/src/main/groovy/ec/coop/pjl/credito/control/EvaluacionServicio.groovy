package ec.coop.pjl.credito.control

import ec.coop.pjl.seguridad.CodigoError
import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.ManejoErrores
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
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataAccessException
import org.springframework.dao.NonTransientDataAccessResourceException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.dao.RecoverableDataAccessException
import org.springframework.dao.TransientDataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionException
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate

import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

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
 * consolidación (SD-02), en el ejecutor «evaluaciones»: ni la petición ni una conexión esperan al modelo. Si falla (p. ej. scoring-ml y el respaldo no responden o Oracle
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
    /** Veces que se repite el cálculo si los datos del socio cambian mientras responde el modelo. */
    static final int MAX_CALCULOS = 3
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
    /** Hilos de la evaluación automática; sin él (pruebas) se evalúa en el hilo que publica el evento. */
    @Autowired(required = false) @Qualifier('evaluaciones') Executor ejecutor
    /** Días en que un crédito propio recién desembolsado puede no constar aún en el buró ni en la central de riesgos. */
    @Value('${pjl.evaluacion.dias-sin-reporte:60}') int diasSinReporte = 60
    /** Días que valen las consultas externas mientras no rija el parámetro VIGENCIA_CONSULTAS_DIAS. */
    @Value('${pjl.decision.vigencia-consultas-dias:30}') int vigenciaConsultasDias = 30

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
     * DatosConsolidados → SD-03 automático, después del commit de SD-02 y en el ejecutor «evaluaciones». Con la cola llena
     * la solicitud se queda en 3.1 y la toma el programador.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void alConsolidar(DatosConsolidados evento) {
        if (ejecutor == null) {
            evaluarAislada(evento.idSolicitud)
            return
        }
        try {
            ejecutor.execute { evaluarAislada(evento.idSolicitud) }
        } catch (RejectedExecutionException ignored) {
            log.warn('Cola de evaluaciones llena: la solicitud {} queda en 3.1 para el programador', evento.idSolicitud)
        }
    }

    /** Si la evaluación falla no deja escrituras parciales y la solicitud queda en 3.1 para la recuperación. */
    void evaluarAislada(Long id) {
        try {
            evaluar(id)
        } catch (Exception ex) {
            log.error("SD-03 falló para la solicitud ${id}; queda pendiente de recuperación (programador)", ex)
            registrarFallo(id, ex)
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

    /** El socio revocó o dejó vencer su autorización: no es un fallo del motor y no gasta intentos. */
    static boolean faltaAutorizacion(Throwable ex) {
        ex instanceof ErrorNegocio && ((ErrorNegocio) ex).codigo in ['SOLICITUD_SUSPENDIDA', CodigoError.SIN_CONSENTIMIENTO_LOPDP]
    }

    /**
     * Deja constancia de un fallo que repetir no arregla (la evaluación ya se revirtió). Al llegar a {@link #MAX_FALLOS} el
     * programador deja de intentarlo: el analista corrige la causa y vuelve a validar los datos externos.
     */
    private void registrarFallo(Long id, Exception ex) {
        if (esTransitorio(ex) || faltaAutorizacion(ex)) return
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
                log.error("SD-03 detenido para la solicitud ${id} tras ${fallos} fallos: requiere intervención. Causa: ${ManejoErrores.recortar(ex.message)}")
            }
        } catch (DataAccessException | TransactionException otro) {     // Oracle no respondió: el próximo intento lo registra
            log.warn("No se pudo registrar el fallo de SD-03 de la solicitud ${id}", otro)
        }
    }

    /** Recuperación: repite SD-03, cada una aislada de las demás, y devuelve cuántas quedaron con decisión. */
    int recuperarPendientes(int minutos) {
        List<Long> ids = pendientes(minutos)
        ids.each { Long id -> evaluarAislada(id) }
        ids ? bd.valor("SELECT COUNT(*) FROM tb_decision WHERE instancia = 'MATRIZ_AUTOMATICA' AND id_solicitud IN (:ids)", [ids: ids]) as int : 0
    }

    /** Solicitudes consolidadas (3.1) sin decisión de la matriz desde hace más de {@code minutos} y con intentos disponibles. */
    List<Long> pendientes(int minutos) {
        bd.lista("""SELECT s.id_solicitud FROM tb_solicitud_credito s
                     WHERE s.estado = 'EN_PROCESO' AND s.id_subetapa = '3.1'
                       AND s.fecha_etapa < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                       AND NOT EXISTS (SELECT 1 FROM tb_decision d WHERE d.id_solicitud = s.id_solicitud AND d.instancia = 'MATRIZ_AUTOMATICA')
                       AND EXISTS (SELECT 1 FROM tb_consentimiento_lopdp c WHERE c.id_socio = s.id_socio AND c.revocado = 'N' AND c.reemplazado = 'N'
                                      AND c.vigente_hasta >= TRUNC(SYSDATE) AND c.version_texto = :v)
                       AND ${SQL_FALLOS} < :max
                     ORDER BY s.fecha_etapa FETCH FIRST 50 ROWS ONLY""".toString(), [m: minutos, max: MAX_FALLOS, v: ConsentimientoServicio.VERSION_TEXTO]).collect { (it.idSolicitud as Number).longValue() }
    }

    /**
     * CU-3.1 → CU-4.1 para una solicitud consolidada. Idempotente. Lee los datos y cierra la transacción, consulta el modelo
     * sin conexión retenida y, al guardar, bloquea al socio y la solicitud y comprueba que nada cambió; si cambió, recalcula.
     */
    Map evaluar(Long id) {
        Map lectura = nuevaTransaccion.execute { leerParaEvaluar(id) } as Map
        for (int i = 0; i < MAX_CALCULOS; i++) {
            if (lectura.containsKey('resultado')) return lectura.resultado as Map
            Map datos = lectura.datos as Map
            Map ev = evaluarMotor(copiar(datos.entrada as MotorScoring.Entrada), datos.producto as Map, true)
            lectura = nuevaTransaccion.execute {
                Map actual = leerParaEvaluar(id, true)
                if (actual.containsKey('resultado') || !mismosDatos(datos, actual.datos as Map)) return actual
                [resultado: decidir(id, actual.solicitud as Map, ev, actual.datos as Map)]
            } as Map
        }
        if (lectura.containsKey('resultado')) return lectura.resultado as Map
        throw new OptimisticLockingFailureException("Los datos de la solicitud ${id} siguen cambiando; se evaluará más tarde.")
    }

    /** Datos con los que se evalúa o, si ya hay decisión de la matriz, su resultado. */
    protected Map leerParaEvaluar(Long id, boolean conSocio = false) {
        if (conSocio) {
            // Mismo orden que la aceptación (socio y luego solicitud): dos solicitudes del socio no se deciden a la vez
            Long idSocio = bd.uno('SELECT id_socio FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])?.idSocio as Long
            if (idSocio != null) socios.bloquear(idSocio)
        }
        Map s = repo.bloquear(id)
        Map previa = bd.uno("SELECT id_decision FROM tb_decision WHERE id_solicitud = :id AND instancia = 'MATRIZ_AUTOMATICA'", [id: id])
        if (s.estado == 'SUSPENDIDA') throw ErrorNegocio.suspendida()
        if (previa) return [resultado: resultado(id) ?: [:] + previa]    // ya evaluada: no se duplica
        if (s.estado != 'EN_PROCESO' || s.idSubetapa != '3.1') {
            throw ErrorNegocio.conflicto('La solicitud no tiene los datos consolidados (CU-2.3) para evaluarse.')
        }
        // Sin autorización vigente no hay dictamen, ni a favor ni en contra: la solicitud espera en 3.1
        if (!socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO)) throw ErrorNegocio.sinConsentimiento()
        [solicitud: s, datos: armarEntrada(id, s, socios.porId(s.idSocio as Long))]
    }

    private static Map valoresDe(MotorScoring.Entrada e) { e.properties.findAll { k, v -> k != 'class' } }

    protected static MotorScoring.Entrada copiar(MotorScoring.Entrada e) { new MotorScoring.Entrada(valoresDe(e)) }

    protected static boolean mismosDatos(Map a, Map b) {
        valoresDe(a.entrada as MotorScoring.Entrada) == valoresDe(b.entrada as MotorScoring.Entrada) && a.producto == b.producto
    }

    /** Guarda la evaluación y la decisión de la matriz (dentro de la transacción de {@link #evaluar}). */
    protected Map decidir(Long id, Map s, Map ev, Map entradaYCalidad) {
        MotorScoring.Entrada e = entradaYCalidad.entrada as MotorScoring.Entrada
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
        bd.auditar(UsuarioActual.usuario(), 'MOTOR_EVALUACION', 'SOLICITUD', id, "Dictamen ${ev.dictamen}, modelo ${ev.modelo}", UsuarioActual.ip())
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

    /** @param excluirCredito operación de origen que se cancela (novación): no suma en la deuda propia ni en la exposición */
    Map armarEntrada(Long id, Map s, Map socio, Long excluirCredito = null) {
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
        Map propias = obligacionesPropias(s.idSocio as Long, id, excluirCredito)
        Integer tiempo = repo.tiempoTrabajo(id)
        if (!tiempo) { imputados++; tiempo = 12 }
        List<String> calificaciones = [buro.peorCalificacion, central.peorCalificacion]
                .findAll { it != null && it.toString().trim() }
                .collect { it.toString().trim().take(1) }
        def peor = calificaciones ? calificaciones.max() : null
        // Lo verificado no puede quedar bajo lo declarado ni al revés. Las fuentes externas ya incluyen los créditos propios
        // que la cooperativa reportó; se suman aparte solo los recién desembolsados y lo aprobado que falta desembolsar.
        BigDecimal cuotaVerificada = [n(buro.cuotaMensualSfn), n(central.cuotaMensualSfn), propias.cuotaReportada].max()
        BigDecimal deudaVerificada = [n(buro.deudaTotal), n(central.deudaTotal), propias.saldoReportado].max()
        List<Map> inconsistencias = [diferencia('deuda total', n(sf.totalPasivos), deudaVerificada),
                                     diferencia('cuota mensual', n(sf.gastosFinancieros), cuotaVerificada)].findAll()
        // Al novar, lo externo y lo declarado aún incluyen la operación que se cancela: se resta para no contarla junto a la nueva.
        // Una fuente que informa menos que esa operación no puede incluirla, y ahí no se resta nada.
        Map origen = operacionReportada(excluirCredito, s.idSocio as Long)
        def sinOrigen = { Object total, Object propio -> n(total) >= n(propio) ? n(total) - n(propio) : n(total) }
        BigDecimal cuotaExterna = ([buro.cuotaMensualSfn, central.cuotaMensualSfn, sf.gastosFinancieros].collect { sinOrigen(it, origen.cuotaMensual) } +
                [n(propias.cuotaReportada)]).max()
        BigDecimal deudaExterna = ([buro.deudaTotal, central.deudaTotal, sf.totalPasivos].collect { sinOrigen(it, origen.saldoCapital) } +
                [n(propias.saldoReportado)]).max()
        BigDecimal cuotas = cuotaExterna + (propias.cuotaReciente as BigDecimal) + (propias.cuotaOfertas as BigDecimal)
        BigDecimal pasivos = deudaExterna + (propias.saldoReciente as BigDecimal) + (propias.enTramite as BigDecimal)
        LocalDate nacimiento = SolicitudServicio.fechaLocal(socio.fechaNacimiento)
        Integer edad = nacimiento == null ? null : java.time.Period.between(nacimiento, LocalDate.now()).years
        int perfil = perfilLaboral(actividades)
        BigDecimal depositos = n(di.saldoPlazoFijo)
        BigDecimal pignorable = MotorScoring.conDepositoAPlazo(producto) ? (depositos - pignorado(s, id, excluirCredito)).max(0.0G) : depositos
        // Activos: los declarados o, si son menos, los ahorros que la cooperativa ya conoce (vista, certificados y DPF)
        BigDecimal activos = [n(sf.totalActivos), n(di.saldoAhorros) + n(di.saldoCertificados) + depositos].max()
        Map gar = motor.garantiaPropuesta(s.montoSolicitado as BigDecimal, producto, pignorable, n(di.saldoAhorros), repo.garantiaRespaldada(id))
        boolean nanocredito = MotorNanocredito.esNanocredito(producto)
        Integer moraPropia = bd.valor('SELECT COUNT(*) FROM tb_credito WHERE id_socio = :s AND estado <> \'CANCELADO\' AND dias_mora > 0',
                [s: s.idSocio]) as Integer
        boolean consentimiento = socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO) != null
        def sinDatos = { Map fuente -> fuente.informado in [false, 'N'] }
        def e = new MotorScoring.Entrada(
            monto: s.montoSolicitado as BigDecimal, plazo: s.plazoMeses as Integer,
            tasa: nanocredito ? MotorNanocredito.tasaPara(producto, perfil) : producto.tasaReferencial as BigDecimal,
            segmento: producto.segmento, subsegmento: producto.subsegmento, perfil: perfil,
            estadoCivil: socio.estadoCivil, sexo: socio.sexo, cargasFamiliares: (socio.cargasFamiliares ?: 0) as Integer,
            edad: edad, provincia: socio.provincia,
            ingresos: ingresos, ingresosFormales: n(sf.sueldo) + n(sf.sueldoConyuge) + n(sf.pensionJubilacion),
            ingresosNegocio: n(sf.ingresoVentas) + n(sf.ingresoVentasConyuge) + n(sf.comisiones) + n(sf.otrosIngresos),
            egresos: egresos, cuotaSfn: cuotas,
            activos: activos, pasivos: pasivos, fortaleceActivos: producto.segmento == 'MICROCREDITO',
            garantia: gar.codigo, valorGarantia: gar.valor as BigDecimal, opsCanceladas: (di.creditosCancelados ?: 0) as Integer,
            scoreBuro: puntajeBuro(buro),
            deudaVencida: [n(buro.deudaVencida), n(central.deudaVencida)].max(),
            moraBuro24m: [(buro.maxDiasMora24m ?: 0) as Integer, (central.maxDiasMora24m ?: 0) as Integer].max(),
            consultasBuro30d: buro.consultas30d as Integer,
            demandaJudicial: (buro.enDemandaJudicial in ['S', true]) || (central.enDemandaJudicial in ['S', true]),
            moraHistorica: (di.maxDiasMoraHistorico ?: 0) as Integer, antiguedadMeses: (di.antiguedadMeses ?: 0) as Integer,
            tiempoTrabajoMeses: tiempo, ahorro: n(di.saldoAhorros), peorCalificacion: peor,
            listasOk: kyc ? (kyc.revisionListas == 'DESCARTADA' ||
                    (kyc.listaUafe == 'SATISFACTORIO' && kyc.listaOfac == 'SATISFACTORIO' && kyc.listaOnu == 'SATISFACTORIO')) : true,
            buroInformado: !sinDatos(buro), centralInformada: !sinDatos(central),
            identidadValidada: kyc ? kyc.resultado == 'APROBADO' : false,
            socioActivo: socio.estado == 'ACTIVO', consentimientoVigente: consentimiento, moraVigenteInterna: (moraPropia ?: 0) > 0,
            ingresoRespaldado: repo.documentos(id).any { it.estado == 'VALIDADO' && it.tipo in SolicitudServicio.RESPALDOS_INGRESO },
            exposicionPrevia: (propias.saldoReportado as BigDecimal) + (propias.saldoReciente as BigDecimal) + (propias.enTramite as BigDecimal),
            capitalEconomico: par[ParametroServicio.CAPITAL_ECONOMICO] as BigDecimal, costoCapital: par[ParametroServicio.COSTO_CAPITAL] as BigDecimal)
        if (!socio.estadoCivil) imputados++
        [entrada: e, imputados: imputados, producto: producto, inconsistencias: inconsistencias]
    }

    /** Lo verificado supera a lo declarado: diferencia que se corrige y queda en el detalle de la evaluación. */
    private static Map diferencia(String campo, BigDecimal declarado, BigDecimal verificado) {
        verificado > declarado ? [campo: campo, declarado: declarado, verificado: verificado, diferencia: verificado - declarado] : null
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
        controlar(MotorNanocredito.esNanocredito(producto) ? nano.evaluar(e, producto) : evaluarKiss(e, explicar), e, producto)
    }

    /** Controles alrededor del motor: parámetros institucionales y condiciones que dejan el caso a una persona. */
    private Map controlar(Map resultadoMotor, MotorScoring.Entrada e, Map producto) {
        Map ev = aplicarParametros(resultadoMotor, producto)
        BigDecimal exposicion = e.monto + e.exposicionPrevia
        List<String> verificar = []
        if (e.ingresos <= 0.0G) verificar << 'Ingreso mensual no declarado o en cero: requiere verificación manual.'
        if (e.edad == null) verificar << 'Falta la edad del socio: requiere verificación manual.'
        if (!e.ingresoRespaldado) verificar << 'Falta un respaldo de ingresos validado: requiere verificación manual.'
        if (exposicion > motor.p.umbralAutomatico && e.exposicionPrevia > 0.0G) {
            verificar << String.format('La exposición total del socio ($%,.2f) supera $%,.2f: lo resuelve el comité.', exposicion, motor.p.umbralAutomatico)
        }
        if (!e.centralInformada) verificar << 'La central de riesgos no entregó información: no cuenta como historial limpio.'
        if (!e.buroInformado) verificar << 'El buró no entregó información: no cuenta como historial limpio.'
        if (verificar && ev.dictamen == 'APROBADO') {
            ev.dictamen = 'SUJETO_VERIFICACION'
            ev.motivo = "${verificar.join(' ')} ${ev.motivo}".toString()
        }
        ((ev.detalle ?: [:]) as Map).exposicion = [previa: e.exposicionPrevia, total: exposicion]
        ev
    }

    /** Operación de origen que las fuentes externas ya deben incluir; vacío si no hay o si se desembolsó hace poco. */
    private Map operacionReportada(Long idCredito, Long idSocio) {
        if (idCredito == null) return [:]
        bd.uno('''SELECT saldo_capital, cuota_mensual FROM tb_credito
                   WHERE id_credito = :c AND id_socio = :s AND estado <> 'CANCELADO' AND fecha_desembolso <= TRUNC(SYSDATE) - :d''',
                [c: idCredito, s: idSocio, d: diasSinReporte]) ?: [:]
    }

    private BigDecimal suma(String sql, Map p) { (bd.valor(sql, p) ?: 0.0G) as BigDecimal }

    /**
     * Obligaciones del socio con la cooperativa. «Reportada»: créditos que el buró y la central ya deben incluir;
     * «reciente»: desembolsados en los últimos {@link #diasSinReporte} días; «enTramite»: aprobado o en comité sin
     * desembolsar; «cuotaOfertas»: ofertas ya aceptadas.
     */
    protected Map obligacionesPropias(Long idSocio, Long excluirSolicitud, Long excluirCredito) {
        Map p = [s: idSocio, exCr: excluirCredito]
        Map r = p + [d: diasSinReporte]
        BigDecimal saldo = suma('''SELECT NVL(SUM(saldo_capital), 0) FROM tb_credito
                                    WHERE id_socio = :s AND estado <> 'CANCELADO' AND (:exCr IS NULL OR id_credito <> :exCr)''', p)
        BigDecimal saldoReciente = suma('''SELECT NVL(SUM(saldo_capital), 0) FROM tb_credito
                                    WHERE id_socio = :s AND estado <> 'CANCELADO' AND (:exCr IS NULL OR id_credito <> :exCr)
                                      AND fecha_desembolso > TRUNC(SYSDATE) - :d''', r)
        BigDecimal cuota = suma('''SELECT NVL(SUM(cuota_mensual), 0) FROM tb_credito
                                    WHERE id_socio = :s AND estado <> 'CANCELADO' AND (:exCr IS NULL OR id_credito <> :exCr)''', p)
        BigDecimal cuotaReciente = suma('''SELECT NVL(SUM(cuota_mensual), 0) FROM tb_credito
                                    WHERE id_socio = :s AND estado <> 'CANCELADO' AND (:exCr IS NULL OR id_credito <> :exCr)
                                      AND fecha_desembolso > TRUNC(SYSDATE) - :d''', r)
        BigDecimal enTramite = suma('''SELECT NVL(SUM(NVL(c.monto_aprobado, s.monto_solicitado)), 0) FROM tb_solicitud_credito s
                                         LEFT JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
                                        WHERE s.id_socio = :s AND s.estado IN ('APROBADA','ACREDITANDO','EN_COMITE')
                                          AND (:ex IS NULL OR s.id_solicitud <> :ex)
                                          AND NOT EXISTS (SELECT 1 FROM tb_credito k WHERE k.id_solicitud = s.id_solicitud)''',
                [s: idSocio, ex: excluirSolicitud])
        BigDecimal cuotaOfertas = suma('''SELECT NVL(SUM(c.cuota_mensual), 0) FROM tb_condicion_credito c
                                           JOIN tb_solicitud_credito s ON s.id_solicitud = c.id_solicitud
                                          WHERE s.id_socio = :s AND s.estado IN ('APROBADA','ACREDITANDO') AND c.aceptada_socio = 'S'
                                            AND (:ex IS NULL OR s.id_solicitud <> :ex)
                                            AND NOT EXISTS (SELECT 1 FROM tb_credito k WHERE k.id_solicitud = s.id_solicitud)''',
                [s: idSocio, ex: excluirSolicitud])
        [saldoReportado: (saldo - saldoReciente).max(0.0G), saldoReciente: saldoReciente,
         cuotaReportada: (cuota - cuotaReciente).max(0.0G), cuotaReciente: cuotaReciente, enTramite: enTramite, cuotaOfertas: cuotaOfertas]
    }

    /** Parte del depósito a plazo que ya respalda otros créditos o solicitudes del mismo producto (cada uno, hasta el 90 % de su valor). */
    protected BigDecimal pignorado(Map s, Long id, Long excluirCredito) {
        BigDecimal creditos = suma('''SELECT NVL(SUM(saldo_capital), 0) FROM tb_credito
                                       WHERE id_socio = :s AND id_producto = :p AND estado <> 'CANCELADO'
                                         AND (:exCr IS NULL OR id_credito <> :exCr)''', [s: s.idSocio, p: s.idProducto, exCr: excluirCredito])
        BigDecimal enTramite = suma('''SELECT NVL(SUM(NVL(c.monto_aprobado, s.monto_solicitado)), 0) FROM tb_solicitud_credito s
                                         LEFT JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
                                        WHERE s.id_socio = :s AND s.id_producto = :p AND s.estado IN ('APROBADA','ACREDITANDO','EN_COMITE')
                                          AND s.id_solicitud <> :ex
                                          AND NOT EXISTS (SELECT 1 FROM tb_credito k WHERE k.id_solicitud = s.id_solicitud)''',
                [s: s.idSocio, p: s.idProducto, ex: id])
        ((creditos + enTramite) / 0.9G).setScale(2, RoundingMode.HALF_UP)
    }

    /** ¿La oferta, sumada a lo que el socio ya debe o tiene en trámite, supera el umbral de aprobación automática? */
    boolean excedeUmbral(Long id, Map s, Map condicion) {
        MotorScoring.Entrada e = armarEntrada(id, s, socios.porId(s.idSocio as Long), s.idCreditoOrigen as Long).entrada as MotorScoring.Entrada
        (condicion.montoAprobado as BigDecimal) + e.exposicionPrevia > motor.p.umbralAutomatico
    }

    /**
     * Revalida la exposición total, la capacidad y el cupo conjunto al aceptar una oferta. Quien llama ya bloqueó al socio:
     * dos aceptaciones simultáneas se miden una después de la otra.
     * @param decididaPorComite el fallo del comité ya cubre una exposición sobre el umbral automático
     */
    void validarCapacidadAlAceptar(Long id, Map s, Map condicion, Long excluirCredito = null, boolean decididaPorComite = false) {
        Map socio = socios.porId(s.idSocio as Long)
        Map datos = armarEntrada(id, s, socio, excluirCredito)
        MotorScoring.Entrada e = datos.entrada as MotorScoring.Entrada
        if (!decididaPorComite && (condicion.montoAprobado as BigDecimal) + e.exposicionPrevia > motor.p.umbralAutomatico) {
            throw ErrorNegocio.conflicto('La exposición total del socio supera el límite de aprobación automática: el caso debe resolverlo el comité.')
        }
        Map producto = datos.producto as Map
        e.monto = condicion.montoAprobado as BigDecimal
        e.plazo = (condicion.plazoMeses as Number).intValue()
        Map deOferta = (MotorNanocredito.esNanocredito(producto) ? nano.evaluar(e, producto) : motor.evaluar(e)).filtros as Map
        List<String> fallas = [edad: 'la edad al vencimiento', mora: 'mora vigente o demanda judicial', listas: 'las listas de control',
                               socioActivo: 'el socio está inactivo en la cooperativa']
                .findAll { String filtro, String texto -> !deOferta[filtro] }.values().toList()
        if (fallas) {
            throw ErrorNegocio.conflicto("Con la información actual el socio no supera los filtros de crédito: ${fallas.join(', ')}.".toString())
        }
        boolean esNano = MotorNanocredito.esNanocredito(producto)
        if (esNano) {
            BigDecimal capitalComprometido = ((bd.valor('''SELECT NVL(SUM(c.monto_aprobado), 0) FROM tb_condicion_credito c
                                                            JOIN tb_solicitud_credito s ON s.id_solicitud = c.id_solicitud
                                                           WHERE s.id_socio = :s AND s.id_producto = :p AND s.estado IN ('APROBADA','ACREDITANDO')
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

    /** ¿Falta alguna consulta externa o alguna es más antigua que la vigencia? */
    boolean consultasVencidas(Long id) {
        List<Map> consultas = bd.lista('SELECT fuente, fecha_consulta, informado FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id])
        BigDecimal parametro = parametros?.valor(ParametroServicio.VIGENCIA_CONSULTAS, null)
        int dias = parametro != null && parametro > 0.0G ? parametro.intValue() : vigenciaConsultasDias
        LocalDateTime limite = LocalDateTime.now().minusDays(dias)
        !consultas*.fuente.containsAll(['BURO_CREDITO', 'CENTRAL_RIESGOS_SEPS']) || consultas.any { it.fechaConsulta == null || (it.fechaConsulta as LocalDateTime).isBefore(limite) }
    }

    /**
     * Antes de definir condiciones, aceptar o desembolsar: la oferta pasa los filtros excluyentes con la información actual y
     * el dictamen de la matriz sobre ella no empeoró. Quien llama ya bloqueó la solicitud.
     */
    void exigirSinImpedimentos(Long id, Map s, Map condicion, Long excluirCredito, Map decision) {
        validarCapacidadAlAceptar(id, s, condicion, excluirCredito, decision?.instancia == 'COMITE')
        Map ev = evaluacionActual(id, s, condicion, excluirCredito)
        String actual = ev.dictamen
        if (actual == 'RECHAZADO' && !revisadoPorComite(id, ev, decision)) {
            throw ErrorNegocio.conflicto('Con la información actual el dictamen de la solicitud sería negativo.')
        }
        if (actual == 'SUJETO_VERIFICACION' && !cubiertoPorComite(id, decision)) {
            throw ErrorNegocio.conflicto('Con la información actual el caso requiere verificación: derívalo al comité.')
        }
    }

    boolean requiereVerificacion(Long id, Map s, Map condicion, Long excluirCredito, Map decision) {
        !cubiertoPorComite(id, decision) && evaluacionActual(id, s, condicion, excluirCredito).dictamen == 'SUJETO_VERIFICACION'
    }

    /**
     * El socio impugnó un rechazo automático y el comité lo aprobó: el mismo rechazo por riesgo o puntaje no vuelve a impedirlo.
     * Los filtros objetivos (edad, mora, listas y capacidad) sí, y también un rechazo por una causa que el comité no revisó.
     */
    private boolean revisadoPorComite(Long id, Map ev, Map decision) {
        String causa = (ev.detalle as Map)?.veredicto
        if (!(causa in [MotorScoring.RECHAZO_RIESGO, MotorNanocredito.RECHAZO_PUNTAJE]) || !cubiertoPorComite(id, decision)) return false
        Map previo = resultado(id)
        previo?.dictamen == 'RECHAZADO' && (previo.detalle as Map)?.veredicto == causa
    }

    /** El fallo aprobatorio del comité cubre la zona gris, salvo que después una fuente haya dejado de informar. */
    private boolean cubiertoPorComite(Long id, Map decision) {
        if (decision?.instancia != 'COMITE' || decision.veredictoMaestro != 'APROBADO') return false
        LocalDateTime fallo = decision.fecha as LocalDateTime
        bd.lista('SELECT fecha_consulta, informado FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id]).every {
            !(it.informado in [false, 'N']) || fallo == null || !(it.fechaConsulta as LocalDateTime)?.isAfter(fallo)
        }
    }

    /**
     * La evaluación que daría hoy la matriz sobre la oferta, que puede ser menor que lo solicitado. No llama al modelo: reutiliza la PD interna guardada, de modo
     * que solo cambian los datos.
     */
    private Map evaluacionActual(Long id, Map s, Map condicion, Long excluirCredito) {
        Map oferta = s + [montoSolicitado: condicion.montoAprobado, plazoMeses: condicion.plazoMeses]
        Map datos = armarEntrada(id, oferta, socios.porId(s.idSocio as Long), excluirCredito)
        MotorScoring.Entrada e = datos.entrada as MotorScoring.Entrada
        Map producto = datos.producto as Map
        Map ev
        if (MotorNanocredito.esNanocredito(producto)) {
            ev = nano.evaluar(e, producto)
        } else {
            Map previa = resultado(id)
            boolean delModelo = previa?.pdInterna != null && previa.modelo != null && previa.modelo != MotorScoring.MODELO_GLM
            ev = motor.evaluar(e, delModelo ? [pd: previa.pdInterna, modelo: previa.modelo] : null)
        }
        controlar(ev, e, producto)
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
        if (respuestaMl && !MotorScoring.pdValida(respuestaMl.pd)) {
            modeloIgnorado = respuestaMl.modelo ?: 'sin versión'
            log.warn('El modelo {} no devolvió una PD entre 0 y 1: la PD interna sale del GLM v15', respuestaMl.modelo)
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
        Map variables = valoresDe(e).sort()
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
        List<Map> inconsistencias = (extra.inconsistencias ?: []) as List<Map>
        Map fila = [
            calidad_datos_pct: Math.max(70, 100 - imputados * 6), valores_imputados: imputados, inconsistencias_depuradas: inconsistencias.size(),
            filtro_edad: f.edad, filtro_capacidad_minima: f.capacidad, filtro_mora_vigente: f.mora,
            filtro_sobreendeudamiento: f.sobreendeudamiento, filtro_listas: f.listas, supera_filtros: ev.superaFiltros,
            ingreso_mensual: e.ingresos, gasto_mensual: ev.gastoFamiliar ?: e.egresos, cuota_propuesta: ev.cuota, cuotas_sfn: e.cuotaSfn,
            ratio_cuota_ingreso: ev.rci, nivel_endeudamiento: ev.endeudamiento, flujo_disponible: ev.flujo,
            pd_interna: ev.pdInterna, pd_buro: ev.pdBuro, pd_maestra: ev.pd, score_num: ev.score, modelo: ev.modelo,
            categoria: ev.categoria, punto_corte: ev.puntoCorte, tasa_raroc: ev.tasaRaroc,
            factores_json: JsonOutput.toJson(ev.factores),
            detalle: JsonOutput.toJson((ev.detalle as Map) + [garantia: [codigo: e.garantia, valor: e.valorGarantia], inconsistencias: inconsistencias] +
                    (ev.explicacion ? [explicacion: ev.explicacion] : [:])),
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
