package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.entidad.Bd
import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component

/**
 * La base debe tener aplicada la migración que esta versión necesita. En producción, core-api no arranca sin ella ni si no puede
 * comprobarlo; en los demás entornos lo avisa.
 */
@Slf4j
@Component
@CompileStatic
class GuardiaEsquema {

    /** La última de database/migraciones. */
    static final String MIGRACION = '2027-01-02_permisos_y_version'

    GuardiaEsquema(Entorno entorno, Bd bd) {
        String problema = null
        DataAccessException causa = null
        try {
            Number aplicada = bd.valor('SELECT COUNT(*) AS aplicada FROM ver_esquema WHERE migracion = :m', [m: MIGRACION]) as Number
            if (!aplicada) problema = "Falta la migración ${MIGRACION} en la base: ejecute database/migraciones/migrar.sql."
        } catch (DataAccessException e) {
            causa = e
            problema = "No se pudo comprobar la versión del esquema: la base no responde o le falta la migración ${MIGRACION}."
        }
        if (problema == null) return
        if (entorno.produccion) throw new IllegalStateException("${problema} core-api no arranca en producción.".toString(), causa)
        log.warn(problema)
    }
}
