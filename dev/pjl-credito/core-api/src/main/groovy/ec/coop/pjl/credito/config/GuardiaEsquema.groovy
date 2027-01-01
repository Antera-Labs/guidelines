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

    private static final String FALTA = 'Falta en la base la migración ' + MIGRACION + ': ejecute database/migraciones/migrar.sql.'
    private static final String SIN_COMPROBAR = 'No se pudo comprobar la versión del esquema: la base no responde o le falta la migración ' + MIGRACION + '.'

    GuardiaEsquema(Entorno entorno, Bd bd) {
        try {
            Number aplicada = bd.valor('SELECT COUNT(*) AS aplicada FROM ver_esquema WHERE migracion = :m', [m: MIGRACION]) as Number
            if (aplicada) return
        } catch (DataAccessException e) {
            if (entorno.produccion) throw new IllegalStateException(SIN_COMPROBAR, e)
            log.warn('No se pudo comprobar la versión del esquema: la base no responde o le falta una migración.')
            return
        }
        if (entorno.produccion) throw new IllegalStateException(FALTA)
        log.warn('Al esquema le falta la última migración: ejecute database/migraciones/migrar.sql.')
    }
}
