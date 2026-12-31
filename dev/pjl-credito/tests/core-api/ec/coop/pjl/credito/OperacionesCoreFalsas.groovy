package ec.coop.pjl.credito

import ec.coop.pjl.credito.control.OperacionCoreServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus

import java.time.LocalDateTime

/** INT_OPERACION_CORE en memoria: aplica las mismas condiciones que las sentencias de OperacionCoreServicio. */
class OperacionesCoreFalsas {

    /** Delega en otra base y guarda el detalle de lo auditado. */
    static class BdConAuditoria extends Bd {
        final Bd bd
        final List<String> detalles = []

        BdConAuditoria(Bd bd) { super(null); this.bd = bd }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) { bd.lista(sql, p) }

        @Override
        int ejecutar(String sql, Map p = [:]) { bd.ejecutar(sql, p) }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_auditoria') detalles << (fila.detalle as String)
            bd.insertar(tabla, fila, columnaId)
        }
    }

    static final List<String> ABIERTAS = ['ABIERTA', 'POR_CONFIRMAR']
    List<Map> filas = []

    static boolean es(String sql) { sql.contains('int_operacion_core') }

    Map unica() {
        assert filas.size() == 1
        filas[0]
    }

    synchronized List<Map> lista(String sql, Map p) {
        List<Map> r = sql.contains('clave_idempotencia = :v') ? filas.findAll { it.claveIdempotencia == p.v } :
                sql.contains('id_credito = :v') ? filas.findAll { it.idCredito == p.v && it.tipo == 'DEBITO' && it.estado in ABIERTAS } :
                filas.findAll { it.estado in ABIERTAS && it.creada < LocalDateTime.now().minusMinutes(p.m as long) }
        r.collect { it + [vencida: p.s && it.actualizada < LocalDateTime.now().minusSeconds(p.s as long) ? 1 : 0] }
    }

    synchronized void insertar(Map f) {
        assert !filas.any { it.claveIdempotencia == f.clave_idempotencia }: 'uk_int_operacion_clave'
        assert (f.monto as BigDecimal) > 0.0G: 'ck_int_operacion_monto'
        filas << [idOperacion: filas.size() + 1L, claveIdempotencia: f.clave_idempotencia, tipo: f.tipo, idSolicitud: f.id_solicitud,
                  idCredito: f.id_credito, cuenta: f.cuenta, monto: f.monto, intentos: f.intentos, estado: 'ABIERTA', comprobante: null,
                  ultimoError: null, tasaDesgravamen: f.tasa_desgravamen, creada: f.creada, actualizada: LocalDateTime.now()]
    }

    synchronized int ejecutar(String sql, Map p) {
        Map f = filas.find { it.claveIdempotencia == p.clave }
        if (!f) return 0
        Map cambio
        if (sql.contains('cuenta = :cuenta')) {
            if (f.estado != 'RECHAZADA' || f.intentos != p.anterior) return 0
            cambio = [estado: 'ABIERTA', intentos: p.n, cuenta: p.cuenta, monto: p.monto, comprobante: null, ultimoError: null, tasaDesgravamen: p.tasa, creada: p.ahora]
        } else if (sql.contains('estado = :leido')) {
            if (f.estado != p.leido || f.intentos != p.anterior) return 0
            cambio = [estado: 'ABIERTA', intentos: p.n]
        } else if (sql.contains('estado = :e')) {
            if (f.estado != 'ABIERTA' || f.intentos != p.n) return 0
            cambio = [estado: p.e, ultimoError: p.m, comprobante: p.c ?: f.comprobante]
        } else {
            if (f.intentos != p.n) return 0
            cambio = [comprobante: p.c]
        }
        filas = filas.collect { it.is(f) ? it + cambio + [actualizada: LocalDateTime.now()] : it }
        1
    }

    /** Transacciones de mentira: guardan una foto al empezar y la reponen si terminan en error. */
    static class Transacciones implements PlatformTransactionManager {
        final Closure foto
        final Closure reponer
        final ThreadLocal<Object> actual = new ThreadLocal<>()
        /** Lanza una vez al confirmar: la base se cayó justo entonces. */
        volatile boolean fallaAlConfirmar

        Transacciones(Closure foto, Closure reponer) { this.foto = foto; this.reponer = reponer }

        boolean abierta() { actual.get() != null }

        @Override
        TransactionStatus getTransaction(TransactionDefinition d) { actual.set([foto.call()]); new SimpleTransactionStatus() }

        @Override
        void commit(TransactionStatus s) {
            if (fallaAlConfirmar) {
                fallaAlConfirmar = false
                rollback(s)
                throw new IllegalStateException('Se perdió la conexión con Oracle')
            }
            actual.remove()
        }

        @Override
        void rollback(TransactionStatus s) { reponer.call((actual.get() as List)[0]); actual.remove() }
    }

    static OperacionCoreServicio servicio(Bd bd, PlatformTransactionManager tm) {
        new OperacionCoreServicio(bd, tm, new PoliticaIntegracion(1000, 1000, 0, 10))
    }
}
