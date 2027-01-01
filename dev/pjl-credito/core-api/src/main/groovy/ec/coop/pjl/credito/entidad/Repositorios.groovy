package ec.coop.pjl.credito.entidad

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.seguridad.Cedula
import groovy.transform.CompileStatic
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.stereotype.Repository

/** En un listado la cédula va enmascarada y la cuenta no va: completas, solo en el detalle, cuya lectura queda registrada. */
@CompileStatic
final class Listado {

    private Listado() {}

    static List<Map> sinIdentificadores(List<Map<String, Object>> filas) {
        filas.collect { Map<String, Object> f ->
            Map<String, Object> copia = new LinkedHashMap<>(f)
            copia.remove('cuentaAcreditacion')
            if (copia.cedula) copia.cedula = Cedula.enmascarar(copia.cedula as String)
            copia as Map
        }
    }
}

/** Lecturas del Value Stream: siempre desde vistas V_*. */
@Repository
@CompileStatic
class SolicitudRepositorio {

    final Bd bd

    SolicitudRepositorio(Bd bd) { this.bd = bd }

    List<Map> bandeja(Map f) {
        def where = ['1 = 1']
        def p = [:]
        if (Alcance.limitado()) { where << Alcance.SOLICITUDES; p.putAll(Alcance.valores()) }
        if (f.etapa) { where << 'id_etapa = :etapa'; p.etapa = f.etapa as Integer }
        if (f.estado) { where << 'estado = :estado'; p.estado = f.estado }
        if (f.idSocio) { where << 'id_socio = :idSocio'; p.idSocio = f.idSocio }
        if (f.activas) where << "estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO','SUSPENDIDA')"
        if (f.q) {
            where << '(UPPER(socio) LIKE :q OR cedula LIKE :q OR numero LIKE :q)'
            p.q = '%' + (f.q as String).toUpperCase().trim() + '%'
        }
        int limite = Math.min((f.limite ?: 200) as Integer, 500)
        Listado.sinIdentificadores(bd.lista("""SELECT * FROM v_bandeja_solicitudes WHERE ${where.join(' AND ')}
                    ORDER BY CASE estado WHEN 'EN_COMITE' THEN 0 WHEN 'EN_PROCESO' THEN 1 WHEN 'APROBADA' THEN 2 WHEN 'ACREDITANDO' THEN 2 ELSE 3 END,
                             fecha_etapa ASC
                    FETCH FIRST ${limite} ROWS ONLY""", p))
    }

    Map expediente(Long id) {
        def e = bd.uno('SELECT * FROM v_expediente_solicitud WHERE id_solicitud = :id', [id: id])
        if (!e || !Alcance.incluyeAgencia(e.agencia)) throw ErrorNegocio.noEncontrado('La solicitud')
        DetalleListas.delExpediente(e)
    }

    Map cabecera(Long id) {
        def e = bd.uno('SELECT * FROM v_bandeja_solicitudes WHERE id_solicitud = :id', [id: id])
        if (!e || !Alcance.incluyeAgencia(e.agencia)) throw ErrorNegocio.noEncontrado('La solicitud')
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
        List<Map<String, Object>> eventos = bd.lista("""SELECT * FROM v_linea_tiempo WHERE id_solicitud = :id ${soloSocio ? "AND visible_socio = 'S'" : ''}
                    ORDER BY fecha, id_historial""", [id: id])
        DetalleListas.loLeeQuienConsulta() ? eventos as List<Map> : eventos.collect { DetalleListas.sinListas(it) as Map }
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
        def s = bd.uno('SELECT id_solicitud, id_socio, id_producto, id_etapa, id_subetapa, estado, dictamen, id_consentimiento, monto_solicitado, plazo_meses, tipo_operacion, id_credito_origen, agencia FROM tb_solicitud_credito WHERE id_solicitud = :id FOR UPDATE', [id: id])
        if (!s || !Alcance.incluyeAgencia(s.agencia)) throw ErrorNegocio.noEncontrado('La solicitud')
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
        if (Alcance.limitado()) { where << Alcance.CREDITOS; p.putAll(Alcance.valores()) }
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
        Listado.sinIdentificadores(bd.lista("SELECT * FROM ${fuente} c WHERE ${where.join(' AND ')} ORDER BY dias_mora DESC, saldo_capital DESC FETCH FIRST 300 ROWS ONLY", p))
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
        if (!c || !Alcance.incluyeAgencia(c.agencia) || (Alcance.porGestion() && !asignado(id))) throw ErrorNegocio.noEncontrado('El crédito')
        c
    }

    /** ¿El crédito tiene una gestión de cobranza por ejecutar a nombre de quien consulta? */
    boolean asignado(Long idCredito) {
        Long gestor = UsuarioActual.idUsuario()
        gestor != null && bd.uno('''SELECT 1 AS ok FROM tb_gestion_cobranza
                                     WHERE id_credito = :c AND id_usuario = :u AND estado = 'ASIGNADA' FETCH FIRST 1 ROWS ONLY''',
                [c: idCredito, u: gestor]) != null
    }

    List<Map> tabla(Long id) { bd.lista('SELECT * FROM v_tabla_amortizacion WHERE id_credito = :id ORDER BY numero', [id: id]) }

    /** Sin la clave de idempotencia: con ella se pediría el mismo pago. */
    List<Map> pagos(Long id) {
        bd.lista('''SELECT id_pago, id_credito, fecha_pago, monto, canal, referencia, comprobante, aplicado_capital, aplicado_interes, aplicado_mora, registrado_por
                      FROM tb_pago WHERE id_credito = :id ORDER BY fecha_pago DESC''', [id: id])
    }

    /** Referencia y monto de lo que la app ya pidió cobrar en el crédito: pagos registrados y débitos, también los rechazados. */
    List<Map> cobrosApp(Long id) {
        bd.lista('''SELECT referencia, monto FROM tb_pago WHERE id_credito = :id AND canal = 'MOVIL'
                    UNION
                    SELECT SUBSTR(clave_idempotencia, 5) AS referencia, monto FROM int_operacion_core WHERE id_credito = :id AND tipo = 'DEBITO' ''', [id: id])
    }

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
        def where = [f.idCredito ? 'a.id_credito = :id' : "a.atendida = 'N'"]
        Map<String, Object> p = f.idCredito ? [id: f.idCredito] as Map<String, Object> : [:]
        if (Alcance.limitado()) { where << Alcance.CREDITOS; p.putAll(Alcance.valores()) }
        bd.lista("""SELECT a.*, c.numero_operacion, c.socio, c.dias_mora, c.saldo_capital FROM tb_alerta_cartera a
                     JOIN v_cartera c ON c.id_credito = a.id_credito
                    WHERE ${where.join(' AND ')} ORDER BY CASE a.severidad WHEN 'ALTA' THEN 0 WHEN 'MEDIA' THEN 1 ELSE 2 END, a.fecha DESC
                    FETCH FIRST 100 ROWS ONLY""", p)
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

    /** V_INDICADORES, o las mismas cifras contando solo lo que alcanza la sesión (ver {@link Alcance}). */
    Map indicadores() {
        if (!Alcance.limitado()) return bd.uno('SELECT * FROM v_indicadores')
        bd.uno('''WITH sol AS (
                    SELECT s.* FROM tb_solicitud_credito s
                     WHERE s.agencia = :alcanceAgencia OR s.id_solicitud IN (
                           SELECT k.id_solicitud FROM tb_credito k JOIN tb_gestion_cobranza g ON g.id_credito = k.id_credito
                            WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA')),
                  cre AS (
                    SELECT c.* FROM tb_credito c JOIN tb_socio so ON so.id_socio = c.id_socio
                     WHERE so.agencia = :alcanceAgencia OR c.id_credito IN (
                           SELECT g.id_credito FROM tb_gestion_cobranza g WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA'))
                  SELECT
                    (SELECT COUNT(*) FROM sol WHERE estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO')) AS solicitudes_activas,
                    (SELECT COUNT(*) FROM sol WHERE fecha_solicitud >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -1)) AS solicitudes_30d,
                    (SELECT COUNT(*) FROM sol WHERE estado = 'EN_COMITE') AS en_comite,
                    (SELECT ROUND(100 * SUM(CASE WHEN dictamen = 'APROBADO' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 1)
                       FROM sol WHERE dictamen IS NOT NULL AND fecha_solicitud >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -6)) AS tasa_aprobacion_pct,
                    (SELECT ROUND(AVG(CAST(fecha_cierre AS DATE) - CAST(fecha_solicitud AS DATE)), 2)
                       FROM sol WHERE estado = 'DESEMBOLSADA' AND fecha_cierre >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -6)) AS dias_colocacion_promedio,
                    (SELECT ROUND(100 * SUM(CASE WHEN d.instancia = 'MATRIZ_AUTOMATICA' AND d.veredicto_maestro <> 'SUJETO_VERIFICACION' THEN 1 ELSE 0 END)
                                  / NULLIF(COUNT(DISTINCT d.id_solicitud), 0), 1)
                       FROM tb_decision d JOIN sol ON sol.id_solicitud = d.id_solicitud) AS dictamen_automatico_pct,
                    (SELECT NVL(SUM(saldo_capital), 0) FROM cre WHERE estado <> 'CANCELADO') AS cartera_total,
                    (SELECT COUNT(*) FROM cre WHERE estado <> 'CANCELADO') AS creditos_activos,
                    (SELECT ROUND(100 * NVL(SUM(CASE WHEN dias_mora > 30 THEN saldo_capital END), 0) / NULLIF(SUM(saldo_capital), 0), 2)
                       FROM cre WHERE estado <> 'CANCELADO') AS cartera_riesgo_pct,
                    (SELECT NVL(SUM(pr.perdida_esperada), 0) FROM tb_provision pr JOIN cre ON cre.id_credito = pr.id_credito
                      WHERE pr.periodo = (SELECT MAX(periodo) FROM tb_provision)) AS provision_mes,
                    (SELECT COUNT(*) FROM tb_alerta_cartera a JOIN cre ON cre.id_credito = a.id_credito WHERE a.atendida = 'N') AS alertas_abiertas
                  FROM dual''', Alcance.valores())
    }

    /** V_KPI_ETAPAS, o las mismas cifras contando solo lo que alcanza la sesión. */
    List<Map> kpiEtapas() {
        if (!Alcance.limitado()) return bd.lista('SELECT * FROM v_kpi_etapas ORDER BY id_etapa')
        bd.lista('''WITH sol AS (
                      SELECT s.* FROM tb_solicitud_credito s
                       WHERE s.estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO')
                         AND (s.agencia = :alcanceAgencia OR s.id_solicitud IN (
                             SELECT k.id_solicitud FROM tb_credito k JOIN tb_gestion_cobranza g ON g.id_credito = k.id_credito
                              WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA'))),
                    cre AS (
                      SELECT c.saldo_capital, c.dias_mora FROM tb_credito c JOIN tb_socio so ON so.id_socio = c.id_socio
                       WHERE c.estado <> 'CANCELADO' AND (so.agencia = :alcanceAgencia OR c.id_credito IN (
                             SELECT g.id_credito FROM tb_gestion_cobranza g WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA')))
                    SELECT e.id_etapa, e.nombre, e.caso_uso,
                           CASE WHEN e.id_etapa = 6 THEN (SELECT COUNT(*) FROM cre) ELSE COUNT(s.id_solicitud) END AS en_curso,
                           CASE WHEN e.id_etapa = 6 THEN (SELECT NVL(SUM(saldo_capital), 0) FROM cre) ELSE NVL(SUM(s.monto_solicitado), 0) END AS monto,
                           CASE WHEN e.id_etapa = 6 THEN (SELECT COUNT(*) FROM cre WHERE dias_mora > 0)
                                ELSE SUM(CASE WHEN s.estado = 'EN_COMITE' THEN 1 ELSE 0 END) END AS atencion,
                           ROUND(AVG((CAST((SELECT pkg_credito.ahora FROM dual) AS DATE) - CAST(s.fecha_etapa AS DATE)) * 24), 1) AS horas_promedio
                      FROM tb_etapa e LEFT JOIN sol s ON s.id_etapa = e.id_etapa
                     GROUP BY e.id_etapa, e.nombre, e.caso_uso ORDER BY e.id_etapa''', Alcance.valores())
    }

    List<Map> provisiones(String periodo) {
        if (Alcance.limitado()) {
            return bd.lista('''SELECT pr.periodo, pr.categoria, COUNT(*) AS creditos, SUM(pr.ead) AS ead, ROUND(AVG(pr.pd), 4) AS pd_promedio,
                                      ROUND(AVG(pr.lgd), 4) AS lgd_promedio, SUM(pr.perdida_esperada) AS perdida_esperada
                                 FROM tb_provision pr JOIN tb_credito c ON c.id_credito = pr.id_credito JOIN tb_socio so ON so.id_socio = c.id_socio
                                WHERE pr.periodo = :p AND (so.agencia = :alcanceAgencia OR c.id_credito IN (
                                      SELECT g.id_credito FROM tb_gestion_cobranza g WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA'))
                                GROUP BY pr.periodo, pr.categoria ORDER BY pr.categoria''', ([p: periodo] as Map<String, Object>) + Alcance.valores())
        }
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

    /** La cuenta con la que se ingresa: por su alias o, si no tiene uno, por su usuario. Con alias, el usuario ya no sirve. */
    Map paraIngreso(String nombre) {
        Map cuenta = usuario(nombre)
        if (cuenta) return cuenta.alias ? null : cuenta
        bd.uno('SELECT * FROM tb_usuario WHERE LOWER(alias) = LOWER(:u) AND activo = \'S\'', [u: nombre])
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

    /** Correo al que llegan los avisos y los códigos: el de la cuenta de la app y, si no tiene, el de la ficha. */
    String correoAvisos(Long idSocio) {
        Map f = bd.uno('''SELECT NVL((SELECT MAX(u.correo) FROM tb_usuario u WHERE u.id_socio = s.id_socio AND u.rol = 'SOCIO' AND u.activo = 'S'), s.correo) AS correo_actual
                            FROM tb_socio s WHERE s.id_socio = :s''', [s: idSocio])
        (f?.correoActual as String)?.trim() ?: null
    }

    /** ¿Tiene una autorización sin revocar y dentro de su plazo, con cualquier versión del texto? */
    boolean autorizacionVigente(Long idSocio) {
        bd.uno('''SELECT 1 AS si FROM tb_consentimiento_lopdp WHERE id_socio = :id AND revocado = 'N' AND reemplazado = 'N'
                     AND vigente_hasta >= pkg_credito.hoy''', [id: idSocio]) != null
    }

    /** Agencia del usuario del personal, leída de su cuenta. */
    String agenciaDelUsuario(Long idUsuario) {
        bd.uno('SELECT agencia FROM tb_usuario WHERE id_usuario = :u', [u: idUsuario])?.agencia as String
    }

    /** Consentimiento LOPDP vigente (no revocado ni reemplazado, dentro de su vigencia y con la versión de texto exigida). */
    Map consentimientoVigente(Long idSocio, String versionTexto = VERSION_CONSENTIMIENTO) {
        bd.uno('''SELECT * FROM tb_consentimiento_lopdp
                   WHERE id_socio = :id AND revocado = 'N' AND reemplazado = 'N'
                     AND vigente_hasta >= pkg_credito.hoy AND version_texto = :v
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
