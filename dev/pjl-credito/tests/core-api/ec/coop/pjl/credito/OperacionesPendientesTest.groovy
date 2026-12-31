package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.control.OperacionCoreServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.frontera.OperacionesController
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import org.junit.jupiter.api.Test
import org.springframework.security.access.prepost.PreAuthorize

/** Lo que Operaciones tiene que resolver a mano: dinero sin confirmar con el core y mensajes rechazados por el ESB. */
class OperacionesPendientesTest {

    static class BdOperaciones extends Bd {
        String sql

        BdOperaciones() { super(null) }

        @Override
        List<Map<String, Object>> lista(String consulta, Map p = [:]) {
            sql = consulta
            [[idOperacion: 1L, tipo: 'DEBITO', idSolicitud: null, idCredito: 5L, cuenta: '2200123456', monto: 20.00G,
              estado: 'POR_CONFIRMAR', intentos: 1, creada: null, actualizada: null]]
        }
    }

    @Test
    void lasOperacionesSinConfirmarSalenSinLaCuentaCompleta() {
        def bd = new BdOperaciones()
        def servicio = new OperacionCoreServicio(bd, new OperacionesCoreFalsas.Transacciones({ [] }, { }), new PoliticaIntegracion(1000, 1000, 0, 10))
        List<Map> filas = new OperacionesController(servicio, null).operacionesCore()
        assertEquals('3456', filas[0].cuenta)
        assertEquals(['idOperacion', 'tipo', 'idSolicitud', 'idCredito', 'cuenta', 'monto', 'estado', 'intentos', 'creada', 'actualizada'],
                filas[0].keySet().toList())
        assertTrue(bd.sql.contains("estado IN ('ABIERTA','POR_CONFIRMAR')"), bd.sql)
    }

    @Test
    void cadaAccesoDeclaraSoloLosRolesPrevistos() {
        def roles = OperacionesController.declaredMethods.findAll { it.getAnnotation(PreAuthorize) }
                .collectEntries { [(it.name): it.getAnnotation(PreAuthorize).value()] }
        assertEquals([operacionesCore: "hasAnyRole('OPERACIONES','RIESGO')", mensajes: "hasRole('OPERACIONES')",
                      reenviar: "hasRole('OPERACIONES')"], roles)
    }
}
