package ec.coop.pjl.credito.frontera

import ec.coop.pjl.seguridad.CodigoError
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.AvisoServicio
import ec.coop.pjl.credito.control.CarteraServicio
import ec.coop.pjl.credito.control.ConsentimientoServicio
import ec.coop.pjl.credito.control.DerechosTitularServicio
import ec.coop.pjl.credito.control.InformacionServicio
import ec.coop.pjl.credito.control.SolicitudServicio
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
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
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * App del socio (React). Información: core (API) y nube privada. Transacciones: solo Oracle.
 * El socio solo ve y opera sus propios datos (idSocio del JWT), con los campos de {@link VistaSocio}.
 */
@Slf4j
@RestController
@RequestMapping('/api/v1/movil')
@PreAuthorize("hasRole('SOCIO')")
class MovilController {

    final SolicitudServicio solicitudes
    final SolicitudRepositorio repoSolicitudes
    final CarteraServicio cartera
    final CarteraRepositorio repoCartera
    final SocioRepositorio socios
    final ConsentimientoServicio consentimientos
    final InformacionServicio info
    final CoreBancarioCliente core
    @Autowired
    AvisoServicio avisos
    @Autowired
    AutenticacionServicio auth
    @Autowired
    DerechosTitularServicio derechos

    MovilController(SolicitudServicio solicitudes, SolicitudRepositorio repoSolicitudes, CarteraServicio cartera, CarteraRepositorio repoCartera,
                    SocioRepositorio socios, ConsentimientoServicio consentimientos, InformacionServicio info, CoreBancarioCliente core) {
        this.solicitudes = solicitudes; this.repoSolicitudes = repoSolicitudes; this.cartera = cartera; this.repoCartera = repoCartera
        this.socios = socios; this.consentimientos = consentimientos; this.info = info; this.core = core
    }

    private static Long socio() {
        Long id = UsuarioActual.idSocio()
        if (!id) throw ErrorNegocio.prohibido('Tu sesión no está asociada a un socio.')
        id
    }

    private Map propia(Long idSolicitud) {
        Map s = repoSolicitudes.cabecera(idSolicitud)
        if ((s.idSocio as Long) != socio()) throw ErrorNegocio.noEncontrado('La solicitud')
        s
    }

    @GetMapping('/inicio')
    Map inicio() {
        Long id = socio()
        Map ficha = socios.porId(id)
        Map c = core.socio(ficha.cedula as String)
        [socio         : [nombres: ficha.nombres, apellidos: "${ficha.apellidoPaterno} ${ficha.apellidoMaterno ?: ''}".trim(), numeroSocio: ficha.numeroSocio,
                          agencia: ficha.agencia, celular: ficha.celular, correo: socios.correoAvisos(id)],
         cuentas       : VistaSocio.cuentas(c?.cuentas),
         creditos      : VistaSocio.creditos(repoCartera.cartera([idSocio: id])),
         solicitudes   : VistaSocio.solicitudes(repoSolicitudes.bandeja([idSocio: id, activas: true])),
         consentimiento: VistaSocio.autorizacion(socios.consentimientoVigente(id, ConsentimientoServicio.VERSION_TEXTO))] + avisosInstitucionales()
    }

    /** Los avisos salen de otro servicio: si falla, el inicio se muestra sin ellos y lo dice. */
    private Map avisosInstitucionales() {
        try {
            return [avisos: info.avisos().avisos ?: [], avisosDisponibles: true]
        } catch (Exception e) {
            log.warn('El inicio de la app se muestra sin los avisos: {}', e.class.simpleName)
            return [avisos: [], avisosDisponibles: false]
        }
    }

    @GetMapping('/solicitudes')
    List<Map> misSolicitudes() {
        List<Long> impugnables = derechos?.impugnables(socio()) ?: []
        VistaSocio.solicitudes(repoSolicitudes.bandeja([idSocio: socio()]).collect { it + [impugnable: (it.idSolicitud as Long) in impugnables] })
    }

    @GetMapping('/solicitudes/{id}')
    Map solicitud(@PathVariable Long id) {
        Map s = propia(id)
        VistaSocio.solicitud(s) + [
                condicion: VistaSocio.condicion(solicitudes.ofertaSocio(id)), documentos: VistaSocio.documentos(repoSolicitudes.documentos(id)),
                kyc: VistaSocio.identidad(repoSolicitudes.kyc(id)), lineaTiempo: VistaSocio.lineaTiempo(repoSolicitudes.lineaTiempo(id, true)),
                impugnacion: derechos?.impugnacion(id)]
    }

    /** Solicitud corta desde el teléfono; la autorización LOPDP se firma en el mismo paso. */
    @PostMapping('/solicitudes')
    @ResponseStatus(HttpStatus.CREATED)
    Map crear(@RequestBody Map f) {
        Map ficha = socios.porId(socio())
        Map ing = (f.ingresos ?: [:]) as Map
        Map egr = (f.egresos ?: [:]) as Map
        Map act = (f.actividad ?: [:]) as Map
        if (!act.condicion) throw ErrorNegocio.regla('Indica tu actividad económica.')
        if (f.declaraLicitud != true) throw ErrorNegocio.regla('Para continuar, declara el origen lícito de tus fondos.')
        boolean negocio = act.condicion in ['COMERCIANTE', 'NEGOCIO_PROPIO', 'HONORARIOS']
        Map formulario = [
            cedula     : ficha.cedula, idProducto: f.idProducto, monto: f.monto, plazoMeses: f.plazoMeses, destino: f.destino,
            autorizacion: f.autorizacion, declaraciones: [esPep: f.esPep == true, declaraLicitud: true],
            actividades: [act.subMap(['condicion', 'empresa', 'actividadEmpresa', 'sector', 'tiempoTrabajoMeses', 'ventasAnuales']).findAll { it.value != null }],
            situacion  : [
                ingresoVentas: negocio ? (ing.principal != null ? ing.principal : 0) : 0,
                sueldo: negocio ? 0 : (ing.principal != null ? ing.principal : 0),
                sueldoConyuge: ing.conyuge != null ? ing.conyuge : 0,
                otrosIngresos: ing.otros != null ? ing.otros : 0,
                alimentacion: egr.alimentacion != null ? egr.alimentacion : 0,
                arriendo: egr.arriendo != null ? egr.arriendo : 0,
                serviciosBasicos: egr.servicios != null ? egr.servicios : 0,
                transporte: egr.transporte != null ? egr.transporte : 0,
                educacion: egr.educacion != null ? egr.educacion : 0,
                salud: egr.salud != null ? egr.salud : 0,
                gastosFinancieros: egr.deudas != null ? egr.deudas : 0,
                otrosEgresos: egr.otros != null ? egr.otros : 0,
                bancos: f.ahorros != null ? f.ahorros : 0,
                bienesInmuebles: f.bienesInmuebles != null ? f.bienesInmuebles : 0,
                vehiculos: f.vehiculos != null ? f.vehiculos : 0,
                otrosActivos: f.otrosActivos != null ? f.otrosActivos : 0,
                deudasSfnConsumo: f.deudas != null ? f.deudas : 0,
            ],
        ]
        VistaSocio.solicitud(solicitudes.crear(formulario, 'MOVIL'))
    }

    @PostMapping('/solicitudes/{id}/kyc')
    ResponseEntity<Map> identidad(@PathVariable Long id, @RequestBody(required = false) Map datos) {
        propia(id)
        // Al socio solo se le informa el resultado: el detalle de las listas PLA/FT queda para el personal.
        Map r = solicitudes.validarIdentidad(id, datos ?: [:])
        if (!r.bloqueada) return ResponseEntity.ok(VistaSocio.identidad(r))
        // SAD Tabla 7.3: coincidencia PLA/FT → 422 y solicitud bloqueada; al socio solo se le dice que su caso está en revisión
        ResponseEntity.unprocessableEntity().body([codigo: CodigoError.REVISION_CUMPLIMIENTO, resultado: 'EN_REVISION',
                                                   mensaje: 'Tu solicitud necesita una revisión adicional. Tu asesor se comunicará contigo.'])
    }

    /** SD-05 [cliente rechaza]: el socio rechaza las condiciones o retira su solicitud (estado DESISTIDA). */
    @PatchMapping('/solicitudes/{id}')
    Map desistir(@PathVariable Long id, @RequestBody Map d) { VistaSocio.solicitud(solicitudes.desistir(id, d, socio())) }

    @PostMapping(path = '/solicitudes/{id}/documentos', consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    List<Map> documento(@PathVariable Long id, @RequestParam String tipo, @RequestParam MultipartFile archivo) {
        propia(id)
        VistaSocio.documentos(solicitudes.registrarDocumento(id, tipo, archivo))
    }

    /** Envía el expediente al motor automático: datos internos, buró, score y dictamen. */
    @PostMapping('/solicitudes/{id}/envio')
    Map enviar(@PathVariable Long id) {
        propia(id)
        solicitudes.procesar(id)
        VistaSocio.envio(solicitudes.conResultado(id))
    }

    @PostMapping('/solicitudes/{id}/aceptacion')
    Map aceptar(@PathVariable Long id, @RequestBody(required = false) Map datos) {
        propia(id)
        solicitudes.aceptarOferta(id, socio(), Montos.entero(datos?.version, 'versión de la oferta'), confirmacion(datos))
    }

    @GetMapping('/creditos/{id}')
    Map credito(@PathVariable Long id) {
        Map d = cartera.detalle(id)
        if ((d.idSocio as Long) != socio()) throw ErrorNegocio.noEncontrado('El crédito')
        VistaSocio.detalleCredito(d) + [pagoPorConfirmar: cartera.pagoPorConfirmar(id)]
    }

    @PostMapping('/creditos/{id}/pagos')
    Map pagar(@PathVariable Long id, @RequestBody Map p, @RequestHeader(value = 'Idempotency-Key', required = false) String clave) {
        VistaSocio.pago(cartera.pagar(id, Montos.leer(p.monto, 'monto'), 'MOVIL', socio(), clave, p.soloConfirmar == true, confirmacion(p)))
    }

    /** Lo que confirma el segundo factor: {idReto, asercion}. */
    private static Map confirmacion(Map datos) { datos?.segundoFactor instanceof Map ? datos.segundoFactor as Map : null }

    /** Nombre con el que ingresa el socio en lugar de su cédula. */
    @PutMapping('/alias')
    Map alias(@RequestBody Map datos) { auth.definirAlias(UsuarioActual.jwt(), datos.alias as String, datos.claveActual as String) }

    @GetMapping('/avisos')
    List<Map> misAvisos() { avisos.delSocio(socio()) }

    @PutMapping('/avisos/leidos')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void avisosLeidos() { avisos.marcarLeidos(socio()) }

    @GetMapping('/consentimientos')
    List<Map> misConsentimientos() { socios.consentimientos(socio()) }

    @PostMapping('/consentimientos')
    @ResponseStatus(HttpStatus.CREATED)
    List<Map> firmar(@RequestBody Map datos) {
        consentimientos.firmar(socio(), 'MOVIL', datos)
        socios.consentimientos(socio())
    }

    @PostMapping('/consentimientos/{id}/revocacion')
    List<Map> revocar(@PathVariable Long id) { consentimientos.revocar(socio(), id) }

    @GetMapping('/pedidos')
    List<Map> misPedidos() { derechos.delSocio(socio()) }

    @PostMapping('/pedidos')
    @ResponseStatus(HttpStatus.CREATED)
    Map pedir(@RequestBody Map d) { derechos.registrar(socio(), d) }

    @GetMapping('/pedidos/{id}')
    Map pedido(@PathVariable Long id) { derechos.pedido(socio(), id) }

    /** Copia de los datos del socio: acceso y portabilidad (LOPDP). */
    @GetMapping('/datos')
    Map misDatos() { derechos.copia(socio()) }
}
