package ec.coop.pjl.credito.entidad

import ec.coop.pjl.credito.comun.ErrorNegocio
import groovy.transform.CompileStatic
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.stereotype.Repository

/** Lecturas del Value Stream: siempre desde vistas V_*. */
@Repository
@CompileStatic
class SolicitudRepositorio {

    final Bd bd

    SolicitudRepositorio(Bd bd) { this.bd = bd }

    List<Map> bandeja(Map f) {
        def where = ['1 = 1']
        def p = [:]
        if (f.etapa) { where << 'id_etapa = :etapa'; p.etapa = f.etapa as Integer }
        if (f.estado) { where << 'estado = :estado'; p.estado = f.estado }
        if (f.idSocio) { where << 'id_socio = :idSocio'; p.idSocio = f.idSocio }
        if (f.activas) where << "estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO','SUSPENDIDA')"
        if (f.q) {
            where << '(UPPER(socio) LIKE :q OR cedula LIKE :q OR numero LIKE :q)'
            p.q = '%' + (f.q as String).toUpperCase().trim() + '%'
        }
        int limite = Math.min((f.limite ?: 200) as Integer, 500)
        bd.lista("""SELECT * FROM v_bandeja_solicitudes WHERE ${where.join(' AND ')}
                    ORDER BY CASE estado WHEN 'EN_COMITE' THEN 0 WHEN 'EN_PROCESO' THEN 1 WHEN 'APROBADA' THEN 2 WHEN 'ACREDITANDO' THEN 2 ELSE 3 END,
                             fecha_etapa ASC
                    FETCH FIRST ${limite} ROWS ONLY""", p)
    }

    Map expediente(Long id) {
        def e = bd.uno('SELECT * FROM v_expediente_solicitud WHERE id_solicitud = :id', [id: id])
        if (!e) throw ErrorNegocio.noEncontrado('La solicitud')
        e
    }

    Map cabecera(Long id) {
        def e = bd.uno('SELECT * FROM v_bandeja_solicitudes WHERE id_solicitud = :id', [id: id])
        if (!e) throw ErrorNegocio.noEncontrado('La solicitud')
        e
    }

    Map detalle(Long id) {
        [actividades : bd.lista('SELECT * FROM tb_actividad_economica WHERE id_solicitud = :id ORDER BY orden', [id: id]),
         conyuge     : bd.uno('SELECT * FROM tb_conyuge WHERE id_solicitud = :id', [id: id]),
         referencias : bd.lista('SELECT * FROM tb_referencia WHERE id_solicitud = :id ORDER BY id_referencia', [id: id]),
         bienes      : bd.lista('SELECT * FROM tb_bien WHERE id_solicitud = :id ORDER BY id_bien', [id: id]),
         situacion   : bd.uno('SELECT * FROM tb_situacion_financiera WHERE id_solicitud = :id', [id: id]),
         documentos  : documentos(id),
         externos    : bd.lista('SELECT * FROM tb_consulta_externa WHERE id_solicitud = :id ORDER BY fuente', [id: id]),
         decisiones  : bd.lista('''SELECT d.*, u.nombre_completo AS usuario FROM tb_decision d
                                    LEFT JOIN tb_usuario u ON u.id_usuario = d.id_usuario
                                   WHERE d.id_solicitud = :id ORDER BY d.fecha''', [id: id]),
         lineaTiempo : lineaTiempo(id, false)]
    }

    List<Map> documentos(Long id) {
        bd.lista('''SELECT id_documento, tipo, nombre_archivo, tipo_mime, tamano_bytes, uri_expediente, estado, cargado_por, fecha_carga,
                             garantia, valor_garantia, revisado_por, fecha_revision, observacion_revision
                      FROM tb_documento WHERE id_solicitud = :id ORDER BY fecha_carga''', [id: id])
    }

    List<Map> lineaTiempo(Long id, boolean soloSocio) {
        bd.lista("""SELECT * FROM v_linea_tiempo WHERE id_solicitud = :id ${soloSocio ? "AND visible_socio = 'S'" : ''}
                    ORDER BY fecha, id_historial""", [id: id])
    }

    Map situacion(Long id) { bd.uno('SELECT * FROM tb_situacion_financiera WHERE id_solicitud = :id', [id: id]) }

    Map kyc(Long id) { bd.uno('SELECT * FROM tb_validacion_kyc WHERE id_solicitud = :id', [id: id]) }

    Map datosInternos(Long id) { bd.uno('SELECT * FROM tb_datos_internos WHERE id_solicitud = :id', [id: id]) }

    Map condicion(Long id) { bd.uno('SELECT * FROM tb_condicion_credito WHERE id_solicitud = :id', [id: id]) }

    /**
     * Garantía de mayor prelación (A13, A12, A11) con documento de respaldo validado por una persona (CU-1.3 «extend»). Varios
     * respaldos del mismo tipo no se suman: cuenta el de mayor valor, para no duplicar un mismo avalúo.
     */
    Map garantiaRespaldada(Long id) {
        bd.uno('''SELECT garantia AS codigo, MAX(valor_garantia) AS valor FROM tb_documento
                   WHERE id_solicitud = :id AND tipo = 'RESPALDO_GARANTIA' AND estado = 'VALIDADO' AND garantia IS NOT NULL
                   GROUP BY garantia ORDER BY garantia DESC FETCH FIRST 1 ROWS ONLY''', [id: id])
    }

    List<String> tiposBien(Long id) { bd.lista('SELECT tipo FROM tb_bien WHERE id_solicitud = :id', [id: id])*.tipo as List<String> }

    Integer tiempoTrabajo(Long id) {
        bd.valor('SELECT NVL(MAX(tiempo_trabajo_meses), 0) t FROM tb_actividad_economica WHERE id_solicitud = :id', [id: id]) as Integer
    }

    /** Bloquea la fila para serializar transiciones concurrentes del mismo expediente. */
    Map bloquear(Long id) {
        def s = bd.uno('SELECT id_solicitud, id_socio, id_producto, id_etapa, id_subetapa, estado, dictamen, id_consentimiento, monto_solicitado, plazo_meses, tipo_operacion, id_credito_origen FROM tb_solicitud_credito WHERE id_solicitud = :id FOR UPDATE', [id: id])
        if (!s) throw ErrorNegocio.noEncontrado('La solicitud')
        s
    }
}

@Repository
@CompileStatic
class CarteraRepositorio {

    final Bd bd

    CarteraRepositorio(Bd bd) { this.bd = bd }

    List<Map> cartera(Map f) {
        def where = ['1 = 1']
        def p = [:]
        if (f.idSocio) { where << 'id_socio = :idSocio'; p.idSocio = f.idSocio }
        if (f.estado) { where << 'estado = :estado'; p.estado = f.estado }
        // Cartera vigente: Lista SQL controlada LST_CARTERA_ACTIVA (SAD §9); con cancelados, V_CARTERA
        String fuente = (f.incluirCancelados || f.estado == 'CANCELADO') ? 'v_cartera' : 'lst_cartera_activa'
        if (f.fase) { where << 'fase_cobranza = :fase'; p.fase = f.fase }
        if (f.categoria) { where << 'categoria_riesgo = :cat'; p.cat = f.categoria }
        String asesor = f.asesor?.toString()?.trim()
        if (asesor) {
            where << (fuente == 'lst_cartera_activa'
                    ? 'UPPER(asesor) LIKE :asesor'
                    : 'id_solicitud IN (SELECT s.id_solicitud FROM tb_solicitud_credito s JOIN tb_usuario u ON u.id_usuario = s.id_asesor WHERE UPPER(u.nombre_completo) LIKE :asesor)')
            p.asesor = '%' + asesor.toUpperCase() + '%'
        }
        if (f.enMora) where << 'dias_mora > 0'
        if (f.q) {
            where << '(UPPER(socio) LIKE :q OR cedula LIKE :q OR numero_operacion LIKE :q)'
            p.q = '%' + (f.q as String).toUpperCase().trim() + '%'
        }
        bd.lista("SELECT * FROM ${fuente} WHERE ${where.join(' AND ')} ORDER BY dias_mora DESC, saldo_capital DESC FETCH FIRST 300 ROWS ONLY", p)
    }

    /** LST_MORA_4M: deudores con más de 90 días de mora y su domicilio, para la visita del gestor (CU-6.2). */
    List<Map> moraCuatroMeses(Long idGestor = null) {
        if (idGestor != null) {
            return bd.lista('''SELECT v.* FROM lst_mora_4m v
                                WHERE EXISTS (SELECT 1 FROM tb_gestion_cobranza g
                                               WHERE g.id_credito = v.id_credito AND g.id_usuario = :u
                                                 AND g.estado = 'ASIGNADA')
                                ORDER BY v.dias_mora DESC, v.saldo_capital DESC''', [u: idGestor])
        }
        bd.lista('SELECT * FROM lst_mora_4m ORDER BY dias_mora DESC, saldo_capital DESC', [:])
    }

    Map credito(Long id) {
        def c = bd.uno('SELECT * FROM v_cartera WHERE id_credito = :id', [id: id])
        if (!c) throw ErrorNegocio.noEncontrado('El crédito')
        c
    }

    List<Map> tabla(Long id) { bd.lista('SELECT * FROM v_tabla_amortizacion WHERE id_credito = :id ORDER BY numero', [id: id]) }

    List<Map> pagos(Long id) { bd.lista('SELECT * FROM tb_pago WHERE id_credito = :id ORDER BY fecha_pago DESC', [id: id]) }

    Map pago(Long idCredito, String referencia) {
        bd.uno('SELECT * FROM tb_pago WHERE id_credito = :id AND referencia = :referencia', [id: idCredito, referencia: referencia])
    }

    /** Reserva el crédito hasta el fin de la transacción. Si otra operación lo retiene más de 5 s → 409. */
    void bloquear(Long id) {
        try {
            bd.uno('SELECT id_credito FROM tb_credito WHERE id_credito = :id FOR UPDATE WAIT 5', [id: id])
        } catch (PessimisticLockingFailureException ignored) {
            throw ErrorNegocio.conflicto('Ya estamos procesando un pago de este crédito. Espera unos segundos e intenta de nuevo.')
        }
    }

    List<Map> gestiones(Long id) {
        bd.lista('''SELECT g.*, u.nombre_completo AS gestor FROM tb_gestion_cobranza g JOIN tb_usuario u ON u.id_usuario = g.id_usuario
                     WHERE g.id_credito = :id ORDER BY CASE g.estado WHEN 'ASIGNADA' THEN 0 ELSE 1 END, g.fecha DESC''', [id: id])
    }

    Map gestion(Long idGestion) {
        bd.uno('''SELECT g.*, u.nombre_completo AS gestor FROM tb_gestion_cobranza g JOIN tb_usuario u ON u.id_usuario = g.id_usuario
                   WHERE g.id_gestion = :id''', [id: idGestion])
    }

    /** Gestores de cobranza activos (para asignar casos, CU-6.2). */
    List<Map> gestores() {
        bd.lista("SELECT id_usuario, nombre_completo, agencia FROM tb_usuario WHERE rol = 'COBRANZA' AND activo = 'S' ORDER BY nombre_completo", [:])
    }

    List<Map> alertas(Map f = [:]) {
        def where = f.idCredito ? 'a.id_credito = :id' : "a.atendida = 'N'"
        bd.lista("""SELECT a.*, c.numero_operacion, c.socio, c.dias_mora, c.saldo_capital FROM tb_alerta_cartera a
                     JOIN v_cartera c ON c.id_credito = a.id_credito
                    WHERE ${where} ORDER BY CASE a.severidad WHEN 'ALTA' THEN 0 WHEN 'MEDIA' THEN 1 ELSE 2 END, a.fecha DESC
                    FETCH FIRST 100 ROWS ONLY""", f.idCredito ? [id: f.idCredito] : [:])
    }

    Number totalAdeudado(Long id) {
        bd.valor('SELECT pkg_credito.total_adeudado(:id) total FROM dual', [id: id]) as Number
    }
}

@Repository
@CompileStatic
class CatalogoRepositorio {

    final Bd bd

    CatalogoRepositorio(Bd bd) { this.bd = bd }

    List<Map> etapas() {
        def subs = bd.lista('SELECT * FROM tb_subetapa ORDER BY orden')
        bd.lista('SELECT * FROM tb_etapa ORDER BY id_etapa').collect { e ->
            Map<String, Object> detalle = [subetapas: subs.findAll { it.idEtapa == e.idEtapa }]
            e + detalle
        }
    }

    List<Map> tarifario() { bd.lista('SELECT * FROM v_tarifario ORDER BY segmento DESC, subsegmento, id_producto') }

    Map producto(Long id) {
        def p = bd.uno('SELECT * FROM v_tarifario WHERE id_producto = :id', [id: id])
        if (!p) throw ErrorNegocio.noEncontrado("El producto ${id}")
        p
    }

    Map indicadores() { bd.uno('SELECT * FROM v_indicadores') }

    List<Map> kpiEtapas() { bd.lista('SELECT * FROM v_kpi_etapas ORDER BY id_etapa') }

    List<Map> provisiones(String periodo) {
        bd.lista('SELECT * FROM v_provisiones_resumen WHERE periodo = :p ORDER BY categoria', [p: periodo])
    }

    List<String> periodosProvision() {
        bd.lista('SELECT DISTINCT periodo FROM tb_provision ORDER BY periodo DESC')*.periodo as List<String>
    }
}

@Repository
@CompileStatic
class SocioRepositorio {

    final Bd bd

    SocioRepositorio(Bd bd) { this.bd = bd }

    /** El diccionario del SAD llama «identificacion» a la cédula; la API la sigue exponiendo como «cedula». */
    Map porId(Long id) { bd.uno('SELECT s.*, s.identificacion AS cedula FROM tb_socio s WHERE s.id_socio = :id', [id: id]) }

    Map porCedula(String cedula) { bd.uno('SELECT s.*, s.identificacion AS cedula FROM tb_socio s WHERE s.identificacion = :c', [c: cedula]) }

    /** Bloquea la fila del socio para serializar solicitudes y aceptaciones concurrentes. */
    Map bloquear(Long idSocio) {
        bd.uno('SELECT id_socio FROM tb_socio WHERE id_socio = :id FOR UPDATE', [id: idSocio])
    }

    Map usuario(String usuario) {
        bd.uno('SELECT * FROM tb_usuario WHERE usuario = :u AND activo = \'S\'', [u: usuario])
    }

    List<Map> personalDemo() {
        bd.lista("SELECT usuario, nombre_completo, rol, agencia FROM tb_usuario WHERE rol <> 'SOCIO' AND activo = 'S' ORDER BY id_usuario")
    }

    static final String VERSION_CONSENTIMIENTO = '2026.2'

    /** Texto legal publicado: la autorización, en la versión que se exige firmar; el aviso, el último. */
    Map texto(String tipo) {
        tipo == 'AUTORIZACION'
                ? bd.uno('SELECT tipo, version, contenido, huella, publicado FROM lop_texto WHERE tipo = :t AND version = :v', [t: tipo, v: VERSION_CONSENTIMIENTO])
                : bd.uno('''SELECT tipo, version, contenido, huella, publicado FROM lop_texto WHERE tipo = :t
                             ORDER BY publicado DESC, version DESC FETCH FIRST 1 ROWS ONLY''', [t: tipo])
    }

    /** ¿La última autorización del socio terminó revocada? Entonces solo él puede volver a firmar. */
    boolean autorizacionRevocada(Long idSocio) {
        bd.uno('''SELECT revocado FROM tb_consentimiento_lopdp WHERE id_socio = :id
                   ORDER BY id_consentimiento DESC FETCH FIRST 1 ROWS ONLY''', [id: idSocio])?.revocado in [true, 'S']
    }

    /** Agencia del usuario del personal, leída de su cuenta. */
    String agenciaDelUsuario(Long idUsuario) {
        bd.uno('SELECT agencia FROM tb_usuario WHERE id_usuario = :u', [u: idUsuario])?.agencia as String
    }

    /** Consentimiento LOPDP vigente (no revocado ni reemplazado, dentro de su vigencia y con la versión de texto exigida). */
    Map consentimientoVigente(Long idSocio, String versionTexto = VERSION_CONSENTIMIENTO) {
        bd.uno('''SELECT * FROM tb_consentimiento_lopdp
                   WHERE id_socio = :id AND revocado = 'N' AND reemplazado = 'N'
                     AND vigente_hasta >= TRUNC(SYSDATE) AND version_texto = :v
                   ORDER BY fecha_otorgamiento DESC FETCH FIRST 1 ROWS ONLY''',
                [id: idSocio, v: versionTexto ?: VERSION_CONSENTIMIENTO])
    }

    List<Map> consentimientos(Long idSocio) {
        bd.lista('''SELECT id_consentimiento, tipo, canal, version_texto, fecha_otorgamiento, vigente_hasta,
                           verificado_biometria, metodo_verificacion, revocado, fecha_revocacion, reemplazado
                      FROM tb_consentimiento_lopdp WHERE id_socio = :id
                     ORDER BY fecha_otorgamiento DESC, id_consentimiento DESC''', [id: idSocio])
    }
}
