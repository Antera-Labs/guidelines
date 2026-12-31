package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import org.springframework.http.HttpStatus

/**
 * Separación de funciones del personal en un crédito: la misma persona no reúne pasos incompatibles (409 MISMA_PERSONA) ni
 * interviene en un crédito propio, de su cónyuge o que garantiza (409 CONFLICTO_INTERES). Compara cuentas, no roles: alguien
 * puede cambiar de rol a mitad del trámite. No aplica al socio ni a los procesos programados.
 */
class SeparacionFunciones {

    static final String CREACION = 'CREACION', FALLO = 'FALLO', CONDICIONES = 'CONDICIONES'
    private static final String SIN_CEDULA = 'La cuenta del personal no tiene cédula registrada: no se comprobó el conflicto de interés.'

    final Bd bd

    SeparacionFunciones(Bd bd) { this.bd = bd }

    private static boolean personal() { UsuarioActual.rol() != null && UsuarioActual.rol() != 'SOCIO' }

    private static Long cuenta() {
        Long id = UsuarioActual.idUsuario()
        if (id == null) throw ErrorNegocio.prohibido('Tu sesión no está enlazada a una cuenta de la cooperativa: no se puede comprobar quién interviene.')
        id
    }

    static ErrorNegocio mismaPersona(String mensaje) { new ErrorNegocio(HttpStatus.CONFLICT, 'MISMA_PERSONA', mensaje) }

    /**
     * Otra persona debió hacer los pasos indicados.
     * @param constancia deja en la bitácora los pasos cuyo autor no quedó guardado
     */
    void exigirOtraPersona(Long idSolicitud, List<String> pasos, String accion, boolean constancia = true) {
        if (!personal()) return
        Long propia = cuenta()
        List<Map> actores = autores(idSolicitud).findAll { it.paso in pasos }
        if (actores.any { it.idUsuario != null && (it.idUsuario as Long) == propia }) {
            throw mismaPersona("Otra persona debe ${accion}: tú ya interviniste en esta solicitud.".toString())
        }
        List<String> sinDato = pasos.findAll { String paso ->
            List<Map> delPaso = actores.findAll { it.paso == paso }
            delPaso && delPaso.every { it.idUsuario == null }
        }
        if (constancia && sinDato) {
            bd.auditar(UsuarioActual.usuario(), 'SEGREGACION_SIN_DATO', 'SOLICITUD', idSolicitud,
                    "No consta quién hizo: ${sinDato.join(', ')}. Se permitió ${accion}.".toString(), UsuarioActual.ip())
        }
    }

    /** Quien desembolsó no legaliza el pagaré. */
    void exigirOtroQueDesembolso(Long idSolicitud) {
        if (!personal()) return
        Long propia = cuenta()
        List<Map> autores = bd.lista('''SELECT u.id_usuario FROM tb_credito c
                                          JOIN tb_auditoria a ON a.entidad = 'CREDITO' AND a.id_entidad = TO_CHAR(c.id_credito) AND a.accion = 'DESEMBOLSO'
                                          LEFT JOIN tb_usuario u ON u.usuario = a.usuario
                                         WHERE c.id_solicitud = :id''', [id: idSolicitud])
        if (autores.any { it.idUsuario != null && (it.idUsuario as Long) == propia }) {
            throw mismaPersona('Otra persona debe legalizar el pagaré: tú hiciste el desembolso.')
        }
        if (autores.every { it.idUsuario == null }) {
            bd.auditar(UsuarioActual.usuario(), 'SEGREGACION_SIN_DATO', 'SOLICITUD', idSolicitud,
                    'No consta quién hizo: DESEMBOLSO. Se permitió legalizar el pagaré.', UsuarioActual.ip())
        }
    }

    /** Autor de cada paso según la solicitud, la decisión, la oferta y la bitácora. Lo que fijó el motor no tiene autor. */
    private List<Map> autores(Long idSolicitud) {
        bd.lista('''SELECT 'CREACION' AS paso, s.id_asesor AS id_usuario FROM tb_solicitud_credito s WHERE s.id_solicitud = :id AND s.canal <> 'MOVIL'
                    UNION ALL
                    SELECT 'FALLO', d.id_usuario FROM tb_decision d WHERE d.id_solicitud = :id AND d.instancia IN ('COMITE','ANALISTA')
                    UNION ALL
                    SELECT 'CONDICIONES', q.definido_por FROM tb_condicion_credito q WHERE q.id_solicitud = :id AND q.definido_por IS NOT NULL
                    UNION ALL
                    SELECT CASE a.accion WHEN 'CREAR_SOLICITUD' THEN 'CREACION' WHEN 'RESOLUCION_COMITE' THEN 'FALLO' ELSE 'CONDICIONES' END, u.id_usuario
                      FROM tb_auditoria a LEFT JOIN tb_usuario u ON u.usuario = a.usuario
                     WHERE a.entidad = 'SOLICITUD' AND a.id_entidad = TO_CHAR(:id)
                       AND a.accion IN ('CREAR_SOLICITUD','RESOLUCION_COMITE','DEFINIR_CONDICIONES')''', [id: idSolicitud])
    }

    /** @param decision una decisión no se toma sin cuenta enlazada, y si falta la cédula del personal queda advertido una vez */
    void exigirSinInteres(Long idSolicitud, boolean decision = false) {
        if (!personal()) return
        if (decision) cuenta()
        String propia = cedulaPropia()
        if (propia) {
            exigirAjenas(propia, bd.lista('''SELECT so.identificacion AS cedula_socio, y.cedula AS cedula_conyuge, q.detalle_garantia
                                              FROM tb_solicitud_credito s JOIN tb_socio so ON so.id_socio = s.id_socio
                                              LEFT JOIN tb_conyuge y ON y.id_solicitud = s.id_solicitud
                                              LEFT JOIN tb_condicion_credito q ON q.id_solicitud = s.id_solicitud
                                             WHERE s.id_solicitud = :id''', [id: idSolicitud]))
        } else if (decision) {
            bd.auditar(UsuarioActual.usuario(), 'CONFLICTO_NO_VERIFICABLE', 'SOLICITUD', idSolicitud,
                    SIN_CEDULA, UsuarioActual.ip())
        }
    }

    void exigirSinInteresEnCredito(Long idCredito) {
        if (!personal()) return
        String propia = cedulaPropia()
        if (!propia) {
            bd.auditar(UsuarioActual.usuario(), 'CONFLICTO_NO_VERIFICABLE', 'CREDITO', idCredito, SIN_CEDULA, UsuarioActual.ip())
            return
        }
        exigirAjenas(propia, bd.lista('''SELECT so.identificacion AS cedula_socio, y.cedula AS cedula_conyuge, q.detalle_garantia
                                          FROM tb_credito k JOIN tb_socio so ON so.id_socio = k.id_socio
                                          LEFT JOIN tb_conyuge y ON y.id_solicitud = k.id_solicitud
                                          LEFT JOIN tb_condicion_credito q ON q.id_solicitud = k.id_solicitud
                                         WHERE k.id_credito = :id''', [id: idCredito]))
    }

    /** Antes de que exista la solicitud, o fuera de ella: las cédulas del socio y de su cónyuge. */
    void exigirCedulasAjenas(Collection<?> cedulas) {
        if (!personal()) return
        String propia = cedulaPropia()
        if (propia) exigirAjenas(propia, [[cedulas: cedulas.findAll().join(' / ')]])
    }

    /** La garantía personal se describe en texto libre: basta que nombre la cédula. */
    private static void exigirAjenas(String propia, List<Map> partes) {
        boolean interesada = partes.any { Map fila -> fila.values().any { it != null && it.toString().replaceAll(/(?<=\d)[ .\-](?=\d)/, '').contains(propia) } }
        if (interesada) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'CONFLICTO_INTERES', 'No puedes intervenir en un crédito tuyo, de tu cónyuge o que garantizas.')
        }
    }

    private String cedulaPropia() {
        Long id = UsuarioActual.idUsuario()
        id == null ? null : (bd.uno('SELECT cedula AS cedula_propia FROM tb_usuario WHERE id_usuario = :u', [u: id])?.cedulaPropia as String)?.trim() ?: null
    }
}
