package ec.coop.pjl.credito.entidad

import ec.coop.pjl.credito.comun.UsuarioActual
import groovy.transform.CompileStatic

/**
 * Qué registros alcanza la sesión: ASESOR y JEFE_AGENCIA, los de su agencia; COBRANZA, los créditos con una gestión asignada a
 * su cuenta. El resto del personal, el socio (que tiene su propia comprobación) y los procesos programados no se limitan aquí.
 * Es la única definición: los repositorios la aplican, y lo que queda fuera responde igual que lo que no existe.
 */
@CompileStatic
final class Alcance {

    /** Condición sobre una solicitud (columnas agencia e id_solicitud). Se usa con {@link #valores()}. */
    static final String SOLICITUDES = '''(agencia = :alcanceAgencia OR id_solicitud IN (
            SELECT k.id_solicitud FROM tb_credito k JOIN tb_gestion_cobranza g ON g.id_credito = k.id_credito
             WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA'))'''
    /** Condición sobre un crédito con alias «c» (columnas agencia e id_credito). Se usa con {@link #valores()}. */
    static final String CREDITOS = '''(c.agencia = :alcanceAgencia OR c.id_credito IN (
            SELECT g.id_credito FROM tb_gestion_cobranza g WHERE g.id_usuario = :alcanceGestor AND g.estado = 'ASIGNADA'))'''

    private Alcance() {}

    static boolean porAgencia() { UsuarioActual.rol() in ['ASESOR', 'JEFE_AGENCIA'] }

    static boolean porGestion() { UsuarioActual.rol() == 'COBRANZA' }

    static boolean limitado() { porAgencia() || porGestion() }

    /** ¿Un registro de esa agencia está al alcance de la sesión? Sin agencia en la sesión, ninguno. */
    static boolean incluyeAgencia(Object agencia) {
        if (!porAgencia()) return true
        String propia = UsuarioActual.agencia()
        propia != null && propia == agencia
    }

    /** Valores de las condiciones. El que no corresponde al rol va nulo, y una comparación con nulo no trae filas. */
    static Map<String, Object> valores() {
        [alcanceAgencia: porAgencia() ? UsuarioActual.agencia() : null, alcanceGestor: porGestion() ? UsuarioActual.idUsuario() : null] as Map<String, Object>
    }
}
