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

    final Bd bd
    final int minutos
    final int maxFallosIp
    private final AtomicLong ultimaLimpieza = new AtomicLong()
    private final Map<String, List<Long>> fallosPorIp = new ConcurrentHashMap<>()

    BloqueoAcceso(Bd bd, @Value('${pjl.acceso.bloqueo-minutos:15}') int minutos,
                  @Value('${pjl.acceso.max-fallos-ip:30}') int maxFallosIp) {
        // Con 0 el bloqueo vencería al instante: la cuenta quedaría sin protección y sin aviso
        if (minutos < 1) throw new IllegalArgumentException('PJL_ACCESO_BLOQUEO_MINUTOS debe ser 1 o más.')
        this.bd = bd
        this.minutos = minutos
        this.maxFallosIp = maxFallosIp
    }

    /** Clave correcta: pone la cuenta en cero y deja entrar; false si está bloqueada. */
    boolean aceptar(Long idUsuario) {
        bd.ejecutar('''UPDATE tb_usuario SET intentos_fallidos = 0, bloqueado_hasta = NULL
                        WHERE id_usuario = :id AND (bloqueado_hasta IS NULL OR bloqueado_hasta <= LOCALTIMESTAMP)''', [id: idUsuario]) == 1
    }

    /**
     * Clave incorrecta: la cuenta; true si con este fallo quedó bloqueada (solo para una de las peticiones simultáneas).
     * Se cuenta DESPUÉS de comparar, en una sola sentencia: con muchas peticiones a la vez, Oracle las pone en fila, y desde el
     * tercer fallo ninguna entra, acierte o no. Así solo valen tres intentos, sin esperas ni bloqueos a medias si el proceso cae.
     */
    boolean registrarFallo(Long idUsuario) {
        bd.ejecutar('''UPDATE tb_usuario
                          SET intentos_fallidos = CASE WHEN bloqueado_hasta IS NULL THEN intentos_fallidos + 1 ELSE 1 END,
                              bloqueado_hasta = CASE WHEN bloqueado_hasta IS NULL AND intentos_fallidos + 1 >= :maximo
                                                     THEN LOCALTIMESTAMP + NUMTODSINTERVAL(:minutos, 'MINUTE') END
                        WHERE id_usuario = :id AND (bloqueado_hasta IS NULL OR bloqueado_hasta <= LOCALTIMESTAMP)''',
                [id: idUsuario, maximo: MAX_INTENTOS, minutos: minutos]) == 1 && marcarBloqueo(idUsuario)
    }

    /** La marca (un valor sobre el máximo) evita repetir el aviso al titular; vencido el bloqueo, se cuenta desde 1. */
    private boolean marcarBloqueo(Long idUsuario) {
        bd.ejecutar('''UPDATE tb_usuario SET intentos_fallidos = :maximo + 1
                        WHERE id_usuario = :id AND intentos_fallidos = :maximo AND bloqueado_hasta > LOCALTIMESTAMP''',
                [id: idUsuario, maximo: MAX_INTENTOS]) == 1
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
