package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertTrue
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

import ec.coop.pjl.credito.config.ManejoErrores
import ec.coop.pjl.credito.control.AccesosDenegados
import ec.coop.pjl.credito.control.AuditoriaSeguridad
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.MetricasSeguridad
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.frontera.CarteraController
import ec.coop.pjl.credito.frontera.Lectura
import ec.coop.pjl.credito.frontera.PanelController
import ec.coop.pjl.credito.frontera.RegistroLecturas
import ec.coop.pjl.credito.frontera.SolicitudController
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.PoliticaIntegracion
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.mock.web.MockFilterChain
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Cada lectura de datos personales por el personal deja una fila, sin el dato, y los 403 quedan anotados con tope. */
class LecturasAuditadasTest {

    static class BdConBitacora extends AlcancePersonalTest.BdDeOtraAgencia {
        // La clase base los nombra en sus campos y Groovy los busca en la clase real
        static final Long OTRO_GESTOR = AlcancePersonalTest.OTRO_GESTOR
        static final String CEDULA = AlcancePersonalTest.CEDULA
        final List<Map> filas = []
        boolean sinBitacora = false

        @Override
        Long insertar(String tabla, Map<String, Object> fila, String columnaId = null) {
            if (tabla != 'tb_auditoria') return super.insertar(tabla, fila, columnaId)
            if (sinBitacora) throw new DataAccessResourceFailureException('sin conexión')
            filas << fila
            1L
        }
    }

    final BdConBitacora bd = new BdConBitacora()
    final SimpleMeterRegistry registro = new SimpleMeterRegistry()
    final MetricasSeguridad metricas = new MetricasSeguridad(registro)
    MockMvc mvc

    @BeforeEach
    void preparar() {
        def solicitudes = new SolicitudRepositorio(bd)
        def creditos = new CarteraRepositorio(bd)
        def catalogo = new CatalogoRepositorio(bd)
        def socios = new SocioRepositorio(bd)
        def core = new CoreBancarioCliente('http://core.test', new PoliticaIntegracion(100, 100, 0, 0)) {
            @Override
            Map socio(String cedula) { [nombres: 'MARIA', agencia: 'Catamayo', cuentas: []] }
        }
        def servicio = new SolicitudServicio(bd, solicitudes, socios, catalogo, null, core, null, null, null, null, null)
        def lecturas = new RegistroLecturas(new AuditoriaSeguridad(bd, null))
        lecturas.metricas = metricas
        mvc = MockMvcBuilders.standaloneSetup(new SolicitudController(servicio, solicitudes),
                new CarteraController(new CarteraServicio(bd, creditos, catalogo, socios, core), creditos),
                new PanelController(catalogo, creditos, solicitudes, core, socios))
                .setControllerAdvice(new ManejoErrores(), lecturas).build()
        AlcancePersonalTest.entrar('ANALISTA', 'Loja Centro', 30L)
    }

    @AfterEach
    void limpiar() { SecurityContextHolder.clearContext() }

    private int pedir(String ruta) { mvc.perform(get("/api/v1${ruta}")).andReturn().response.status }

    private double lecturas(String tipo) { registro.get('pjl_lecturas_datos').tag('tipo', tipo).counter().count() }

    private Map unica(String ruta) {
        bd.filas.clear()
        assertEquals(200, pedir(ruta), ruta)
        assertEquals(1, bd.filas.size(), "${ruta}: ${bd.filas}")
        String texto = bd.filas[0].toString()
        ['MARIA', 'María', AlcancePersonalTest.CEDULA, 'Jim', '@'].each { assertTrue(!texto.contains(it), texto) }
        bd.filas[0]
    }

    private static List resumen(Map f) { [f.usuario, f.accion, f.entidad, f.id_entidad, f.detalle, f.ip_origen] }

    @Test
    void abrirUnExpedienteCreaExactamenteUnaFila() {
        assertEquals(['analista.uno', 'CONSULTA_EXPEDIENTE', 'SOLICITUD', '1', 'filas=1', '127.0.0.1'], resumen(unica('/solicitudes/1')))
        assertEquals(1d, lecturas('expediente'))
    }

    @Test
    void fichaCreditoYListadosQuedanAnotadosSinElDatoNiLoBuscado() {
        assertEquals(['CONSULTA_SOCIO', 'SOCIO', '7'], resumen(unica("/core/socios/${AlcancePersonalTest.CEDULA}"))[1..3])
        assertEquals(['CONSULTA_CREDITO', 'CREDITO', '1'], resumen(unica('/cartera/1'))[1..3])
        // El listado sin parámetro «id» no encuentra filas en la base falsa: cero filas también deja constancia
        assertEquals(['CONSULTA_BANDEJA', 'SOLICITUD', null, 'filas=0'], resumen(unica('/solicitudes?q=Jim'))[1..4])
        assertEquals(['CONSULTA_CARTERA', 'CREDITO'], resumen(unica('/cartera?q=Jim'))[1..2])
        assertEquals([1d, 1d, 2d], ['socio', 'credito', 'listado'].collect { lecturas(it) })
    }

    @Test
    void unSocioQueSoloEstaEnElCoreQuedaIdentificadoSinSuCedula() {
        AlcancePersonalTest.entrar('ANALISTA', 'Catamayo', 30L)
        def fila = resumen(unica('/core/socios/1100000007'))
        assertEquals(['CONSULTA_SOCIO', 'SOCIO', null, 'filas=1; sin ficha, cédula 11******07'], fila[1..4])
    }

    @Test
    void loQueNoSeEntregaNoSeAnotaComoLectura() {
        assertEquals(404, pedir('/solicitudes/999'))
        assertEquals(200, pedir('/panel'), 'un panel sin nombres de socios no es una lectura de sus datos')
        assertEquals([], bd.filas)
        assertEquals(0d, lecturas('listado'))
    }

    @Test
    void sinBitacoraNoSeEntregaElDato() {
        bd.sinBitacora = true
        def r = mvc.perform(get('/api/v1/solicitudes/1')).andReturn().response
        assertEquals(503, r.status)
        assertTrue(!r.contentAsString.contains('Catamayo'), r.contentAsString)
    }

    /** Un GET nuevo para el personal declara su lectura o se anota aquí, con el motivo. */
    @Test
    void todaConsultaDelPersonalDeclaraSuLectura() {
        List<String> sinDatosDeSocios = [
                'AuthController.yo', 'AuthController.demo', 'PanelController.etapas', 'PanelController.productos', 'CarteraController.gestores',
                'CarteraController.provisiones', 'ReporteController.diarios', 'ReporteController.diario', 'ReporteController.backtesting',
                'ParametroController.listar', 'OperacionesController.mensajes']
        def escaner = new ClassPathScanningCandidateComponentProvider(false)
        escaner.addIncludeFilter(new AnnotationTypeFilter(RestController))
        List<String> sinDeclarar = escaner.findCandidateComponents('ec.coop.pjl.credito.frontera')
                .collect { LecturasAuditadasTest.classLoader.loadClass(it.beanClassName) }
                .findAll { !(it.simpleName in ['MovilController', 'BiometriaController', 'InformacionController', 'TextoController']) }
                .collectMany { Class c ->
                    c.declaredMethods.findAll { it.getAnnotation(GetMapping) && !it.getAnnotation(Lectura) }.collect { "${c.simpleName}.${it.name}".toString() }
                }
        assertEquals([], (sinDeclarar - sinDatosDeSocios).toSorted())
    }

    @Test
    void losAccesosDenegadosSeAnotanConTopePorUsuarioEIp() {
        def accesos = new AccesosDenegados(new AuditoriaSeguridad(bd, null), new BloqueoAcceso(bd, 15, 30))
        accesos.metricas = metricas
        30.times { accesos.registrar('cobranza.uno', 'GET', "/api/v1/core/socios/${AlcancePersonalTest.CEDULA}", '10.0.0.1') }
        assertEquals(AccesosDenegados.MAX_FILAS, bd.filas.size())
        assertEquals(['cobranza.uno', 'ACCESO_DENEGADO', 'RUTA', null, 'GET /api/v1/core/socios/11******52', '10.0.0.1'], resumen(bd.filas[0]))
        accesos.registrar('asesor.uno', 'GET', '/api/v1/cartera', '10.0.0.1')
        assertEquals(AccesosDenegados.MAX_FILAS + 1, bd.filas.size())
        assertEquals(31d, registro.get('pjl_accesos_denegados').counter().count())
    }
}
