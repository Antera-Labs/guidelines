package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.config.GuardiaEntorno
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import ec.coop.pjl.credito.simulador.GuardiaSimulador
import ec.coop.pjl.credito.simulador.SimuladorController
import ec.coop.pjl.seguridad.CodigoError
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.annotation.Profile
import org.springframework.mock.env.MockEnvironment

import java.nio.file.Path
import java.time.LocalDate

/**
 * US-57 (AL-83): verifica que GuardiaSimulador impide arrancar el perfil «simulador» en producción,
 * que SimuladorController responde los flujos sintéticos en desarrollo/UAT (Registro Civil con código
 * dactilar, buró con/sin historial 404, listas PLA/FT y ESB idempotente), y que validarIdentidad
 * responde 422 ante código dactilar erróneo, 502 ante dato ausente y nunca persiste código ni hash.
 */
class SimuladorEntornosTest {

    static final String CEDULA = '1145525752'

    static class BdKycSimulador extends Bd {
        Map<String, Object> kycGuardado

        BdKycSimulador() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_solicitud_credito WHERE id_solicitud')) {
                return [[idSolicitud: 90L, idSocio: 7L, idProducto: 1L, idEtapa: 1, idSubetapa: '1.2',
                         estado: 'EN_PROCESO', dictamen: null, montoSolicitado: 2000.0G, plazoMeses: 12]]
            }
            if (sql.contains('FROM tb_socio')) {
                return [[idSocio: 7L, cedula: CEDULA, estado: 'ACTIVO',
                         nombres: 'ANA MARIA', apellidoPaterno: 'PEREZ', apellidoMaterno: 'LOPEZ',
                         fechaNacimiento: LocalDate.of(1992, 6, 10)]]
            }
            if (sql.contains('FROM v_bandeja_solicitudes')) {
                return [[idSolicitud: 90L, idSubetapa: '1.3', estado: 'EN_PROCESO']]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla == 'tb_validacion_kyc') kycGuardado = new LinkedHashMap<String, Object>(fila)
            1L
        }

        @Override
        void avanzarEtapa(Long idSolicitud, String sub, String titulo, String detalle = null, String actor = 'Sistema', boolean visibleSocio = true) {}

        @Override
        void auditar(String usuario, String accion, String entidad, Object idEntidad, String detalle, String ip) {}
    }

    @Test
    void guardiaSimuladorPermiteDesarrolloYUatYBloqueaProduccion() {
        assertEquals(['simulador'], GuardiaSimulador.getAnnotation(Profile).value() as List)
        assertEquals(['simulador'], SimuladorController.getAnnotation(Profile).value() as List)

        // Desarrollo y UAT arrancan normalmente
        ['desarrollo', 'uat'].each { String ent ->
            def env = new MockEnvironment().withProperty('pjl.entorno', ent)
            assertNotNull(new GuardiaSimulador(env))
        }

        // pjl.entorno en produccion/prod/production impide el arranque
        GuardiaSimulador.PRODUCTIVOS.each { String prod ->
            def env = new MockEnvironment().withProperty('pjl.entorno', prod)
            assertThrows(IllegalStateException) { new GuardiaSimulador(env) }
        }

        // Perfil activo produccion/prod/production también impide el arranque aunque pjl.entorno sea uat
        GuardiaSimulador.PRODUCTIVOS.each { String prod ->
            def env = new MockEnvironment().withProperty('pjl.entorno', 'uat')
            env.setActiveProfiles('simulador', prod)
            assertThrows(IllegalStateException) { new GuardiaSimulador(env) }
        }
    }

    @Test
    void sinPerfilOConUnEntornoDesconocidoNoArranca() {
        def comprobar = { String entorno, String... perfiles ->
            def env = new MockEnvironment()
            if (entorno != null) env.setProperty('pjl.entorno', entorno)
            env.setActiveProfiles(perfiles)
            GuardiaEntorno.comprobar(env)
        }
        comprobar(null, 'simulador'); comprobar('uat-local', 'simulador'); comprobar('PRODUCCION', 'produccion'); comprobar('uat', 'uat')
        assertTrue(assertThrows(IllegalStateException) { comprobar('desarrollo') }.message.contains('SPRING_PROFILES_ACTIVE'))
        ['produccoin', 'qa', ' produccion'].each { String e ->
            assertTrue(assertThrows(IllegalStateException) { comprobar(e, 'simulador') }.message.contains('PJL_ENTORNO'), e)
            assertThrows(IllegalStateException) { new GuardiaSimulador(new MockEnvironment().withProperty('pjl.entorno', e)) }
        }
        assertThrows(IllegalStateException) { comprobar('uat', 'produccoin') }
    }

    /** La guardia se aplica al arrancar la aplicación, antes que cualquier otro componente. */
    @Test
    void laAplicacionSinPerfilSeDetieneConUnMensajeClaro() {
        def e = assertThrows(Exception) {
            new SpringApplicationBuilder(CoreApiApplication).logStartupInfo(false).run('--server.port=0', '--spring.main.banner-mode=off').close()
        }
        Throwable raiz = e
        while (raiz.cause) raiz = raiz.cause
        assertTrue(raiz.message.contains('SPRING_PROFILES_ACTIVE'), raiz.message)
    }

    @Test
    void simuladorUatRespondeRegistroCivilBuroListasYEsbIdempotente(@TempDir Path tempDir) {
        def sim = new SimuladorController(tempDir.toString())

        Map rc = sim.registroCivil(CEDULA)
        assertNotNull(rc.codigoDactilar)
        assertEquals(BiometriaWebAuthnServicio.codigoDactilarSimulado(CEDULA), rc.codigoDactilar)

        // Buró responde 200 normalmente y 404 al marcar sin historial
        assertEquals(200, sim.buro(CEDULA).statusCode.value())
        sim.marcarHistorial(CEDULA, [existe: false])
        assertEquals(404, sim.buro(CEDULA).statusCode.value())
        sim.marcarHistorial(CEDULA, [existe: true])
        assertEquals(200, sim.buro(CEDULA).statusCode.value())

        // Override UAT de listas PLA/FT y restauración
        sim.marcarListas(CEDULA, [uafe: 'NO_SATISFACTORIO'])
        assertEquals('NO_SATISFACTORIO', sim.listas(CEDULA).uafe)
        sim.marcarListas(CEDULA, [uafe: 'SATISFACTORIO', ofac: 'SATISFACTORIO', onu: 'SATISFACTORIO'])
        assertEquals('SATISFACTORIO', sim.listas(CEDULA).uafe)

        // ESB simulado idempotente por id CloudEvents
        Map ev = [id: 'evt-al83-1', specversion: '1.0', type: 'ec.coop.pjl.credito.DatosConsolidados.v1',
                  subject: '90', time: '2026-12-29T00:00:00Z']
        def primero = sim.recibirEvento(ev, 'evt-al83-1')
        def segundo = sim.recibirEvento(ev, 'evt-al83-1')
        assertEquals(202, primero.statusCode.value())
        assertFalse(primero.body.duplicado as boolean)
        assertEquals(200, segundo.statusCode.value())
        assertTrue(segundo.body.duplicado as boolean)
    }

    @Test
    void validarIdentidadRechazaDactilarErroneo422Ausente502YSinPersistirCodigoNiHash() {
        String dactilarEsperado = BiometriaWebAuthnServicio.codigoDactilarSimulado(CEDULA)
        String dactilarErroneo = dactilarEsperado == 'A1234B5678' ? 'Z9876Y5432' : 'A1234B5678'
        Map rcActual = [
            estadoCedula: 'VIGENTE', nombre: 'PEREZ LOPEZ ANA MARIA',
            fechaNacimiento: '1992-06-10', codigoDactilar: dactilarEsperado,
        ]

        def bd = new BdKycSimulador()
        def externos = new ServiciosExternosCliente('http://127.0.0.1:9', new PoliticaIntegracion(100, 100, 0, 0)) {
            @Override
            Map registroCivil(String cedula) { rcActual }

            @Override
            Map listasRestrictivas(String cedula) { [uafe: 'SATISFACTORIO', ofac: 'SATISFACTORIO', onu: 'SATISFACTORIO'] }
        }
        def servicio = new SolicitudServicio(bd, new SolicitudRepositorio(bd), new SocioRepositorio(bd),
                null, null, null, externos, null, null, null, null)

        // 1) Código dactilar erróneo → 422 CODIGO_DACTILAR_INVALIDO
        ErrorNegocio err422 = assertThrows(ErrorNegocio) {
            servicio.validarIdentidad(90L, [codigoDactilar: dactilarErroneo])
        }
        assertEquals(422, err422.estado.value())
        assertEquals(CodigoError.CODIGO_DACTILAR_INVALIDO, err422.codigo)
        assertNull(bd.kycGuardado)

        // 2) Registro Civil sin código dactilar → 502 SERVICIO_NO_DISPONIBLE
        rcActual = [estadoCedula: 'VIGENTE', nombre: 'PEREZ LOPEZ ANA MARIA', fechaNacimiento: '1992-06-10']
        ErrorNegocio err502 = assertThrows(ErrorNegocio) {
            servicio.validarIdentidad(90L, [codigoDactilar: dactilarEsperado])
        }
        assertEquals(502, err502.estado.value())
        assertEquals('SERVICIO_NO_DISPONIBLE', err502.codigo)
        assertNull(bd.kycGuardado)

        // 3) Código dactilar válido → APROBADO sin persistir código ni hash
        rcActual = [
            estadoCedula: 'VIGENTE', nombre: 'PEREZ LOPEZ ANA MARIA',
            fechaNacimiento: '1992-06-10', codigoDactilar: dactilarEsperado,
        ]
        Map ok = servicio.validarIdentidad(90L, [codigoDactilar: dactilarEsperado])
        assertEquals('APROBADO', ok.resultado)
        assertNotNull(bd.kycGuardado)
        assertTrue(bd.kycGuardado.codigo_dactilar_validado as boolean)
        assertNull(bd.kycGuardado.codigo_dactilar_hash)
        assertFalse(bd.kycGuardado.values().any { it?.toString()?.contains(dactilarEsperado) })
    }
}
