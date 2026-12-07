package com.plataforma.credito

import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.control.MotorScoring
import com.plataforma.credito.control.SolicitudServicio
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertThrows

/** M3 (valor comercial de los bienes) y M6 (un KYC aprobado no se repite). */
class ValidacionesSolicitudTest {

    SolicitudesFalsas repo = new SolicitudesFalsas()
    // Sin servicios externos: si el KYC llegara a consultarlos, la prueba fallaría con NullPointerException
    SolicitudServicio servicio = new SolicitudServicio(new BdFalsa(), repo, new SociosFalsos(), new CatalogoFalso(),
            new MotorScoring(20000.0G, 'logit-credito-v1.2'), new CoreFalso(), null, null, null, new TxFalsa())

    @Test
    void unBienSinValorComercialEsUnErrorDeDatosNoUnaCaida() {
        def e = assertThrows(ErrorNegocio) {
            SolicitudServicio.bienesDeclarados([bienes: [[tipo: 'CASA', descripcion: 'Loja, centro', valorComercial: null]]])
        }
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.estado)
        assertThrows(ErrorNegocio) { SolicitudServicio.bienesDeclarados([bienes: [[tipo: 'LOTE', descripcion: 'x', valorComercial: -1]]]) }
        assertThrows(ErrorNegocio) { SolicitudServicio.bienesDeclarados([bienes: [[tipo: 'LOTE', descripcion: 'x', valorComercial: 'abc']]]) }
    }

    @Test
    void losBienesIncompletosSeIgnoranYLosValidosPasan() {
        def bienes = SolicitudServicio.bienesDeclarados([bienes: [
            [tipo: 'CASA', descripcion: '', valorComercial: null],
            [tipo: 'VEHICULO', descripcion: 'Chevrolet 2019', valorComercial: 0],
            [tipo: 'LOTE', descripcion: 'Catamayo', valorComercial: '12000.50'],
        ]])
        assertEquals(['VEHICULO', 'LOTE'], bienes*.tipo)
        assertEquals([], SolicitudServicio.bienesDeclarados([:]))
    }

    @Test
    void unKycAprobadoNoSeRepite() {
        repo.fila.putAll(estado: 'EN_PROCESO', idSubetapa: '1.3')
        repo.kycFila = [resultado: 'APROBADO']
        def e = assertThrows(ErrorNegocio) { servicio.validarIdentidad(10L) }
        assertEquals(HttpStatus.CONFLICT, e.estado)
    }

    @Test
    void unKycObservadoSePuedeVolverAIntentar() {
        repo.fila.putAll(estado: 'EN_PROCESO', idSubetapa: '1.2')
        repo.kycFila = [resultado: 'OBSERVADO']
        // Pasa la guarda y llega a los servicios externos (null en esta prueba)
        assertThrows(NullPointerException) { servicio.validarIdentidad(10L) }
    }

    @Test
    void unaCaidaDelCoreDejaLaSolicitudEnLaSubetapaActual() {
        repo.fila.putAll(estado: 'EN_PROCESO', idSubetapa: '2.1')
        def coreCaido = new CoreFalso() {
            @Override Map socio(String cedula) { throw new ErrorIntegracion('el core bancario', 'Sin respuesta') }
        }
        def bd = new BdFalsa()
        def procesador = new SolicitudServicio(bd, repo, new SociosFalsos(), new CatalogoFalso(),
            new MotorScoring(20000.0G, 'logit-credito-v1.2'), coreCaido, null, null, null, new TxFalsa())

        def error = assertThrows(ErrorNegocio) { procesador.procesar(10L) }
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.estado)
        assertEquals('PROCESAMIENTO_EN_ESPERA', error.codigo)
        assertEquals('EN_PROCESO', repo.fila.estado)
        assertEquals('2.1', repo.fila.idSubetapa)
    }
}
