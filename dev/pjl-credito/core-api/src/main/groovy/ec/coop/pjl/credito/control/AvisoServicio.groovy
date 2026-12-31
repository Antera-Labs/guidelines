package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Avisos al socio de cada ingreso, pago, desembolso y cambio de clave o de contacto (INT_AVISO). La fila se escribe con el resultado de la
 * operación; el mismo tipo, referencia y resultado se avisa una sola vez.
 */
@Service
class AvisoServicio {

    static final String INGRESO = 'INGRESO', PAGO = 'PAGO', DESEMBOLSO = 'DESEMBOLSO', CLAVE = 'CLAVE',
                        CONTACTO = 'CONTACTO', AUTORIZACION = 'AUTORIZACION', PEDIDO = 'PEDIDO'
    static final String REALIZADO = 'REALIZADO', RECHAZADO = 'RECHAZADO', POR_CONFIRMAR = 'POR_CONFIRMAR'

    static final int MAXIMO_BANDEJA = 100

    final Bd bd

    AvisoServicio(Bd bd) {
        this.bd = bd
    }

    void registrar(Long idSocio, String tipo, String resultado, String referencia, BigDecimal monto = null) {
        bd.ejecutar('''INSERT INTO int_aviso (id_socio, tipo, resultado, referencia, monto)
                       SELECT :s, :t, :r, :f, :m FROM dual
                        WHERE NOT EXISTS (SELECT 1 FROM int_aviso WHERE tipo = :t AND referencia = :f AND resultado = :r)''',
                [s: idSocio, t: tipo, r: resultado, f: referencia, m: monto])
    }

    /** Los últimos avisos del socio, del más reciente al más antiguo. */
    List<Map> delSocio(Long idSocio) {
        bd.lista("""SELECT id_aviso, tipo, resultado, referencia, monto, ocurrido, leido FROM int_aviso
                     WHERE id_socio = :s ORDER BY ocurrido DESC, id_aviso DESC FETCH FIRST ${MAXIMO_BANDEJA} ROWS ONLY""".toString(),
                [s: idSocio]).collect { Map a -> a + [leido: a.leido != null] }
    }

    void marcarLeidos(Long idSocio) {
        bd.ejecutar('UPDATE int_aviso SET leido = LOCALTIMESTAMP WHERE id_socio = :s AND leido IS NULL', [s: idSocio])
    }
}

/**
 * Relevo por correo de los avisos pendientes; la otra vía es la bandeja de la app. Cada lote se reserva en una transacción
 * corta (SKIP LOCKED, para varias réplicas) y se envía ya sin ella: el servidor de correo no retiene conexiones ni filas.
 * Si el proceso cae a medias, el aviso se reintenta al vencer la reserva. Los logs no llevan direcciones ni contenido.
 */
@Slf4j
@Component
class RelevoAvisos {

    static final int LOTE = 10
    static final long RESERVA_SEGUNDOS = 600

    private static final Map<String, String> TIPOS = [(AvisoServicio.INGRESO): 'Ingreso a tu cuenta', (AvisoServicio.PAGO): 'Pago',
                                                      (AvisoServicio.DESEMBOLSO): 'Desembolso', (AvisoServicio.CLAVE): 'Cambio de clave',
                                                      (AvisoServicio.CONTACTO): 'Cambio de contacto',
                                                      (AvisoServicio.AUTORIZACION): 'Autorización de datos', (AvisoServicio.PEDIDO): 'Pedido sobre tus datos']
    private static final Map<String, String> RESULTADOS = [(AvisoServicio.REALIZADO): 'Realizado', (AvisoServicio.RECHAZADO): 'Rechazado',
                                                           (AvisoServicio.POR_CONFIRMAR): 'Por confirmar']

    final Bd bd
    final RecuperacionClaveServicio correo
    final TransactionTemplate tx
    final int maxIntentos

    RelevoAvisos(Bd bd, RecuperacionClaveServicio correo, PlatformTransactionManager tm,
                 @Value('${pjl.avisos.max-intentos:10}') int maxIntentos) {
        if (maxIntentos < 1) throw new IllegalArgumentException('PJL_AVISOS_MAX_INTENTOS debe ser 1 o más.')
        this.bd = bd; this.correo = correo; this.tx = new TransactionTemplate(tm); this.maxIntentos = maxIntentos
    }

    /** Espera tras el intento n: 30 s, 1, 2, 4… min, hasta 1 hora. */
    static long esperaSegundos(int intentos) { Math.min(3600L, 30L << Math.min(intentos - 1, 7)) }

    @Scheduled(fixedDelayString = '${pjl.avisos.intervalo-ms:5000}', initialDelayString = '${pjl.avisos.intervalo-ms:5000}')
    void programado() { relevar(LOTE) }

    /** Envía hasta {@code lote} avisos pendientes; devuelve cuántos salieron. */
    int relevar(int lote) {
        reservar(lote).count { Map fila -> entregar(fila.idAviso as Long, (fila.intentos as int) + 1, fila.reserva) } as int
    }

    private List<Map> reservar(int lote) {
        tx.execute {
            List<Map> filas = bd.lista('''SELECT id_aviso, intentos FROM int_aviso
                                          WHERE estado_correo = 'PENDIENTE' AND proximo_intento <= SYS_EXTRACT_UTC(SYSTIMESTAMP) AND ROWNUM <= :n
                                          FOR UPDATE SKIP LOCKED''', [n: lote])
            filas.each { Map f ->
                posponer(f.idAviso as Long, 'PENDIENTE', f.intentos as int, RESERVA_SEGUNDOS)
                f.reserva = bd.uno('SELECT proximo_intento FROM int_aviso WHERE id_aviso = :id', [id: f.idAviso]).proximoIntento
            }
            filas
        } as List<Map>
    }

    private boolean entregar(Long idAviso, int intento, Object reserva) {
        try {
            Map a = bd.uno('''SELECT a.tipo, a.resultado, a.referencia, a.monto, a.ocurrido, s.nombres,
                                     NVL((SELECT MAX(u.correo) FROM tb_usuario u WHERE u.id_socio = s.id_socio AND u.rol = 'SOCIO' AND u.activo = 'S'), s.correo) AS correo
                                FROM int_aviso a JOIN tb_socio s ON s.id_socio = a.id_socio WHERE a.id_aviso = :id''', [id: idAviso])
            if (!a?.correo) {
                posponer(idAviso, 'SIN_CORREO', intento - 1, 0, reserva)
                return false
            }
            if (correo.enviarMovimiento(a.correo as String, a.nombres as String, asunto(a), datos(a))) {
                return posponer(idAviso, 'ENVIADO', intento, 0)
            }
        } catch (RuntimeException e) {
            log.error('Aviso {}: no se pudo preparar o enviar ({})', idAviso, e.class.simpleName)
        }
        boolean agotado = intento >= maxIntentos
        boolean anotado = posponer(idAviso, agotado ? 'FALLIDO' : 'PENDIENTE', intento, esperaSegundos(intento), reserva)
        if (agotado && anotado) log.error('Aviso {} FALLIDO tras {} intentos', idAviso, intento)
        false
    }

    /** Con reserva, solo si sigue vigente: un fallo tardío no deshace lo que otra réplica ya anotó. */
    private boolean posponer(Long idAviso, String estado, int intentos, long segundos, Object reserva = null) {
        String sql = '''UPDATE int_aviso SET estado_correo = :e, intentos = :i,
                              proximo_intento = SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(:s, 'SECOND')
                        WHERE id_aviso = :id AND estado_correo = 'PENDIENTE' '''
        Map p = [e: estado, i: intentos, s: segundos, id: idAviso]
        (reserva ? bd.ejecutar(sql + 'AND proximo_intento = :reserva', p + [reserva: reserva]) : bd.ejecutar(sql, p)) == 1
    }

    private static String asunto(Map a) { "LorenteScore: ${(TIPOS[a.tipo as String] ?: 'aviso de tu cuenta').toLowerCase()}".toString() }

    private static List<String> datos(Map a) {
        LocalDateTime cuando = a.ocurrido as LocalDateTime
        List<String> datos = ["Fecha: ${cuando.format(DateTimeFormatter.ofPattern('dd/MM/yyyy'))}".toString(),
                              "Hora: ${cuando.format(DateTimeFormatter.ofPattern('HH:mm'))}".toString(),
                              "Tipo: ${TIPOS[a.tipo as String]}".toString(),
                              "Referencia: ${AuditoriaIntegracion.enmascarar(a.referencia as String)}".toString()]
        if (a.monto != null) datos << String.format(Locale.US, 'Monto: $%,.2f', a.monto as BigDecimal)
        datos << "Resultado: ${RESULTADOS[a.resultado as String]}".toString()
        datos
    }
}
