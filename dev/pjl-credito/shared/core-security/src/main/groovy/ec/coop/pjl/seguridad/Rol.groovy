package ec.coop.pjl.seguridad

import groovy.transform.CompileStatic

/**
 * Roles de la plataforma (SAD v2.1.0 §12.1, RBAC). El nombre del enum es el valor del claim «rol» del JWT
 * y de tb_usuario.rol (CHECK en Oracle).
 */
@CompileStatic
enum Rol {
    ASESOR, ANALISTA, RIESGO, COMITE, OPERACIONES, JEFE_AGENCIA, CARTERA, COBRANZA, CUMPLIMIENTO, ADMIN, SOCIO

    /** Roles del personal de la cooperativa: todos menos el socio. */
    static final List<String> PERSONAL = values().findAll { Rol r -> r != SOCIO }*.name().asImmutable()
}
