package com.plataforma.credito.entidad

import com.plataforma.credito.comun.ErrorNegocio
import org.springframework.stereotype.Repository

final class Busqueda {
    static String contiene(String columna) { "${columna} LIKE :q ESCAPE '!'" }

    static String patron(String texto) {
        '%' + texto.trim().toUpperCase(Locale.ROOT).replace('!', '!!').replace('%', '!%').replace('_', '!_') + '%'
    }
}

/** Lecturas del Value Stream: siempre desde vistas V_*. */
@Repository
class SolicitudRepositorio {

    final Bd bd

    SolicitudRepositorio(Bd bd) { this.bd = bd }

    List<Map> bandeja(Map f) {
        def where = ['1 = 1']
        def p = [:]
        if (f.etapa) { where << 'id_etapa = :etapa'; p.etapa = f.etapa as Integer }
        if (f.estado) { where << 'estado = :estado'; p.estado = f.estado }
        if (f.idSocio) { where << 'id_socio = :idSocio'; p.idSocio = f.idSocio }
        if (f.activas) where << "estado IN ('EN_PROCESO','EN_COMITE','APROBADA','DESEMBOLSANDO')"
        if (f.q) {
            where << "(${Busqueda.contiene('UPPER(socio)')} OR ${Busqueda.contiene('cedula')} OR ${Busqueda.contiene('numero')})"
            p.q = Busqueda.patron(f.q as String)
        }
        int limite = Math.max(1, Math.min(f.limite == null ? 200 : f.limite as Integer, 500))
        bd.lista("""SELECT * FROM v_bandeja_solicitudes WHERE ${where.join(' AND ')}
                    ORDER BY CASE estado WHEN 'EN_COMITE' THEN 0 WHEN 'EN_PROCESO' THEN 1 WHEN 'APROBADA' THEN 2 WHEN 'DESEMBOLSANDO' THEN 2 ELSE 3 END,
                             fecha_etapa ASC
                    FETCH FIRST ${limite} ROWS ONLY""", p)
    }

    Map expediente(Long id) {
        def e = bd.uno('SELECT * FROM v_expediente_solicitud WHERE id_solicitud = :id', [id: id])
        if (!e) throw ErrorNegocio.noEncontrado("La solicitud ${id}")
        e
    }

    Map cabecera(Long id) {
        def e = bd.uno('SELECT * FROM v_bandeja_solicitudes WHERE id_solicitud = :id', [id: id])
        if (!e) throw ErrorNegocio.noEncontrado("La solicitud ${id}")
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
        bd.lista('''SELECT id_documento, tipo, nombre_archivo, tipo_mime, tamano_bytes, uri_expediente, estado, cargado_por, fecha_carga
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

    List<String> tiposBien(Long id) { bd.lista('SELECT tipo FROM tb_bien WHERE id_solicitud = :id', [id: id])*.tipo as List<String> }

    Integer tiempoTrabajo(Long id) {
        bd.valor('SELECT NVL(MAX(tiempo_trabajo_meses), 0) t FROM tb_actividad_economica WHERE id_solicitud = :id', [id: id]) as Integer
    }

    private static final String ESTADO = '''SELECT id_solicitud, id_socio, id_producto, id_etapa, id_subetapa, estado, dictamen, id_consentimiento,
                                                   monto_solicitado, plazo_meses, clave_desembolso, cuenta_desembolso, inicio_desembolso
                                              FROM tb_solicitud_credito WHERE id_solicitud = :id'''

    /** Estado sin bloqueo: para validar antes de llamar sistemas externos (se vuelve a validar con bloquear). */
    Map estado(Long id) {
        def s = bd.uno(ESTADO, [id: id])
        if (!s) throw ErrorNegocio.noEncontrado("La solicitud ${id}")
        s
    }

    /** Bloquea la fila para serializar transiciones concurrentes del mismo expediente. */
    Map bloquear(Long id) {
        def s = bd.uno(ESTADO + ' FOR UPDATE', [id: id])
        if (!s) throw ErrorNegocio.noEncontrado("La solicitud ${id}")
        s
    }

    /** Desembolsos que el core no confirmó y llevan más de `minutos` sin resolverse. */
    List<Long> desembolsosSinConfirmar(int minutos) {
        bd.lista('''SELECT id_solicitud FROM tb_solicitud_credito
                     WHERE estado = 'DESEMBOLSANDO' AND inicio_desembolso < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                     ORDER BY inicio_desembolso FETCH FIRST 50 ROWS ONLY''', [m: minutos])*.idSolicitud.collect { it as Long }
    }
}

@Repository
class CarteraRepositorio {

    final Bd bd

    CarteraRepositorio(Bd bd) { this.bd = bd }

    List<Map> cartera(Map f) {
        def where = ['1 = 1']
        def p = [:]
        if (f.idSocio) { where << 'id_socio = :idSocio'; p.idSocio = f.idSocio }
        if (f.estado) { where << 'estado = :estado'; p.estado = f.estado }
        else if (!f.incluirCancelados) where << "estado <> 'CANCELADO'"
        if (f.fase) { where << 'fase_cobranza = :fase'; p.fase = f.fase }
        if (f.categoria) { where << 'categoria_riesgo = :cat'; p.cat = f.categoria }
        if (f.enMora) where << 'dias_mora > 0'
        if (f.q) {
            where << "(${Busqueda.contiene('UPPER(socio)')} OR ${Busqueda.contiene('cedula')} OR ${Busqueda.contiene('numero_operacion')})"
            p.q = Busqueda.patron(f.q as String)
        }
        bd.lista("SELECT * FROM v_cartera WHERE ${where.join(' AND ')} ORDER BY dias_mora DESC, saldo_capital DESC FETCH FIRST 300 ROWS ONLY", p)
    }

    Map credito(Long id) {
        def c = bd.uno('SELECT * FROM v_cartera WHERE id_credito = :id', [id: id])
        if (!c) throw ErrorNegocio.noEncontrado("El crédito ${id}")
        c
    }

    List<Map> tabla(Long id) { bd.lista('SELECT * FROM v_tabla_amortizacion WHERE id_credito = :id ORDER BY numero', [id: id]) }

    List<Map> pagos(Long id) { bd.lista('SELECT * FROM tb_pago WHERE id_credito = :id ORDER BY fecha_pago DESC', [id: id]) }

    List<Map> gestiones(Long id) {
        bd.lista('''SELECT g.*, u.nombre_completo AS gestor FROM tb_gestion_cobranza g JOIN tb_usuario u ON u.id_usuario = g.id_usuario
                     WHERE g.id_credito = :id ORDER BY g.fecha DESC''', [id: id])
    }

    /**
     * Movimientos con el core que la conciliación no resolvió en `minutos`: desembolsos en
     * DESEMBOLSANDO e intentos de pago PENDIENTE, DEBITADO o REVERSO_PENDIENTE (T01, T02).
     * No van a tb_alerta_cartera porque un desembolso pendiente todavía no tiene crédito.
     */
    List<Map> operacionesSinConfirmar(int minutos) {
        bd.lista('''SELECT 'DESEMBOLSO' AS tipo, b.id_solicitud, CAST(NULL AS NUMBER) AS id_credito, b.numero, b.socio,
                           b.monto_aprobado AS monto, s.estado, s.inicio_desembolso AS desde, CAST(NULL AS VARCHAR2(300)) AS mensaje
                      FROM tb_solicitud_credito s JOIN v_bandeja_solicitudes b ON b.id_solicitud = s.id_solicitud
                     WHERE s.estado = 'DESEMBOLSANDO' AND s.inicio_desembolso < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                    UNION ALL
                    SELECT 'PAGO', NULL, i.id_credito, c.numero_operacion, c.socio, i.monto, i.estado, i.fecha_creacion, i.mensaje
                      FROM tb_pago_intento i JOIN v_cartera c ON c.id_credito = i.id_credito
                     WHERE i.estado IN ('PENDIENTE','DEBITADO','REVERSO_PENDIENTE')
                       AND i.fecha_actualizacion < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                    ORDER BY desde FETCH FIRST 50 ROWS ONLY''', [m: minutos])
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
class CatalogoRepositorio {

    final Bd bd

    CatalogoRepositorio(Bd bd) { this.bd = bd }

    List<Map> etapas() {
        def subs = bd.lista('SELECT * FROM tb_subetapa ORDER BY orden')
        bd.lista('SELECT * FROM tb_etapa ORDER BY id_etapa').collect { e -> e + [subetapas: subs.findAll { it.idEtapa == e.idEtapa }] }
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
class SocioRepositorio {

    final Bd bd

    SocioRepositorio(Bd bd) { this.bd = bd }

    Map porId(Long id) { bd.uno('SELECT * FROM tb_socio WHERE id_socio = :id', [id: id]) }

    Map porCedula(String cedula) { bd.uno('SELECT * FROM tb_socio WHERE cedula = :c', [c: cedula]) }

    Map usuario(String usuario) {
        bd.uno('SELECT * FROM tb_usuario WHERE usuario = :u AND activo = \'S\'', [u: usuario])
    }

    List<Map> personalDemo() {
        bd.lista("SELECT usuario, nombre_completo, rol, agencia FROM tb_usuario WHERE rol <> 'SOCIO' AND activo = 'S' ORDER BY id_usuario")
    }

    /** Consentimiento LOPDP vigente (no revocado y dentro de su vigencia). */
    Map consentimientoVigente(Long idSocio) {
        bd.uno('''SELECT * FROM tb_consentimiento_lopdp
                   WHERE id_socio = :id AND revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)
                   ORDER BY fecha_otorgamiento DESC FETCH FIRST 1 ROWS ONLY''', [id: idSocio])
    }

    List<Map> consentimientos(Long idSocio) {
        bd.lista('''SELECT id_consentimiento, tipo, canal, version_texto, fecha_otorgamiento, vigente_hasta, revocado, fecha_revocacion
                      FROM tb_consentimiento_lopdp WHERE id_socio = :id ORDER BY fecha_otorgamiento DESC''', [id: idSocio])
    }
}

/** Intentos de pago (tb_pago_intento): la clave de idempotencia evita debitar o registrar dos veces. */
@Repository
class PagoIntentoRepositorio {

    final Bd bd

    PagoIntentoRepositorio(Bd bd) { this.bd = bd }

    Map porClave(String clave) { bd.uno('SELECT * FROM tb_pago_intento WHERE clave = :c', [c: clave]) }

    /** Lanza DuplicateKeyException si otra petición ya registró la misma clave. */
    Long crear(Map<String, Object> fila) { bd.insertar('tb_pago_intento', fila, 'ID_INTENTO') }

    Map porId(Long id) { bd.uno('SELECT * FROM tb_pago_intento WHERE id_intento = :id', [id: id]) }

    Map bloquear(Long id) { bd.uno('SELECT * FROM tb_pago_intento WHERE id_intento = :id FOR UPDATE', [id: id]) }

    void actualizar(Long id, Map<String, Object> campos) {
        bd.ejecutar("UPDATE tb_pago_intento SET ${campos.keySet().collect { "${it} = :${it}" }.join(', ')}, fecha_actualizacion = LOCALTIMESTAMP WHERE id_intento = :idIntento",
                campos + [idIntento: id])
    }

    /** Intentos sin resolver con más de `minutos` desde su último cambio (conciliación). */
    List<Map> sinResolver(int minutos) {
        bd.lista('''SELECT * FROM tb_pago_intento
                     WHERE estado IN ('PENDIENTE','DEBITADO','REVERSO_PENDIENTE')
                       AND fecha_actualizacion < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE')
                     ORDER BY fecha_actualizacion FETCH FIRST 50 ROWS ONLY''', [m: minutos])
    }
}
