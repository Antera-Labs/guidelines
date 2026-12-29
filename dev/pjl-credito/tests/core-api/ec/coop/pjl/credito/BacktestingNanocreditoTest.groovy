package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.control.BacktestingNano
import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.ReporteServicio
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.frontera.ReporteController
import org.aopalliance.intercept.MethodInterceptor
import org.aopalliance.intercept.MethodInvocation
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt

import java.time.Instant

/**
 * US-38 (AL-64): verifica el backtesting del Nanocrédito por nivel (Oro, Plata, Bronce),
 * enfoque mujer cabeza de hogar y diagnósticos, la consulta de solo lectura excluyendo
 * nano-digital-v2-sin-pd en ReporteServicio, y el control de acceso por rol en ReporteController.
 */
class BacktestingNanocreditoTest {

    static class BdBacktesting extends Bd {
        String sqlConsultado
        Map parametrosConsulta
        int escrituras

        BdBacktesting() { super(null) }

        @Override
        List<Map<String, Object>> lista(String sql, Map p = [:]) {
            if (sql.contains('FROM tb_credito c JOIN tb_evaluacion e')) {
                sqlConsultado = sql
                parametrosConsulta = p
                return [
                    [monto: 400.0G, plazoMeses: 6, tna: 0.156G, pd: 0.04G, puntaje: 90, lgd: 0.45G, cabezaHogar: true, mora: 0],
                    [monto: 250.0G, plazoMeses: 4, tna: 0.156G, pd: 0.08G, puntaje: 78, lgd: 0.45G, cabezaHogar: false, mora: 0],
                    [monto: 120.0G, plazoMeses: 3, tna: 0.220G, pd: 0.15G, puntaje: 65, lgd: 0.65G, cabezaHogar: true, mora: 0],
                ]
            }
            []
        }

        @Override
        int ejecutar(String sql, Map p = [:]) { escrituras++; 1 }

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) { escrituras++; 1L }
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private static void autenticar(String rol) {
        Jwt jwt = Jwt.withTokenValue('tok')
                .header('alg', 'RS256')
                .subject("usr.${rol.toLowerCase()}")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim('rol', rol)
                .claim('nombre', "Usuario ${rol}")
                .claim('idUsuario', 5L)
                .build()
        SecurityContextHolder.context.authentication = SeguridadConfig.convertir(jwt)
    }

    @Test
    void calculaAgregadosPorNivelCabezaHogarYLosCuatroDiagnosticos() {
        Map prod = MotorScoringTest.producto25()

        // 1) SIN_DATOS
        Map vacio = BacktestingNano.calcular([], prod)
        assertEquals('SIN_DATOS', (vacio.diagnostico as Map).codigo)
        assertEquals(0, (vacio.total as Map).operaciones)

        // 2) CALIBRADO (A/E <= 1.10 y mora monótona Oro <= Plata <= Bronce)
        List<Map> calibradoOps = [
            [monto: 400.0d, plazoMeses: 6, tna: 0.156d, pd: 0.05d, puntaje: 90, lgd: 0.45d, cabezaHogar: true, mora: 0d],
            [monto: 250.0d, plazoMeses: 4, tna: 0.156d, pd: 0.10d, puntaje: 78, lgd: 0.45d, cabezaHogar: false, mora: 0d],
            [monto: 100.0d, plazoMeses: 3, tna: 0.220d, pd: 0.50d, puntaje: 65, lgd: 0.65d, cabezaHogar: true, mora: 0d],
        ]
        Map cal = BacktestingNano.calcular(calibradoOps, prod)
        assertEquals('CALIBRADO', (cal.diagnostico as Map).codigo)
        assertEquals(['ORO', 'PLATA', 'BRONCE'], (cal.niveles as List<Map>)*.nivel)
        assertEquals(3, (cal.total as Map).operaciones)
        assertEquals(2, (cal.cabezaHogar as List<Map>).find { it.cabezaHogar == true }.operaciones)
        assertEquals(1, (cal.cabezaHogar as List<Map>).find { it.cabezaHogar == false }.operaciones)

        // 3) SUBESTIMA_PERDIDA (A/E > 1.15)
        List<Map> subestimaOps = [
            [monto: 300.0d, plazoMeses: 4, tna: 0.156d, pd: 0.04d, puntaje: 90, lgd: 0.45d, cabezaHogar: false, mora: 1d],
        ]
        Map sub = BacktestingNano.calcular(subestimaOps, prod)
        assertEquals('SUBESTIMA_PERDIDA', (sub.diagnostico as Map).codigo)
        assertTrue(((sub.total as Map).razonAE as BigDecimal) > 1.15G)

        // 4) REVISAR_MONOTONIA (A/E <= 1.10 pero mora de ORO > mora de PLATA)
        List<Map> noMonotonoOps = [
            [monto: 100.0d, plazoMeses: 4, tna: 0.156d, pd: 0.90d, puntaje: 90, lgd: 0.45d, cabezaHogar: false, mora: 1d],
            [monto: 100.0d, plazoMeses: 4, tna: 0.156d, pd: 0.90d, puntaje: 78, lgd: 0.45d, cabezaHogar: false, mora: 0d],
        ]
        Map noMon = BacktestingNano.calcular(noMonotonoOps, prod)
        assertEquals('REVISAR_MONOTONIA', (noMon.diagnostico as Map).codigo)
    }

    @Test
    void reporteServicioSoloLeeYExcluyeModeloSinPd() {
        def bd = new BdBacktesting()
        Map prod = MotorScoringTest.producto25()
        def catalogo = new CatalogoRepositorio(bd) {
            @Override
            List<Map> tarifario() { [prod] }
        }
        def servicio = new ReporteServicio(bd, catalogo)

        Map r = servicio.backtestingNanocredito()
        assertNotNull(r)
        assertEquals(0, bd.escrituras, 'El backtesting solo debe leer resultados guardados')
        assertTrue(bd.sqlConsultado.contains('e.modelo <> :sinPd'))
        assertEquals(MotorNanocredito.MODELO_SIN_PD, bd.parametrosConsulta.sinPd)
        assertEquals(3, (r.total as Map).operaciones)
    }

    @Test
    void reporteControllerExigePermisoYRechazaAsesorCon403() {
        def bd = new BdBacktesting()
        Map prod = MotorScoringTest.producto25()
        def catalogo = new CatalogoRepositorio(bd) {
            @Override
            List<Map> tarifario() { [prod] }
        }
        def servicio = new ReporteServicio(bd, catalogo)
        def proxy = new ProxyFactory(new ReporteController(servicio))
        proxy.proxyTargetClass = true
        def preAuth = new PreAuthorizeAuthorizationManager()
        proxy.addAdvice({ MethodInvocation inv ->
            if (inv.method.name != 'backtesting') return inv.proceed()
            def decision = preAuth.authorize({ SecurityContextHolder.context.authentication }, inv)
            if (decision != null && !decision.granted) {
                throw new AuthorizationDeniedException('Access Denied', decision)
            }
            inv.proceed()
        } as MethodInterceptor)
        ReporteController controlador = (ReporteController) proxy.proxy

        ['RIESGO', 'CARTERA', 'ANALISTA', 'COMITE', 'JEFE_AGENCIA', 'ADMIN'].each { String rol ->
            autenticar(rol)
            Map r = controlador.backtesting()
            assertFalse((r.niveles as List).empty)
        }

        ['ASESOR', 'SOCIO', 'COBRANZA'].each { String rolSinPermiso ->
            autenticar(rolSinPermiso)
            assertThrows(AuthorizationDeniedException) { controlador.backtesting() }
        }
    }
}
