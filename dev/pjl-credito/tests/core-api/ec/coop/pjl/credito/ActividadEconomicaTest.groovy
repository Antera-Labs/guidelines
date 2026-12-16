package ec.coop.pjl.credito

import ec.coop.pjl.credito.control.SolicitudServicio
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.*

/** SAD §10, Tabla tb_socio: actividad_economica es obligatoria y sale solo de lo que el socio declaró. */
class ActividadEconomicaTest {

    @Test
    void seTomaDeLaSolicitudEnOrdenDeDetalle() {
        assertEquals('Docencia', SolicitudServicio.actividadPrincipal([actividades: [[condicion: 'EMPLEADO_PUBLICO', actividadEmpresa: ' Docencia ']]]))
        assertEquals('Venta de víveres', SolicitudServicio.actividadPrincipal([actividades: [[condicion: 'COMERCIANTE']], autorizacion: [actividadEconomica: 'Venta de víveres']]))
        assertEquals('Negocio propio', SolicitudServicio.actividadPrincipal([actividades: [[condicion: 'NEGOCIO_PROPIO']]]))
        assertEquals(100, SolicitudServicio.actividadPrincipal([actividades: [[actividadEmpresa: 'x' * 120]]]).length())
    }

    @Test
    void sinDeclaracionNoSeInventa() {
        assertNull(SolicitudServicio.actividadPrincipal([:]))
        assertNull(SolicitudServicio.actividadPrincipal([actividades: [], autorizacion: [acepta: true]]))
    }
}
