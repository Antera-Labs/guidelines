package ec.coop.pjl.credito.entidad

import ec.coop.pjl.credito.comun.Filas
import ec.coop.pjl.credito.comun.UsuarioActual
import groovy.transform.CompileStatic
import org.slf4j.MDC
import org.springframework.jdbc.core.CallableStatementCallback
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

import java.sql.CallableStatement
import java.sql.Timestamp
import java.sql.Types
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.regex.Pattern

/** Acceso mínimo a Oracle: lecturas como mapas, inserciones con clave generada y llamadas PL/SQL. */
@Component
@CompileStatic
class Bd {

    /** Tablas cuyos cambios audita un disparador: la base necesita saber quién los pidió. */
    private static final Pattern CON_DISPARADOR = ~/(?i)\b(?:UPDATE|INTO)\s+(?:par_valor|lop_pedido)\b/

    final NamedParameterJdbcTemplate jdbc

    Bd(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc }

    List<Map<String, Object>> lista(String sql, Map params = [:]) {
        jdbc.query(sql, fuente(params), Filas.MAPA)
    }

    Map<String, Object> uno(String sql, Map params = [:]) {
        def l = lista(sql, params)
        l ? l[0] : null
    }

    Object valor(String sql, Map params = [:]) {
        def fila = uno(sql, params)
        fila ? fila.values().first() : null
    }

    int ejecutar(String sql, Map params = [:]) {
        boolean marcado = marcarOrigen(sql)
        try {
            jdbc.update(sql, fuente(params))
        } finally {
            if (marcado) limpiarOrigen()
        }
    }

    /** INSERT genérico a partir de un mapa columna → valor; devuelve la identidad generada. */
    Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
        def cols = fila.keySet().toList()
        String sql = "INSERT INTO ${tabla} (${cols.join(', ')}) VALUES (${cols.collect { ':' + it }.join(', ')})"
        boolean marcado = marcarOrigen(sql)
        try {
            if (!columnaId) {
                jdbc.update(sql, fuente(fila))
                return null
            }
            def kh = new GeneratedKeyHolder()
            jdbc.update(sql, fuente(fila), kh, [columnaId] as String[])
            (kh.keyList ? (kh.keyList[0].values().first() as Number) : kh.key)?.longValue()
        } finally {
            if (marcado) limpiarOrigen()
        }
    }

    /** Ejecuta un procedimiento: {call nombre(?, ?, …)}; los parámetros OUT se indican con Types. */
    Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas = []) {
        int total = entrada.size() + salidas.size()
        ejecutarLlamada("{call ${procedimiento}(${(['?'] * total).join(', ')})}", entrada, salidas)
    }

    /**
     * Llamada con notación nombrada: {@code BEGIN pkg.proc(a => ?, b => ?, salida => ?); END;}. Los nombres de entrada
     * van en orden y luego los de salida, como en {@link #llamar}.
     */
    Map<Integer, Object> llamarNombrado(String procedimiento, Map<String, Object> entrada, Map<String, Integer> salidas = [:]) {
        List<String> nombres = (entrada.keySet() + salidas.keySet()).collect { String n -> "${n} => ?".toString() }
        ejecutarLlamada("BEGIN ${procedimiento}(${nombres.join(', ')}); END;", entrada.values().toList(), salidas.values().toList())
    }

    private Map<Integer, Object> ejecutarLlamada(String call, List entrada, List<Integer> salidas) {
        jdbc.jdbcTemplate.execute(call, { CallableStatement cs ->
            entrada.eachWithIndex { v, i ->
                if (v == null) cs.setNull(i + 1, Types.VARCHAR) else cs.setObject(i + 1, convertir(v))
            }
            salidas.eachWithIndex { t, i -> cs.registerOutParameter(entrada.size() + i + 1, t) }
            cs.execute()
            salidas.withIndex().collectEntries { t, i -> [(i), cs.getObject(entrada.size() + i + 1)] }
        } as CallableStatementCallback<Map<Integer, Object>>)
    }

    void avanzarEtapa(Long idSolicitud, String subetapa, String evento, String detalle, String actor, boolean visibleSocio = true) {
        llamar('pkg_credito.avanzar_etapa', [idSolicitud, subetapa, evento, detalle?.take(600), actor?.take(80), visibleSocio ? 'S' : 'N'])
    }

    void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) {
        insertar('tb_auditoria', [usuario: usuario?.take(40), accion: accion, entidad: entidad, id_entidad: id?.toString(),
                                   detalle: detalle?.take(1000), ip_origen: ip?.take(45), id_correlacion: correlacion()])
    }

    /** Identificador de la petición en curso, el mismo de los logs; fuera de una petición, el de la traza. */
    private static String correlacion() { (MDC.get('correlacion') ?: MDC.get('traceId'))?.take(64) ?: null }

    /**
     * Deja en la sesión de Oracle la IP de la persona y su petición mientras corre una sentencia que audita un disparador, y las
     * borra al terminar. Solo dentro de una transacción: sin ella, cada sentencia puede usar otra conexión del pool.
     */
    private boolean marcarOrigen(String sql) {
        if (!CON_DISPARADOR.matcher(sql).find() || !TransactionSynchronizationManager.actualTransactionActive) return false
        llamar('pkg_credito.marcar_origen', [UsuarioActual.ip()?.take(45), correlacion()])
        true
    }

    private void limpiarOrigen() {
        llamar('pkg_credito.marcar_origen', [null, null])
    }

    private static MapSqlParameterSource fuente(Map params) {
        def s = new MapSqlParameterSource()
        params.each { k, v -> s.addValue(k as String, convertir(v)) }
        s
    }

    private static Object convertir(Object v) {
        if (v instanceof Boolean) return v ? 'S' : 'N'
        if (v instanceof LocalDateTime) return Timestamp.valueOf((LocalDateTime) v)
        if (v instanceof LocalDate) return java.sql.Date.valueOf((LocalDate) v)
        if (v instanceof GString) return v.toString()
        v
    }

    static final int NUMERO = Types.NUMERIC
}
