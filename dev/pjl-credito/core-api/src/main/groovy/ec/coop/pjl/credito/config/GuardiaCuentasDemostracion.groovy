package ec.coop.pjl.credito.config

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.entidad.Bd
import groovy.transform.CompileStatic
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component

/**
 * En producción, core-api no arranca contra una base con cuentas de demostración, activas o no: su clave es pública.
 * Las reconoce por los dominios reservados que usa database/05_datos_prueba.sql, que ninguna persona real puede tener.
 * Si la consulta falla tampoco arranca: una base que no responde no es una base comprobada.
 * Se revisa al crear el componente, antes de que el servidor web acepte peticiones.
 */
@Component
@CompileStatic
class GuardiaCuentasDemostracion {

    GuardiaCuentasDemostracion(Entorno entorno, Bd bd) {
        if (!entorno.produccion) return
        Number cuentas
        try {
            cuentas = bd.valor('''SELECT COUNT(*) AS cuentas
                                  FROM tb_usuario u LEFT JOIN tb_socio s ON s.id_socio = u.id_socio
                                 WHERE LOWER(TRIM(u.correo)) LIKE '%@pjl-credito.test'
                                    OR LOWER(TRIM(s.correo)) LIKE '%@correo.example' ''') as Number
        } catch (DataAccessException e) {
            throw new IllegalStateException('No se pudo comprobar si la base tiene cuentas de demostración: core-api no arranca en producción sin esa comprobación. Revise la conexión con la base.', e)
        }
        if (cuentas == null) {
            throw new IllegalStateException('La base no respondió a la comprobación de cuentas de demostración: core-api no arranca en producción.')
        }
        if (cuentas.longValue() > 0) {
            throw new IllegalStateException('La base contiene cuentas de demostración y no puede usarse en producción: instale el esquema sin los datos de prueba.')
        }
    }
}
