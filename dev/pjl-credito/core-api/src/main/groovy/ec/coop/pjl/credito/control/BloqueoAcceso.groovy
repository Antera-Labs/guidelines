package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Freno a la fuerza bruta en el ingreso (OWASP A07, SEPS 2026-0157 Art. 8 num. 8: máximo tres intentos fallidos).
 * - Por usuario, en Oracle: vale para todas las réplicas. Al tercer fallo seguido la cuenta se bloquea unos minutos;
 *   el bloqueo es temporal para que un tercero no pueda dejar sin acceso a nadie de forma permanente.
 * - Por IP, en memoria de cada réplica: frena a quien prueba una clave común contra muchas cédulas. Solo sirve si llega
 *   la IP real del cliente: detrás de un proxy que la oculta, todos compartirían el tope (PJL_ACCESO_MAX_FALLOS_IP=0 lo apaga).
 */
@Service
class BloqueoAcceso {

    static final int MAX_INTENTOS = 3
    static final int MAX_IPS = 50_000
    static final long VENTANA_MS = 15 * 60 * 1000L
    static final long LIMPIEZA_MS = 60 * 1000L
    static final long ESPERA_MS = 3000L
    static final long PAUSA_MS = 50L

    final Bd bd
    final int minutos
    final int maxFallosIp
    private final AtomicLong ultimaLimpieza = new AtomicLong()
    private final Map<String, List<Long>> fallosPorIp = new ConcurrentHashMap<>()

    BloqueoAcceso(Bd bd, @Value('${pjl.acceso.bloqueo-minutos:15}') int minutos,
                  @Value('${pjl.acceso.max-fallos-ip:30}') int maxFallosIp) {
        this.bd = bd
        this.minutos = minutos
        this.maxFallosIp = maxFallosIp
    }

    /**
     * Reserva un intento ANTES de comparar la clave; false si la cuenta está bloqueada. Es una sola sentencia: con muchas
     * peticiones a la vez, Oracle las pone en fila y solo tres llegan a comparar. El acierto devuelve lo reservado.
     * Si las tres reservas siguen en curso, aún no hay bloqueo: se espera un momento a que una acierte o falle, para no
     * rechazar la clave correcta enviada dos veces a la vez.
     */
    boolean reservar(Long idUsuario) {
        long limite = System.currentTimeMillis() + ESPERA_MS
        while (!intentar(idUsuario)) {
            if (System.currentTimeMillis() >= limite || bloqueoConfirmado(idUsuario)) return false
            Thread.sleep(PAUSA_MS)
        }
        true
    }

    /** Bloqueada y con un fallo ya confirmado (la marca de confirmarBloqueo). */
    private boolean bloqueoConfirmado(Long idUsuario) {
        (bd.valor('''SELECT COUNT(*) FROM tb_usuario
                     WHERE id_usuario = :id AND bloqueado_hasta > LOCALTIMESTAMP AND intentos_fallidos > :maximo''',
                [id: idUsuario, maximo: MAX_INTENTOS]) as int) > 0
    }

    private boolean intentar(Long idUsuario) {
        bd.ejecutar('''UPDATE tb_usuario
                          SET intentos_fallidos = CASE WHEN bloqueado_hasta IS NULL THEN intentos_fallidos + 1 ELSE 1 END,
                              bloqueado_hasta = CASE WHEN bloqueado_hasta IS NULL AND intentos_fallidos + 1 >= :maximo
                                                     THEN LOCALTIMESTAMP + NUMTODSINTERVAL(:minutos, 'MINUTE') END
                        WHERE id_usuario = :id AND (bloqueado_hasta IS NULL OR bloqueado_hasta <= LOCALTIMESTAMP)''',
                [id: idUsuario, maximo: MAX_INTENTOS, minutos: minutos]) == 1
    }

    /**
     * Tras un fallo: true si la cuenta quedó bloqueada, y solo para una de las peticiones simultáneas. La marca (un valor
     * sobre el máximo) evita repetir el aviso al titular; el siguiente intento admitido vuelve a contar desde 1.
     */
    boolean confirmarBloqueo(Long idUsuario) {
        bd.ejecutar('''UPDATE tb_usuario SET intentos_fallidos = :maximo + 1
                        WHERE id_usuario = :id AND intentos_fallidos = :maximo AND bloqueado_hasta > LOCALTIMESTAMP''',
                [id: idUsuario, maximo: MAX_INTENTOS]) == 1
    }

    void liberar(Long idUsuario) {
        bd.ejecutar('UPDATE tb_usuario SET intentos_fallidos = 0, bloqueado_hasta = NULL WHERE id_usuario = :id', [id: idUsuario])
    }

    boolean ipPermitida(String ip) {
        if (maxFallosIp <= 0) return true
        List<Long> l = fallosPorIp[ip ?: '-']
        if (l == null) return true
        synchronized (l) { l.count { it >= System.currentTimeMillis() - VENTANA_MS } < maxFallosIp }
    }

    void falloDesde(String ip) {
        if (maxFallosIp <= 0) return
        long ahora = System.currentTimeMillis()
        String clave = ip ?: '-'
        if (fallosPorIp.size() >= MAX_IPS && !fallosPorIp.containsKey(clave)) {
            // Lleno: se limpia una vez por minuto como máximo y, si sigue lleno, la IP nueva no se anota
            long anterior = ultimaLimpieza.get()
            if (ahora - anterior > LIMPIEZA_MS && ultimaLimpieza.compareAndSet(anterior, ahora)) {
                fallosPorIp.values().removeIf { List<Long> l -> synchronized (l) { !l || l.last() < ahora - VENTANA_MS } }
            }
            if (fallosPorIp.size() >= MAX_IPS) return
        }
        List<Long> l = fallosPorIp.computeIfAbsent(clave) { new ArrayList<Long>() }
        synchronized (l) {
            l.removeIf { it < ahora - VENTANA_MS }
            if (l.size() < maxFallosIp) l << ahora
        }
    }
}
