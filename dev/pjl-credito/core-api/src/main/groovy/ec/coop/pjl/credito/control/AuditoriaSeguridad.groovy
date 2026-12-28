package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.entidad.Bd
import groovy.transform.CompileStatic
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Operaciones de auditoría, consumo de retos WebAuthn y conteo de fallos de clave que DEBEN
 * persistir incluso cuando la operación principal lanza ErrorNegocio y revierte su transacción
 * (OWASP A07/A09, SEPS-CE Art. 8 num. 8).
 */
@Service
@CompileStatic
class AuditoriaSeguridad {

    final Bd bd
    final BloqueoAcceso bloqueo

    AuditoriaSeguridad(Bd bd, BloqueoAcceso bloqueo) {
        this.bd = bd
        this.bloqueo = bloqueo
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) {
        bd.auditar(usuario, accion, entidad, id, detalle, ip)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean consumirReto(String challenge, Long idSocio, String proposito) {
        bd.ejecutar('''UPDATE int_reto_webauthn
                          SET usado = LOCALTIMESTAMP
                        WHERE challenge = :ch AND id_socio = :s AND proposito = :p
                          AND usado IS NULL AND expira > LOCALTIMESTAMP''',
                [ch: challenge, s: idSocio, p: proposito]) == 1
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean registrarFalloClave(Long idUsuario) {
        bloqueo.registrarFallo(idUsuario)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean aceptarClave(Long idUsuario) {
        bloqueo.aceptar(idUsuario)
    }

    int contarFallosDactilar(Long idSolicitud) {
        ((bd.valor('''SELECT COUNT(*) FROM tb_auditoria
                       WHERE accion = 'KYC_DACTILAR_NO_COINCIDE' AND entidad = 'SOLICITUD' AND id_entidad = :id''',
                [id: idSolicitud.toString()]) ?: 0) as Number).intValue()
    }
}
