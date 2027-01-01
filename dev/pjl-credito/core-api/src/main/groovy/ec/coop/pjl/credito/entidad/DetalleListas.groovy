package ec.coop.pjl.credito.entidad

import ec.coop.pjl.credito.comun.UsuarioActual
import groovy.transform.CompileStatic

import java.util.regex.Pattern

/**
 * El detalle de las listas de control (PLA/FT) es reservado: qué lista coincidió y cómo se resolvió solo lo lee Cumplimiento.
 * El resto del personal sabe si el caso está en revisión.
 */
@CompileStatic
final class DetalleListas {

    static final String SIN_NOVEDAD = 'SIN_NOVEDAD', EN_REVISION = 'EN_REVISION'
    private static final List<String> LISTAS = ['listaUafe', 'listaOfac', 'listaOnu'].asImmutable()
    private static final Pattern MENCION = ~/(?i)\b(UAFE|OFAC|ONU|PLA\/FT|coincidencia)\b/

    private DetalleListas() {}

    static boolean loLeeQuienConsulta() { UsuarioActual.rol() == 'CUMPLIMIENTO' }

    /** El expediente con el resumen {@code controlListas}; el detalle, solo para Cumplimiento. */
    static Map<String, Object> delExpediente(Map<String, Object> e) {
        List valores = LISTAS.collect { String l -> e[l] }
        String resumen = valores.every { it == null } ? null :
                valores.every { it == 'SATISFACTORIO' } || e.revisionListas == 'DESCARTADA' ? SIN_NOVEDAD : EN_REVISION
        Map<String, Object> r = new LinkedHashMap<>(e)
        if (!loLeeQuienConsulta()) r.keySet().removeAll(LISTAS + ['revisionListas'])
        r.controlListas = resumen
        r
    }

    /** El evento sin lo que revele una lista o su coincidencia. */
    static Map<String, Object> sinListas(Map<String, Object> evento) {
        Map<String, Object> r = new LinkedHashMap<>(evento)
        if (r.detalle != null && MENCION.matcher(r.detalle.toString()).find()) r.detalle = null
        if (r.evento != null && MENCION.matcher(r.evento.toString()).find()) r.evento = 'Revisión de Cumplimiento resuelta'
        r
    }
}
