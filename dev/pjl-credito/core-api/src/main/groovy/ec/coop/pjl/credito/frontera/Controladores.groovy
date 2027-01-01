package ec.coop.pjl.credito.frontera

import ec.coop.pjl.seguridad.CodigoError
import ec.coop.pjl.seguridad.Cedula
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.DerechosTitularServicio
import ec.coop.pjl.credito.control.InformacionServicio
import ec.coop.pjl.credito.control.ParametroServicio
import ec.coop.pjl.credito.control.RecuperacionClaveServicio
import ec.coop.pjl.credito.control.ReporteServicio
import ec.coop.pjl.credito.control.SesionServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.Alcance
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import org.springframework.core.env.Environment
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

import java.time.LocalDate

// =====================================================================
//  Autenticación
// =====================================================================
@RestController
@RequestMapping('/api/v1/auth')
class AuthController {

    final AutenticacionServicio auth
    final RecuperacionClaveServicio recuperacion
    final SocioRepositorio socios
    final Environment env
    final SesionServicio sesion

    AuthController(AutenticacionServicio auth, RecuperacionClaveServicio recuperacion, SocioRepositorio socios, Environment env, SesionServicio sesion) {
        this.sesion = sesion; this.auth = auth; this.recuperacion = recuperacion; this.socios = socios; this.env = env
    }

    /** Paso 1: pedir el enlace. La respuesta es la misma exista o no la cuenta. */
    @PostMapping('/recuperar')
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map recuperar(@RequestBody Map cuerpo) {
        recuperacion.solicitar(cuerpo.usuario as String)
        [mensaje: 'Si el usuario existe y tiene un correo registrado, te enviamos un enlace para crear una nueva clave.',
         minutos: recuperacion.minutos]
    }

    /** Paso 2: comprobar el enlace antes de mostrar el formulario. */
    @PostMapping('/recuperar/verificar')
    Map verificarEnlace(@RequestBody Map cuerpo) { recuperacion.verificar(cuerpo.token as String) }

    /** Paso 3: guardar la nueva clave. */
    @PostMapping('/recuperar/restablecer')
    Map restablecer(@RequestBody Map cuerpo) { recuperacion.restablecer(cuerpo.token as String, cuerpo.clave as String) }

    /** Enlace del aviso de bloqueo: quita el bloqueo sin cambiar la clave. */
    @PostMapping('/recuperar/desbloquear')
    Map desbloquear(@RequestBody Map cuerpo) { recuperacion.desbloquear(cuerpo.token as String) }

    @PostMapping('/login')
    Map login(@RequestBody Map cuerpo) { auth.login(cuerpo.usuario as String, cuerpo.clave as String, (cuerpo.app ?: 'web') as String) }

    /** Alarga una sesión en uso, hasta su duración máxima. */
    @PostMapping('/renovar')
    @PreAuthorize(Acceso.SESION)
    Map renovar() { sesion.renovar(UsuarioActual.jwt()) }

    /** Cierra la sesión en el servidor: dejan de valer todos los tokens de la cuenta, también en otros dispositivos. */
    @PostMapping('/salir')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Acceso.SESION)
    void salir() { sesion.salir(UsuarioActual.jwt()) }

    @GetMapping('/yo')
    @PreAuthorize(Acceso.SESION)
    Map yo() { auth.yo(UsuarioActual.jwt()) }

    /** Cambia la clave propia; las demás sesiones de la cuenta se cierran. */
    @PostMapping('/clave')
    @PreAuthorize(Acceso.SESION)
    Map cambiarClave(@RequestBody Map cuerpo) {
        auth.cambiarClave(UsuarioActual.jwt(), cuerpo.claveActual as String, cuerpo.claveNueva as String)
    }

    /** Cuentas de demostración (solo con el perfil simulador). */
    @GetMapping('/demo')
    Map demo() {
        if (!env.matchesProfiles('simulador')) throw ErrorNegocio.noEncontrado('El recurso')
        def socio = socios.porId(1L)
        String dactilar = socio?.cedula ? ec.coop.pjl.credito.control.BiometriaWebAuthnServicio.codigoDactilarSimulado(socio.cedula as String) : null
        [clave: 'Pjl.2026', personal: socios.personalDemo(),
         socio: [usuario: socio?.cedula, nombre: "${socio?.nombres} ${socio?.apellidoPaterno}".toString(), codigoDactilar: dactilar],
         buzon: env.getProperty('pjl.recuperacion.buzon-desarrollo')]
    }
}

// =====================================================================
//  Información de la nube privada (pública)
// =====================================================================
@RestController
@RequestMapping('/api/v1/info')
class InformacionController {

    final InformacionServicio info

    InformacionController(InformacionServicio info) { this.info = info }

    @GetMapping('/productos') Map productos() { info.productos() }

    @GetMapping('/agencias') Map agencias() { info.agencias() }

    @GetMapping('/avisos') Map avisos() { info.avisos() }

    @PostMapping('/simulacion')
    Map simular(@RequestBody Map c) {
        info.simular(Montos.identificador(c.idProducto, 'producto'), Montos.leer(c.monto, 'monto'), Montos.entero(c.plazoMeses, 'plazo'))
    }
}

// =====================================================================
//  Web Trx (personal): panel, catálogos, solicitudes
// =====================================================================
@RestController
@RequestMapping('/api/v1')
class PanelController {

    final CatalogoRepositorio catalogo
    final CarteraRepositorio cartera
    final SolicitudRepositorio solicitudes
    final CoreBancarioCliente core
    final SocioRepositorio socios

    PanelController(CatalogoRepositorio catalogo, CarteraRepositorio cartera, SolicitudRepositorio solicitudes, CoreBancarioCliente core, SocioRepositorio socios) {
        this.catalogo = catalogo; this.cartera = cartera; this.solicitudes = solicitudes; this.core = core; this.socios = socios
    }

    /** Totales para todo el personal; las filas con nombres de socios, solo para los roles que abren ese detalle. */
    @Lectura(tipo = 'listado', accion = 'CONSULTA_PANEL', entidad = 'PANEL', listas = ['alertas', 'recientes'])
    @GetMapping('/panel')
    @PreAuthorize(Acceso.PERSONAL)
    Map panel() {
        String rol = UsuarioActual.rol()
        [indicadores: catalogo.indicadores(), etapas: catalogo.kpiEtapas(),
         alertas: Acceso.permite(Acceso.CARTERA, rol) ? cartera.alertas().take(6) : [],
         recientes: Acceso.permite(Acceso.EXPEDIENTE, rol) ? solicitudes.bandeja([activas: true, limite: 6]) : []]
    }

    @PreAuthorize(Acceso.PERSONAL)
    @GetMapping('/catalogos/etapas') List<Map> etapas() { catalogo.etapas() }

    @PreAuthorize(Acceso.PERSONAL)
    @GetMapping('/catalogos/productos') List<Map> productos() { catalogo.tarifario() }

    /** Prellenado del formulario: datos del core (API) + ficha local + estado LOPDP. */
    @Lectura(tipo = 'socio', accion = 'CONSULTA_SOCIO', entidad = 'SOCIO')
    @GetMapping('/core/socios/{cedula}')
    @PreAuthorize(Acceso.CORE)
    Map socio(@PathVariable String cedula) {
        if (!Cedula.valida(cedula)) throw ErrorNegocio.regla('La cédula no es válida.')
        // La agencia sale de la ficha y, si aún no existe, del core
        Map local = socios.porCedula(cedula)
        if (local && !Alcance.incluyeAgencia(local.agencia)) throw ErrorNegocio.noEncontrado('El socio')
        Map c = core.socio(cedula)
        if ((!c && !local) || (!local && !Alcance.incluyeAgencia(c.agencia))) throw ErrorNegocio.noEncontrado('El socio')
        [core: c, ficha: local, consentimiento: local ? socios.consentimientoVigente(local.idSocio as Long, SocioRepositorio.VERSION_CONSENTIMIENTO) : null]
    }
}

@RestController
@RequestMapping('/api/v1/solicitudes')
class SolicitudController {

    final SolicitudServicio servicio
    final SolicitudRepositorio repo

    SolicitudController(SolicitudServicio servicio, SolicitudRepositorio repo) { this.servicio = servicio; this.repo = repo }

    @Lectura(tipo = 'listado', accion = 'CONSULTA_BANDEJA', entidad = 'SOLICITUD')
    @GetMapping
    @PreAuthorize(Acceso.EXPEDIENTE)
    List<Map> bandeja(@RequestParam Map<String, String> f) {
        repo.bandeja([etapa: Montos.entero(f.etapa ?: null, 'etapa'), estado: f.estado, q: f.q, activas: f.activas == 'true', limite: Montos.entero(f.limite ?: null, 'límite')])
    }

    @PreAuthorize(Acceso.EXPEDIENTE)
    @Lectura(tipo = 'expediente', accion = 'CONSULTA_EXPEDIENTE', entidad = 'SOLICITUD')
    @GetMapping('/{id}') Map expediente(@PathVariable Long id) { servicio.expedienteCompleto(id) }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA')")
    Map crear(@RequestBody Map f) { servicio.crear(f, 'AGENCIA') }

    /** SD-05 [cliente rechaza]: PATCH con estado DESISTIDA; la solicitud se cierra. */
    @PatchMapping('/{id}')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','OPERACIONES')")
    Map desistir(@PathVariable Long id, @RequestBody Map d) { servicio.desistir(id, d) }

    /**
     * SD-01 · CU-1.2 (SAD v12 / ADR 0009): cédula, datos civiles y código dactilar obligatorio contra
     * Registro Civil (422 CODIGO_DACTILAR_INVALIDO con reintento si no coincide) y listas PLA/FT
     * (422 BLOQUEADA_PLA_FT si hay coincidencia).
     */
    @PostMapping('/{id}/kyc')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA')")
    ResponseEntity<Map> kyc(@PathVariable Long id, @RequestBody(required = false) Map datos) {
        Map r = servicio.validarIdentidad(id, datos ?: [:])
        if (!r.bloqueada) return ResponseEntity.ok(r)
        ResponseEntity.unprocessableEntity().body(r + [codigo: CodigoError.BLOQUEADA_PLA_FT,
                                                       mensaje: 'Solicitud bloqueada y derivada a Cumplimiento por coincidencia en listas PLA/FT.'])
    }

    /** CU-1.2: el Jefe de Agencia autoriza nuevos intentos de código dactilar cuando se agotaron; exige motivo y queda auditado. */
    @PostMapping('/{id}/kyc/desbloqueo')
    @PreAuthorize("hasRole('JEFE_AGENCIA')")
    Map desbloquearKyc(@PathVariable Long id, @RequestBody Map d) { servicio.desbloquearDactilar(id, d) }

    /** CU-1.2: Cumplimiento descarta o confirma una coincidencia en listas, con motivo. */
    @PutMapping('/{id}/cumplimiento')
    @PreAuthorize("hasRole('CUMPLIMIENTO')")
    Map cumplimiento(@PathVariable Long id, @RequestBody Map d) { servicio.resolverCumplimiento(id, d) }

    /** CU-1.2: el Jefe de Agencia corrige la fecha de nacimiento con la del Registro Civil antes de aprobar la identidad. */
    @PutMapping('/{id}/fecha-nacimiento')
    @PreAuthorize("hasRole('JEFE_AGENCIA')")
    Map fechaNacimiento(@PathVariable Long id, @RequestBody Map d) { servicio.corregirFechaNacimiento(id, d) }

    /** SD-01 · CU-1.3: carga documental al expediente digital → 201 Created; con RESPALDO_GARANTIA, la garantía y su valor. */
    @PostMapping(path = '/{id}/documentos', consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA')")
    List<Map> documento(@PathVariable Long id, @RequestParam String tipo, @RequestParam MultipartFile archivo,
                        @RequestParam(required = false) String garantia, @RequestParam(required = false) String valorGarantia) {
        BigDecimal valor = Montos.leer(valorGarantia?.trim() ?: null, 'valor de la garantía')
        servicio.exigirSinInteres(id)
        servicio.registrarDocumento(id, tipo, archivo, garantia, valor)
    }

    /** SD-01 · CU-1.3: otra persona valida o rechaza el documento (403 si lo cargó ella misma); el rechazo exige observación. */
    @PutMapping('/{id}/documentos/{idDocumento}/revision')
    @PreAuthorize("hasAnyRole('ANALISTA','OPERACIONES')")
    List<Map> revisar(@PathVariable Long id, @PathVariable Long idDocumento, @RequestBody Map d) {
        servicio.exigirSinInteres(id)
        servicio.revisarDocumento(id, idDocumento, d)
    }

    @Lectura(tipo = 'documento')
    @GetMapping('/{id}/documentos/{idDocumento}/archivo')
    @PreAuthorize(Acceso.EXPEDIENTE)
    ResponseEntity<byte[]> archivo(@PathVariable Long id, @PathVariable Long idDocumento) {
        Map a = servicio.descargarDocumento(id, idDocumento)
        ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(a.mime as String))
                // El nombre ya se limpió a ASCII al subirlo ([\w.\- ]).
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(a.nombre as String).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(a.contenido as byte[])
    }

    /** SD-02 · CU-2.1: datos internos del core. */
    @PostMapping('/{id}/datos-internos')
    @PreAuthorize("hasRole('ANALISTA')")
    Map datosInternos(@PathVariable Long id) { servicio.validarDatosInternos(id) }

    /**
     * SD-02 · CU-2.2 y CU-2.3 (re-verifica el consentimiento LOPDP; buró y SB/SEPS en paralelo) → datos consolidados.
     * El evento DatosConsolidados dispara SD-03 y CU-4.1 en segundo plano; la respuesta incluye su resultado solo si ya
     * existe: el cliente vuelve a consultar el expediente hasta que haya dictamen.
     */
    @PostMapping('/{id}/datos-externos')
    @PreAuthorize("hasRole('ANALISTA')")
    Map datosExternos(@PathVariable Long id) {
        servicio.validarDatosExternos(id)
        servicio.conResultado(id)
    }
}

// =====================================================================
//  Decisión crediticia (SD-04 · CU-04)
// =====================================================================
@RestController
@RequestMapping('/api/v1/decisiones')
class DecisionController {

    final SolicitudServicio servicio

    DecisionController(SolicitudServicio servicio) { this.servicio = servicio }

    /** CU-4.2: el analista deriva el caso al comité (zona gris o monto alto). */
    @PostMapping('/{id}/comite')
    @PreAuthorize("hasAnyRole('ANALISTA','RIESGO')")
    Map derivar(@PathVariable Long id, @RequestBody(required = false) Map d) { servicio.derivarComite(id, d) }

    /** CU-4.2: fallo del comité con acta y votos. */
    @PutMapping('/{id}/comite/fallo')
    @PreAuthorize("hasRole('COMITE')")
    Map fallo(@PathVariable Long id, @RequestBody Map r) { servicio.resolverComite(id, r) }

    /** CU-4.3: tasa según el riesgo, plazo, cupo y garantías. Solo el analista: quien aprueba no fija también la oferta. */
    @PutMapping('/{id}/condiciones')
    @PreAuthorize("hasRole('ANALISTA')")
    Map condiciones(@PathVariable Long id, @RequestBody(required = false) Map c) { servicio.definirCondiciones(id, c) }
}

// =====================================================================
//  Formalización y desembolso (SD-05 · CU-05)
// =====================================================================
@RestController
@RequestMapping('/api/v1')
class FormalizacionController {

    final SolicitudServicio servicio

    FormalizacionController(SolicitudServicio servicio) { this.servicio = servicio }

    /** CU-5.1 Validar expediente (SD-05): aprobación, ficha del socio en el core y declaraciones PEPS; 409 si hay inconsistencias. */
    @PostMapping('/formalizaciones/validar')
    @PreAuthorize("hasRole('OPERACIONES')")
    Map validar(@RequestBody Map f) { servicio.validarExpediente(idSolicitud(f)) }

    /** CU-5.2 [cliente acepta]: operación según su tipo, contrato, pagaré, garantías y firmas. */
    @PostMapping('/formalizaciones')
    @PreAuthorize("hasRole('OPERACIONES')")
    Map formalizar(@RequestBody Map f) {
        Long id = idSolicitud(f)
        servicio.actualizarConsultasAlFormalizar(id, f)     // fuera de la transacción de la formalización
        servicio.formalizar(id, f)
    }

    /** CU-5.3: acredita en el core (débito de desgravamen) y genera la tabla de amortización → 201 Created. */
    @PostMapping('/desembolsos')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERACIONES')")
    Map desembolsar(@RequestBody Map d) { servicio.desembolsar(idSolicitud(d)) }

    /** CU-5.3: el Jefe de Agencia legaliza y carga el pagaré al cierre del día (complementa SD-05; no figura en la Tabla 7.3). */
    @PutMapping('/desembolsos/{id}/legalizacion')
    @PreAuthorize("hasRole('JEFE_AGENCIA')")
    Map legalizar(@PathVariable Long id) { servicio.legalizar(id) }

    private static Long idSolicitud(Map m) {
        if (!(m?.idSolicitud)) throw ErrorNegocio.regla('Indica la solicitud (idSolicitud).')
        Montos.identificador(m.idSolicitud, 'solicitud')
    }
}

// =====================================================================
//  Cartera, cobranza y provisiones (CU-06)
// =====================================================================
@RestController
@RequestMapping('/api/v1')
class CarteraController {

    final CarteraServicio servicio
    final CarteraRepositorio repo

    CarteraController(CarteraServicio servicio, CarteraRepositorio repo) { this.servicio = servicio; this.repo = repo }

    @Lectura(tipo = 'listado', accion = 'CONSULTA_CARTERA', entidad = 'CREDITO')
    @GetMapping('/cartera')
    @PreAuthorize(Acceso.CARTERA)
    List<Map> cartera(@RequestParam Map<String, String> f) {
        repo.cartera([estado: f.estado, fase: f.fase, categoria: f.categoria, asesor: f.asesor, q: f.q, enMora: f.enMora == 'true', incluirCancelados: f.incluirCancelados == 'true'])
    }

    @PreAuthorize(Acceso.CARTERA)
    @Lectura(tipo = 'credito', accion = 'CONSULTA_CREDITO', entidad = 'CREDITO')
    @GetMapping('/cartera/{id}') Map credito(@PathVariable Long id) { servicio.detalle(id) }

    @PostMapping('/cartera/{id}/pagos')
    @PreAuthorize("hasRole('OPERACIONES')")
    Map pagar(@PathVariable Long id, @RequestBody Map p) {
        servicio.pagarVentanilla(id, Montos.leer(p.monto, 'monto'), p.comprobante as String, p.clave as String)
    }

    /** SD-06 · CU-6.2: el analista de cartera asigna el caso a un gestor. */
    @PostMapping('/cobranzas')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CARTERA')")
    Map asignar(@RequestBody Map a) { servicio.asignarCobranza(a) }

    /** SD-06 · CU-6.2: el gestor ejecuta la gestión (preventiva, temprana o judicial). */
    @PutMapping('/cobranzas/{id}')
    @PreAuthorize("hasAnyRole('COBRANZA','CARTERA')")
    Map ejecutar(@PathVariable Long id, @RequestBody Map g) { servicio.ejecutarCobranza(id, g) }

    @PreAuthorize(Acceso.ASIGNACION)
    @GetMapping('/cobranzas/gestores') List<Map> gestores() { repo.gestores() }

    /** CU-6.2: notificación presencial en domicilio (Lista LST_MORA_4M). */
    @PreAuthorize(Acceso.COBRANZA)
    @Lectura(tipo = 'listado')
    @GetMapping('/cobranzas/visitas') List<Map> visitas() { servicio.visitasCobranza() }

    // CU-6.1 Monitoreo y CU-6.3 Provisiones no exponen endpoints (SAD §7.4): los ejecuta el programador (SD-06).

    @PreAuthorize(Acceso.ALERTAS)
    @Lectura(tipo = 'listado', accion = 'CONSULTA_ALERTAS', entidad = 'ALERTA')
    @GetMapping('/alertas') List<Map> alertas() { repo.alertas() }

    @PostMapping('/alertas/{id}/atencion')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('COBRANZA','CARTERA','RIESGO')")
    void atender(@PathVariable Long id) { servicio.atenderAlerta(id) }

    @PreAuthorize(Acceso.PROVISIONES)
    @GetMapping('/provisiones') Map provisiones(@RequestParam(required = false) String periodo) { servicio.provisiones(periodo) }
}

// =====================================================================
//  Reportes de CU-6.3 (solo lectura: los genera el programador)
// =====================================================================
@RestController
@RequestMapping('/api/v1/reportes')
@PreAuthorize("hasAnyRole('CARTERA','RIESGO','ANALISTA','COMITE','JEFE_AGENCIA','ADMIN')")
class ReporteController {

    final ReporteServicio reportes

    ReporteController(ReporteServicio reportes) { this.reportes = reportes }

    @GetMapping('/diarios') List<Map> diarios() { reportes.diarios() }

    @GetMapping('/diarios/{fecha}')
    Map diario(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) { reportes.diario(fecha) }

    @GetMapping('/nanocredito/backtesting') Map backtesting() { reportes.backtestingNanocredito() }
}

// =====================================================================
//  Parámetros institucionales versionados (10 §A): propuesta, doble control y retiro
// =====================================================================
@RestController
@RequestMapping('/api/v1/parametros')
class ParametroController {

    final ParametroServicio parametros

    ParametroController(ParametroServicio parametros) { this.parametros = parametros }

    @GetMapping
    @PreAuthorize("hasAnyRole('RIESGO','ANALISTA','COMITE','OPERACIONES','ADMIN')")
    Map listar() { parametros.listar() }

    @PostMapping('/{codigo}/versiones')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('RIESGO','ADMIN')")
    Map proponer(@PathVariable String codigo, @RequestBody Map d) { parametros.proponer(codigo, d) }

    @PutMapping('/versiones/{id}/aprobacion')
    @PreAuthorize("hasRole('ADMIN')")
    Map resolver(@PathVariable Long id, @RequestBody Map d) { parametros.resolver(id, d) }

    @PutMapping('/versiones/{id}/retiro')
    @PreAuthorize("hasAnyRole('RIESGO','ADMIN')")
    Map retirar(@PathVariable Long id, @RequestBody Map d) { parametros.retirar(id, d) }
}

// =====================================================================
//  LOPDP: textos publicados, revocación en agencia y pedidos del titular
// =====================================================================
@RestController
@RequestMapping('/api/v1/textos')
class TextoController {

    final SocioRepositorio socios

    TextoController(SocioRepositorio socios) { this.socios = socios }

    /** Público: el aviso de privacidad y la autorización se leen antes de tener una sesión. */
    @GetMapping('/{tipo}')
    Map texto(@PathVariable String tipo) {
        Map t = tipo in ['AUTORIZACION', 'AVISO'] ? socios.texto(tipo) : null
        if (!t) throw ErrorNegocio.noEncontrado('El texto')
        t
    }
}

@RestController
@RequestMapping('/api/v1')
class PedidoTitularController {

    final DerechosTitularServicio derechos
    final ConsentimientoServicio consentimientos

    PedidoTitularController(DerechosTitularServicio derechos, ConsentimientoServicio consentimientos) {
        this.derechos = derechos; this.consentimientos = consentimientos
    }

    @PostMapping('/socios/{id}/consentimiento/revocacion')
    @PreAuthorize("hasAnyRole('ASESOR','JEFE_AGENCIA')")
    Map revocar(@PathVariable Long id, @RequestBody Map d) { consentimientos.revocarEnAgencia(id, d) }

    /** El servicio limita además lo que ve cada rol: el jefe, su agencia; el comité, las impugnaciones. */
    @Lectura(tipo = 'listado', accion = 'CONSULTA_PEDIDOS_TITULAR', entidad = 'PEDIDO_TITULAR')
    @GetMapping('/pedidos-titular')
    @PreAuthorize("hasAnyRole('CUMPLIMIENTO','JEFE_AGENCIA','COMITE')")
    List<Map> bandeja(@RequestParam(required = false) String estado) { derechos.bandeja(estado) }

    @PostMapping('/pedidos-titular')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ASESOR','JEFE_AGENCIA')")
    Map registrar(@RequestBody Map d) { derechos.registrarEnAgencia(d) }

    @PutMapping('/pedidos-titular/{id}/respuesta')
    @PreAuthorize("hasAnyRole('CUMPLIMIENTO','COMITE')")
    Map responder(@PathVariable Long id, @RequestBody Map d) { derechos.responder(id, d) }
}
