package com.plataforma.credito

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.Filas
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.PagoIntentoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.entidad.Transaccion
import com.plataforma.credito.integracion.CoreBancarioCliente
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.DuplicateKeyException
import org.springframework.transaction.support.TransactionSynchronizationManager

import java.time.LocalDateTime

/** Dobles de prueba en memoria para los servicios que mueven dinero (sin Oracle ni HTTP). */

/** Marca la transacción como activa mientras corre el bloque, igual que TransactionTemplate. */
class TxFalsa extends Transaccion {
    int abiertas = 0

    TxFalsa() { super(null) }

    @Override
    def <T> T en(Closure<T> bloque) {
        abiertas++
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            bloque.call()
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false)
        }
    }
}

/** Core idempotente por referencia, con fallas inyectables. Registra si se le llamó con una transacción abierta. */
class CoreFalso extends CoreBancarioCliente {
    Map<String, Map> operaciones = [:]
    List<String> llamadasEnTransaccion = []
    int acreditacionesAplicadas = 0
    int debitosAplicados = 0
    /** Aplica la operación y luego simula que la respuesta no llegó (timeout de lectura). */
    int timeoutsTrasAplicar = 0
    /** Simula que la petición no llegó al core (nada se aplica). */
    int timeoutsSinAplicar = 0
    boolean fallarReversos = false

    CoreFalso() { super('http://core.invalid', 3000, 8000) }

    private void vigilar(String que) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) llamadasEnTransaccion << que
    }

    @Override
    Map socio(String cedula) {
        vigilar('socio')
        [cedula: cedula, cuentas: [[tipo: 'AHORRO_VISTA', numero: '4100000001', saldo: 1000.0G]]]
    }

    @Override
    Map acreditar(String cuenta, BigDecimal monto, String referencia) {
        vigilar('acreditar')
        if (fallarReversos && referencia.startsWith('REV-')) throw new ErrorIntegracion('el core bancario', 'Sin respuesta')
        operar('ACREDITACION', cuenta, monto, referencia)
    }

    @Override
    Map debitar(String cuenta, BigDecimal monto, String referencia) {
        vigilar('debitar')
        operar('DEBITO', cuenta, monto, referencia)
    }

    @Override
    Map operacion(String referencia) {
        vigilar('operacion')
        operaciones[referencia]
    }

    private Map operar(String tipo, String cuenta, BigDecimal monto, String referencia) {
        if (timeoutsSinAplicar > 0) { timeoutsSinAplicar--; throw new ErrorIntegracion('el core bancario', 'Sin respuesta') }
        Map op = operaciones[referencia]
        if (!op) {
            op = [tipo: tipo, cuenta: cuenta, monto: monto, referencia: referencia, comprobante: "CB-${operaciones.size() + 1}".toString()]
            operaciones[referencia] = op
            if (tipo == 'ACREDITACION') acreditacionesAplicadas++ else debitosAplicados++
        }
        if (timeoutsTrasAplicar > 0) { timeoutsTrasAplicar--; throw new ErrorIntegracion('el core bancario', 'Sin respuesta: Read timed out') }
        op
    }
}

/** Bd falso: atiende las escrituras de desembolso y pago sobre los estados de los repositorios falsos. */
class BdFalsa extends Bd {
    SolicitudesFalsas solicitudes
    int creditosCreados = 0
    int pagosRegistrados = 0
    int escrituras = 0
    boolean fallarRegistroPago = false

    BdFalsa() { super(null) }

    @Override
    int ejecutar(String sql, Map params) {
        escrituras++
        Map f = solicitudes?.fila
        if (sql.contains("estado = 'DESEMBOLSANDO'")) {
            f.estado = 'DESEMBOLSANDO'; f.claveDesembolso = params.k; f.cuentaDesembolso = params.c; f.inicioDesembolso = LocalDateTime.now()
        } else if (sql.contains("SET estado = 'APROBADA', clave_desembolso = NULL")) {
            f.estado = 'APROBADA'; f.claveDesembolso = null; f.cuentaDesembolso = null; f.inicioDesembolso = null
        } else if (sql.contains('SET inicio_desembolso = LOCALTIMESTAMP')) {
            f.inicioDesembolso = LocalDateTime.now().plusNanos(1000)
        }
        1
    }

    @Override
    Long insertar(String tabla, Map<String, Object> fila, String columnaId) {
        escrituras++
        null
    }

    @Override
    Map<Integer, Object> llamar(String procedimiento, List entrada, List<Integer> salidas) {
        escrituras++
        switch (procedimiento) {
            case 'pkg_credito.desembolsar':
                solicitudes.fila.estado = 'DESEMBOLSADA'
                return [0: 500L + ++creditosCreados]
            case 'pkg_credito.registrar_pago':
                if (fallarRegistroPago) throw new DataAccessResourceFailureException('ORA-03113: fin de archivo en el canal de comunicación')
                return [0: 900L + ++pagosRegistrados]
            default:
                return [:]
        }
    }

    @Override
    void avanzarEtapa(Long idSolicitud, String subetapa, String evento, String detalle, String actor, boolean visibleSocio) { escrituras++ }

    List<String> auditorias = []

    @Override
    void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { auditorias << accion }
}

class SolicitudesFalsas extends SolicitudRepositorio {
    Map fila = [idSolicitud: 10L, idSocio: 7L, idProducto: 1L, idSubetapa: '5.2', estado: 'APROBADA', montoSolicitado: 5000.0G, plazoMeses: 24,
                claveDesembolso: null, cuentaDesembolso: null, inicioDesembolso: null]
    Map condicionFila = [montoAprobado: 5000.0G, plazoMeses: 24, aceptadaSocio: true, contratoFirmado: true, pagareFirmado: true,
                         garantiasConstituidas: true]

    SolicitudesFalsas() { super(null) }

    @Override Map estado(Long id) { new LinkedHashMap(fila) }

    @Override Map bloquear(Long id) { new LinkedHashMap(fila) }

    @Override Map cabecera(Long id) { new LinkedHashMap(fila) }

    @Override Map condicion(Long id) { new LinkedHashMap(condicionFila) }

    Map kycFila = null

    @Override Map kyc(Long id) { kycFila }

    @Override Map expediente(Long id) { [idSolicitud: id, estado: fila.estado] }

    @Override Map detalle(Long id) { [externos: [[fuente: 'BURO_CREDITO', scoreBuro: 780]], documentos: []] }

    @Override List<Long> desembolsosSinConfirmar(int minutos) { fila.estado == 'DESEMBOLSANDO' ? [fila.idSolicitud as Long] : [] }
}

class SociosFalsos extends SocioRepositorio {
    SociosFalsos() { super(null) }

    @Override Map porId(Long id) { [idSocio: id, cedula: '1710034065'] }
}

class CatalogoFalso extends CatalogoRepositorio {
    CatalogoFalso() { super(null) }

    @Override Map producto(Long id) { [idProducto: id, montoMinimo: 500.0G, montoMaximo: 20000.0G, plazoMaximoMeses: 60, tasaReferencial: 16.5G] }
}

class CarteraFalsa extends CarteraRepositorio {
    CarteraFalsa() { super(null) }

    @Override Map credito(Long id) { [idCredito: id, idSocio: 7L, estado: 'VIGENTE'] }

    @Override Number totalAdeudado(Long id) { 1000.0G }
}

/** tb_pago_intento en memoria, con la restricción UNIQUE de la clave. */
class IntentosFalsos extends PagoIntentoRepositorio {
    Map<Long, Map> filas = [:]

    IntentosFalsos() { super(null) }

    @Override Map porClave(String clave) { copia(filas.values().find { it.clave == clave }) }

    @Override Map porId(Long id) { copia(filas[id]) }

    @Override Map bloquear(Long id) { copia(filas[id]) }

    @Override
    Long crear(Map<String, Object> fila) {
        if (filas.values().any { it.clave == fila.clave }) throw new DuplicateKeyException('uk_pago_intento_clave')
        Long id = filas.size() + 1L
        filas[id] = [idIntento: id, estado: 'PENDIENTE', intentosReverso: 0] + camel(fila)
        id
    }

    @Override void actualizar(Long id, Map<String, Object> campos) { filas[id].putAll(camel(campos)) }

    @Override List<Map> sinResolver(int minutos) { filas.values().findAll { it.estado in ['PENDIENTE', 'DEBITADO', 'REVERSO_PENDIENTE'] }.collect { copia(it) } }

    private static Map camel(Map m) { m.collectEntries { k, v -> [(Filas.camel(k as String)): v] } }

    private static Map copia(Map m) { m == null ? null : new LinkedHashMap(m) }
}
