package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.ErrorNoEnviado
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import groovy.util.logging.Slf4j
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicLong

/**
 * Operaciones de dinero pedidas al core (INT_OPERACION_CORE): acreditación del desembolso y débito del pago.
 *
 * Cada una va en tres pasos: la intención se confirma en Oracle, se llama al core sin transacción ni conexión retenida y el
 * resultado se registra en otra transacción. La clave es estable, así que un reintento nunca es una operación nueva:
 *
 *   ABIERTA → CONFIRMADA                     el core operó y el crédito o el pago quedó registrado
 *   ABIERTA → RECHAZADA → ABIERTA            no se movió dinero; se puede pedir otra vez con los datos del momento
 *   ABIERTA → POR_CONFIRMAR → ABIERTA        no se sabe si se movió; se repite con la misma clave, cuenta y monto
 *
 * «intentos» numera cada llamada: el resultado de una que quedó atrás no pisa al de la siguiente. El sistema no reintenta
 * solo: {@link #revisarAbiertas} deja a la vista lo que sigue abierto y una persona decide. Cada paso queda en tb_auditoria.
 */
@Slf4j
@Service
class OperacionCoreServicio {

    static final String ACREDITACION = 'ACREDITACION'
    static final String DEBITO = 'DEBITO'
    /** Minutos desde que se pidió para considerar que una operación quedó abierta. */
    static final int MINUTOS_ABIERTA = 5

    final Bd bd
    final TransactionTemplate tx
    /** Pasado este tiempo, una operación ABIERTA ya no tiene a nadie esperando al core (se cayó la réplica). */
    final long enCursoS
    private final Map<String, AtomicLong> abiertas = [(ACREDITACION): new AtomicLong(), (DEBITO): new AtomicLong()]
    private List<Long> avisadas = []

    OperacionCoreServicio(Bd bd, PlatformTransactionManager tm, PoliticaIntegracion politica) {
        this.bd = bd
        this.tx = new TransactionTemplate(tm)
        this.enCursoS = 60L + (politica.tiempoConexionMs + politica.tiempoLecturaMs).intdiv(1000)
    }

    /** Operaciones sin resultado confirmado, por tipo (regla PjlOperacionesCorePorConfirmar). */
    @Autowired(required = false)
    void setRegistro(MeterRegistry registro) {
        abiertas.each { String tipo, AtomicLong n ->
            Gauge.builder('pjl_operaciones_core_abiertas', n, { AtomicLong v -> v.doubleValue() })
                    .description('Acreditaciones y débitos pedidos al core sin resultado confirmado').tag('tipo', tipo).register(registro)
        }
    }

    public <T> T enTransaccion(Closure<T> tarea) { (T) tx.execute { tarea.call() } }

    /** Hora de Oracle: con ella se comparan «creada» y «actualizada». */
    LocalDateTime ahora() { bd.valor('SELECT LOCALTIMESTAMP AS ahora FROM dual') as LocalDateTime }

    // ================================================================ paso 1: dentro de la transacción de quien llama
    Map porClave(String clave) { leer('clave_idempotencia = :v', clave) }

    /** Débito pedido al core y aún sin registrar en este crédito; a lo sumo hay uno. */
    Map debitoAbierto(Long idCredito) {
        leer("id_credito = :v AND tipo = 'DEBITO' AND estado IN ('ABIERTA','POR_CONFIRMAR')", idCredito)
    }

    /** Sin bloqueo: quien llama ya tiene bloqueada la solicitud o el crédito, y cada cambio comprueba que nada cambió. */
    private Map leer(String filtro, Object valor) {
        bd.uno("""SELECT o.*, CASE WHEN actualizada < LOCALTIMESTAMP - NUMTODSINTERVAL(:s, 'SECOND') THEN 1 ELSE 0 END AS vencida
                    FROM int_operacion_core o WHERE ${filtro}""".toString(), [v: valor, s: enCursoS])
    }

    /** Registra la intención, o vuelve a abrir la misma clave si el core la había rechazado: entonces no se movió dinero. */
    Map abrir(String clave, String tipo, Map referencia, String cuenta, BigDecimal monto, LocalDateTime ahora) {
        Map previa = porClave(clave)
        if (previa && previa.estado != 'RECHAZADA') throw enCurso()
        int intento = previa ? (previa.intentos as int) + 1 : 1
        if (previa) {
            int n = bd.ejecutar('''UPDATE int_operacion_core SET estado = 'ABIERTA', intentos = :n, cuenta = :cuenta, monto = :monto, comprobante = NULL,
                                  tasa_desgravamen = :tasa, ultimo_error = NULL, actor = :actor, creada = :ahora, actualizada = LOCALTIMESTAMP
                            WHERE clave_idempotencia = :clave AND intentos = :anterior AND estado = 'RECHAZADA' ''',
                    [n: intento, anterior: previa.intentos, cuenta: cuenta, monto: monto, tasa: referencia.tasa_desgravamen, actor: UsuarioActual.usuario().take(40), ahora: ahora, clave: clave])
            if (!n) throw enCurso()
        } else {
            bd.insertar('int_operacion_core', [clave_idempotencia: clave, tipo: tipo, cuenta: cuenta, monto: monto, intentos: intento,
                                               actor: UsuarioActual.usuario().take(40), creada: ahora] + referencia)
        }
        auditar(clave, 'OPERACION_CORE_PEDIDA', "${tipo} de ${monto}, intento ${intento}")
        [clave: clave, cuenta: cuenta, monto: monto, intento: intento, creada: ahora, incierta: false, comprobante: null]
    }

    /** Retoma una operación sin resultado con la misma clave, cuenta y monto. Si otra petición la está llevando, 409. */
    Map retomar(Map op) {
        if (!op) throw ErrorNegocio.conflicto('No encontramos la operación pedida al core. Comunícate con soporte: no se pedirá otra sin verificarla.')
        if (op.estado == 'ABIERTA' && !(op.vencida as int)) throw enCurso()
        if (!(op.estado in ['ABIERTA', 'POR_CONFIRMAR'])) throw ErrorNegocio.conflicto('La operación ya no está pendiente. Actualiza la página.')
        String clave = op.claveIdempotencia
        int intento = (op.intentos as int) + 1
        int n = bd.ejecutar('''UPDATE int_operacion_core SET estado = 'ABIERTA', intentos = :n, actualizada = LOCALTIMESTAMP
                                WHERE clave_idempotencia = :clave AND intentos = :anterior AND estado = :leido''',
                [n: intento, clave: clave, anterior: op.intentos, leido: op.estado])
        if (!n) throw enCurso()
        auditar(clave, 'OPERACION_CORE_REINTENTO', "${op.tipo} de ${op.monto}, intento ${intento}")
        [clave: clave, cuenta: op.cuenta, monto: op.monto as BigDecimal, intento: intento, creada: op.creada, incierta: true,
         comprobante: op.comprobante]
    }

    private static ErrorNegocio enCurso() {
        ErrorNegocio.conflicto('Esta operación ya está en curso con el core. Espera un minuto y revisa su estado antes de repetirla.')
    }

    /**
     * El dinero ya se movió y el paso 3 falló. Siempre 409: un 422 o un 404 le diría a quien llama que no se movió. Si otra
     * petición se adelantó, se conserva su 409.
     */
    ErrorNegocio pendienteDeRegistro(Map intento, String mensaje, Exception causa) {
        porConfirmar(intento, "El core operó; falta registrarlo: ${causa.message}")
        if (causa instanceof ErrorNegocio && ((ErrorNegocio) causa).estado == HttpStatus.CONFLICT) return (ErrorNegocio) causa
        log.error('El core operó, pero no se registró la operación {}', intento.clave, causa)
        new ErrorNegocio(HttpStatus.CONFLICT, 'PENDIENTE_REGISTRO', mensaje)
    }

    // ================================================================ paso 2: sin transacción
    /**
     * Llama al core y devuelve el comprobante; si un intento anterior ya lo obtuvo, no vuelve a llamar.
     * Rechazo del core o petición que no salió: RECHAZADA y se ejecuta alRechazar en la misma transacción. Pero si un intento
     * anterior quedó sin respuesta, un rechazo no demuestra que aquel no moviera dinero: sigue POR_CONFIRMAR.
     */
    String pedir(Map intento, Closure<Map> llamada, Closure alRechazar = {}) {
        if (intento.comprobante) return intento.comprobante
        Map r
        try {
            r = llamada.call()
        } catch (ErrorNegocio | ErrorNoEnviado e) {
            if (!intento.incierta) {
                rechazar(intento, e.message, alRechazar)
                throw e
            }
            porConfirmar(intento, e.message)
            if (e instanceof ErrorNoEnviado) throw e
            throw ErrorNegocio.conflicto('El core rechazó el reintento, pero un intento anterior quedó sin respuesta. ' +
                    'Hay que verificar en el core si el dinero se movió.')
        } catch (Exception e) {
            porConfirmar(intento, e.message)
            throw e
        }
        String recibido = r.comprobante
        String comprobante = recibido.take(60)
        // Se guarda antes de registrar: si el registro falla, el reintento lo termina sin volver al core
        sinInterrumpir(intento) {
            bd.ejecutar('''UPDATE int_operacion_core SET comprobante = :c, actualizada = LOCALTIMESTAMP
                            WHERE clave_idempotencia = :clave AND intentos = :n''', [c: comprobante, clave: intento.clave, n: intento.intento])
            // No se rechaza: el dinero ya se movió. Va sin enmascarar porque es la referencia para buscarlo en el core
            if (recibido.length() > 60) {
                bd.auditar(UsuarioActual.usuario(), 'OPERACION_CORE_COMPROBANTE', 'OPERACION_CORE', (intento.clave as String).take(40),
                        "Comprobante completo (${recibido.length()} caracteres): ${recibido}", UsuarioActual.ip())
            }
        }
        comprobante
    }

    private void rechazar(Map intento, String motivo, Closure alRechazar) {
        sinInterrumpir(intento) {
            if (cambiar(intento, 'RECHAZADA', motivo)) {
                auditar(intento.clave as String, 'OPERACION_CORE_RECHAZADA', motivo)
                alRechazar.call()
            }
        }
    }

    /** El resultado no se conoce, o se conoce pero falta registrarlo: queda a la vista y el reintento usa la misma clave. */
    void porConfirmar(Map intento, String motivo) {
        sinInterrumpir(intento) {
            if (cambiar(intento, 'POR_CONFIRMAR', motivo)) auditar(intento.clave as String, 'OPERACION_CORE_POR_CONFIRMAR', motivo)
        }
    }

    /** Si Oracle falla aquí, la operación sigue ABIERTA y se retoma al vencer; quien llama debe ver el resultado del core. */
    private void sinInterrumpir(Map intento, Closure cambio) {
        try {
            enTransaccion(cambio)
        } catch (Exception e) {
            log.error('No se pudo guardar el resultado de la operación {} con el core', intento.clave, e)
        }
    }

    // ================================================================ paso 3: dentro de la transacción de quien llama
    void confirmar(Map intento, String comprobante) {
        if (!cambiar(intento, 'CONFIRMADA', null, comprobante)) throw enCurso()
        auditar(intento.clave as String, 'OPERACION_CORE_CONFIRMADA', "Comprobante ${comprobante}")
    }

    private boolean cambiar(Map intento, String estado, String motivo, String comprobante = null) {
        bd.ejecutar('''UPDATE int_operacion_core SET estado = :e, ultimo_error = :m, comprobante = NVL(:c, comprobante), actualizada = LOCALTIMESTAMP
                        WHERE clave_idempotencia = :clave AND intentos = :n AND estado = 'ABIERTA' ''',
                [e: estado, m: AuditoriaIntegracion.enmascarar(motivo)?.take(400), c: comprobante, clave: intento.clave, n: intento.intento]) == 1
    }

    private void auditar(String clave, String accion, String detalle) {
        bd.auditar(UsuarioActual.usuario(), accion, 'OPERACION_CORE', clave.take(40), AuditoriaIntegracion.enmascarar(detalle), UsuarioActual.ip())
    }

    // ================================================================ conciliación
    /** Operaciones sin resultado confirmado, para quien las verifica en el core. De la cuenta solo salen 4 dígitos. */
    List<Map> pendientes() {
        bd.lista("""SELECT id_operacion, tipo, id_solicitud, id_credito, cuenta, monto, estado, intentos, creada, actualizada
                      FROM int_operacion_core WHERE estado IN ('ABIERTA','POR_CONFIRMAR') ORDER BY id_operacion""")
                .collect { Map f -> f + [cuenta: (f.cuenta as String)?.takeRight(4)] }
    }

    /** Cuenta lo que sigue sin resultado (métrica) y avisa en el log cuando cambia. No cobra ni acredita: decide una persona. */
    int revisarAbiertas() {
        List<Map> filas = bd.lista("""SELECT id_operacion, tipo, estado, intentos FROM int_operacion_core
                                       WHERE estado IN ('ABIERTA','POR_CONFIRMAR')
                                         AND creada < LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE') ORDER BY id_operacion""", [m: MINUTOS_ABIERTA])
        abiertas.each { String tipo, AtomicLong n -> n.set(filas.count { it.tipo == tipo } as long) }
        List<Long> ids = filas.collect { it.idOperacion as Long }
        if (ids != avisadas) {
            if (ids) {
                log.warn('Operaciones con el core por confirmar: {} (id_operacion {}). Verifícalas en el core y reinténtalas desde la solicitud o el pago.',
                        ids.size(), ids.take(20).join(', '))
            } else {
                log.info('No quedan operaciones con el core por confirmar.')
            }
            avisadas = ids
        }
        ids.size()
    }
}
