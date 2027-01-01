package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

/** Constancia de los 403. Con tope por usuario e IP, para que insistir no llene la bitácora. */
@Slf4j
@Service
class AccesosDenegados {

    /** Filas por usuario e IP en cada ventana de 15 minutos. */
    static final int MAX_FILAS = 10

    final AuditoriaSeguridad auditoria
    /** Aparte del registro de los topes por IP: llenar uno no apaga el otro. */
    private final AnotacionUnica anotados = new AnotacionUnica()
    @Autowired(required = false) MetricasSeguridad metricas

    AccesosDenegados(AuditoriaSeguridad auditoria) {
        this.auditoria = auditoria
    }

    void registrar(String usuario, String metodo, String ruta, String ip) {
        metricas?.accesoDenegado()
        try {
            if ((1..MAX_FILAS).any { anotados.primeraVez("${it}|${usuario}|${ip}".toString()) }) {
                auditoria.auditar(usuario.take(40), 'ACCESO_DENEGADO', 'RUTA', null,
                        AuditoriaIntegracion.enmascarar("${metodo} ${ruta}".toString()).take(200), ip)
            }
        } catch (Exception e) {     // la respuesta ya es un rechazo: que la bitácora falle no la cambia
            log.warn('No se pudo auditar un acceso denegado ({})', e.class.simpleName)
        }
    }
}
