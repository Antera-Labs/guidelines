package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Parámetros institucionales versionados (PAR_DEFINICION / PAR_VALOR; 10 §A).
 *
 * - Ningún valor institucional vive en el código: la cooperativa los propone y aprueba con doble control.
 * - Cada valor tiene versión, vigencia, origen (OFICIAL con documento de respaldo, o SINTETICO_UAT) y queda
 *   auditado por TRG_PAR_VALOR, que además valida el rango técnico e impide reescribir un valor registrado.
 * - Producción solo usa valores OFICIALES; fuera de producción el OFICIAL prevalece y, si no existe, se admite
 *   un SINTETICO_UAT (para pruebas, rotulado como tal en el expediente).
 * - {@link #faltantesOficiales}: lo que falta para que una decisión financiera sea automática en producción.
 */
@Service
class ParametroServicio {

    static final String ANTIGUEDAD = 'ANTIGUEDAD_MINIMA_MESES'
    static final String DESGRAVAMEN = 'TASA_DESGRAVAMEN'
    static final String CAPITAL_ECONOMICO = 'RAROC_CAPITAL_ECONOMICO'
    static final String COSTO_CAPITAL = 'RAROC_COSTO_CAPITAL'
    static final String VIGENCIA_CONSULTAS = 'VIGENCIA_CONSULTAS_DIAS'
    static final String INGRESO_MAXIMO = 'INGRESO_MAXIMO_MENSUAL'
    static final List<String> ORIGENES = ['OFICIAL', 'SINTETICO_UAT']

    final Bd bd
    final Entorno entorno

    ParametroServicio(Bd bd, Entorno entorno) {
        this.bd = bd; this.entorno = entorno
    }

    /** Valor vigente hoy (OFICIAL; en UAT también SINTETICO_UAT) o null. */
    BigDecimal valor(String codigo, Long idProducto) {
        bd.valor('SELECT pkg_credito.parametro(:c, :p, TRUNC(SYSDATE), :s) FROM dual',
                [c: codigo, p: idProducto, s: entorno.admiteSintetico()]) as BigDecimal
    }

    /** Origen del valor vigente («OFICIAL v3», «SINTETICO_UAT v1») o null. */
    String origen(String codigo, Long idProducto) {
        bd.valor('SELECT pkg_credito.parametro_origen(:c, :p, TRUNC(SYSDATE), :s) FROM dual',
                [c: codigo, p: idProducto, s: entorno.admiteSintetico()]) as String
    }

    /** Parámetros que el motor usa para un producto, con su origen; los ausentes quedan en null. */
    Map<String, Object> paraEvaluacion(Long idProducto, boolean nanocredito) {
        Map<String, Object> r = [:]
        List<String> codigos = [CAPITAL_ECONOMICO, COSTO_CAPITAL] + (nanocredito ? [ANTIGUEDAD] : [])
        codigos.each { String c ->
            r[c] = valor(c, c == ANTIGUEDAD ? idProducto : null)
            r[c + '_ORIGEN'] = origen(c, c == ANTIGUEDAD ? idProducto : null)
        }
        r
    }

    /** Parámetros obligatorios sin valor OFICIAL vigente para el producto (los sintéticos no cuentan). */
    List<String> faltantesOficiales(Long idProducto, boolean nanocredito, boolean incluirDesgravamen) {
        List<String> codigos = [CAPITAL_ECONOMICO, COSTO_CAPITAL] + (nanocredito ? [ANTIGUEDAD] : []) +
                (incluirDesgravamen ? [DESGRAVAMEN] : [])
        codigos.findAll { String c ->
            Long p = c in [ANTIGUEDAD, DESGRAVAMEN] ? idProducto : null
            bd.valor("SELECT pkg_credito.parametro(:c, :p, TRUNC(SYSDATE), 'N') FROM dual", [c: c, p: p]) == null
        }
    }

    /**
     * CU-4.3: seguro de desgravamen de la oferta, con la misma tasa que aplica PKG_CREDITO.DESEMBOLSAR. Mientras la
     * cooperativa no la defina (A-02), tasa y valor quedan en null. Tras el desembolso, valor es lo que se debitó.
     */
    Map<String, Object> seguroDesgravamen(Long idSolicitud) {
        Map o = bd.uno('''SELECT cc.monto_aprobado, s.id_producto, p.tasa_desgravamen AS tasa_producto, c.valor_desgravamen AS debitado
                            FROM tb_condicion_credito cc
                            JOIN tb_solicitud_credito s ON s.id_solicitud = cc.id_solicitud
                            JOIN tb_producto_credito p ON p.id_producto = s.id_producto
                            LEFT JOIN tb_credito c ON c.id_solicitud = cc.id_solicitud
                           WHERE cc.id_solicitud = :id''', [id: idSolicitud])
        if (!o) return null
        if (o.debitado != null) return [tasa: null, valor: o.debitado, origen: null, debitado: true]
        Long idProducto = o.idProducto as Long
        BigDecimal tasa = valor(DESGRAVAMEN, idProducto)
        String fuente = origen(DESGRAVAMEN, idProducto)
        if (tasa == null && o.tasaProducto != null) {
            tasa = o.tasaProducto as BigDecimal
            fuente = 'tasa del producto'
        }
        [tasa  : tasa, valor: tasa == null ? null : ((o.montoAprobado as BigDecimal) * tasa).setScale(2, RoundingMode.HALF_UP),
         origen: tasa == null ? null : fuente, debitado: false]
    }

    /** GET /parametros: definiciones, valor vigente, origen e historial de versiones. */
    Map listar() {
        List<Map> defs = bd.lista('SELECT * FROM par_definicion ORDER BY codigo')
        List<Map> versiones = bd.lista('''SELECT v.*, p.nombre AS producto FROM par_valor v
                                            LEFT JOIN tb_producto_credito p ON p.id_producto = v.id_producto
                                           ORDER BY v.codigo, v.id_producto NULLS FIRST, v.version DESC''')
        [entorno    : entorno.nombre, produccion: entorno.produccion,
         definiciones: defs.collect { Map d ->
             List<Map> propias = versiones.findAll { it.codigo == d.codigo }
             d + [versiones: propias,
                  oficialVigente: propias.any { it.estado == 'VIGENTE' && it.origen == 'OFICIAL' }]
         }]
    }

    /** POST /parametros/{codigo}/versiones: registra una propuesta (estado PROPUESTO, sin efecto hasta aprobarse). */
    @Transactional
    Map proponer(String codigo, Map d) {
        Map defn = bd.uno('SELECT * FROM par_definicion WHERE codigo = :c', [c: codigo])
        if (!defn) throw ErrorNegocio.noEncontrado("El parámetro ${codigo}")
        String origen = d.origen as String
        if (!(origen in ORIGENES)) throw ErrorNegocio.regla("Origen inválido: use ${ORIGENES.join(' o ')}.")
        if (origen == 'SINTETICO_UAT' && entorno.produccion) {
            throw ErrorNegocio.regla('En producción no se registran valores sintéticos: solo valores OFICIALES de la cooperativa.')
        }
        String respaldo = (d.documentoRespaldo as String)?.trim()
        if (origen == 'OFICIAL' && !respaldo) {
            throw ErrorNegocio.regla('Un valor OFICIAL exige el documento de respaldo (resolución, acta o póliza).')
        }
        BigDecimal valor = Montos.leer(d.valor, 'valor', Montos.DECIMALES_PARAMETRO, true)
        if (valor == null) throw ErrorNegocio.regla('El valor debe ser numérico.')
        if (valor < (defn.minimo as BigDecimal) || valor > (defn.maximo as BigDecimal)) {
            throw ErrorNegocio.regla("El valor ${valor.toPlainString()} está fuera del rango válido [${defn.minimo}, ${defn.maximo}] ${defn.unidad}.")
        }
        Long idProducto = Montos.identificador(d.idProducto, 'producto')
        if (defn.ambito == 'PRODUCTO' && idProducto == null) throw ErrorNegocio.regla("${codigo} se define por producto: indique idProducto.")
        if (defn.ambito == 'GLOBAL' && idProducto != null) throw ErrorNegocio.regla("${codigo} es global: no lleva idProducto.")
        if (idProducto != null && !bd.valor('SELECT COUNT(*) FROM tb_producto_credito WHERE id_producto = :p', [p: idProducto])) {
            throw ErrorNegocio.noEncontrado("El producto ${idProducto}")
        }
        LocalDate desde = fecha(d.vigenteDesde, 'vigenteDesde') ?: LocalDate.now()
        if (desde.isBefore(LocalDate.now())) throw ErrorNegocio.regla('La vigencia no puede ser retroactiva: las decisiones pasadas no cambian.')
        LocalDate hasta = fecha(d.vigenteHasta, 'vigenteHasta')
        if (hasta != null && hasta.isBefore(desde)) throw ErrorNegocio.regla('La vigencia termina antes de empezar.')
        int version = ((bd.valor('''SELECT NVL(MAX(version), 0) FROM par_valor
                                     WHERE codigo = :c AND NVL(id_producto, -1) = NVL(:p, -1)''', [c: codigo, p: idProducto]) ?: 0) as int) + 1
        Long id = bd.insertar('par_valor', [codigo: codigo, id_producto: idProducto, version: version, valor: valor, origen: origen,
                                            documento_respaldo: respaldo?.take(200), vigente_desde: desde, vigente_hasta: hasta,
                                            propuesto_por: UsuarioActual.usuario(), motivo: (d.motivo as String)?.take(400)], 'id_valor')
        bd.uno('SELECT * FROM par_valor WHERE id_valor = :id', [id: id])
    }

    private static LocalDate fecha(Object valor, String campo) {
        if (!valor?.toString()?.trim()) return null
        try {
            LocalDate.parse(valor.toString().trim())
        } catch (DateTimeParseException ignored) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, 'DATO_NO_VALIDO', "La fecha «${campo}» no es válida (formato AAAA-MM-DD).".toString())
        }
    }

    private static boolean retiroPendiente(Map v) { v.estado == 'VIGENTE' && v.retiroPropuestoPor && !v.retiroResueltoPor }

    private static String decisionDe(Map d) {
        String decision = d?.decision as String
        if (!(decision in ['APROBAR', 'RECHAZAR'])) throw ErrorNegocio.regla('La decisión es APROBAR o RECHAZAR.')
        decision
    }

    /**
     * PUT /parametros/versiones/{id}/aprobacion: APROBAR o RECHAZAR un alta o un retiro propuestos; quien aprueba no puede ser
     * quien propuso. Un alta rige desde la fecha propuesta o, si ya pasó, desde hoy: las decisiones pasadas no cambian.
     */
    @Transactional
    Map resolver(Long id, Map d) {
        Map v = bd.uno('SELECT * FROM par_valor WHERE id_valor = :id FOR UPDATE', [id: id])
        if (!v) throw ErrorNegocio.noEncontrado("La versión ${id}")
        if (retiroPendiente(v)) return resolverRetiro(id, v, d)
        if (v.estado != 'PROPUESTO') throw ErrorNegocio.conflicto("La versión ya está ${v.estado}.")
        String usuario = UsuarioActual.usuario()
        if (usuario == v.propuestoPor) throw ErrorNegocio.prohibido('Doble control: quien propone un parámetro no puede aprobarlo.')
        String decision = decisionDe(d)
        if (decision == 'APROBAR' && v.origen == 'SINTETICO_UAT' && entorno.produccion) {
            throw ErrorNegocio.regla('En producción no se aprueban valores sintéticos.')
        }
        LocalDate desde = SolicitudServicio.fechaLocal(v.vigenteDesde)
        if (decision == 'APROBAR') {
            LocalDate hoy = LocalDate.now(), hasta = SolicitudServicio.fechaLocal(v.vigenteHasta)
            if (desde.isBefore(hoy)) desde = hoy
            if (hasta != null && hasta.isBefore(desde)) {
                throw ErrorNegocio.conflicto('La vigencia propuesta ya terminó: recházala y registra una versión nueva.')
            }
            // La versión nueva reemplaza a la vigente del mismo origen: la anterior cierra el día previo
            bd.ejecutar('''UPDATE par_valor SET vigente_hasta = :desde - 1, motivo = SUBSTR(motivo || ' · Reemplazada por v' || :ver, 1, 400)
                            WHERE codigo = :c AND NVL(id_producto, -1) = NVL(:p, -1) AND origen = :o AND estado = 'VIGENTE'
                              AND vigente_desde < :desde AND (vigente_hasta IS NULL OR vigente_hasta >= :desde)''',
                    [desde: desde, ver: v.version, c: v.codigo, p: v.idProducto, o: v.origen])
            bd.ejecutar('''UPDATE par_valor SET estado = 'RETIRADO', aprobado_por = NVL(aprobado_por, :u),
                                   motivo = SUBSTR(motivo || ' · Reemplazada por v' || :ver, 1, 400)
                            WHERE codigo = :c AND NVL(id_producto, -1) = NVL(:p, -1) AND origen = :o AND estado = 'VIGENTE'
                              AND vigente_desde >= :desde AND id_valor <> :id''',
                    [u: usuario, ver: v.version, c: v.codigo, p: v.idProducto, o: v.origen, desde: desde, id: id])
        }
        bd.ejecutar('''UPDATE par_valor SET estado = :e, aprobado_por = :u, fecha_aprobacion = LOCALTIMESTAMP, vigente_desde = :desde,
                              motivo = SUBSTR(NVL2(:m, NVL(motivo, '') || ' · ' || :m, motivo), 1, 400)
                        WHERE id_valor = :id''',
                [e: decision == 'APROBAR' ? 'VIGENTE' : 'RECHAZADO', u: usuario, desde: desde, m: (d.motivo as String)?.take(200), id: id])
        bd.uno('SELECT * FROM par_valor WHERE id_valor = :id', [id: id])
    }

    /** El retiro rige desde que se aprueba; rechazado, la versión sigue vigente y se puede volver a proponer. */
    private Map resolverRetiro(Long id, Map v, Map d) {
        String usuario = UsuarioActual.usuario()
        if (usuario == v.retiroPropuestoPor) throw ErrorNegocio.prohibido('Doble control: quien propone un retiro no puede aprobarlo.')
        bd.ejecutar('UPDATE par_valor SET estado = :e, retiro_resuelto_por = :u WHERE id_valor = :id',
                [e: decisionDe(d) == 'APROBAR' ? 'RETIRADO' : 'VIGENTE', u: usuario, id: id])
        bd.uno('SELECT * FROM par_valor WHERE id_valor = :id', [id: id])
    }

    /**
     * PUT /parametros/versiones/{id}/retiro: propone dejar sin efecto una versión vigente. Sigue rigiendo hasta que otra
     * persona apruebe el retiro con {@link #resolver}, igual que en un alta.
     */
    @Transactional
    Map retirar(Long id, Map d) {
        Map v = bd.uno('SELECT * FROM par_valor WHERE id_valor = :id FOR UPDATE', [id: id])
        if (!v) throw ErrorNegocio.noEncontrado("La versión ${id}")
        if (v.estado != 'VIGENTE') throw ErrorNegocio.conflicto("Solo se retira una versión VIGENTE (está ${v.estado}).")
        if (retiroPendiente(v)) throw ErrorNegocio.conflicto('Ya hay un retiro propuesto para esta versión: otra persona debe resolverlo.')
        String motivo = (d?.motivo as String)?.trim()
        if (!motivo) throw ErrorNegocio.regla('Indique el motivo del retiro.')
        bd.ejecutar('''UPDATE par_valor SET retiro_propuesto_por = :u, fecha_retiro_propuesto = LOCALTIMESTAMP, motivo_retiro = :m,
                              retiro_resuelto_por = NULL
                        WHERE id_valor = :id''', [m: motivo.take(200), u: UsuarioActual.usuario(), id: id])
        bd.uno('SELECT * FROM par_valor WHERE id_valor = :id', [id: id])
    }
}
