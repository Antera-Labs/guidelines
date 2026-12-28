package ec.coop.pjl.seguridad

import groovy.transform.CompileStatic

/**
 * Códigos de error de seguridad y cumplimiento que comparten la API y los clientes (application/problem+json,
 * propiedad «codigo»). Los tipos TypeScript equivalentes viven en @pjl/shared-contracts.
 */
@CompileStatic
final class CodigoError {
    /** SD-01 / Tabla 7.3: sin autorización LOPDP vigente → 403. */
    static final String SIN_CONSENTIMIENTO_LOPDP = 'SIN_CONSENTIMIENTO_LOPDP'
    /** CU-1.2: coincidencia en listas PLA/FT → 422 y solicitud BLOQUEADA. */
    static final String BLOQUEADA_PLA_FT = 'BLOQUEADA_PLA_FT'
    /** CU-1.2 / ADR 0009: código dactilar faltante, formato inválido o no coincide con Registro Civil → 422 (permite reintento). */
    static final String CODIGO_DACTILAR_INVALIDO = 'CODIGO_DACTILAR_INVALIDO'
    /** Lo mismo, visto por el socio: no se le revela la lista ni el motivo. */
    static final String REVISION_CUMPLIMIENTO = 'REVISION_CUMPLIMIENTO'
    static final String PROHIBIDO = 'PROHIBIDO'

    private CodigoError() {}
}
