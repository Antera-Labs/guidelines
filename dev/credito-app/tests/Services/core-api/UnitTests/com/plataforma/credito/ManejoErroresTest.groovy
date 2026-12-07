package com.plataforma.credito

import com.plataforma.credito.config.ManejoErrores
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.CannotGetJdbcConnectionException
import org.springframework.jdbc.UncategorizedSQLException

import java.sql.SQLException

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue

/** M2: cada error de Oracle llega con el código HTTP que corresponde a su causa. */
class ManejoErroresTest {

    ManejoErrores manejo = new ManejoErrores()

    private static UncategorizedSQLException ora(int codigo, String mensaje) {
        new UncategorizedSQLException('llamada', 'sql', new SQLException(mensaje, '72000', codigo))
    }

    @Test
    void erroresDelPaqueteSegunSuSignificado() {
        assertEquals(404, manejo.datos(ora(20001, 'ORA-20001: El crédito 9 no existe.\nORA-06512: at line 1')).status)
        assertEquals(409, manejo.datos(ora(20011, 'ORA-20011: El crédito ya está cancelado.')).status)
        assertEquals(409, manejo.datos(ora(20021, 'ORA-20021: La solicitud no está aprobada.')).status)
        def p = manejo.datos(ora(20010, 'ORA-20010: El monto supera el total adeudado.\nORA-06512: at "CREDITO_APP.PKG_CREDITO"'))
        assertEquals(422, p.status)
        assertEquals('El monto supera el total adeudado.', p.detail, 'solo la primera línea, sin el prefijo ORA')
    }

    @Test
    void restriccionesVioladasSonDatosInvalidosNoCaidas() {
        def nulo = manejo.datos(new DataIntegrityViolationException('x', new SQLException(
                'ORA-01400: cannot insert NULL into ("CREDITO_APP"."TB_BIEN"."VALOR_COMERCIAL")', '23000', 1400)))
        assertEquals(422, nulo.status)
        assertEquals('Falta un dato obligatorio: valor comercial.', nulo.detail)
        assertEquals(422, manejo.datos(ora(2290, 'ORA-02290: check constraint (CREDITO_APP.CK_BIEN_VALOR) violated')).status)
        assertEquals(422, manejo.datos(ora(2291, 'ORA-02291: integrity constraint violated - parent key not found')).status)
        assertEquals(422, manejo.datos(ora(1, 'ORA-00001: unique constraint violated')).status)
        assertEquals('ORA-01400', nulo.properties.codigo)
    }

    @Test
    void solo503CuandoLaBaseNoResponde() {
        assertEquals(503, manejo.datos(new CannotGetJdbcConnectionException('sin conexión', new SQLException('IO Error'))).status)
        def otro = manejo.datos(ora(942, 'ORA-00942: table or view does not exist'))
        assertEquals(500, otro.status)
        assertTrue(!otro.detail.contains('ORA'), 'no expone detalles internos')
    }
}
