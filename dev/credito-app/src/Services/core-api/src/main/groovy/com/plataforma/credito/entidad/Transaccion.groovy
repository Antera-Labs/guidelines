package com.plataforma.credito.entidad

import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate

/**
 * Transacciones cortas de Oracle. Patrón de los casos que llaman sistemas externos:
 * leer sin bloqueo → llamar al core, buró o nube → abrir la transacción, bloquear la fila,
 * volver a validar el estado y escribir. Ninguna llamada HTTP ocurre con una conexión tomada.
 */
@Component
class Transaccion {

    private final TransactionTemplate plantilla

    Transaccion(PlatformTransactionManager gestor) {
        this.plantilla = gestor ? new TransactionTemplate(gestor) : null
    }

    def <T> T en(Closure<T> bloque) {
        plantilla.execute({ TransactionStatus estado -> bloque.call() } as TransactionCallback<T>)
    }
}
