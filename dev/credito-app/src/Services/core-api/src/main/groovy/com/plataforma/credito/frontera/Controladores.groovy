package com.plataforma.credito.frontera

import com.plataforma.credito.frontera.PeticionesApi.*
import jakarta.validation.Valid
import jakarta.validation.Validator
import org.springframework.beans.factory.annotation.Autowired

import com.plataforma.credito.comun.Cedula
import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.comun.UsuarioActual
import com.plataforma.credito.control.AutenticacionServicio
import com.plataforma.credito.control.CarteraServicio
import com.plataforma.credito.control.InformacionServicio
import com.plataforma.credito.control.RecuperacionClaveServicio
import com.plataforma.credito.control.SolicitudServicio
import com.plataforma.credito.entidad.CarteraRepositorio
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.integracion.CoreBancarioCliente
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.env.Environment
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile

// =====================================================================
//  Autenticación
// =====================================================================
@RestController
@RequestMapping('/api/v1/auth')
class AuthController {

    final AutenticacionServicio auth
    final RecuperacionClaveServicio recuperacion
    AuthController(AutenticacionServicio auth, RecuperacionClaveServicio recuperacion) {
        this.auth = auth
        this.recuperacion = recuperacion
    }

    /** Paso 1: pedir el enlace. La respuesta es la misma exista o no la cuenta. */
    @PostMapping('/recuperar')
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map recuperar(@Valid @RequestBody UsuarioRecuperacion cuerpo) {
        recuperacion.solicitar(cuerpo.usuario)
        [mensaje: 'Si el usuario existe y tiene un correo registrado, te enviamos un enlace para crear una nueva clave.',
         minutos: recuperacion.minutos]
    }

    /** Paso 2: comprobar el enlace antes de mostrar el formulario. */
    @PostMapping('/recuperar/verificar')
    Map verificarEnlace(@Valid @RequestBody VerificarEnlace cuerpo) { recuperacion.verificar(cuerpo.token) }

    /** Paso 3: guardar la nueva clave. */
    @PostMapping('/recuperar/restablecer')
    Map restablecer(@Valid @RequestBody RestablecerClave cuerpo) { recuperacion.restablecer(cuerpo.token, cuerpo.clave) }

    @PostMapping('/login')
    SesionDto login(@Valid @RequestBody Login cuerpo) { new SesionDto(auth.login(cuerpo.usuario, cuerpo.clave, cuerpo.app ?: 'web')) }

    @PostMapping('/renovar')
    SesionDto renovar(@Valid @RequestBody Refresh cuerpo) { new SesionDto(auth.renovar(cuerpo.refreshToken)) }

    @PostMapping('/cerrar')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cerrar(@Valid @RequestBody Refresh cuerpo) { auth.cerrar(cuerpo.refreshToken) }

    @GetMapping('/yo')
    Map yo() {
        def j = UsuarioActual.jwt()
        [usuario: j.subject, nombre: j.getClaim('nombre'), rol: j.getClaim('rol'), agencia: j.getClaim('agencia'), idSocio: j.getClaim('idSocio')]
    }

}

@RestController
@org.springframework.context.annotation.Profile('simulador')
@io.swagger.v3.oas.annotations.tags.Tag(name = 'auth-controller')
@RequestMapping('/api/v1/auth')
class CuentasDemoController {
    final SocioRepositorio socios
    final Environment env

    CuentasDemoController(SocioRepositorio socios, Environment env) {
        this.socios = socios
        this.env = env
    }

    @GetMapping('/demo')
    Map demo() {
        def socio = socios.porId(1L)
        [clave: 'Credito.2026', personal: socios.personalDemo(), socio: [usuario: socio?.cedula, nombre: "${socio?.nombres} ${socio?.apellidoPaterno}".toString()],
         buzon: env.getProperty('credito.recuperacion.buzon-desarrollo')]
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
    SimulacionDto simular(@Valid @RequestBody Simulacion c) {
        new SimulacionDto(info.simular(c.idProducto, c.monto, c.plazoMeses))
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
    final int minutosSinConfirmar

    /** Roles que resuelven desembolsos y pagos sin confirmar con el core. */
    static final List<String> VEN_OPERACIONES_PENDIENTES = ['OPERACIONES', 'CARTERA', 'ADMIN']

    PanelController(CatalogoRepositorio catalogo, CarteraRepositorio cartera, SolicitudRepositorio solicitudes, CoreBancarioCliente core, SocioRepositorio socios,
                    @Value('${credito.alertas.minutos-sin-confirmar:15}') int minutosSinConfirmar) {
        this.catalogo = catalogo; this.cartera = cartera; this.solicitudes = solicitudes; this.core = core; this.socios = socios
        this.minutosSinConfirmar = minutosSinConfirmar
    }

    @GetMapping('/panel')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    Map panel() {
        [indicadores: catalogo.indicadores(), etapas: catalogo.kpiEtapas(), alertas: cartera.alertas().take(6),
         recientes: solicitudes.bandeja([activas: true, limite: 6]),
         sinConfirmar: UsuarioActual.rol() in VEN_OPERACIONES_PENDIENTES ? cartera.operacionesSinConfirmar(minutosSinConfirmar) : []]
    }

    @GetMapping('/catalogos/etapas')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    List<Map> etapas() { catalogo.etapas() }

    @GetMapping('/catalogos/productos')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    List<Map> productos() { catalogo.tarifario() }

    /** Prellenado del formulario: datos del core (API) + ficha local + estado LOPDP. */
    @GetMapping('/core/socios/{cedula}')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','ADMIN')")
    Map socio(@PathVariable String cedula) {
        if (!Cedula.valida(cedula)) throw ErrorNegocio.regla('La cédula no es válida.')
        Map c = core.socio(cedula)
        Map local = socios.porCedula(cedula)
        if (!c && !local) throw ErrorNegocio.noEncontrado('El socio')
        [core: c, ficha: local, consentimiento: local ? socios.consentimientoVigente(local.idSocio as Long) : null]
    }
}

@RestController
@RequestMapping('/api/v1/solicitudes')
class SolicitudController {
    @Autowired Validator validator

    final SolicitudServicio servicio
    final SolicitudRepositorio repo

    SolicitudController(SolicitudServicio servicio, SolicitudRepositorio repo) { this.servicio = servicio; this.repo = repo }

    @GetMapping
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    List<Map> bandeja(@RequestParam Map<String, String> f) {
        def limites = new LimitesBandeja(etapa: f.etapa == null ? null : Integer.valueOf(f.etapa),
            limite: f.limite == null ? null : Integer.valueOf(f.limite))
        PeticionesApi.validar(limites, validator)
        repo.bandeja([etapa: limites.etapa, estado: f.estado, q: f.q, activas: f.activas == 'true', limite: limites.limite])
    }

    /** Lectura auditada; cobranza no recibe el detalle del buró ni de la central de riesgos. */
    @GetMapping('/{id}')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    Map expediente(@PathVariable Long id) { servicio.consultarExpediente(id) }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','ADMIN')")
    Map crear(@RequestBody Solicitud f) { servicio.crear(PeticionesApi.mapa(f, validator), 'AGENCIA') }

    @PostMapping('/{id}/identidad')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','ADMIN')")
    Map identidad(@PathVariable Long id) { servicio.validarIdentidad(id) }

    @PostMapping(path = '/{id}/documentos', consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','ADMIN')")
    List<Map> documento(@PathVariable Long id, @RequestParam String tipo, @RequestParam MultipartFile archivo) {
        servicio.registrarDocumento(id, tipo, archivo)
    }

    /** Documentos con datos personales (LOPDP): cartera no los necesita; cobranza sí (pagaré para la demanda). */
    @GetMapping('/{id}/documentos/{idDocumento}/archivo')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','COBRANZA','ADMIN')")
    ResponseEntity<byte[]> archivo(@PathVariable Long id, @PathVariable Long idDocumento) {
        Map a = servicio.descargarDocumento(id, idDocumento)
        ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(a.mime as String))
                // El nombre ya se limpió a ASCII al subirlo ([\w.\- ]).
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(a.nombre as String).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(a.contenido as byte[])
    }

    @PostMapping('/{id}/procesamiento')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','ADMIN')")
    Map procesar(@PathVariable Long id) { servicio.procesar(id) }

    @PostMapping('/{id}/resolucion-comite')
    @PreAuthorize("hasAnyRole('COMITE','ADMIN')")
    Map comite(@PathVariable Long id, @RequestBody ResolucionComite r) { servicio.resolverComite(id, PeticionesApi.mapa(r, validator)) }

    @PutMapping('/{id}/condiciones')
    @PreAuthorize("hasAnyRole('ANALISTA','RIESGO','COMITE','ADMIN')")
    Map condiciones(@PathVariable Long id, @Valid @RequestBody Condiciones c) { servicio.ajustarCondiciones(id, PeticionesApi.mapa(c)) }

    @PostMapping('/{id}/formalizacion')
    @PreAuthorize("hasAnyRole('OPERACIONES','ADMIN')")
    Map formalizar(@PathVariable Long id, @Valid @RequestBody Formalizacion f) { servicio.formalizar(id, PeticionesApi.mapa(f)) }

    @PostMapping('/{id}/desembolso')
    @PreAuthorize("hasAnyRole('OPERACIONES','ADMIN')")
    Map desembolsar(@PathVariable Long id) { servicio.desembolsar(id) }
}

// =====================================================================
//  Cartera, cobranza y provisiones (CU-06)
// =====================================================================
@RestController
@RequestMapping('/api/v1')
class CarteraController {
    @Autowired Validator validator

    final CarteraServicio servicio
    final CarteraRepositorio repo

    CarteraController(CarteraServicio servicio, CarteraRepositorio repo) { this.servicio = servicio; this.repo = repo }

    @GetMapping('/cartera')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    List<Map> cartera(@RequestParam Map<String, String> f) {
        repo.cartera([estado: f.estado, fase: f.fase, categoria: f.categoria, q: f.q, enMora: f.enMora == 'true', incluirCancelados: f.incluirCancelados == 'true'])
    }

    @GetMapping('/cartera/{id}')
    @PreAuthorize("hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    Map credito(@PathVariable Long id) { servicio.detalle(id) }

    @PostMapping('/cartera/{id}/pagos')
    @PreAuthorize("hasAnyRole('OPERACIONES','CARTERA','COBRANZA','ADMIN')")
    Map pagar(@PathVariable Long id, @RequestBody Pago p, @RequestHeader(name = 'Idempotency-Key', required = false) String clave) {
        PeticionesApi.validar(p, validator)
        servicio.pagar(id, p.monto, 'VENTANILLA', null, clave)
    }

    @PostMapping('/cartera/{id}/gestiones')
    @PreAuthorize("hasAnyRole('COBRANZA','CARTERA','ADMIN')")
    Map gestion(@PathVariable Long id, @RequestBody Gestion g) { servicio.gestionar(id, PeticionesApi.mapa(g, validator)) }

    @PostMapping('/cartera/monitoreo')
    @PreAuthorize("hasAnyRole('CARTERA','RIESGO','ADMIN')")
    Map monitoreo() { servicio.monitorear() }

    @GetMapping('/alertas')
    @PreAuthorize("hasAnyRole('CARTERA','COBRANZA','RIESGO','ADMIN')")
    List<Map> alertas() { repo.alertas() }

    @PostMapping('/alertas/{id}/atencion')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('COBRANZA','CARTERA','RIESGO','ADMIN')")
    void atender(@PathVariable Long id) { servicio.atenderAlerta(id) }

    @GetMapping('/provisiones')
    @PreAuthorize("hasAnyRole('CARTERA','RIESGO','COMITE','ADMIN')")
    Map provisiones(@RequestParam(required = false) String periodo) { servicio.provisiones(periodo) }

    @PostMapping('/provisiones/calculo')
    @PreAuthorize("hasAnyRole('CARTERA','RIESGO','ADMIN')")
    Map calcular(@Valid @RequestBody(required = false) Periodo c) { servicio.calcularProvisiones(c?.periodo) }
}
