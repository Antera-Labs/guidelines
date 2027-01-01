package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.ErrorNoEnviado
import ec.coop.pjl.credito.integracion.NubePrivadaCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

import java.time.LocalDate

/**
 * LOPDP: pedidos del titular (acceso, rectificación, eliminación, oposición, portabilidad e impugnación de un rechazo), la
 * copia de sus datos y la conservación del expediente.
 *
 * El plazo de conservación es un parámetro institucional: sin un valor vigente no se elimina nada, ni por plazo ni por pedido.
 * En producción solo cuenta el valor OFICIAL. El alcance es el expediente de las solicitudes cerradas sin crédito.
 * La bitácora del pedido la escribe Oracle (TRG_LOP_PEDIDO); tb_auditoria no se toca: es de solo inserción.
 */
@Slf4j
@Service
class DerechosTitularServicio {

    static final String CONSERVACION = 'CONSERVACION_SIN_CREDITO_MESES'
    /** Días calendario para responder (LOPDP y su Reglamento). */
    static final int DIAS_RESPUESTA = 15
    static final List<String> TIPOS = ['ACCESO', 'RECTIFICACION', 'ELIMINACION', 'OPOSICION', 'PORTABILIDAD', 'IMPUGNACION'].asImmutable()
    static final List<String> CON_MOTIVO = ['RECTIFICACION', 'OPOSICION', 'IMPUGNACION'].asImmutable()
    static final List<String> ESTADOS = ['RECIBIDO', 'RESUELTO'].asImmutable()
    static final int MINIMO_TEXTO = 10, MAXIMO_TEXTO = 1000
    /** Quien registra desde la app: la bitácora no lleva la cédula del socio. */
    static final String REGISTRA_SOCIO = 'socio'

    /**
     * Datos entregados por el socio (con los de su cónyuge y sus referencias), por terceros o por el buró. Se conservan la
     * solicitud sin texto libre ni ubicación, la evaluación, la decisión y el historial (prueba de la decisión), el control
     * PLA/FT y el consentimiento.
     */
    static final List<String> TABLAS_EXPEDIENTE = ['tb_actividad_economica', 'tb_conyuge', 'tb_referencia', 'tb_bien', 'tb_situacion_financiera',
                                                   'tb_datos_internos', 'tb_consulta_externa', 'tb_feature_vector_local', 'tb_documento'].asImmutable()

    /** Expediente que se puede eliminar: cerrado sin crédito ni dinero pedido al core, sin impugnación pendiente y no eliminado antes. */
    private static final String ELIMINABLE = '''s.estado IN ('RECHAZADA','DESISTIDA','ANULADA')
        AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_solicitud = s.id_solicitud)
        AND NOT EXISTS (SELECT 1 FROM int_operacion_core o WHERE o.id_solicitud = s.id_solicitud)
        AND NOT EXISTS (SELECT 1 FROM lop_supresion x WHERE x.id_solicitud = s.id_solicitud)
        AND NOT EXISTS (SELECT 1 FROM lop_pedido p WHERE p.id_solicitud = s.id_solicitud AND p.estado = 'RECIBIDO')'''

    /** Rechazo en el que intervino la evaluación automática, con los datos todavía disponibles para revisarlo. Una vez por solicitud. */
    private static final String IMPUGNABLE = '''s.estado = 'RECHAZADA'
        AND EXISTS (SELECT 1 FROM tb_decision d WHERE d.id_solicitud = s.id_solicitud AND d.instancia = 'MATRIZ_AUTOMATICA')
        AND NOT EXISTS (SELECT 1 FROM lop_supresion x WHERE x.id_solicitud = s.id_solicitud)
        AND NOT EXISTS (SELECT 1 FROM lop_pedido p WHERE p.id_solicitud = s.id_solicitud)'''

    private static final String COLUMNAS = ['id_pedido', 'tipo', 'id_solicitud', 'motivo', 'estado', 'fecha_pedido', 'fecha_limite', 'canal',
                                            'resultado', 'respuesta', 'fecha_respuesta'].collect { "p.${it}" }.join(', ')

    private static final String BANDEJA = """SELECT ${COLUMNAS}, so.nombres_completos AS socio, so.agencia,
               CASE WHEN p.estado = 'RECIBIDO' THEN p.fecha_limite - (SELECT pkg_credito.hoy FROM dual) END AS dias_restantes
          FROM lop_pedido p JOIN tb_socio so ON so.id_socio = p.id_socio"""

    final Bd bd
    final SolicitudRepositorio repo
    final SocioRepositorio socios
    final ParametroServicio parametros
    final NubePrivadaCliente nube
    final ConsentimientoServicio consentimientos
    final TransactionTemplate nuevaTransaccion
    @Autowired(required = false) AvisoServicio avisos
    private final SeparacionFunciones separacion

    DerechosTitularServicio(Bd bd, SolicitudRepositorio repo, SocioRepositorio socios, ParametroServicio parametros, NubePrivadaCliente nube,
                            ConsentimientoServicio consentimientos, PlatformTransactionManager tm) {
        this.bd = bd; this.repo = repo; this.socios = socios; this.parametros = parametros; this.nube = nube
        this.consentimientos = consentimientos
        this.separacion = new SeparacionFunciones(bd)
        this.nuevaTransaccion = new TransactionTemplate(tm)
        this.nuevaTransaccion.propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    // ------------------------------------------------------------------ socio
    List<Map> delSocio(Long idSocio) {
        bd.lista("SELECT ${COLUMNAS} FROM lop_pedido p WHERE p.id_socio = :s ORDER BY p.fecha_pedido DESC, p.id_pedido DESC".toString(), [s: idSocio])
    }

    /** Lo ajeno responde igual que lo inexistente. */
    Map pedido(Long idSocio, Long idPedido) {
        Map p = bd.uno("SELECT ${COLUMNAS} FROM lop_pedido p WHERE p.id_pedido = :id AND p.id_socio = :s".toString(), [id: idPedido, s: idSocio])
        if (!p) throw ErrorNegocio.noEncontrado('El pedido')
        p
    }

    /** Lo que la app necesita para ofrecer la impugnación de una solicitud o mostrar la que ya existe. */
    Map impugnacion(Long idSolicitud) {
        [disponible: esImpugnable(idSolicitud),
         pedido    : bd.uno("SELECT ${COLUMNAS} FROM lop_pedido p WHERE p.id_solicitud = :id".toString(), [id: idSolicitud])]
    }

    /** Solicitudes del socio que hoy admiten una revisión. */
    List<Long> impugnables(Long idSocio) {
        bd.lista("SELECT s.id_solicitud FROM tb_solicitud_credito s WHERE s.id_socio = :s AND ${IMPUGNABLE}".toString(), [s: idSocio])
                .collect { it.idSolicitud as Long }
    }

    /** Lo que el personal necesita en el expediente para ofrecer los trámites del titular. */
    Map paraExpediente(Long idSolicitud, Long idSocio) {
        [autorizacionAbierta: consentimientos.abiertas(idSocio) as boolean, impugnacion: impugnacion(idSolicitud),
         autorizacion       : socios.consentimientoVigente(idSocio, ConsentimientoServicio.VERSION_TEXTO)?.subMap(['fechaOtorgamiento', 'vigenteHasta', 'canal']),
         correoAvisos       : socios.correoAvisos(idSocio)]
    }

    @Transactional
    Map registrar(Long idSocio, Map d) { abrir(idSocio, d, 'MOVIL', REGISTRA_SOCIO, null) }

    /** Pedido que el socio presenta firmado en su agencia. */
    @Transactional
    Map registrarEnAgencia(Map d) {
        Long idSocio = identificador(d?.idSocio, 'idSocio')
        if (idSocio == null) throw ErrorNegocio.regla('Indica el socio (idSocio).')
        consentimientos.exigirDeSuAgencia(idSocio)
        separacion.exigirCedulasAjenas([socios.porId(idSocio)?.cedula])
        abrir(idSocio, d, 'AGENCIA', UsuarioActual.usuario().take(40), ConsentimientoServicio.respaldoObligatorio(d))
    }

    private Map abrir(Long idSocio, Map d, String canal, String registradoPor, String respaldo) {
        String tipo = d?.tipo as String
        if (!(tipo in TIPOS)) throw ErrorNegocio.regla("El tipo del pedido es uno de estos: ${TIPOS.join(', ')}.")
        String motivo = (d.motivo as String)?.trim() ?: null
        if (motivo && motivo.length() > MAXIMO_TEXTO) throw ErrorNegocio.regla("El motivo admite hasta ${MAXIMO_TEXTO} caracteres.")
        Long idSolicitud = identificador(d.idSolicitud, 'idSolicitud')
        if (tipo != 'IMPUGNACION' && idSolicitud != null) throw ErrorNegocio.regla('Solo la impugnación se refiere a una solicitud.')
        if (tipo == 'IMPUGNACION') {
            if (idSolicitud == null) throw ErrorNegocio.regla('Indica la solicitud (idSolicitud).')
            Map s = repo.bloquear(idSolicitud)      // serializa con la supresión y con el comité
            if ((s?.idSocio as Long) != idSocio) throw ErrorNegocio.noEncontrado('La solicitud')
        }
        if (tipo in CON_MOTIVO && (!motivo || motivo.length() < MINIMO_TEXTO)) {
            throw ErrorNegocio.regla("Escribe el motivo del pedido (mínimo ${MINIMO_TEXTO} caracteres).")
        }
        if (tipo == 'IMPUGNACION' && !esImpugnable(idSolicitud)) {
            if (bd.uno("SELECT 1 AS si FROM lop_pedido WHERE id_solicitud = :id AND estado = 'RECIBIDO'", [id: idSolicitud])) throw yaAbierto()
            throw ErrorNegocio.conflicto('Esta solicitud no admite una revisión: no fue rechazada o ya se revisó una vez.')
        }
        Long id
        try {
            id = bd.insertar('lop_pedido', [id_socio: idSocio, tipo: tipo, id_solicitud: idSolicitud, motivo: motivo, canal: canal,
                                            registrado_por: registradoPor, respaldo: respaldo,
                                            fecha_limite: LocalDate.now().plusDays(DIAS_RESPUESTA)], 'ID_PEDIDO')
        } catch (DuplicateKeyException ignored) {
            throw yaAbierto()
        }
        avisos?.registrar(idSocio, AvisoServicio.PEDIDO, AvisoServicio.REALIZADO, "Pedido ${id} recibido".toString())
        pedido(idSocio, id)
    }

    private static ErrorNegocio yaAbierto() { new ErrorNegocio(HttpStatus.CONFLICT, 'PEDIDO_ABIERTO', 'Ya hay un pedido igual en trámite.') }

    private static Long identificador(Object v, String campo) {
        if (v == null) return null
        if (!(v.toString() ==~ /\d{1,18}/)) throw ErrorNegocio.regla("El valor de ${campo} no es válido.")
        v.toString().toLong()
    }

    private boolean esImpugnable(Long idSolicitud) {
        bd.uno("SELECT 1 AS si FROM tb_solicitud_credito s WHERE s.id_solicitud = :id AND ${IMPUGNABLE}".toString(), [id: idSolicitud]) != null
    }

    /**
     * Copia de los datos del socio (acceso y portabilidad). No incluye los datos de otras personas (cónyuge, referencias) ni las
     * revisiones de las listas PLA/FT.
     */
    @Transactional
    Map copia(Long idSocio) {
        def deSolicitudes = { String columnas, String tabla ->
            bd.lista("SELECT ${columnas} FROM ${tabla} t WHERE t.id_solicitud IN (SELECT s.id_solicitud FROM tb_solicitud_credito s WHERE s.id_socio = :s) ORDER BY t.id_solicitud".toString(),
                    [s: idSocio])
        }
        Map r = [
            generado              : java.time.Instant.now().toString(),
            socio                 : bd.uno('SELECT * FROM tb_socio WHERE id_socio = :s', [s: idSocio])?.findAll { !(it.key in ['idSocio', 'creadoEn']) },
            autorizaciones        : socios.consentimientos(idSocio),
            solicitudes           : bd.lista('''SELECT id_solicitud, tipo_credito, destino, monto_solicitado, plazo_meses, canal, agencia, estado, dictamen,
                                                       fecha_solicitud, fecha_cierre
                                                  FROM tb_solicitud_credito WHERE id_socio = :s ORDER BY id_solicitud''', [s: idSocio]),
            actividades           : deSolicitudes('t.*', 'tb_actividad_economica'),
            situacionFinanciera   : deSolicitudes('t.*', 'tb_situacion_financiera'),
            bienes                : deSolicitudes('t.*', 'tb_bien'),
            documentos            : deSolicitudes('t.id_solicitud, t.tipo, t.nombre_archivo, t.tamano_bytes, t.estado', 'tb_documento'),
            consultasDeBuro       : deSolicitudes('''t.id_solicitud, t.fuente, t.fecha_consulta, t.score_buro, t.operaciones_activas, t.deuda_total,
                                                     t.deuda_vencida, t.cuota_mensual_sfn, t.peor_calificacion''', 'tb_consulta_externa'),
            creditos              : bd.lista('''SELECT id_credito, id_solicitud, monto, saldo_capital, cuota_mensual, dias_mora, estado, fecha_desembolso
                                                  FROM tb_credito WHERE id_socio = :s ORDER BY id_credito''', [s: idSocio]),
            pagos                 : bd.lista('''SELECT p.* FROM tb_pago p JOIN tb_credito c ON c.id_credito = p.id_credito
                                                 WHERE c.id_socio = :s ORDER BY p.id_pago''', [s: idSocio])
                    .collect { Map p -> p.subMap(['idPago', 'idCredito', 'fechaPago', 'monto', 'canal', 'referencia']) },
            pedidos               : delSocio(idSocio),
        ]
        bd.auditar(UsuarioActual.usuario(), 'COPIA_DATOS_TITULAR', 'SOCIO', idSocio, null, UsuarioActual.ip())
        r
    }

    // ------------------------------------------------------------------ personal
    /**
     * Pedidos que ve cada rol, primero los pendientes por vencimiento: Cumplimiento, todos; el jefe de agencia, los de su
     * agencia; el comité, las impugnaciones que le toca responder.
     */
    List<Map> bandeja(String estado) {
        if (estado && !(estado in ESTADOS)) throw ErrorNegocio.regla("El estado es ${ESTADOS.join(' o ')}.")
        List<String> donde = []
        Map p = [:]
        switch (UsuarioActual.rol()) {
            case 'CUMPLIMIENTO': break
            case 'COMITE': donde << "p.tipo = 'IMPUGNACION'"; break
            case 'JEFE_AGENCIA':
                p.agencia = socios.agenciaDelUsuario(UsuarioActual.idUsuario())
                if (!p.agencia) return []
                donde << 'so.agencia = :agencia'
                break
            default: return []
        }
        if (estado) { donde << 'p.estado = :estado'; p.estado = estado }
        bd.lista("""${BANDEJA}${donde ? ' WHERE ' + donde.join(' AND ') : ''}
                     ORDER BY CASE p.estado WHEN 'RECIBIDO' THEN 0 ELSE 1 END, CASE p.estado WHEN 'RECIBIDO' THEN p.fecha_limite END,
                              p.fecha_respuesta DESC, p.id_pedido
                     FETCH FIRST 200 ROWS ONLY""".toString(), p)
    }

    /** Un pedido del personal se responde con el rol que le toca; la impugnación la decide el comité. */
    static String responsable(String tipo) { tipo == 'IMPUGNACION' ? 'COMITE' : 'CUMPLIMIENTO' }

    /**
     * Respuesta motivada de una persona. Aceptar tiene efecto en la misma transacción: la eliminación borra los expedientes
     * eliminables del socio y la impugnación lleva la solicitud al comité, sin otro dictamen automático.
     */
    @Transactional
    Map responder(Long idPedido, Map d) {
        Map p = bd.uno('SELECT id_pedido, id_socio, tipo, id_solicitud, estado FROM lop_pedido WHERE id_pedido = :id FOR UPDATE', [id: idPedido])
        if (!p) throw ErrorNegocio.noEncontrado('El pedido')
        if (UsuarioActual.rol() != responsable(p.tipo as String)) throw ErrorNegocio.prohibido('Tu rol no responde este tipo de pedido.')
        if (p.estado != 'RECIBIDO') throw ErrorNegocio.conflicto('El pedido ya fue respondido.')
        String resultado = d?.resultado as String
        if (!(resultado in ['ACEPTADO', 'NEGADO'])) throw ErrorNegocio.regla('El resultado es ACEPTADO o NEGADO.')
        String respuesta = (d.respuesta as String)?.trim()
        if (!respuesta || respuesta.length() < MINIMO_TEXTO || respuesta.length() > MAXIMO_TEXTO) {
            throw ErrorNegocio.regla("Escribe la respuesta motivada para el socio (entre ${MINIMO_TEXTO} y ${MAXIMO_TEXTO} caracteres).")
        }
        if (p.tipo == 'IMPUGNACION') {
            separacion.exigirOtraPersona(p.idSolicitud as Long, [SeparacionFunciones.CREACION, SeparacionFunciones.FALLO, SeparacionFunciones.CONDICIONES],
                    'responder la impugnación')
            separacion.exigirSinInteres(p.idSolicitud as Long, true)
        } else {
            separacion.exigirCedulasAjenas([socios.porId(p.idSocio as Long)?.cedula])
        }
        // La respuesta se guarda antes del efecto: así la impugnación deja de estar pendiente. Si el efecto falla, se revierte todo.
        bd.ejecutar('''UPDATE lop_pedido SET estado = 'RESUELTO', resultado = :r, respuesta = :t, id_usuario = :i, respondido_por = :u,
                              fecha_respuesta = LOCALTIMESTAMP WHERE id_pedido = :id''',
                [r: resultado, t: respuesta, i: UsuarioActual.idUsuario(), u: UsuarioActual.usuario().take(40), id: idPedido])
        if (resultado == 'ACEPTADO') {
            if (p.tipo == 'ELIMINACION') eliminarDelSocio(p.idSocio as Long, idPedido)
            else if (p.tipo == 'IMPUGNACION') llevarAlComite(p.idSolicitud as Long, p.idSocio as Long)
        }
        avisos?.registrar(p.idSocio as Long, AvisoServicio.PEDIDO, AvisoServicio.REALIZADO, "Pedido ${idPedido} respondido".toString())
        bd.uno("${BANDEJA} WHERE p.id_pedido = :id".toString(), [id: idPedido])
    }

    private void llevarAlComite(Long idSolicitud, Long idSocio) {
        socios.bloquear(idSocio)            // antes que la solicitud, igual que al revocar o firmar la autorización
        Map s = repo.bloquear(idSolicitud)
        if (s.estado != 'RECHAZADA') throw ErrorNegocio.conflicto('La solicitud ya no está rechazada.')
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'EN_COMITE', dictamen = 'SUJETO_VERIFICACION', fecha_cierre = NULL WHERE id_solicitud = :id",
                [id: idSolicitud])
        bd.avanzarEtapa(idSolicitud, '4.2', 'Revisión pedida por el socio', 'El comité revisará de nuevo la decisión.', UsuarioActual.nombre())
        bd.auditar(UsuarioActual.usuario(), 'REABRIR_POR_IMPUGNACION', 'SOLICITUD', idSolicitud, 'RECHAZADA → EN_COMITE', UsuarioActual.ip())
        // Si después del rechazo revocó su autorización o venció, el comité espera a que la firme de nuevo
        if (!socios.autorizacionVigente(s.idSocio as Long)) ConsentimientoServicio.suspender(bd, idSolicitud, '4.2')
    }

    private void eliminarDelSocio(Long idSocio, Long idPedido) {
        String politica = politicaVigente()?.texto
        if (!politica) throw ErrorNegocio.regla("Falta el plazo de conservación aprobado (${CONSERVACION}): el pedido no se puede aceptar todavía.")
        List<Map> l = bd.lista("SELECT s.id_solicitud FROM tb_solicitud_credito s WHERE s.id_socio = :s AND ${ELIMINABLE} ORDER BY s.id_solicitud".toString(), [s: idSocio])
        int n = l.count { suprimir(it.idSolicitud as Long, 'PEDIDO', idPedido, politica) } as int
        if (!n) throw ErrorNegocio.regla('El socio no tiene expedientes que se puedan eliminar. Responde NEGADO y explica por qué.')
    }

    // ------------------------------------------------------------------ conservación
    /** Plazo de conservación vigente (meses) con su versión (texto), o null si la cooperativa no lo ha aprobado. */
    private Map politicaVigente() {
        BigDecimal meses = parametros.valor(CONSERVACION, null)
        String origen = parametros.origen(CONSERVACION, null)
        meses == null || meses < 1 || !origen ? null : [meses: meses.intValue(), texto: "${meses.intValue()} meses · ${origen}".toString()]
    }

    /**
     * Elimina los expedientes con el plazo vencido, cada uno en su transacción. Lo llama el programador; devuelve cuántos.
     * La política se comprueba de nuevo en cada expediente: si la retiran o la cambian a mitad de la corrida, no se elimina más.
     */
    int aplicarConservacion() {
        Map politica = politicaVigente()
        if (!politica) {
            log.info('Conservación: sin plazo aprobado ({}); no se elimina nada.', CONSERVACION)
            return 0
        }
        List<Map> vencidos = bd.lista("""SELECT s.id_solicitud FROM tb_solicitud_credito s
                                          WHERE NVL(s.fecha_cierre, s.fecha_etapa) < ADD_MONTHS((SELECT pkg_credito.hoy FROM dual), -:m) AND ${ELIMINABLE}
                                          ORDER BY s.id_solicitud FETCH FIRST 500 ROWS ONLY""".toString(), [m: politica.meses])
        vencidos.count { Map f ->
            Long id = f.idSolicitud as Long
            try {
                nuevaTransaccion.execute { politicaVigente() == politica && suprimir(id, 'PLAZO', null, politica.texto as String) }
            } catch (Exception e) {     // una falla no detiene las demás; la próxima corrida la repite
                log.error("Conservación: no se pudo eliminar el expediente de la solicitud ${id}", e)
                false
            }
        } as int
    }

    /**
     * Elimina el expediente de una solicitud y deja constancia. Los archivos quedan anotados y los borra
     * {@link #borrarArchivos} después de confirmar: la nube no se puede revertir con Oracle.
     * @return false si otra réplica ya lo hizo o dejó de ser eliminable.
     */
    private boolean suprimir(Long id, String causa, Long idPedido, String politica) {
        repo.bloquear(id)
        if (!bd.uno("SELECT 1 AS si FROM tb_solicitud_credito s WHERE s.id_solicitud = :id AND ${ELIMINABLE}".toString(), [id: id])) return false
        List<String> archivos = bd.lista('SELECT uri_expediente FROM tb_documento WHERE id_solicitud = :id', [id: id])*.uriExpediente.unique() as List<String>
        int filas = TABLAS_EXPEDIENTE.sum { String t -> bd.ejecutar("DELETE FROM ${t} WHERE id_solicitud = :id".toString(), [id: id]) } as int
        bd.ejecutar('''UPDATE tb_solicitud_credito SET destino = 'Eliminado', observaciones = NULL, croquis_casa_lat = NULL, croquis_casa_lng = NULL,
                              croquis_negocio_lat = NULL, croquis_negocio_lng = NULL WHERE id_solicitud = :id''', [id: id])
        bd.ejecutar('UPDATE tb_condicion_credito SET detalle_garantia = NULL, pendientes_garantia = NULL WHERE id_solicitud = :id', [id: id])
        archivos.each { bd.insertar('lop_archivo_borrar', [uri: it, id_solicitud: id]) }
        bd.insertar('lop_supresion', [id_solicitud: id, causa: causa, id_pedido: idPedido, politica: politica.take(80), filas: filas, archivos: archivos.size()])
        bd.auditar(UsuarioActual.usuario(), 'SUPRESION_DATOS', 'SOLICITUD', id, "Causa ${causa}; ${filas} filas y ${archivos.size()} archivos; ${politica}".toString(),
                UsuarioActual.ip())
        true
    }

    /**
     * Borra de la nube los archivos de los expedientes eliminados, sin transacción abierta. Lo que falle se repite en la próxima
     * vuelta; borrar uno que ya no está no es un error, así que varias réplicas no se estorban.
     */
    int borrarArchivos() {
        int borrados = 0
        for (Map f : bd.lista('SELECT uri, id_solicitud FROM lop_archivo_borrar ORDER BY NVL(ultimo_intento, creado) FETCH FIRST 200 ROWS ONLY')) {
            try {
                nube.borrarDocumento(f.uri as String)
                bd.ejecutar('DELETE FROM lop_archivo_borrar WHERE uri = :uri', [uri: f.uri])
                borrados++
            } catch (ErrorNoEnviado ignored) {      // la nube no está disponible: los demás tampoco saldrían
                log.warn('La nube no está disponible; el borrado de archivos sigue en la próxima vuelta.')
                break
            } catch (Exception e) {     // sin el detalle: la dirección lleva la cédula
                bd.ejecutar('UPDATE lop_archivo_borrar SET ultimo_intento = LOCALTIMESTAMP WHERE uri = :uri', [uri: f.uri])   // pasa al final de la fila
                log.error('Un archivo de la solicitud {} sigue en la nube ({}); se reintenta.', f.idSolicitud, e.class.simpleName)
            }
        }
        borrados
    }
}
