package ec.coop.pjl.credito.control

import ec.coop.pjl.seguridad.Cedula
import ec.coop.pjl.seguridad.CodigoError
import ec.coop.pjl.credito.comun.ErrorIntegracion
import ec.coop.pjl.credito.comun.ErrorDevolucionExpediente
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Filas
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Alcance
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.entidad.SolicitudRepositorio
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.Antivirus
import ec.coop.pjl.credito.integracion.BandejaSalida
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.NubePrivadaCliente
import ec.coop.pjl.credito.integracion.ServiciosExternosCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile

import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.function.Supplier

/**
 * Value Stream de crédito, etapas 1 a 5 (CU-01 … CU-05).
 * Lecturas por vistas; cada transición se registra con PKG_CREDITO.AVANZAR_ETAPA.
 */
@Slf4j
@Service
class SolicitudServicio {

    static final List<String> ORDEN = ['1.1', '1.2', '1.3', '2.1', '2.2', '2.3', '3.1', '3.2', '3.3', '3.4', '4.1', '4.2', '4.3', '5.1', '5.2', '5.3', '6.1', '6.2', '6.3']
    static final List<String> TIPOS_DOCUMENTO = ['CEDULA', 'ROL_PAGOS', 'DECLARACION_SRI', 'RUC_RISE', 'PLANILLA_SERVICIO', 'RESPALDO_GARANTIA', 'CONTRATO', 'PAGARE', 'OTRO']
    static final List<String> MIME_PERMITIDOS = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp']
    /** Lo que el socio puede subir desde la app; contrato, pagaré y respaldo de garantía los carga el personal. */
    static final List<String> DOCUMENTOS_DEL_SOCIO = ['CEDULA', 'ROL_PAGOS', 'DECLARACION_SRI', 'RUC_RISE', 'PLANILLA_SERVICIO', 'OTRO']
    static final Map<String, String> EXTENSION = [('application/pdf'): 'pdf', ('image/jpeg'): 'jpg', ('image/png'): 'png', ('image/webp'): 'webp']
    /** Garantías que se registran con documento de respaldo (la A17 sale del core: ahorro o depósito a plazo). */
    static final List<String> GARANTIAS_RESPALDADAS = ['A11', 'A12', 'A13']
    /** Documentos que respaldan el ingreso declarado: basta uno. */
    static final List<String> RESPALDOS_INGRESO = ['ROL_PAGOS', 'RUC_RISE', 'DECLARACION_SRI']
    /** Resultados de la revisión individual de un documento. */
    static final List<String> REVISIONES = ['VALIDADO', 'RECHAZADO']
    /** Veces que se consultan el buró y la central para una misma solicitud antes de dejarla para una persona. */
    static final int MAX_CONSULTAS_EXTERNAS = 3
    /** Obligatorios del contrato (esquema Solicitud): campo → nombre con el que se le informa a quien la registra. */
    static final Map<String, String> OBLIGATORIOS = [cedula: 'cédula', idProducto: 'producto', monto: 'monto', plazoMeses: 'plazo', destino: 'destino del crédito']
    /** Quien hizo alguno de estos pasos no desembolsa el crédito. */
    static final List<String> PASOS_PREVIOS = [SeparacionFunciones.CREACION, SeparacionFunciones.FALLO, SeparacionFunciones.CONDICIONES]
    static final List<String> TIPOS_OPERACION = ['NUEVA', 'NOVACION', 'REFINANCIAMIENTO', 'REESTRUCTURACION']
    static final String ACTOR_AUTO = 'Motor de decisión'
    /** Espera máxima de las consultas paralelas al buró y a SB/SEPS (CU-2.2). */
    static final long TIEMPO_EXTERNOS_S = 20

    final Bd bd
    final SolicitudRepositorio repo
    final SocioRepositorio socios
    final CatalogoRepositorio catalogo
    final EvaluacionServicio evaluaciones
    final CoreBancarioCliente core
    final ServiciosExternosCliente externos
    final NubePrivadaCliente nube
    final ConsentimientoServicio consentimientos
    final ApplicationEventPublisher eventos
    final Executor ejecutor
    /** [Objetivo] eventos al ESB (bandeja de salida): opcional; desactivada no escribe nada. */
    @Autowired(required = false) BandejaSalida bandeja
    @Autowired(required = false) ContabilidadServicio contabilidad
    @Autowired(required = false) AuditoriaSeguridad auditoriaSeguridad
    @Autowired(required = false) Antivirus antivirus
    @Autowired(required = false) PlatformTransactionManager txManager
    @Autowired DesembolsoServicio desembolsos
    @Autowired(required = false) DerechosTitularServicio derechos
    @Autowired SegundoFactorServicio segundoFactor
    /** Solicitudes activas a la vez por socio. Valor inicial, no institucional. */
    @Value('${pjl.solicitudes.max-activas:3}') int maxActivas = 3
    /** Tope técnico del ingreso mensual declarado; el del producto lo fija el parámetro INGRESO_MAXIMO_MENSUAL. */
    @Value('${pjl.decision.ingreso-maximo-tecnico:100000}') BigDecimal ingresoMaximoTecnico = 100000.0G
    static final int EDAD_MINIMA = 18
    static final int EDAD_MAXIMA = 120
    /** Edad desde la que puede contarse antigüedad laboral. */
    static final int EDAD_LABORAL = 15
    static final List<String> CAMPOS_INGRESO = ['sueldo', 'sueldoConyuge', 'arriendos', 'pensionJubilacion', 'comisiones', 'remesasIntereses',
                                                'ingresoVentas', 'ingresoVentasConyuge', 'otrosIngresos']
    static final List<String> FIRMAS = ['contratoFirmado', 'pagareFirmado']
    /** Votos emitidos que exige un fallo del comité. Valor inicial, no institucional. */
    @Value('${pjl.comite.votos-minimos:3}') int votosMinimosComite = 3
    static final List<String> GARANTIAS_OFERTA = ['SOBRE_FIRMAS', 'GARANTE_PERSONAL', 'HIPOTECARIA', 'PRENDARIA', 'AHORRO_ENCAJE']
    /** Documentos que dan mérito ejecutivo: sin ellos no se desembolsa ni se legaliza. */
    static final List<String> DOCUMENTOS_FIRMADOS = ['CONTRATO', 'PAGARE']
    static final List<String> SECCIONES_OBJETO = ['socio', 'conyuge', 'situacion', 'croquis', 'autorizacion', 'declaraciones']
    static final List<String> CAMPOS_SOLICITUD = ['cedula', 'idSocio', 'idProducto', 'monto', 'plazoMeses', 'destino', 'tipoPago', 'calidad', 'observaciones']
    static final List<String> SECCIONES_LISTA = ['actividades', 'referencias', 'bienes']
    static final List<String> REVISIONES_LISTAS = ['DESCARTADA', 'CONFIRMADA']
    static final List<String> LISTAS = ['uafe', 'ofac', 'onu']
    static final int MAX_INTENTOS_DACTILAR = 5
    static final String EVENTO_EXPEDIENTE_VALIDADO = 'Expediente validado'
    static final String EVENTO_EXPEDIENTE_DEVUELTO = 'Expediente devuelto al asesor'
    private final SeparacionFunciones separacion
    static final String DACTILAR_AGOTADO = 'Se agotaron los intentos de código dactilar de esta solicitud. En la agencia, el Jefe de Agencia puede autorizar otros.'

    SolicitudServicio(Bd bd, SolicitudRepositorio repo, SocioRepositorio socios, CatalogoRepositorio catalogo,
                      EvaluacionServicio evaluaciones, CoreBancarioCliente core, ServiciosExternosCliente externos,
                      NubePrivadaCliente nube, ConsentimientoServicio consentimientos, ApplicationEventPublisher eventos,
                      @Qualifier('integraciones') Executor ejecutor) {
        this.bd = bd; this.repo = repo; this.socios = socios; this.catalogo = catalogo; this.evaluaciones = evaluaciones
        this.core = core; this.externos = externos; this.nube = nube; this.consentimientos = consentimientos
        this.eventos = eventos; this.ejecutor = ejecutor
        this.separacion = new SeparacionFunciones(bd)
    }

    /** Bloquea la solicitud para una acción del personal, que no puede ser parte interesada en ella. */
    private Map tomar(Long id) {
        Map s = repo.bloquear(id)
        separacion.exigirSinInteres(id)
        s
    }

    /** El socio se bloquea antes que la solicitud, igual que al revocar o firmar su autorización. */
    private void bloquearSocio(Long id) {
        if (!socios) return
        Long idSocio = bd.uno('SELECT id_socio FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])?.idSocio as Long
        if (idSocio != null) socios.bloquear(idSocio)
    }

    /** Estado que le corresponde a la ficha según el core; null si no cambia. Un bloqueo de la cooperativa no lo levanta el core. */
    static String estadoSegunCore(Object actual, Object delCore) {
        if (!delCore || !(actual in ['ACTIVO', 'INACTIVO'])) return null
        String nuevo = delCore == 'ACTIVO' ? 'ACTIVO' : 'INACTIVO'
        nuevo == actual ? null : nuevo
    }

    /** El estado del socio sigue al del core en ambos sentidos. Quien llama ya bloqueó al socio. */
    static void sincronizarEstado(Bd bd, Long idSocio, Object actual, Object delCore) {
        String nuevo = estadoSegunCore(actual, delCore)
        if (nuevo && bd.ejecutar("UPDATE tb_socio SET estado = '${nuevo}' WHERE id_socio = :s AND estado = :previo".toString(), [s: idSocio, previo: actual])) {
            bd.auditar(UsuarioActual.usuario(), 'SINCRONIZAR_ESTADO_SOCIO', 'SOCIO', idSocio, "${actual} → ${nuevo}, según el core".toString(), UsuarioActual.ip())
        }
    }

    /** Un socio inactivo pudo reactivarse: se vuelve a leer del core, fuera de toda transacción, antes de medir la oferta. */
    private void refrescarInactivo(Long id, Long idSolicitante = null) {
        Long idSocio = bd.uno('SELECT id_socio FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])?.idSocio as Long
        if (!socios || idSocio == null || (idSolicitante != null && idSolicitante != idSocio)) return
        Map socio = socios.porId(idSocio)
        if (socio?.estado != 'INACTIVO') return
        Object delCore = core.socio(socio.cedula as String)?.estado
        if (!estadoSegunCore(socio.estado, delCore)) return
        enTransaccion {
            socios.bloquear(idSocio)
            sincronizarEstado(bd, idSocio, socio.estado, delCore)
        }
    }

    /** Un texto libre para la bitácora, que no se corrige después: sin fechas ni números de identificación. */
    private static String sinDatosPersonales(String texto) {
        AuditoriaIntegracion.enmascarar(texto?.replaceAll(/\b\d{1,4}([-\/.])\d{1,2}\1\d{1,4}\b/, '**'))
    }

    /** Para las acciones que se deciden fuera de este servicio. */
    void exigirSinInteres(Long id) {
        repo.cabecera(id)
        separacion.exigirSinInteres(id)
    }

    static int idx(String sub) { ORDEN.indexOf(sub) }

    // ================================================================ lecturas
    /** Respuesta de SD-02 leída después del commit y de SD-03: cabecera y resultado de la matriz (si ya existe). */
    Map conResultado(Long id) {
        [resultado: evaluaciones.resultado(id), solicitud: repo.cabecera(id)]
    }

    Map expedienteCompleto(Long id) {
        Map e = repo.expediente(id) + repo.detalle(id)
        if (e.estado == 'EN_PROCESO' && idx(e.idSubetapa as String) < idx('1.3')) e.kycIntentosAgotados = intentosDactilarAgotados(id)
        Map kyc = repo.kyc(id)
        if (kyc) e.fechaNacimientoDifiere = difiereNacimiento(fechaLocal(kyc.fechaNacimientoRc), fechaLocal(e.fechaNacimiento))
        // El motivo de una revisión de listas solo lo lee Cumplimiento: no está en la vista del expediente
        if (kyc?.motivoRevision && UsuarioActual.rol() == 'CUMPLIMIENTO') e.motivoRevision = kyc.motivoRevision
        Map devolucion = devolucionVigente(e.lineaTiempo as List<Map>)
        if (devolucion) e.devolucionExpediente = devolucion
        if (derechos) e.putAll(derechos.paraExpediente(id, e.idSocio as Long))
        e.montoAprobado == null ? e : e + [seguroDesgravamen: evaluaciones.parametros.seguroDesgravamen(id)]
    }

    private static Map devolucionVigente(List<Map> lineaTiempo) {
        if (!lineaTiempo) return null
        List<Map> eventos = lineaTiempo.findAll {
            it.idSubetapa == '5.1' && (it.evento == EVENTO_EXPEDIENTE_VALIDADO || it.evento == EVENTO_EXPEDIENTE_DEVUELTO)
        }
        if (!eventos) return null
        Map ultimo = eventos.last()
        if (ultimo.evento != EVENTO_EXPEDIENTE_DEVUELTO) return null
        [devuelto: true, motivo: ultimo.detalle, actor: ultimo.actor, fecha: ultimo.fecha, siguiente: 'DEVUELTO_ASESOR']
    }

    /** Oferta que el socio revisa en la app antes de aceptarla, con su seguro de desgravamen (CU-4.3). */
    Map ofertaSocio(Long id) {
        Map c = repo.condicion(id)
        c == null ? null : c + [seguroDesgravamen: evaluaciones.parametros.seguroDesgravamen(id).subMap(['tasa', 'valor', 'debitado'])]
    }

    // ================================================================ 1.1 Recepción de solicitud
    @Transactional
    Map crear(Map f, String canal) {
        exigirEstructura(f)
        exigirDatos(f)
        String cedula = (f.cedula as String).trim()
        if (!Cedula.valida(cedula)) throw ErrorNegocio.regla('La cédula no es válida.')
        separacion.exigirCedulasAjenas([cedula, (f.conyuge as Map)?.cedula])
        BigDecimal monto = numero(f.monto, 'monto')
        int plazo = entero(f.plazoMeses, 'plazo')
        Map producto = catalogo.producto(entero(f.idProducto, 'producto') as Long)
        if (monto < (producto.montoMinimo as BigDecimal) || monto > (producto.montoMaximo as BigDecimal)) {
            throw ErrorNegocio.regla(String.format('El monto debe estar entre $%,.2f y $%,.2f para %s.', producto.montoMinimo as BigDecimal, producto.montoMaximo as BigDecimal, producto.nombre))
        }
        if (plazo < 1 || plazo > (producto.plazoMaximoMeses as Integer)) {
            throw ErrorNegocio.regla("El plazo máximo de ${producto.nombre} es ${producto.plazoMaximoMeses} meses.")
        }

        exigirIngresoAdmisible((f.situacion ?: [:]) as Map, producto.idProducto as Long)

        String actividadPrincipal = actividadPrincipal(f)
        Map ficha = socios.porCedula(cedula)
        if (ficha && !Alcance.incluyeAgencia(ficha.agencia)) throw ErrorNegocio.noEncontrado('El socio')
        if (!vacio(f.idSocio) && f.idSocio.toString().trim() != ficha?.idSocio?.toString()) {
            throw ErrorNegocio.regla('El socio seleccionado no corresponde a la cédula. Vuelve a buscarlo por su cédula.')
        }
        // En agencia, la ficha de un socio que ya existe solo se actualiza si quien la llena confirmó de qué socio se trata
        boolean actualizaFicha = !ficha || canal == 'MOVIL' || !vacio(f.idSocio)
        Map socio = ficha ?: registrarSocio(cedula, f.socio as Map, actividadPrincipal)
        exigirAntiguedadPosible(f, fechaLocal(socio.fechaNacimiento))
        Long idSocio = socio.idSocio as Long
        socios.bloquear(idSocio)
        // Con la fila ya bloqueada: otra solicitud pudo actualizarla mientras tanto
        if (ficha) ficha = socios.porCedula(cedula)
        // Solo los nombres: la bitácora no copia los datos
        List<String> cambiados = ficha && actualizaFicha ? camposCambiados(ficha, (f.socio ?: [:]) as Map, actividadPrincipal) : []
        rechazarEquivalente(idSocio, producto, monto, plazo)
        exigirCupoDeSolicitudes(idSocio)
        if (f.socio && actualizaFicha) actualizarSocio(idSocio, f.socio as Map)
        if (actividadPrincipal && actualizaFicha) {
            bd.ejecutar('UPDATE tb_socio SET actividad_economica = :a WHERE id_socio = :s', [a: actividadPrincipal, s: idSocio])
        }
        if (cambiados) {
            bd.auditar(UsuarioActual.usuario(), 'ACTUALIZAR_FICHA', 'SOCIO', idSocio, "Campos: ${cambiados.join(', ')}".toString(), UsuarioActual.ip())
        }

        // SD-01: sin consentimiento LOPDP vigente de la versión actual (o firmado en este acto) no se registra la solicitud → 403
        Long idConsentimiento = (f.autorizacion as Map)?.acepta == true
                ? consentimientos.firmar(idSocio, canal, f.autorizacion as Map)
                : socios.consentimientoVigente(idSocio, ConsentimientoServicio.VERSION_TEXTO)?.idConsentimiento as Long
        if (!idConsentimiento) throw ErrorNegocio.sinConsentimiento()

        Map decl = (f.declaraciones ?: [:]) as Map
        Map croquis = (f.croquis ?: [:]) as Map
        Long id = bd.insertar('tb_solicitud_credito', [
            id_socio         : idSocio, id_producto: producto.idProducto, id_consentimiento: idConsentimiento,
            tipo_credito     : producto.segmento, tipo_pago: f.tipoPago ?: 'FIJO', calidad: f.calidad ?: 'DEUDOR',
            destino          : (f.destino as String).trim().take(250), monto_solicitado: monto, plazo_meses: plazo,
            canal            : canal, agencia: socio.agencia ?: 'Loja Centro',
            id_asesor        : canal == 'MOVIL' ? null : UsuarioActual.idUsuario(),
            es_pep           : decl.esPep ? 'S' : 'N', declara_licitud: decl.declaraLicitud == true ? 'S' : 'N',
            croquis_casa_lat : croquis.casaLat, croquis_casa_lng: croquis.casaLng,
            croquis_negocio_lat: croquis.negocioLat, croquis_negocio_lng: croquis.negocioLng,
            observaciones    : (f.observaciones as String)?.take(1000),
        ], 'ID_SOLICITUD')

        ((f.actividades ?: []) as List<Map>).eachWithIndex { Map a, int i ->
            if (i < 2) bd.insertar('tb_actividad_economica', columnas(a, ACTIVIDAD) + [id_solicitud: id, orden: i + 1])
        }
        if (f.conyuge && (f.conyuge as Map).nombres) bd.insertar('tb_conyuge', columnas(f.conyuge as Map, CONYUGE) + [id_solicitud: id])
        ((f.referencias ?: []) as List<Map>).findAll { it.nombre }.each { bd.insertar('tb_referencia', columnas(it, REFERENCIA) + [id_solicitud: id]) }
        ((f.bienes ?: []) as List<Map>).findAll { it.tipo && it.descripcion }.each { bd.insertar('tb_bien', columnas(it, BIEN) + [id_solicitud: id]) }
        bd.insertar('tb_situacion_financiera', columnas((f.situacion ?: [:]) as Map, SITUACION, true) + [id_solicitud: id])

        String actor = canal == 'MOVIL' ? 'Socio (app móvil)' : UsuarioActual.nombre()
        bd.avanzarEtapa(id, '1.1', 'Solicitud registrada',
                String.format('%s por $%,.2f a %d meses. Canal: %s.', producto.nombre, monto, plazo, canal == 'MOVIL' ? 'app móvil' : 'agencia'), actor)
        bd.avanzarEtapa(id, '1.2', 'Validación de identidad (KYC)', 'Pendiente de verificación de cédula, datos del solicitante y listas restrictivas.', actor)
        bd.auditar(UsuarioActual.usuario(), 'CREAR_SOLICITUD', 'SOLICITUD', id,
                "Socio ${Cedula.enmascarar(cedula)}${actualizaFicha ? '' : '; ficha del socio sin cambios'}", UsuarioActual.ip())
        repo.cabecera(id)
    }

    /**
     * Una solicitud activa equivalente no se repite: en Nanocrédito, cualquiera del producto; en los demás, la del mismo
     * producto, monto y plazo. El socio ya está bloqueado, así que dos envíos simultáneos se comprueban uno tras otro.
     */
    private void rechazarEquivalente(Long idSocio, Map producto, BigDecimal monto, int plazo) {
        boolean nano = MotorNanocredito.esNanocredito(producto)
        Number activas = bd.valor("""SELECT COUNT(*) FROM tb_solicitud_credito
                                      WHERE id_socio = :s AND id_producto = :p
                                        AND estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO','SUSPENDIDA')
                                        ${nano ? '' : 'AND monto_solicitado = :m AND plazo_meses = :z'}""".toString(),
                [s: idSocio, p: producto.idProducto] + (nano ? [:] : [m: monto, z: plazo])) as Number
        if (activas && activas.intValue() > 0) {
            throw ErrorNegocio.conflicto(nano ? 'Ya existe una solicitud activa de Nanocrédito en trámite para este socio.' :
                    'El socio ya tiene una solicitud activa con el mismo producto, monto y plazo.')
        }
    }

    /** El socio ya está bloqueado: los envíos simultáneos se cuentan uno tras otro. */
    private void exigirCupoDeSolicitudes(Long idSocio) {
        Number activas = bd.valor("""SELECT COUNT(*) FROM tb_solicitud_credito WHERE id_socio = :s
                                        AND estado IN ('EN_PROCESO','BLOQUEADA','EN_COMITE','APROBADA','ACREDITANDO','SUSPENDIDA')""",
                [s: idSocio]) as Number
        if (activas && activas.intValue() >= maxActivas) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'MAXIMO_SOLICITUDES',
                    "El socio ya tiene ${activas} solicitudes en trámite, el máximo permitido. Espera el resultado de una antes de crear otra.".toString())
        }
    }

    /**
     * Los datos obligatorios que faltan y los valores que Oracle no admite responden 422 (contrato de POST /solicitudes) y
     * se informan juntos, antes de leer o escribir en Oracle. Solo se revisan las secciones y filas que se van a guardar.
     */
    private static void exigirDatos(Map f) {
        List<String> faltan = OBLIGATORIOS.findAll { campo, nombre -> vacio(f[campo]) }.values().toList()
        Map socio = (f.socio ?: [:]) as Map
        Map conyuge = (f.conyuge as Map)?.nombres ? f.conyuge as Map : [:]
        List<Map> actividades = ((f.actividades ?: []) as List<Map>).take(2)
        List<Map> referencias = ((f.referencias ?: []) as List<Map>).findAll { it.nombre }
        List<Map> bienes = ((f.bienes ?: []) as List<Map>).findAll { it.tipo && it.descripcion }
        if (actividades.any { vacio(it.condicion) }) faltan << 'condición laboral'
        if (conyuge && vacio(conyuge.apellidos)) faltan << 'apellidos del cónyuge'
        if (referencias.any { vacio(it.tipo) }) faltan << 'tipo de referencia'
        if (bienes.any { vacio(it.valorComercial) }) faltan << 'valor comercial de los bienes'
        // Con valor por defecto en Oracle: pueden no enviarse, pero no ir vacíos
        if (socio.containsKey('cargasFamiliares') && vacio(socio.cargasFamiliares)) faltan << 'cargas familiares'
        if (socio.containsKey('separacionBienes') && vacio(socio.separacionBienes)) faltan << 'separación de bienes'
        if (bienes.any { it.containsKey('hipotecado') && vacio(it.hipotecado) }) faltan << 'si el bien está hipotecado'
        if (faltan) throw ErrorNegocio.regla("Faltan datos obligatorios: ${faltan.join(', ')}.")

        Map<String, List<Map>> filas = [
            solicitud: [f], socio: [socio], conyuge: [conyuge], actividad: actividades, referencia: referencias, bien: bienes,
            situacion: [(f.situacion ?: [:]) as Map], croquis: [(f.croquis ?: [:]) as Map], autorizacion: [(f.autorizacion ?: [:]) as Map],
        ]
        Set<String> noValidos = VALORES.collectMany { seccion, campos ->
            boolean permiteNegativo = seccion == 'croquis'
            campos.findAll { campo, regla -> filas[seccion].any { !vacio(it[campo]) && !admitido(it[campo], regla[1], permiteNegativo) } }.collect { campo, regla -> regla[0] as String }
        } as LinkedHashSet<String>
        TEXTOS.each { seccion, texto ->
            (texto[1] as Set<String>).findAll { campo -> LARGOS[campo] && filas[seccion].any { !vacio(it[campo]) && it[campo].toString().trim().length() > (LARGOS[campo][1] as int) } }
                    .each { noValidos << "${LARGOS[it][0]}${texto[0]} (máximo ${LARGOS[it][1]} caracteres)".toString() }
        }
        if (bienes.any { it.valorComercial.toString().trim().startsWith('-') }) noValidos << 'valor comercial de los bienes'
        noValidos.addAll(datosPersonalesNoValidos(f, socio, conyuge, actividades))
        if (noValidos) throw ErrorNegocio.regla("Revisa estos datos, su valor no es válido: ${noValidos.join(', ')}.")

        [' del socio': socio.fechaNacimiento, ' del cónyuge': conyuge.fechaNacimiento].findAll { !vacio(it.value) }.each { quien, valor ->
            LocalDate fecha
            try {
                fecha = LocalDate.parse(valor as String)
            } catch (DateTimeParseException ignored) {
                throw ErrorNegocio.regla('La fecha de nacimiento no es válida (formato AAAA-MM-DD).')
            }
            exigirEdadAdmisible(fecha, "fecha de nacimiento${quien}".toString())
        }
    }

    /** Las secciones del cuerpo son objetos o listas de objetos, y sus campos, valores simples; otra forma responde 422 con el nombre del campo. */
    private static void exigirEstructura(Map f) {
        List<String> mal = SECCIONES_OBJETO.findAll { f[it] != null && !(f[it] instanceof Map) } +
                SECCIONES_LISTA.findAll { f[it] != null && !(f[it] instanceof List && (f[it] as List).every { x -> x instanceof Map }) }
        if (!mal) {
            def compuesto = { Object v -> v instanceof Map || v instanceof Collection }
            mal = CAMPOS_SOLICITUD.findAll { compuesto(f[it]) } + (SECCIONES_OBJETO + SECCIONES_LISTA).collectMany { String seccion ->
                List<Map> filas = f[seccion] instanceof Map ? [f[seccion] as Map] : (f[seccion] ?: []) as List<Map>
                filas.collectMany { Map fila -> fila.findAll { k, v -> compuesto(v) }.collect { k, v -> "${seccion}.${k}".toString() } }
            }.unique()
        }
        if (mal) throw ErrorNegocio.regla("Revisa estos datos, su formato no es válido: ${mal.take(10).join(', ').take(300)}.")
    }

    /** Correo, cédula del cónyuge y ubicación: lo que Oracle admite pero no puede ser cierto. */
    private static List<String> datosPersonalesNoValidos(Map f, Map socio, Map conyuge, List<Map> actividades) {
        List<String> r = []
        def correo = { String nombre, Object valor ->
            if (valor != null && valor.toString() =~ /[\s\p{Z}\p{Cc}]/) r << nombre
        }
        correo('correo del socio', socio.correo)
        correo('correo del cónyuge', conyuge.correo)
        actividades.each { correo('correo de la actividad económica', it.correo) }
        correo('correo de la autorización', (f.autorizacion as Map)?.correo)
        if (!vacio(conyuge.cedula) && !Cedula.valida(conyuge.cedula.toString().trim())) r << 'cédula del cónyuge'
        Map croquis = (f.croquis ?: [:]) as Map
        // Ecuador continental y Galápagos
        [casaLat: ['latitud de la casa', -5.1G, 1.7G], casaLng: ['longitud de la casa', -92.1G, -75.1G],
         negocioLat: ['latitud del negocio', -5.1G, 1.7G], negocioLng: ['longitud del negocio', -92.1G, -75.1G]].each { campo, regla ->
            String texto = croquis[campo]?.toString()?.trim()
            if (texto && texto.isBigDecimal()) {
                BigDecimal v = new BigDecimal(texto)
                if (v < (regla[1] as BigDecimal) || v > (regla[2] as BigDecimal)) r << (regla[0] as String)
            }
        }
        r
    }

    static int edad(LocalDate nacimiento) { java.time.Period.between(nacimiento, LocalDate.now()).years }

    private static void exigirEdadAdmisible(LocalDate nacimiento, String campo) {
        int anios = edad(nacimiento)
        if (anios < EDAD_MINIMA || anios > EDAD_MAXIMA) {
            throw ErrorNegocio.regla("Revisa la ${campo}: la edad debe estar entre ${EDAD_MINIMA} y ${EDAD_MAXIMA} años.")
        }
    }

    private static void exigirAntiguedadPosible(Map f, LocalDate nacimientoSocio) {
        Map conyuge = (f.conyuge ?: [:]) as Map
        def revisar = { Object meses, LocalDate nacimiento, String campo ->
            if (vacio(meses) || nacimiento == null) return
            int maximo = Math.max(0, (edad(nacimiento) - EDAD_LABORAL) * 12)
            if (numero(meses, campo) > maximo) throw ErrorNegocio.regla("El ${campo} supera lo posible para la edad (máximo ${maximo} meses).")
        }
        ((f.actividades ?: []) as List<Map>).take(2).each { revisar(it.tiempoTrabajoMeses, nacimientoSocio, 'tiempo de trabajo') }
        if (conyuge.nombres && !vacio(conyuge.fechaNacimiento)) {
            revisar(conyuge.tiempoTrabajoMeses, LocalDate.parse(conyuge.fechaNacimiento as String), 'tiempo de trabajo del cónyuge')
        }
    }

    private void exigirIngresoAdmisible(Map situacion, Long idProducto) {
        BigDecimal total = CAMPOS_INGRESO.inject(0.0G) { BigDecimal suma, String campo -> suma + (Montos.leer(situacion[campo] ?: 0, campo) ?: 0.0G) }
        BigDecimal delProducto = evaluaciones?.parametros?.valor(ParametroServicio.INGRESO_MAXIMO, idProducto)
        BigDecimal tope = delProducto != null && delProducto > 0.0G ? delProducto : ingresoMaximoTecnico
        if (total > tope) {
            throw ErrorNegocio.regla(String.format('Los ingresos mensuales declarados superan el máximo admitido ($%,.2f).', tope))
        }
    }

    private static boolean vacio(Object valor) { !valor?.toString()?.trim() }

    /** Lista: el valor es uno de sus elementos. Número: numérico, no negativo (salvo coordenadas) y dentro del límite de cifras. */
    private static boolean admitido(Object valor, Object regla, boolean permiteNegativo = false) {
        String texto = valor instanceof Boolean ? (valor ? 'S' : 'N') : valor.toString().trim()
        if (regla instanceof List) return texto in regla
        try {
            BigDecimal numero = Montos.leer(valor, 'valor', permiteNegativo ? 18 : Montos.DECIMALES, permiteNegativo)
            if (!permiteNegativo && numero < 0.0G) return false
            numero.abs() < BigDecimal.TEN.pow(regla as int)
        } catch (ErrorNegocio ignored) {
            false
        }
    }

    private static BigDecimal numero(Object valor, String nombre) {
        Montos.leer(valor, nombre)
    }

    private static int entero(Object valor, String nombre) {
        try {
            numero(valor, nombre).intValueExact()
        } catch (ArithmeticException ignored) {
            throw ErrorNegocio.regla("El ${nombre} debe ser un número entero.")
        }
    }

    /** SAD §10, tb_socio.actividad_economica (obligatoria): la declarada en la solicitud; si falta el detalle, su condición laboral. */
    static String actividadPrincipal(Map f) {
        Map a = ((f.actividades ?: []) as List<Map>)[0]
        [a?.actividadEmpresa, (f.autorizacion as Map)?.actividadEconomica, (a?.condicion as String)?.replace('_', ' ')?.toLowerCase()?.capitalize()]
                .collect { (it as String)?.trim() }.find()?.take(100)
    }

    private Map registrarSocio(String cedula, Map datos, String actividadEconomica) {
        Map c = core.socio(cedula)
        if (!c) throw ErrorNegocio.regla('La cédula no corresponde a un socio activo en el core de la cooperativa. Primero registra al socio en el core.')
        if (!Alcance.incluyeAgencia(c.agencia)) throw ErrorNegocio.noEncontrado('El socio')
        if (!datos?.fechaNacimiento) throw ErrorNegocio.regla('Completa la fecha de nacimiento del socio.')
        if (!actividadEconomica) throw ErrorNegocio.regla('Indica la actividad económica del socio.')
        def ap = (c.apellidos as String).split(' ', 2)
        try {
            Long id = bd.insertar('tb_socio', [
                numero_socio    : c.numeroSocio, identificacion: cedula, apellido_paterno: ap[0], apellido_materno: ap.length > 1 ? ap[1] : null,
                nombres         : c.nombres, fecha_nacimiento: LocalDate.parse(datos.fechaNacimiento as String),
                actividad_economica: actividadEconomica, agencia: c.agencia, fecha_ingreso: LocalDate.now().minusMonths((c.antiguedadMeses ?: 0) as Long),
            ] + columnas(datos, CONTACTO), 'ID_SOCIO')
            socios.porId(id)
        } catch (DuplicateKeyException ex) {      // otro envío simultáneo registró al mismo socio
            Map existente = socios.porCedula(cedula)
            if (!existente) throw ex
            existente
        }
    }

    private static List<String> camposCambiados(Map ficha, Map datos, String actividadEconomica) {
        Map<String, Object> nuevos = columnas(datos, SOCIO_EDITABLE)
        if (actividadEconomica) nuevos.actividad_economica = actividadEconomica
        def texto = { v -> v instanceof Boolean ? Filas.sn(v) : v?.toString() }
        nuevos.findAll { String col, v -> texto(ficha[Filas.camel(col)]) != texto(v) }.keySet().collect { Filas.camel(it) }
    }

    private void actualizarSocio(Long idSocio, Map d) {
        def cols = columnas(d, SOCIO_EDITABLE)
        if (!cols) return
        bd.ejecutar("UPDATE tb_socio SET ${cols.keySet().collect { "${it} = :${it}" }.join(', ')} WHERE id_socio = :idSocio",
                cols + [idSocio: idSocio])
    }

    // ================================================================ 1.2 Validación de identidad (KYC)
    /**
     * CU-1.2: el Registro Civil y las listas se consultan fuera de toda transacción, para no retener una conexión del pool
     * ni la fila de la solicitud mientras responden. Al guardar se vuelven a revisar el estado y los intentos.
     */
    Map validarIdentidad(Long id, Map datos = [:]) {
        String codigoEnviado = (datos?.codigoDactilar as String)?.trim()?.toUpperCase(Locale.ROOT)
        String cedula = enTransaccion {
            Map s = bloquearSinKyc(id)
            // OWASP A06 / ADR 0009: el límite y el formato se revisan antes de consultar a los servicios externos
            if (intentosDactilarAgotados(id)) throw dactilarInvalido(DACTILAR_AGOTADO)
            if (!codigoEnviado || !BiometriaWebAuthnServicio.formatoCodigoDactilarValido(codigoEnviado)) {
                throw dactilarInvalido('Ingresa el código dactilar válido de 10 caracteres alfanuméricos del reverso de tu cédula.')
            }
            socios.porId(s.idSocio as Long).cedula
        }
        Map rc = externos.registroCivil(cedula) ?: [:]
        Map listas = externos.listasRestrictivas(cedula)
        // Sin respuesta no hay coincidencia ni descarte: se intenta más tarde
        if (!listas) throw new ErrorIntegracion('las listas de control', 'Las listas de control no entregaron respuesta.')
        Map r = enTransaccion { guardarIdentidad(id, codigoEnviado, rc, listas) }
        // El fallo ya quedó confirmado en la bitácora: el error se lanza después para que no lo revierta
        if (r.error) throw (ErrorNegocio) r.error
        r
    }

    /** Solo un KYC aprobado llega a 1.3: repetirlo volvería a consultar y podría degradar el resultado. */
    private Map bloquearSinKyc(Long id) {
        Map s = tomar(id)
        exigirEstado(s, 'EN_PROCESO')
        if (idx(s.idSubetapa as String) >= idx('1.3')) throw ErrorNegocio.conflicto('La identidad ya fue validada para esta solicitud.')
        s
    }

    private Map guardarIdentidad(Long id, String codigoEnviado, Map rc, Map listas) {
        Map socio = socios.porId(bloquearSinKyc(id).idSocio as Long)
        // CU-1.2 (SAD v12 / ADR 0009): cédula vigente, datos civiles y código dactilar (filtro knock-out) contra el Registro Civil
        boolean cedulaOk = rc.estadoCedula == 'VIGENTE'
        LocalDate nacimientoRc = fechaRegistroCivil(rc)
        boolean nombreOk = Cedula.mismoNombre(rc.nombre as String, "${socio.apellidoPaterno ?: ''} ${socio.apellidoMaterno ?: ''} ${socio.nombres ?: ''}")
        boolean fechaOk = nacimientoRc != null && nacimientoRc == fechaLocal(socio.fechaNacimiento)
        boolean datosOk = nombreOk && fechaOk
        String codigoEsperado = (rc.codigoDactilar as String)?.trim()?.toUpperCase(Locale.ROOT)
        boolean dactilarOk = codigoEsperado && codigoEnviado == codigoEsperado
        // Una coincidencia que Cumplimiento ya descartó no vuelve a bloquear mientras sea la misma
        Map previa = repo.kyc(id)
        boolean descartada = !LISTAS.every { listas[it] == 'SATISFACTORIO' } && previa?.revisionListas == 'DESCARTADA' &&
                [previa.listaUafe, previa.listaOfac, previa.listaOnu] == LISTAS.collect { listas[it] }
        boolean listasOk = descartada || LISTAS.every { listas[it] == 'SATISFACTORIO' }
        // PLA/FT es independiente del código: con coincidencia se bloquea aunque el código falle o el Registro Civil no lo entregue
        // Envíos simultáneos: otro pudo agotar los intentos durante la consulta
        if (listasOk && intentosDactilarAgotados(id)) throw dactilarInvalido(DACTILAR_AGOTADO)
        if (listasOk && !codigoEsperado) {
            bd.auditar(UsuarioActual.usuario(), 'KYC_RC_SIN_DACTILAR', 'SOLICITUD', id, 'Registro Civil no devolvió código dactilar', UsuarioActual.ip())
            return [error: new ErrorNegocio(HttpStatus.BAD_GATEWAY, 'SERVICIO_NO_DISPONIBLE',
                    'El Registro Civil no devolvió el código dactilar del titular. Intenta nuevamente más tarde.')]
        }
        if (listasOk && !dactilarOk) {
            // Permite reintento sin bloquear la solicitud ni mezclar con BLOQUEADA_PLA_FT
            bd.auditar(UsuarioActual.usuario(), AuditoriaSeguridad.DACTILAR_NO_COINCIDE, 'SOLICITUD', id,
                    'Código dactilar no coincide con Registro Civil (reintento permitido)', UsuarioActual.ip())
            return [error: dactilarInvalido(intentosDactilarAgotados(id) ? DACTILAR_AGOTADO :
                    'El código dactilar no coincide con el Registro Civil. Verifica los 10 caracteres del reverso de tu cédula e intenta nuevamente.')]
        }
        String resultado = !listasOk ? 'RECHAZADO' : (cedulaOk && datosOk ? 'APROBADO' : 'OBSERVADO')
        List<String> diferencias = []
        if (!cedulaOk) diferencias << 'la cédula no está vigente'
        if (!nombreOk) diferencias << 'los nombres no coinciden'
        if (!fechaOk) diferencias << 'la fecha de nacimiento no coincide'

        String obs = resultado == 'OBSERVADO'
                ? "Registro Civil: ${diferencias.join(', ')}. Requiere verificación presencial.".toString()
                : null

        bd.ejecutar('DELETE FROM tb_validacion_kyc WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_validacion_kyc', [
            id_solicitud : id, cedula_verificada: cedulaOk, nombre_registro_civil: rc.nombre, fecha_nacimiento_rc: nacimientoRc,
            datos_validados: datosOk, codigo_dactilar_validado: dactilarOk,
            metodo_biometrico_dispositivo: null,
            lista_uafe: listas.uafe ?: 'NO_SATISFACTORIO', lista_ofac: listas.ofac ?: 'NO_SATISFACTORIO',
            lista_onu    : listas.onu ?: 'NO_SATISFACTORIO', resultado: resultado, id_usuario: UsuarioActual.idUsuario(),
            observaciones: obs,
        ] + (descartada ? [revision_listas: previa.revisionListas, revisado_por: previa.revisadoPor,
                           motivo_revision: previa.motivoRevision, fecha_revision: previa.fechaRevision] : [:]))
        String actor = UsuarioActual.rol() == 'SOCIO' ? 'Socio (app móvil)' : UsuarioActual.nombre()
        switch (resultado) {
            case 'APROBADO':
                bd.avanzarEtapa(id, '1.3', 'Identidad verificada',
                        'Cédula vigente, código dactilar y datos confirmados en el Registro Civil, listas UAFE/OFAC/ONU satisfactorias.', actor)
                break
            case 'OBSERVADO':
                bd.avanzarEtapa(id, '1.2', 'Identidad observada', 'No se pudo confirmar tus datos en el Registro Civil. Acércate a tu agencia con tu cédula.', actor)
                break
            default:
                // Coincidencia en listas PLA/FT: BLOQUEADA y derivada a Cumplimiento (SAD Tabla 7.3 → 422)
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'BLOQUEADA' WHERE id_solicitud = :id", [id: id])
                bd.avanzarEtapa(id, '1.2', 'Solicitud en revisión', 'Necesitamos una revisión adicional antes de continuar. Tu asesor se comunicará contigo.', actor)
                bd.avanzarEtapa(id, '1.2', 'Derivada a Cumplimiento',
                        'Coincidencia en listas de control PLA/FT (UAFE/OFAC/ONU): revisión del oficial de cumplimiento.', 'Sistema', false)
        }
        bd.auditar(UsuarioActual.usuario(), 'KYC', 'SOLICITUD', id, "Resultado ${resultado}", UsuarioActual.ip())
        [resultado: resultado, bloqueada: resultado == 'RECHAZADO', derivadaA: resultado == 'RECHAZADO' ? 'CUMPLIMIENTO' : null,
         cedulaVerificada: cedulaOk, datosValidados: datosOk, codigoDactilarValidado: dactilarOk,
         fechaNacimientoDifiere: difiereNacimiento(nacimientoRc, fechaLocal(socio.fechaNacimiento)),
         listas: listas, solicitud: repo.cabecera(id)]
    }

    private static LocalDate fechaRegistroCivil(Map rc) {
        if (!rc?.fechaNacimiento) return null
        try {
            LocalDate.parse(rc.fechaNacimiento as String)
        } catch (java.time.format.DateTimeParseException ignorada) {
            throw new ErrorIntegracion('el Registro Civil', 'El Registro Civil entregó una fecha de nacimiento no válida.')
        }
    }

    private static boolean difiereNacimiento(LocalDate registroCivil, LocalDate ficha) {
        registroCivil != null && ficha != null && registroCivil != ficha
    }

    /**
     * Cumplimiento resuelve una coincidencia en listas: descartada, la solicitud vuelve a 1.2 para repetir el KYC;
     * confirmada, queda rechazada. No la resuelve quien hizo el KYC.
     */
    @Transactional
    Map resolverCumplimiento(Long id, Map d) {
        bloquearSocio(id)
        Map s = tomar(id)
        exigirEstado(s, 'BLOQUEADA')
        String resultado = d?.resultado
        if (!(resultado in REVISIONES_LISTAS)) throw ErrorNegocio.regla('El resultado debe ser DESCARTADA o CONFIRMADA.')
        String motivo = motivoObligatorio(d)
        Map kyc = repo.kyc(id)
        if (!kyc) throw ErrorNegocio.conflicto('La solicitud no tiene una validación de identidad que revisar.')
        if (kyc.idUsuario != null && (kyc.idUsuario as Long) == UsuarioActual.idUsuario()) {
            throw ErrorNegocio.prohibido('Otra persona debe resolver la coincidencia: tú hiciste la validación de identidad.')
        }
        bd.ejecutar('''UPDATE tb_validacion_kyc SET revision_listas = :r, revisado_por = :u, motivo_revision = :m,
                              fecha_revision = LOCALTIMESTAMP WHERE id_solicitud = :id''',
                [r: resultado, u: UsuarioActual.usuario().take(40), m: motivo, id: id])
        if (resultado == 'DESCARTADA') {
            bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'EN_PROCESO' WHERE id_solicitud = :id", [id: id])
            bd.avanzarEtapa(id, '1.2', 'Revisión completada', 'Para continuar, repite la verificación de identidad.', 'Sistema')
            if (!socios.autorizacionVigente(s.idSocio as Long)) ConsentimientoServicio.suspender(bd, id, '1.2')
        } else {
            cerrar(id, 'RECHAZADO')
            bd.avanzarEtapa(id, '1.2', 'Solicitud no aprobada', 'La solicitud no puede continuar.', 'Sistema')
        }
        // El motivo queda solo en la revisión: puede nombrar a otras personas, y la bitácora no se corrige después
        bd.avanzarEtapa(id, '1.2', "Coincidencia ${resultado.toLowerCase()} por Cumplimiento".toString(), null, UsuarioActual.nombre(), false)
        bd.auditar(UsuarioActual.usuario(), 'REVISION_LISTAS', 'SOLICITUD', id, resultado, UsuarioActual.ip())
        repo.cabecera(id)
    }

    /**
     * Corrige la fecha de nacimiento de la ficha con la del Registro Civil (no con una enviada), mientras el socio no tenga
     * una identidad aprobada. Después se puede repetir el KYC.
     */
    Map corregirFechaNacimiento(Long id, Map d) {
        String motivo = motivoObligatorio(d)
        String cedula = enTransaccion { socios.porId(sinIdentidadAprobada(id).idSocio as Long).cedula }
        Map rc = externos.registroCivil(cedula)
        if (!rc?.fechaNacimiento) throw new ErrorIntegracion('el Registro Civil', 'El Registro Civil no entregó la fecha de nacimiento.')
        LocalDate fecha = fechaRegistroCivil(rc)
        exigirEdadAdmisible(fecha, 'fecha de nacimiento del Registro Civil')
        enTransaccion {
            Long idSocio = sinIdentidadAprobada(id).idSocio as Long
            LocalDate anterior = fechaLocal(socios.porId(idSocio).fechaNacimiento)
            if (anterior == fecha) throw ErrorNegocio.conflicto('La fecha de nacimiento ya coincide con la del Registro Civil.')
            bd.ejecutar('UPDATE tb_socio SET fecha_nacimiento = :f WHERE id_socio = :s', [f: fecha, s: idSocio])
            bd.avanzarEtapa(id, '1.2', 'Fecha de nacimiento corregida', 'Tomada del Registro Civil. Repite la validación de identidad.',
                    UsuarioActual.nombre(), false)
            bd.auditar(UsuarioActual.usuario(), 'CORREGIR_FECHA_NACIMIENTO', 'SOCIO', idSocio,
                    "Solicitud ${id}: campo fechaNacimiento. ${sinDatosPersonales(motivo)}".toString().take(1000), UsuarioActual.ip())
            repo.cabecera(id)
        }
    }

    /** Bloquea al socio y luego la solicitud, en el mismo orden que la evaluación. */
    private Map sinIdentidadAprobada(Long id) {
        Long idSocio = bd.uno('SELECT id_socio FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])?.idSocio as Long
        if (idSocio != null) socios.bloquear(idSocio)
        Map s = bloquearSinKyc(id)
        Number aprobadas = bd.valor('''SELECT COUNT(*) FROM tb_validacion_kyc k JOIN tb_solicitud_credito s ON s.id_solicitud = k.id_solicitud
                                        WHERE s.id_socio = :s AND k.resultado = 'APROBADO' ''', [s: s.idSocio]) as Number
        if (aprobadas && aprobadas.intValue() > 0) {
            throw ErrorNegocio.conflicto('La identidad del socio ya fue aprobada: la fecha de nacimiento no se cambia.')
        }
        s
    }

    private static String motivoObligatorio(Map d) {
        String motivo = (d?.motivo as String)?.trim()
        if (!motivo || motivo.length() < 10 || motivo.length() > 400) throw ErrorNegocio.regla('Escribe el motivo (entre 10 y 400 caracteres).')
        motivo
    }

    /**
     * CU-1.2: el Jefe de Agencia autoriza otros MAX_INTENTOS_DACTILAR intentos cuando se agotaron. No valida la identidad ni
     * borra los fallos: deja en la bitácora quién autorizó y por qué, y desde ahí se vuelve a contar.
     */
    @Transactional
    Map desbloquearDactilar(Long id, Map d) {
        bloquearSinKyc(id)
        String motivo = (d?.motivo as String)?.trim()
        if (!motivo || motivo.length() < 10) throw ErrorNegocio.regla('Escribe el motivo del desbloqueo (mínimo 10 caracteres).')
        if (!intentosDactilarAgotados(id)) throw ErrorNegocio.conflicto('La solicitud todavía tiene intentos de código dactilar.')
        bd.auditar(UsuarioActual.usuario(), AuditoriaSeguridad.DACTILAR_DESBLOQUEO, 'SOLICITUD', id, sinDatosPersonales(motivo).take(400), UsuarioActual.ip())
        [desbloqueada: true, intentos: MAX_INTENTOS_DACTILAR]
    }

    private static ErrorNegocio dactilarInvalido(String mensaje) {
        new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, CodigoError.CODIGO_DACTILAR_INVALIDO, mensaje)
    }

    private boolean intentosDactilarAgotados(Long id) {
        auditoriaSeguridad != null && auditoriaSeguridad.contarFallosDactilar(id) >= MAX_INTENTOS_DACTILAR
    }

    // ================================================================ 1.3 Recolección documental
    /**
     * CU-1.3. El respaldo de garantía puede traer la garantía que sustenta («extend» del SAD): código del módulo v15 (A11
     * garante personal, A12 prenda, A13 hipoteca) y valor o cobertura. Solo lo registra el personal de la cooperativa y
     * solo cuenta en el colateral cuando otra persona valida el documento ({@link #revisarDocumento}).
     * El archivo se revisa antes de abrir la transacción: el antivirus no retiene la solicitud ni una conexión.
     */
    List<Map> registrarDocumento(Long id, String tipo, MultipartFile archivo, String garantia = null, BigDecimal valorGarantia = null) {
        if (!(tipo in TIPOS_DOCUMENTO)) throw ErrorNegocio.regla('Tipo de documento no válido.')
        if (UsuarioActual.rol() == 'SOCIO' && !(tipo in DOCUMENTOS_DEL_SOCIO)) {
            throw new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'TIPO_NO_PERMITIDO', 'Este documento lo carga la cooperativa, no la app.')
        }
        if (!archivo || archivo.empty) throw ErrorNegocio.regla('Adjunta un archivo.')
        String mime = archivo.contentType ?: 'application/octet-stream'
        if (!(mime in MIME_PERMITIDOS)) throw ErrorNegocio.regla('Formato no permitido. Usa PDF, JPG, PNG o WEBP.')
        byte[] bytes = archivo.bytes
        if (tipoReal(bytes) != mime) throw archivoNoValido('El contenido del archivo no corresponde a su formato. Usa un PDF, JPG, PNG o WEBP.')
        String amenaza = antivirus?.amenaza(bytes)
        if (amenaza) {
            log.warn('Solicitud {}: el antivirus rechazó un documento {} ({})', id, tipo, amenaza)
            throw archivoNoValido('El archivo no pasó la revisión de seguridad. Usa otro.')
        }
        enTransaccion { guardarDocumento(id, tipo, archivo.originalFilename, bytes, mime, garantia, valorGarantia) }
    }

    private List<Map> guardarDocumento(Long id, String tipo, String original, byte[] bytes, String mime, String garantia, BigDecimal valorGarantia) {
        Map s = repo.bloquear(id)
        exigirSinSuspender(s)
        // Un crédito ya desembolsado sin contrato o pagaré cargados los recibe antes de legalizarlo
        boolean porLegalizar = s.estado == 'DESEMBOLSADA' && tipo in DOCUMENTOS_FIRMADOS && UsuarioActual.rol() != 'SOCIO' &&
                !repo.condicion(id)?.fechaLegalizacion
        if (!(s.estado in ['EN_PROCESO', 'APROBADA']) && !porLegalizar) throw ErrorNegocio.conflicto('La solicitud ya no admite documentos.')
        if (s.estado == 'EN_PROCESO' && idx(s.idSubetapa as String) < idx('1.3')) {
            throw ErrorNegocio.conflicto('Primero valida la identidad del socio (KYC).')
        }
        if (garantia || valorGarantia != null) {
            if (tipo != 'RESPALDO_GARANTIA') throw ErrorNegocio.regla('La garantía se registra con su documento de respaldo (RESPALDO_GARANTIA).')
            if (!(garantia in GARANTIAS_RESPALDADAS)) throw ErrorNegocio.regla("Garantía no válida: use ${GARANTIAS_RESPALDADAS.join(', ')}.")
            if (valorGarantia == null || valorGarantia < 0.01G || valorGarantia > 9999999999.99G) throw ErrorNegocio.regla('Indica el valor o la cobertura de la garantía.')
            if (s.estado != 'EN_PROCESO' || idx(s.idSubetapa as String) > idx('1.3')) {
                throw ErrorNegocio.conflicto('La garantía se registra antes de validar los datos internos (CU-2.1).')
            }
        }
        Map socio = socios.porId(s.idSocio as Long)
        String ext = EXTENSION[mime]
        String nombre = "${tipo.toLowerCase().replace('_', '-')}-${System.currentTimeMillis()}.${ext}"
        String uri = nube.guardarDocumento(socio.cedula as String, id, nombre, bytes, mime)
        bd.insertar('tb_documento', [
            id_solicitud : id, tipo: tipo, nombre_archivo: nombreSeguro(original, nombre, ext),
            tipo_mime    : mime, tamano_bytes: bytes.length, uri_expediente: uri,
            hash_sha256  : MessageDigest.getInstance('SHA-256').digest(bytes).encodeHex().toString(),
            cargado_por  : UsuarioActual.usuario().take(40), garantia: garantia ?: null, valor_garantia: valorGarantia,
        ])
        bd.auditar(UsuarioActual.usuario(), 'CARGAR_DOCUMENTO', 'SOLICITUD', id, tipo, UsuarioActual.ip())
        if (garantia) {
            bd.auditar(UsuarioActual.usuario(), 'REGISTRAR_GARANTIA', 'SOLICITUD', id, "${garantia} por ${valorGarantia.toPlainString()}".toString(), UsuarioActual.ip())
        }
        repo.documentos(id)
    }

    private static ErrorNegocio archivoNoValido(String mensaje) { new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'ARCHIVO_NO_VALIDO', mensaje) }

    /** Tipo del archivo según sus primeros bytes; null si no es ninguno de los permitidos. */
    static String tipoReal(byte[] b) {
        String inicio = new String(b, 0, Math.min(b.length, 12), 'ISO-8859-1')
        if (inicio.startsWith('%PDF-')) return 'application/pdf'
        if (inicio.startsWith('\u00ff\u00d8\u00ff')) return 'image/jpeg'
        if (inicio.startsWith('\u0089PNG\r\n\u001a\n')) return 'image/png'
        inicio.startsWith('RIFF') && inicio.length() == 12 && inicio.endsWith('WEBP') ? 'image/webp' : null
    }

    /** Nombre original sin ruta ni extensiones, con la extensión que corresponde al contenido. */
    private static String nombreSeguro(String original, String respaldo, String ext) {
        String base = (original ?: '').replaceAll(/^.*[\\\/]/, '').replaceAll(/\.[^.]*$/, '').replaceAll(/[^\w\- ]/, '_').trim()
        base ? "${base.take(190)}.${ext}".toString() : respaldo
    }

    /**
     * PUT …/documentos/{idDocumento}/revision: una persona distinta de quien cargó el documento lo valida o lo rechaza, con
     * observación. No cambia una decisión ya tomada: si la evaluación corrió sin el respaldo, el caso está sujeto a
     * verificación y lo resuelve el comité, que ve la revisión en el expediente.
     */
    @Transactional
    List<Map> revisarDocumento(Long id, Long idDocumento, Map d) {
        Map s = repo.bloquear(id)
        exigirSinSuspender(s)
        Map c = repo.condicion(id)
        boolean abierta = s.estado in ['EN_PROCESO', 'EN_COMITE', 'APROBADA'] && idx(s.idSubetapa as String) >= idx('1.3')
        if (!abierta || c?.contratoFirmado || c?.pagareFirmado) throw ErrorNegocio.conflicto('La solicitud ya no admite revisiones de documentos.')
        String resultado = d?.resultado
        if (!(resultado in REVISIONES)) throw ErrorNegocio.regla('El resultado de la revisión debe ser VALIDADO o RECHAZADO.')
        String observacion = (d.observacion as String)?.trim() ?: null
        if (resultado == 'RECHAZADO' && !observacion) throw ErrorNegocio.regla('Escribe por qué rechazas el documento.')
        if (observacion && observacion.length() > 400) throw ErrorNegocio.regla('La observación admite máximo 400 caracteres.')
        Map doc = bd.uno('SELECT id_documento, tipo, estado, cargado_por FROM tb_documento WHERE id_documento = :d AND id_solicitud = :id',
                [d: idDocumento, id: id])
        if (!doc) throw ErrorNegocio.noEncontrado('El documento')
        String revisor = UsuarioActual.usuario().take(40)
        if (revisor.equalsIgnoreCase(doc.cargadoPor as String)) throw ErrorNegocio.prohibido('Otra persona debe revisar el documento que cargaste.')
        bd.ejecutar('''UPDATE tb_documento SET estado = :r, revisado_por = :u, fecha_revision = LOCALTIMESTAMP, observacion_revision = :o
                        WHERE id_documento = :d AND id_solicitud = :id''', [r: resultado, u: revisor, o: observacion, d: idDocumento, id: id])
        bd.auditar(UsuarioActual.usuario(), 'REVISAR_DOCUMENTO', 'DOCUMENTO', idDocumento,
                "Solicitud ${id}: ${doc.tipo} ${doc.estado} → ${resultado}${observacion ? '. ' + observacion : ''}".toString(), UsuarioActual.ip())
        repo.documentos(id)
    }

    /** Documentos exigidos que ninguna persona validó; vacío si el expediente está completo. */
    private List<String> documentosPendientes(Long id) {
        List<Map> docs = repo.documentos(id)
        def validado = { List<String> tipos -> docs.any { it.estado == 'VALIDADO' && it.tipo in tipos } }
        List<String> faltan = []
        if (!validado(['CEDULA'])) faltan << 'falta validar la cédula'
        if (!validado(['PLANILLA_SERVICIO'])) faltan << 'falta validar la planilla de servicio básico'
        if (!validado(RESPALDOS_INGRESO)) faltan << 'falta validar el respaldo de ingresos'
        if (docs.any { it.tipo == 'RESPALDO_GARANTIA' && it.estado == 'RECIBIDO' }) faltan << 'falta revisar el respaldo de la garantía'
        // La garantía que contó en la decisión debe conservar su respaldo, salvo que el comité haya decidido sabiendo que lo perdió
        Map evaluada = ((bd.uno('SELECT detalle FROM tb_evaluacion WHERE id_solicitud = :id', [id: id])?.detalle ?: [:]) as Map).garantia as Map
        if (evaluada?.codigo in GARANTIAS_RESPALDADAS) {
            // Se busca el mismo respaldo: que después se valide otro de mayor prelación no lo invalida
            boolean respaldada = docs.any { it.tipo == 'RESPALDO_GARANTIA' && it.estado == 'VALIDADO' && it.garantia == evaluada.codigo &&
                    (it.valorGarantia as BigDecimal) >= (evaluada.valor as BigDecimal) }
            if (!respaldada && !comiteDecidioTrasRechazo(id)) faltan << 'la garantía evaluada ya no tiene un respaldo validado'
        }
        faltan
    }

    private boolean comiteDecidioTrasRechazo(Long id) {
        ((bd.valor('''SELECT COUNT(*) FROM tb_decision d WHERE d.id_solicitud = :id AND d.instancia = 'COMITE' AND d.veredicto_maestro = 'APROBADO'
                         AND d.fecha > (SELECT MAX(x.fecha_revision) FROM tb_documento x WHERE x.id_solicitud = d.id_solicitud
                                           AND x.tipo = 'RESPALDO_GARANTIA' AND x.estado = 'RECHAZADO')''', [id: id]) ?: 0) as Number) > 0
    }

    /** Archivo de un documento del expediente digital; cada descarga queda en la bitácora (LOPDP). */
    Map descargarDocumento(Long id, Long idDocumento) {
        repo.cabecera(id)            // fuera del alcance de la sesión: 404, como el resto del expediente
        Map d = bd.uno('SELECT nombre_archivo, tipo_mime, uri_expediente FROM tb_documento WHERE id_documento = :d AND id_solicitud = :id',
                [d: idDocumento, id: id])
        if (!d) throw ErrorNegocio.noEncontrado('El documento')
        Map archivo = nube.leerDocumento(d.uriExpediente as String)
        if (!archivo?.contenido) throw ErrorNegocio.noEncontrado('El archivo en el expediente digital')
        bd.auditar(UsuarioActual.usuario(), 'DESCARGA_DOCUMENTO', 'DOCUMENTO', idDocumento, "Solicitud ${id}".toString(), UsuarioActual.ip())
        [nombre: d.nombreArchivo, mime: d.tipoMime ?: archivo.mime ?: 'application/octet-stream', contenido: archivo.contenido]
    }

    // ================================================================ SD-02 Recolección y consolidación (CU-2.1 … CU-2.3)
    /** SD-02 · CU-2.1: comprueba que estén los documentos exigidos y consulta los datos internos en el core (POST …/datos-internos). */
    @Transactional
    Map validarDatosInternos(Long id) {
        bloquearSocio(id)
        Map s = tomar(id)
        exigirEstado(s, 'EN_PROCESO')
        if (idx(s.idSubetapa as String) > idx('2.2')) throw ErrorNegocio.conflicto('Los datos internos ya fueron consultados.')
        recolectarInternos(id, s)
        bd.auditar(UsuarioActual.usuario(), 'DATOS_INTERNOS', 'SOLICITUD', id, null, UsuarioActual.ip())
        [resultado: null, datosInternos: repo.datosInternos(id), solicitud: repo.cabecera(id)]
    }

    /**
     * SD-02 · CU-2.2 y CU-2.3 (POST …/datos-externos): re-verifica el consentimiento LOPDP, consulta el buró y la
     * central de riesgos SB/SEPS en paralelo fuera de toda transacción de BD (para no retener conexiones del pool
     * Hikari mientras esperan las llamadas HTTP y sus auditorías REQUIRES_NEW), integra, limpia, imputa y normaliza
     * los datos, guarda el vector consolidado y, al confirmar la transacción, publica DatosConsolidados, que dispara
     * SD-03 y CU-4.1.
     * Idempotente: si los datos ya están consolidados (3.1) solo vuelve a publicar el evento (recuperación).
     */
    Map validarDatosExternos(Long id) { consultarYConsolidar(id, null) }

    /**
     * Recuperación de SD-02: solicitudes en 2.2 cuya consulta externa empezó y no se consolidó (caída, tiempo agotado). Repite
     * la consulta hasta {@link #MAX_CONSULTAS_EXTERNAS} veces en total; después espera a una persona. Devuelve las consolidadas.
     */
    int recuperarConsultas(int minutos) {
        consultasInterrumpidas(minutos).count { Long id ->
            try {
                consultarYConsolidar(id, minutos) != null
            } catch (Exception ex) {
                log.warn('No se pudo completar la consulta externa de la solicitud {}; se intentará de nuevo', id, ex)
                false
            }
        } as int
    }

    private List<Long> consultasInterrumpidas(int minutos, Long id = null) {
        bd.lista('''SELECT s.id_solicitud FROM tb_solicitud_credito s
                     WHERE s.estado = 'EN_PROCESO' AND s.id_subetapa = '2.2' AND (:id IS NULL OR s.id_solicitud = :id)
                       AND EXISTS (SELECT 1 FROM tb_consentimiento_lopdp c WHERE c.id_socio = s.id_socio AND c.revocado = 'N' AND c.reemplazado = 'N'
                                      AND c.vigente_hasta >= TRUNC(SYSDATE) AND c.version_texto = :v)
                       AND (SELECT COUNT(*) FROM tb_auditoria a WHERE a.entidad = 'SOLICITUD' AND a.id_entidad = TO_CHAR(s.id_solicitud)
                               AND a.accion = 'CONSULTAR_DATOS_EXTERNOS') BETWEEN 1 AND :max - 1
                       AND NOT EXISTS (SELECT 1 FROM tb_auditoria a WHERE a.entidad = 'SOLICITUD' AND a.id_entidad = TO_CHAR(s.id_solicitud)
                               AND a.accion = 'CONSULTAR_DATOS_EXTERNOS' AND a.fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(:m, 'MINUTE'))
                     ORDER BY s.fecha_etapa FETCH FIRST 20 ROWS ONLY''',
                [id: id, v: ConsentimientoServicio.VERSION_TEXTO, max: MAX_CONSULTAS_EXTERNAS, m: minutos])
                .collect { (it.idSolicitud as Number).longValue() }
    }

    /** @param recuperarTras null si la pide una persona; si no, minutos sin avance (otra réplica pudo tomarla: devuelve null) */
    private Map consultarYConsolidar(Long id, Integer recuperarTras) {
        Map prep = enTransaccion {
            Map s = tomar(id)
            if (recuperarTras != null && !consultasInterrumpidas(recuperarTras, id)) return [omitir: true]
            exigirEstado(s, 'EN_PROCESO')
            if (idx(s.idSubetapa as String) < idx('2.2')) {
                throw ErrorNegocio.conflicto('Primero valida los datos internos del socio (CU-2.1).')
            }
            if (idx(s.idSubetapa as String) > idx('2.2')) return [necesitaExternos: false]
            // Guardián LOPDP (SD-02): se re-verifica el consentimiento vigente (versión actual) antes de cualquier consulta externa
            if (!socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO)) throw ErrorNegocio.sinConsentimiento()
            bd.auditar(UsuarioActual.usuario(), 'CONSULTAR_DATOS_EXTERNOS', 'SOLICITUD', id, 'Buró y central de riesgos', UsuarioActual.ip())
            [necesitaExternos: true, cedula: socios.porId(s.idSocio as Long).cedula]
        }
        if (prep.omitir) return null
        Map<String, Map> externo = prep.necesitaExternos ? consultarExternosEnParalelo(prep.cedula as String) : null
        enTransaccion {
            Map s = repo.bloquear(id)
            exigirEstado(s, 'EN_PROCESO')
            if (idx(s.idSubetapa as String) < idx('2.2')) {
                throw ErrorNegocio.conflicto('Primero valida los datos internos del socio (CU-2.1).')
            }
            consolidar(id, s, externo)
        }
    }

    /** Canal móvil: el socio envía su solicitud; se ejecutan CU-2.1 a CU-2.3 y el evento dispara SD-03. */
    Map procesar(Long id) {
        enTransaccion {
            bloquearSocio(id)
            Map s = repo.bloquear(id)
            exigirEstado(s, 'EN_PROCESO')
            if (idx(s.idSubetapa as String) < idx('2.2')) {
                recolectarInternos(id, s)
            }
        }
        validarDatosExternos(id)
    }

    private <T> T enTransaccion(Closure<T> accion) {
        txManager ? new TransactionTemplate(txManager).execute { accion.call() } : accion.call()
    }

    private void recolectarInternos(Long id, Map s) {
        String sub = s.idSubetapa
        if (idx(sub) < idx('1.3') || repo.kyc(id)?.resultado != 'APROBADO') {
            throw ErrorNegocio.regla('Primero valida la identidad del socio (KYC).')
        }
        Map socio = socios.porId(s.idSocio as Long)
        if (idx(sub) <= idx('1.3')) {
            def docs = repo.documentos(id).findAll { it.estado != 'RECHAZADO' }*.tipo
            def faltan = []
            if (!('CEDULA' in docs)) faltan << 'cédula'
            if (!('PLANILLA_SERVICIO' in docs)) faltan << 'planilla de servicio básico'
            if (!docs.any { it in RESPALDOS_INGRESO }) faltan << 'respaldo de ingresos (rol de pagos, RUC/RISE o declaración)'
            if (faltan) throw ErrorNegocio.regla("Faltan documentos: ${faltan.join(', ')}.")
            bd.avanzarEtapa(id, '2.1', 'Documentos recibidos', 'Expediente digital completo en la nube privada.', UsuarioActual.nombre())
        }
        Map c = core.socio(socio.cedula as String)
        if (!c) throw ErrorNegocio.regla('El core bancario no reconoce a este socio.')
        Map h = (c.historial ?: [:]) as Map
        // Sin créditos anteriores no hay historial; con ellos, el dato que falta se guarda como no informado
        String comportamiento = h.comportamiento ?: (h.creditosAnteriores ? 'NO_INFORMADO' : 'SIN_HISTORIAL')
        def cuentas = (c.cuentas ?: []) as List<Map>
        def saldo = { String tipo ->
            cuentas.findAll { it.estado == 'ACTIVA' && it.tipo == tipo && it.saldo != null }
                    .inject(0.0G) { BigDecimal total, Map cta -> total + new BigDecimal(cta.saldo.toString()) }
        }
        bd.ejecutar('DELETE FROM tb_datos_internos WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_datos_internos', [
            id_solicitud: id, antiguedad_meses: c.antiguedadMeses ?: 0, saldo_ahorros: saldo('AHORRO_VISTA'),
            saldo_certificados: saldo('CERTIFICADO_APORTACION'), saldo_plazo_fijo: saldo('PLAZO_FIJO'),
            creditos_anteriores: h.creditosAnteriores ?: 0, creditos_cancelados: h.creditosCancelados ?: 0,
            max_dias_mora_historico: h.maxDiasMoraHistorico ?: 0, promedio_dias_mora: h.promedioDiasMora ?: 0,
            comportamiento: comportamiento,
        ])
        sincronizarEstado(bd, s.idSocio as Long, socio.estado, c.estado)
        bd.avanzarEtapa(id, '2.2', 'Datos internos consultados',
                "Socio desde hace ${c.antiguedadMeses} meses; comportamiento ${comportamiento.replace('_', ' ').toLowerCase()}.", ACTOR_AUTO)
    }

    private Map consolidar(Long id, Map s, Map<String, Map> externo) {
        Map socio = socios.porId(s.idSocio as Long)
        if (externo != null && idx(s.idSubetapa as String) <= idx('2.2')) {
            // Re-verifica el consentimiento LOPDP vigente (versión actual) al persistir tras las consultas externas
            Map consentimiento = socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO)
            if (!consentimiento) throw ErrorNegocio.sinConsentimiento()
            Long idCons = consentimiento.idConsentimiento as Long
            guardarConsultas(id, idCons, externo)
            bd.ejecutar('UPDATE tb_solicitud_credito SET id_consentimiento = :c WHERE id_solicitud = :id AND id_consentimiento IS NULL', [c: idCons, id: id])
            registrarConsultas(id, '2.3', externo)
        }
        if (idx(repo.cabecera(id).idSubetapa as String) <= idx('2.3')) {
            // CU-2.3 Centralizar y limpiar: vector consolidado con imputaciones y normalización (tb_feature_vector_local)
            Map entradaYCalidad = evaluaciones.armarEntrada(id, s, socio)
            evaluaciones.guardarVector(id, entradaYCalidad.entrada as MotorScoring.Entrada, entradaYCalidad)
            bd.avanzarEtapa(id, '3.1', 'Datos integrados y depurados',
                    "Variables normalizadas para el modelo; ${entradaYCalidad.imputados} valor(es) imputado(s).", ACTOR_AUTO)
        }
        bd.auditar(UsuarioActual.usuario(), 'DATOS_CONSOLIDADOS', 'SOLICITUD', id, null, UsuarioActual.ip())
        eventos.publishEvent(new DatosConsolidados(id))      // SD-03 corre al confirmar esta transacción
        bandeja?.registrar('DatosConsolidados', id, [idSolicitud: id])   // [Objetivo] mismo evento hacia el ESB (bandeja de salida)
        [resultado: null, solicitud: repo.cabecera(id)]
    }

    /** Una fuente sin datos queda como no informada: sus ceros no son un historial limpio. */
    private void guardarConsultas(Long id, Long idConsentimiento, Map<String, Map> externo) {
        bd.ejecutar('DELETE FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id])
        [[fuente: 'BURO_CREDITO', d: externo.buro], [fuente: 'CENTRAL_RIESGOS_SEPS', d: externo.sbSeps]].each { Map x ->
            Map d = x.d as Map
            bd.insertar('tb_consulta_externa', [
                id_solicitud: id, id_consentimiento: idConsentimiento, fuente: x.fuente, score_buro: x.fuente == 'BURO_CREDITO' ? d.score : null,
                operaciones_activas: d.operacionesActivas ?: 0, deuda_total: d.deudaTotal ?: 0, deuda_vencida: d.deudaVencida ?: 0,
                cuota_mensual_sfn: d.cuotaMensual ?: 0, peor_calificacion: (d.peorCalificacion as String)?.take(2),
                max_dias_mora_24m: d.maxDiasMora24m ?: 0, consultas_30d: d.consultas30d, en_demanda_judicial: d.demandaJudicial ? 'S' : 'N',
                informado: d.isEmpty() ? 'N' : 'S',
            ])
        }
    }

    private void registrarConsultas(Long id, String subetapa, Map<String, Map> externo) {
        List<String> sinDatos = [externo.buro ? null : 'el buró', externo.sbSeps ? null : 'la central de riesgos'].findAll()
        if (sinDatos) {
            bd.avanzarEtapa(id, subetapa, 'Consulta externa sin información',
                    "Sin datos de ${sinDatos.join(' ni ')}: el caso requiere verificación.".toString(), ACTOR_AUTO)
        } else {
            bd.avanzarEtapa(id, subetapa, 'Buró y central de riesgos consultados', 'Consultas en paralelo autorizadas por el socio (LOPDP).', ACTOR_AUTO)
        }
    }

    /**
     * Vuelve a consultar el buró y la central cuando las consultas de una solicitud aprobada vencieron. Exige
     * consentimiento vigente y llama a las fuentes fuera de toda transacción.
     * @param idSocio si lo pide el socio, solo actúa sobre una solicitud suya
     */
    private void actualizarConsultas(Long id, Long idSocio = null) {
        Map s = bd.uno('SELECT id_socio, estado FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])
        if (s?.estado != 'APROBADA' || (idSocio != null && (s.idSocio as Long) != idSocio) || !evaluaciones?.consultasVencidas(id)) return
        if (!socios.consentimientoVigente(s.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO)) throw ErrorNegocio.sinConsentimiento()
        bd.auditar(UsuarioActual.usuario(), 'ACTUALIZAR_CONSULTAS', 'SOLICITUD', id, 'Consultas vencidas: buró y central de riesgos', UsuarioActual.ip())
        Map<String, Map> externo = consultarExternosEnParalelo(socios.porId(s.idSocio as Long).cedula as String)
        enTransaccion {
            Map actual = repo.bloquear(id)
            exigirEstado(actual, 'APROBADA')
            Map consentimiento = socios.consentimientoVigente(actual.idSocio as Long, ConsentimientoServicio.VERSION_TEXTO)
            if (!consentimiento) throw ErrorNegocio.sinConsentimiento()
            guardarConsultas(id, consentimiento.idConsentimiento as Long, externo)
            registrarConsultas(id, actual.idSubetapa as String, externo)
        }
    }

    /** Antes de formalizar, si la llamada va a aceptar la oferta o a cambiar su operación. */
    void actualizarConsultasAlFormalizar(Long id, Map f) {
        separacion.exigirSinInteres(id)
        refrescarInactivo(id)
        Map c = repo.condicion(id)
        if (c && (!c.aceptadaSocio || f.tipoOperacion != null || f.idCreditoOrigen != null || FIRMAS.any { f[it] == true && !c[it] })) actualizarConsultas(id)
    }

    /** CU-2.2: buró (AVAL) y central de riesgos SB/SEPS a la vez; se esperan ambas respuestas antes de integrar. */
    private Map<String, Map> consultarExternosEnParalelo(String cedula) {
        CompletableFuture<Map> buro = CompletableFuture.supplyAsync({ externos.buro(cedula) ?: [:] } as Supplier<Map>, ejecutor)
        CompletableFuture<Map> sbSeps = CompletableFuture.supplyAsync({ externos.centralRiesgos(cedula) ?: [:] } as Supplier<Map>, ejecutor)
        try {
            CompletableFuture.allOf(buro, sbSeps).get(TIEMPO_EXTERNOS_S, TimeUnit.SECONDS)
            [buro: buro.get(), sbSeps: sbSeps.get()]
        } catch (ExecutionException ex) {
            buro.cancel(true); sbSeps.cancel(true)
            Throwable causa = ex.cause
            throw causa instanceof RuntimeException ? (RuntimeException) causa : new ErrorIntegracion('Buró / SB-SEPS', 'Falló la consulta externa.', causa)
        } catch (TimeoutException ignored) {
            buro.cancel(true); sbSeps.cancel(true)
            throw new ErrorIntegracion('Buró / SB-SEPS', "El buró o la central de riesgos no respondieron en ${TIEMPO_EXTERNOS_S} s.")
        }
    }

    // ================================================================ 4.2 Revisión manual / comité (SD-04)
    /**
     * POST /decisiones/{id}/comite: deriva el caso al comité cuando la matriz dio «sujeto a verificación» (zona gris)
     * o, con dictamen aprobado, por monto alto: antes de definir condiciones o, si la exposición total del socio superó el
     * umbral automático, mientras el socio no acepte la oferta. Con el contrato firmado solo se deriva si la información
     * actual impide desembolsar: las firmas se anulan y, tras el fallo, se firma de nuevo.
     */
    @Transactional
    Map derivarComite(Long id, Map d) {
        Map s = tomar(id)
        exigirSinSuspender(s)
        boolean zonaGris = s.estado == 'EN_PROCESO' && s.dictamen == 'SUJETO_VERIFICACION'
        Map c = s.estado == 'APROBADA' ? repo.condicion(id) : null
        boolean montoAlto = s.estado == 'APROBADA' && (!c || (c.contratoFirmado || c.pagareFirmado ? impideDesembolsar(id, s, c) : pideComite(id, s, c)))
        if (!zonaGris && !montoAlto) {
            throw ErrorNegocio.conflicto('Solo se derivan al comité los casos en zona gris, los aprobados sin condiciones y las ofertas que con la información actual requieren su fallo.')
        }
        String motivo = (d?.motivo as String)?.trim() ?: (zonaGris ? 'Dictamen de la matriz: sujeto a verificación.' : 'Monto alto: requiere fallo del comité.')
        if (c?.aceptadaSocio) anularAceptacion(id, c)
        if (c?.contratoFirmado || c?.pagareFirmado) anularFirmas(id)
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'EN_COMITE' WHERE id_solicitud = :id", [id: id])
        bd.avanzarEtapa(id, '4.2', 'Derivado a revisión de comité', motivo.take(500), UsuarioActual.nombre())
        bd.auditar(UsuarioActual.usuario(), 'DERIVAR_COMITE', 'SOLICITUD', id, null, UsuarioActual.ip())
        expedienteCompleto(id)
    }

    /**
     * ¿La oferta necesita el fallo del comité? Si ya fue aceptada, la exposición se mide sin descontar ninguna operación de
     * origen, porque la operación puede formalizarse como nueva.
     */
    private boolean pideComite(Long id, Map s, Map c) {
        Map decision = decisionFinal(id)
        boolean delComite = decision?.instancia == 'COMITE'
        if (!c.aceptadaSocio && evaluaciones.excedeUmbral(id, s, c)) return true
        if (c.aceptadaSocio && !delComite && evaluaciones.excedeUmbral(id, s + [idCreditoOrigen: null], c)) return true
        evaluaciones.requiereVerificacion(id, s, c, s.idCreditoOrigen as Long, decision)
    }

    private boolean impideDesembolsar(Long id, Map s, Map c) {
        try {
            evaluaciones.exigirSinImpedimentos(id, s, c, s.idCreditoOrigen as Long, decisionFinal(id))
            false
        } catch (ErrorNegocio ignorado) {
            true
        }
    }

    /** El fallo puede cambiar las condiciones: lo firmado deja de servir y sus documentos no cuentan para desembolsar. */
    private void anularFirmas(Long id) {
        bd.ejecutar("UPDATE tb_condicion_credito SET contrato_firmado = 'N', pagare_firmado = 'N' WHERE id_solicitud = :id", [id: id])
        bd.ejecutar('''UPDATE tb_documento SET estado = 'RECHAZADO', observacion_revision = 'Anulado: el caso volvió al comité antes del desembolso.'
                        WHERE id_solicitud = :id AND tipo IN ('CONTRATO','PAGARE') AND estado <> 'RECHAZADO' ''', [id: id])
        bd.avanzarEtapa(id, '4.2', 'Contrato y pagaré anulados', 'Se firman de nuevo después del fallo del comité.', UsuarioActual.nombre(), false)
        bd.auditar(UsuarioActual.usuario(), 'ANULAR_FIRMAS', 'SOLICITUD', id, null, UsuarioActual.ip())
    }

    private void anularAceptacion(Long id, Map c) {
        bd.ejecutar("UPDATE tb_condicion_credito SET aceptada_socio = 'N', fecha_aceptacion = NULL, garantias_constituidas = 'N', " +
                'pendientes_garantia = NULL, monto_esperado = NULL WHERE id_solicitud = :id', [id: id])
        String detalle = "v${c.version ?: 1} monto=${c.montoAprobado} plazo=${c.plazoMeses} tasa=${c.tasaNominal} aceptada=${c.fechaAceptacion ?: 'sin fecha'}"
        bd.avanzarEtapa(id, '4.2', 'Aceptación anterior anulada', 'La oferta debe revisarla el comité antes de volver a aceptarse.', UsuarioActual.nombre())
        bd.auditar(UsuarioActual.usuario(), 'ANULAR_ACEPTACION', 'SOLICITUD', id, detalle.toString(), UsuarioActual.ip())
    }

    /** PUT /decisiones/{id}/comite/fallo: fallo del comité con acta, votos, responsable, monto y plazo (dictamen final). */
    @Transactional
    Map resolverComite(Long id, Map r) {
        bloquearSocio(id)
        Map s = repo.bloquear(id)
        exigirEstado(s, 'EN_COMITE')
        separacion.exigirOtraPersona(id, [SeparacionFunciones.CREACION], 'emitir el fallo')
        separacion.exigirSinInteres(id, true)
        String dictamen = r.dictamen
        if (!(dictamen in ['APROBADO', 'RECHAZADO'])) throw ErrorNegocio.regla('El dictamen del comité debe ser APROBADO o RECHAZADO.')
        String motivo = (r.motivo as String)?.trim()
        if (!motivo || motivo.length() < 10) throw ErrorNegocio.regla('Escribe el motivo de la resolución (mínimo 10 caracteres).')
        String acta = (r.acta as String)?.trim()
        if (!acta) throw ErrorNegocio.regla('Registra el número del acta del comité.')
        Long idEvaluacion = bd.valor('SELECT id_evaluacion FROM tb_evaluacion WHERE id_solicitud = :id', [id: id]) as Long
        if (!idEvaluacion) throw ErrorNegocio.conflicto('La solicitud no tiene evaluación del motor (SD-03).')
        BigDecimal monto = r.montoAprobado != null ? Montos.leer(r.montoAprobado, 'monto aprobado') : s.montoSolicitado as BigDecimal
        Integer plazo = r.plazo != null ? Montos.entero(r.plazo, 'plazo') : s.plazoMeses as Integer
        Integer favor = Montos.entero(r.votosFavor, 'votos a favor', 99), contra = Montos.entero(r.votosContra, 'votos en contra', 99)   // NUMBER(2)
        exigirMayoria(dictamen, favor, contra)
        if (dictamen == 'APROBADO') {
            exigirAutorizacion(s)
            evaluaciones.validarAprobacion(id, s, monto, plazo)
        }
        bd.insertar('tb_decision', [
            id_evaluacion: idEvaluacion, id_solicitud: id, instancia: 'COMITE', veredicto_maestro: dictamen,
            monto_aprobado: dictamen == 'APROBADO' ? monto : null, plazo: dictamen == 'APROBADO' ? plazo : null,
            cumple_politica: dictamen == 'APROBADO', cruce_score_monto: null, motivo: motivo.take(600), acta_comite: acta.take(120),
            votos_favor: favor, votos_contra: contra, id_usuario: UsuarioActual.idUsuario(),
            usuario_dec: UsuarioActual.usuario().take(120),
        ])
        if (dictamen == 'APROBADO') {
            bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'APROBADA', dictamen = 'APROBADO' WHERE id_solicitud = :id", [id: id])
            bd.avanzarEtapa(id, '4.3', 'Resolución del comité: aprobado', "${motivo} Acta ${acta}. El analista define las condiciones.".toString(), 'Comité de crédito')
        } else {
            cerrar(id, 'RECHAZADO')
            bd.avanzarEtapa(id, '4.2', 'Resolución del comité: rechazado', "${motivo} Acta ${acta}.".toString(), 'Comité de crédito')
        }
        bd.auditar(UsuarioActual.usuario(), 'RESOLUCION_COMITE', 'SOLICITUD', id, "${dictamen} · acta ${acta}".toString(), UsuarioActual.ip())
        expedienteCompleto(id)
    }

    /** El acta debe respaldar el dictamen: mayoría simple de los votos emitidos, sin empate, y el mínimo de votos. */
    private void exigirMayoria(String dictamen, Integer favor, Integer contra) {
        if (favor == null || contra == null) throw ErrorNegocio.regla('Registra los votos a favor y en contra del fallo.')
        if (favor + contra < votosMinimosComite) throw ErrorNegocio.regla("El fallo del comité requiere al menos ${votosMinimosComite} votos.")
        if (dictamen == 'APROBADO' ? favor <= contra : contra <= favor) {
            throw ErrorNegocio.regla("El dictamen ${dictamen} no corresponde a la votación: ${favor} a favor y ${contra} en contra.")
        }
    }

    // ================================================================ 4.3 Definir condiciones (SD-04)
    /**
     * PUT /decisiones/{id}/condiciones: con dictamen final aprobado asigna la tasa del pricing RAROC (tarifario como
     * piso, techo legal como tope), el plazo, el cupo y las garantías. Un caso en zona gris («Verificación») nunca
     * llega aquí sin el fallo aprobatorio del comité. Mientras el socio no firme, se pueden volver a ajustar.
     */
    Map definirCondiciones(Long id, Map a) {
        separacion.exigirSinInteres(id)          // antes de consultar a las fuentes externas
        if (a?.tipoGarantia != null && !(a.tipoGarantia in GARANTIAS_OFERTA)) throw ErrorNegocio.regla('El tipo de garantía no es válido.')
        refrescarInactivo(id)
        actualizarConsultas(id)
        enTransaccion { guardarOferta(id, a) }
    }

    private Map guardarOferta(Long id, Map a) {
        bloquearSocio(id)
        Map s = repo.bloquear(id)
        exigirEstado(s, 'APROBADA')
        separacion.exigirOtraPersona(id, [SeparacionFunciones.CREACION, SeparacionFunciones.FALLO], 'definir las condiciones')
        separacion.exigirSinInteres(id, true)
        separacion.exigirCedulasAjenas([a?.detalleGarantia])      // el garante que se nombra ahora todavía no está guardado
        exigirAutorizacion(s)
        Map decision = decisionFinal(id)
        if (decision?.veredictoMaestro != 'APROBADO') {
            throw ErrorNegocio.conflicto('El caso está en zona gris: las condiciones se definen solo después del fallo aprobatorio del comité.')
        }
        Map c = repo.condicion(id)
        if (c?.contratoFirmado) throw ErrorNegocio.conflicto('El contrato ya está firmado; no se pueden cambiar las condiciones.')
        if (c?.aceptadaSocio) throw ErrorNegocio.conflicto('El socio ya aceptó la oferta; no se pueden cambiar las condiciones.')
        Map socio = socios.porId(s.idSocio as Long)
        Map entrada = evaluaciones.armarEntrada(id, s, socio)
        MotorScoring.Entrada e = entrada.entrada as MotorScoring.Entrada
        Map producto = entrada.producto as Map
        // Conservar el nivel y el límite del expediente, incluso si la oferta cambia de plazo.
        Map ev = MotorNanocredito.esNanocredito(producto) ? evaluaciones.resultado(id) : evaluaciones.evaluarMotor(e, producto, false)
        Map ajuste = a ?: [:]
        if (decision.montoAprobado != null) {
            BigDecimal aprobado = decision.montoAprobado as BigDecimal
            if (ajuste.montoAprobado == null) ajuste.montoAprobado = aprobado
            if (Montos.leer(ajuste.montoAprobado, 'monto aprobado') > aprobado) throw ErrorNegocio.regla('El monto supera el aprobado en el dictamen final.')
        }
        if (decision.plazo != null) {
            int plazoAprobado = (decision.plazo as Number).intValue()
            if (ajuste.plazoMeses == null) ajuste.plazoMeses = plazoAprobado
            if (entero(ajuste.plazoMeses, 'plazo') > plazoAprobado) {
                throw ErrorNegocio.regla('El plazo supera el aprobado en el dictamen final.')
            }
        }
        Map oferta = evaluaciones.guardarCondiciones(id, ev, e, s, ajuste)
        // Los filtros y el dictamen se comprueban sobre lo que se va a ofrecer; si fallan, la transacción no guarda nada
        exigirConsultasVigentes(id)
        evaluaciones.exigirSinImpedimentos(id, s, [montoAprobado: oferta.monto, plazoMeses: oferta.plazo], s.idCreditoOrigen as Long, decision)
        bd.auditar(UsuarioActual.usuario(), 'DEFINIR_CONDICIONES', 'SOLICITUD', id, sinDatosPersonales(a?.justificacion as String)?.take(200), UsuarioActual.ip())
        expedienteCompleto(id)
    }

    /** Dictamen final (SD-04): el del comité si revisó el caso; si no, el de la matriz, que debe ser APROBADO. */
    private Map decisionFinal(Long id) {
        bd.uno('''SELECT instancia, veredicto_maestro, monto_aprobado, plazo, fecha FROM tb_decision WHERE id_solicitud = :id
                                ORDER BY CASE instancia WHEN 'COMITE' THEN 0 WHEN 'ANALISTA' THEN 1 ELSE 2 END, fecha DESC, id_decision DESC
                                FETCH FIRST 1 ROWS ONLY''', [id: id])
    }

    private void exigirConsultasVigentes(Long id) {
        if (evaluaciones?.consultasVencidas(id)) {
            throw ErrorNegocio.conflicto('Las consultas al buró y a la central de riesgos vencieron. Vuelve a intentarlo para actualizarlas.')
        }
    }

    private void exigirAutorizacion(Map s) {
        if (socios && !socios.autorizacionVigente(s.idSocio as Long)) throw ErrorNegocio.sinConsentimiento()
    }

    /** Antes de aceptar o desembolsar: la oferta no pasa del dictamen final y el socio todavía supera los filtros. */
    private void comprobarOferta(Long id, Map s, Map c, Long origen) {
        exigirAutorizacion(s)
        Map d = decisionFinal(id)
        boolean excede = (d?.montoAprobado != null && (c.montoAprobado as BigDecimal) > (d.montoAprobado as BigDecimal)) ||
                (d?.plazo != null && (c.plazoMeses as Integer) > (d.plazo as Integer))
        if (excede) throw ErrorNegocio.conflicto('La oferta supera el dictamen final: el analista debe volver a definir las condiciones.')
        exigirConsultasVigentes(id)
        evaluaciones?.exigirSinImpedimentos(id, s, c, origen, d)
    }

    // ================================================================ 5.1 Oferta y aceptación del socio
    /** POST /movil/solicitudes/{id}/aceptacion: el socio acepta la oferta desde la app mientras operaciones valida el expediente. */
    Map aceptarOferta(Long id, Long idSocio, Integer version, Map confirmacion = null) {
        if (version == null) throw ErrorNegocio.regla('Indica la versión de la oferta que deseas aceptar.')
        exigirSinSuspender(bd.uno('SELECT estado FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id]))       // antes de gastar la biometría o consultar a las fuentes
        // El monto confirmado es el de esta versión: si cambia, cambia la versión y el registro la vuelve a comprobar bajo bloqueo
        Map oferta = ofertaVigente(id, version)
        segundoFactor.exigir(idSocio, SegundoFactorServicio.ACEPTACION, id, oferta.montoAprobado as BigDecimal, confirmacion)
        refrescarInactivo(id, idSocio)
        actualizarConsultas(id, idSocio)
        enTransaccion { registrarAceptacion(id, idSocio, version) }
    }

    private Map ofertaVigente(Long id, Integer version) {
        Map c = repo.condicion(id)
        if (!c) throw ErrorNegocio.conflicto('La oferta aún no está lista.')
        if (c.aceptadaSocio) throw ErrorNegocio.conflicto('Ya aceptaste esta oferta.')
        if (((c.version ?: 1) as Number).intValue() != version) {
            throw ErrorNegocio.conflicto('Las condiciones de la oferta cambiaron. Revísalas nuevamente antes de aceptar.')
        }
        c
    }

    private Map registrarAceptacion(Long id, Long idSocio, Integer version) {
        socios.bloquear(idSocio)
        Map s = repo.bloquear(id)
        if ((s.idSocio as Long) != idSocio) throw ErrorNegocio.prohibido('Esta solicitud no te pertenece.')
        exigirEstado(s, 'APROBADA')
        Map c = ofertaVigente(id, version)
        comprobarOferta(id, s, c, null)
        bd.ejecutar("UPDATE tb_condicion_credito SET aceptada_socio = 'S', fecha_aceptacion = LOCALTIMESTAMP WHERE id_solicitud = :id", [id: id])
        bd.avanzarEtapa(id, '5.1', 'Oferta aceptada por el socio',
                'Acércate a tu agencia para firmar el contrato y el pagaré, o espera la visita de tu asesor.', 'Socio (app móvil)')
        bd.auditar(UsuarioActual.usuario(), 'ACEPTAR_OFERTA', 'SOLICITUD', id,
                "v${version} monto=${c.montoAprobado} plazo=${c.plazoMeses} tasa=${c.tasaNominal} cuota=${c.cuotaMensual}".toString(),
                UsuarioActual.ip())
        repo.cabecera(id)
    }

    // ================================================================ SD-05 Formalización y desembolso
    /**
     * POST /formalizaciones/validar (CU-5.1, Oficial de Operaciones): verifica la aprobación de fábrica o comité,
     * revisa sin modificar la ficha del socio en el core y controla documentos validados, situación económica y declaraciones (PEPS).
     * No rehace la capacidad de pago de la etapa 3; con inconsistencias responde 409 y el expediente vuelve al asesor.
     */
    @Transactional(noRollbackFor = ErrorDevolucionExpediente)
    Map validarExpediente(Long id) {
        bloquearSocio(id)
        Map s = tomar(id)
        separacion.exigirOtraPersona(id, PASOS_PREVIOS, 'validar el expediente')
        exigirEstado(s, 'APROBADA')
        if (!repo.condicion(id)) throw ErrorNegocio.conflicto('La solicitud aún no tiene condiciones definidas.')
        if (!expedienteValidado(id) || documentosPendientes(id) || socios.porId(s.idSocio as Long)?.estado == 'INACTIVO') comprobarExpediente(id, s)
        bd.auditar(UsuarioActual.usuario(), 'VALIDAR_EXPEDIENTE', 'SOLICITUD', id, null, UsuarioActual.ip())
        expedienteCompleto(id)
    }

    /**
     * POST /formalizaciones (CU-5.2, [socio acepta]): registra la operación según su tipo (original, novación,
     * refinanciamiento o reestructuración), con contrato, pagaré, garantías y tabla de amortización firmados y las
     * firmas validadas con la cédula; deja registrados los pendientes de garantía real y el Monto Esperado.
     * Si el expediente no se validó antes (CU-5.1), lo valida en la misma llamada.
     */
    @Transactional(noRollbackFor = ErrorDevolucionExpediente)
    Map formalizar(Long id, Map f) {
        if (f.version == null) {
            throw ErrorNegocio.regla('Indica la versión de la oferta que deseas formalizar.')
        }
        // El formato de lo enviado se comprueba antes de consultar la base o el core
        FIRMAS.each { String campo ->
            if (f.containsKey(campo) && !(f[campo] instanceof Boolean)) throw ErrorNegocio.regla("El dato «${campo}» debe ser true o false.")
        }
        if (f.garantiasConstituidas != null && !(f.garantiasConstituidas instanceof Boolean)) {
            throw ErrorNegocio.regla('El dato «garantiasConstituidas» debe ser true o false.')
        }
        int versionEnviada = entero(f.version, 'versión')
        Long origen = Montos.identificador(f.idCreditoOrigen, 'operación de origen')
        BigDecimal esperado = Montos.leer(f.montoEsperado, 'Monto Esperado')
        bloquearSocio(id)
        Map s = tomar(id)
        separacion.exigirOtraPersona(id, PASOS_PREVIOS, 'formalizar')
        separacion.exigirCedulasAjenas([f.pendientesGarantia])
        exigirEstado(s, 'APROBADA')
        Map c = repo.condicion(id)
        if (!c) throw ErrorNegocio.conflicto('La solicitud aún no tiene condiciones definidas.')
        int versionActual = ((c.version ?: 1) as Number).intValue()
        if (versionActual != versionEnviada) {
            throw ErrorNegocio.conflicto('Las condiciones de la oferta cambiaron. Revísalas nuevamente antes de formalizar.')
        }
        if ((c.contratoFirmado && f.contratoFirmado == false) || (c.pagareFirmado && f.pagareFirmado == false)) {
            throw ErrorNegocio.conflicto('El contrato o el pagaré ya constan como firmados y no se pueden marcar como no firmados.')
        }
        boolean contrato = c.contratoFirmado || f.contratoFirmado == true
        boolean pagare = c.pagareFirmado || f.pagareFirmado == true
        boolean firmado = f.contratoFirmado || f.pagareFirmado
        if (firmado && f.firmasValidadas != true) {
            throw ErrorNegocio.regla('Confirma que comparaste las firmas del contrato y del pagaré con la cédula del socio.')
        }
        // La validación previa no basta si después se rechazó un documento o se cargó una garantía sin revisar
        if (!expedienteValidado(id) || (!c.contratoFirmado && documentosPendientes(id))) comprobarExpediente(id, s)
        String tipoAnterior = (s.tipoOperacion ?: 'NUEVA') as String
        Long origenAnterior = s.idCreditoOrigen != null ? (s.idCreditoOrigen as Number).longValue() : null
        String tipo = (f.tipoOperacion ?: tipoAnterior) as String
        if (!(tipo in TIPOS_OPERACION)) throw ErrorNegocio.regla('Tipo de operación no válido.')
        if (tipo != 'NUEVA') {
            if (!origen) throw ErrorNegocio.regla("La ${tipo.toLowerCase()} requiere la operación de origen (idCreditoOrigen).")
            Map cr = bd.uno('SELECT id_socio, estado FROM tb_credito WHERE id_credito = :c', [c: origen])
            if (!cr || (cr.idSocio as Long) != (s.idSocio as Long)) throw ErrorNegocio.regla('La operación de origen no pertenece al socio.')
            if (cr.estado == 'CANCELADO') throw ErrorNegocio.conflicto('La operación de origen ya está cancelada.')
        } else {
            origen = null
        }
        boolean cambiaOperacion = tipo != tipoAnterior || origen != origenAnterior
        // Lo que se firma debe poder desembolsarse: se comprueba también al registrar una firma nueva
        if (!c.aceptadaSocio || cambiaOperacion || contrato != (c.contratoFirmado as boolean) || pagare != (c.pagareFirmado as boolean)) {
            comprobarOferta(id, s, c, origen)
        }
        // El neto exacto (desgravamen y saldo de origen del día) lo controla PKG_CREDITO al desembolsar
        if (esperado != null && (esperado < 0.0G || esperado > (c.montoAprobado as BigDecimal))) {
            throw ErrorNegocio.regla('El Monto Esperado no puede ser negativo ni superar el monto aprobado.')
        }
        try {
            bd.ejecutar('UPDATE tb_solicitud_credito SET tipo_operacion = :t, id_credito_origen = :o WHERE id_solicitud = :id', [t: tipo, o: origen, id: id])
        } catch (DuplicateKeyException ex) {
            if (!ex.message?.toUpperCase(Locale.ROOT)?.contains('UK_SOL_ORIGEN_EN_CURSO')) throw ex
            throw ErrorNegocio.conflicto('Ya hay otra solicitud en curso que cancela esa operación de origen.')
        }
        bd.ejecutar('''UPDATE tb_condicion_credito SET contrato_firmado = :c, pagare_firmado = :p, garantias_constituidas = :g,
                              aceptada_socio = 'S', fecha_aceptacion = NVL(fecha_aceptacion, LOCALTIMESTAMP),
                              pendientes_garantia = :pend, monto_esperado = :esperado
                       WHERE id_solicitud = :id''',
                [c: contrato, p: pagare, g: f.garantiasConstituidas as boolean,
                 pend: (f.pendientesGarantia as String)?.trim()?.take(400) ?: null,
                 esperado: esperado, id: id])
        if (!c.aceptadaSocio) {
            bd.avanzarEtapa(id, '5.1', 'Oferta aceptada por el socio', 'El socio aceptó las condiciones en agencia.', UsuarioActual.nombre())
            bd.auditar(UsuarioActual.usuario(), 'ACEPTAR_OFERTA', 'SOLICITUD', id,
                    "v${versionActual} monto=${c.montoAprobado} plazo=${c.plazoMeses} tasa=${c.tasaNominal} cuota=${c.cuotaMensual}".toString(),
                    UsuarioActual.ip())
        }
        if (firmado && contrato && pagare) {
            String garantias = f.garantiasConstituidas ? 'garantías constituidas' :
                    "garantías con pendientes registrados${f.pendientesGarantia ? ': ' + (f.pendientesGarantia as String).take(200) : ''}"
            bd.avanzarEtapa(id, '5.2', 'Operación instrumentada y firmada',
                    "Operación ${tipo.toLowerCase()}: contrato, pagaré y tabla de amortización firmados; firmas validadas con la cédula; ${garantias}. Listo para desembolso.".toString(),
                    UsuarioActual.nombre())
        }
        if (firmado) {
            bd.auditar(UsuarioActual.usuario(), 'VALIDACION_FIRMAS', 'SOLICITUD', id, 'Firmas comparadas con la cédula', UsuarioActual.ip())
        }
        bd.auditar(UsuarioActual.usuario(), 'FORMALIZACION', 'SOLICITUD', id, tipo, UsuarioActual.ip())
        expedienteCompleto(id)
    }

    private boolean expedienteValidado(Long id) {
        ((bd.valor('''SELECT CASE WHEN NVL(MAX(CASE WHEN evento = 'Expediente validado' THEN id_historial END), 0)
                                     > NVL(MAX(CASE WHEN evento = 'Expediente devuelto al asesor' THEN id_historial END), 0)
                                  THEN 1 ELSE 0 END n
                        FROM tb_historial_solicitud
                       WHERE id_solicitud = :id AND id_subetapa = '5.1'
                         AND evento IN ('Expediente validado', 'Expediente devuelto al asesor')''',
                [id: id]) ?: 0) as Number) > 0
    }

    private void comprobarExpediente(Long id, Map s) {
        List<String> fallas = []
        if (s.dictamen != 'APROBADO' || decisionFinal(id)?.veredictoMaestro != 'APROBADO') fallas << 'no tiene la aprobación de la matriz o del comité'
        Map decision = bd.uno('''SELECT instancia FROM tb_decision WHERE id_solicitud = :id
                                ORDER BY fecha DESC, id_decision DESC FETCH FIRST 1 ROWS ONLY''', [id: id])
        Map socio = socios.porId(s.idSocio as Long)
        Map ficha = core.socio(socio.cedula as String)
        sincronizarEstado(bd, s.idSocio as Long, socio.estado, ficha?.estado)
        if (!ficha) fallas << 'el core no tiene la ficha del socio'
        else if (ficha.estado && ficha.estado != 'ACTIVO') fallas << "el socio está ${(ficha.estado as String).toLowerCase()} en el core".toString()
        if (repo.kyc(id)?.resultado != 'APROBADO') fallas << 'la identidad no está validada'
        if (!repo.situacion(id)) fallas << 'falta la situación económica del socio'
        Map decl = bd.uno('SELECT es_pep, declara_licitud FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])
        if (!decl?.declaraLicitud) fallas << 'falta la declaración de licitud de fondos'
        fallas.addAll(documentosPendientes(id))
        if (fallas) {
            String detalle = "Expediente devuelto al asesor por inconsistencias: ${fallas.join('; ')}.".toString()
            bd.avanzarEtapa(id, '5.1', EVENTO_EXPEDIENTE_DEVUELTO, detalle.take(500), UsuarioActual.nombre(), false)
            bd.auditar(UsuarioActual.usuario(), 'DEVOLVER_EXPEDIENTE', 'SOLICITUD', id, detalle.take(500), UsuarioActual.ip())
            throw new ErrorDevolucionExpediente("El expediente tiene inconsistencias: ${fallas.join('; ')}. Devuélvelo al asesor antes del desembolso.".toString())
        }
        boolean pep = decl.esPep as boolean
        String instancia = decision?.instancia == 'COMITE' ? 'comité' : decision?.instancia == 'ANALISTA' ? 'analista' : 'fábrica de crédito'
        bd.avanzarEtapa(id, '5.1', EVENTO_EXPEDIENTE_VALIDADO,
                "Aprobación de ${instancia} verificada; ficha del socio revisada en el core; situación económica y declaraciones ${pep ? '(socio PEP, con declaración registrada) ' : ''}conformes.".toString(),
                UsuarioActual.nombre(), false)
    }

    /**
     * PATCH /solicitudes/{id} con estado DESISTIDA (SD-05, [cliente rechaza]): el socio rechaza las condiciones
     * o retira la solicitud antes del desembolso; la solicitud se cierra y termina el proceso.
     */
    @Transactional
    Map desistir(Long id, Map d, Long idSocioPropietario = null) {
        Map s = tomar(id)
        // Canal del socio: lo ajeno responde igual que lo inexistente (404), sin revelar que existe
        if (idSocioPropietario != null && (s.idSocio as Long) != idSocioPropietario) throw ErrorNegocio.noEncontrado('La solicitud')
        if (d?.estado != 'DESISTIDA') throw ErrorNegocio.regla('Solo se admite el cambio de estado a DESISTIDA.')
        if (!(s.estado in ['EN_PROCESO', 'EN_COMITE', 'APROBADA', 'SUSPENDIDA'])) {
            throw ErrorNegocio.conflicto("La solicitud está en estado ${(s.estado as String).replace('_', ' ').toLowerCase()} y ya no admite desistimiento.")
        }
        Map c = repo.condicion(id)
        if (c?.contratoFirmado || c?.pagareFirmado) throw ErrorNegocio.conflicto('El contrato o el pagaré ya está firmado: la solicitud no puede desistirse.')
        String motivo = (d.motivo as String)?.trim() ?: 'El socio rechazó las condiciones.'
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'DESISTIDA', estado_previo = NULL, fecha_cierre = LOCALTIMESTAMP WHERE id_solicitud = :id", [id: id])
        bd.avanzarEtapa(id, s.idSubetapa as String, 'Solicitud desistida', motivo.take(500),
                idSocioPropietario != null ? 'Socio (app móvil)' : UsuarioActual.nombre())
        bd.auditar(UsuarioActual.usuario(), 'DESISTIR', 'SOLICITUD', id, null, UsuarioActual.ip())
        repo.cabecera(id)
    }

    // ================================================================ 5.3 Desembolsar y legalizar (CU-5.3)
    /**
     * POST /desembolsos (Oficial de Operaciones). Sin @Transactional a propósito: ver {@link DesembolsoServicio}. Los filtros
     * se comprueban en la misma transacción que deja pedida la acreditación, con el socio y la solicitud bloqueados; una ya
     * pedida al core (ACREDITANDO) se termina sin volver a aplicarlos.
     */
    Map desembolsar(Long id) {
        // También al retomar una acreditación pedida, que ya no pasa por las comprobaciones de abajo
        separacion.exigirOtraPersona(id, PASOS_PREVIOS, 'desembolsar', false)
        separacion.exigirSinInteres(id)
        if (bd.uno('SELECT estado FROM tb_solicitud_credito WHERE id_solicitud = :id', [id: id])?.estado == 'APROBADA') {
            exigirDocumentosFirmados(id)        // antes de volver a consultar las fuentes externas
            actualizarConsultas(id)
        }
        desembolsos.desembolsar(id) { Map s ->
            // Con la solicitud bloqueada: nadie más puede fijar condiciones entre la comprobación y la acreditación
            separacion.exigirOtraPersona(id, PASOS_PREVIOS, 'desembolsar')
            separacion.exigirSinInteres(id, true)
            exigirDocumentosFirmados(id)
            Map c = repo.condicion(id)
            if (c) comprobarOferta(id, s, c, s.idCreditoOrigen as Long)
        }
    }

    private void exigirDocumentosFirmados(Long id) {
        List<String> cargados = repo.documentos(id).findAll { it.estado != 'RECHAZADO' }*.tipo as List<String>
        List<String> faltan = DOCUMENTOS_FIRMADOS - cargados
        if (faltan) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'FALTA_DOCUMENTO', "Carga en el expediente: ${faltan.join(' y ').toLowerCase()}.".toString())
        }
    }

    /** PUT /desembolsos/{id}/legalizacion (Jefe de Agencia): legalización y carga de pagarés al cierre del día. */
    @Transactional
    Map legalizar(Long id) {
        Map s = repo.bloquear(id)
        separacion.exigirOtroQueDesembolso(id)
        separacion.exigirSinInteres(id, true)
        if (s.estado == 'DESEMBOLSADA') exigirDocumentosFirmados(id)
        bd.llamar('pkg_credito.legalizar_pagare', [id, UsuarioActual.idUsuario(), UsuarioActual.nombre()], [])
        bd.auditar(UsuarioActual.usuario(), 'LEGALIZAR_PAGARE', 'SOLICITUD', id, null, UsuarioActual.ip())
        expedienteCompleto(id)
    }

    // ================================================================ utilidades
    static LocalDate fechaLocal(Object f) {
        f == null ? null : f instanceof LocalDate ? (LocalDate) f : ((java.time.LocalDateTime) f).toLocalDate()
    }

    private void cerrar(Long id, String dictamen) {
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'RECHAZADA', dictamen = :d, fecha_cierre = LOCALTIMESTAMP WHERE id_solicitud = :id",
                [d: dictamen, id: id])
    }

    private static void exigirEstado(Map s, String estado) {
        exigirSinSuspender(s)
        if (s.estado != estado) {
            throw ErrorNegocio.conflicto("La solicitud está en estado ${(s.estado as String).replace('_', ' ').toLowerCase()} y no admite esta acción.")
        }
    }

    private static void exigirSinSuspender(Map s) {
        if (s.estado == 'SUSPENDIDA') throw ErrorNegocio.suspendida()
    }

    // Mapeo camelCase (formulario) → columnas, solo para campos permitidos
    static final Map<String, String> SOCIO_EDITABLE = [
        estadoCivil: 'estado_civil', cargasFamiliares: 'cargas_familiares', separacionBienes: 'separacion_bienes', instruccion: 'instruccion',
        profesion: 'profesion', tipoVivienda: 'tipo_vivienda', tiempoResidenciaMeses: 'tiempo_residencia_meses', callePrincipal: 'calle_principal',
        calleTransversal: 'calle_transversal', numeroCasa: 'numero_casa', referenciaUbicacion: 'referencia_ubicacion', provincia: 'provincia',
        canton: 'canton', parroquia: 'parroquia', barrio: 'barrio', telefono: 'telefono', sexo: 'sexo',
        pasaporte: 'pasaporte',
    ]
    /** Solo al registrar a un socio nuevo: después se cambian con la confirmación de {@link ContactoServicio}. */
    static final Map<String, String> CONTACTO = [celular: 'celular', correo: 'correo']
    static final Map<String, String> ACTIVIDAD = [
        condicion: 'condicion', empresa: 'empresa', actividadEmpresa: 'actividad_empresa', sector: 'sector', cargo: 'cargo',
        tipoContratacion: 'tipo_contratacion', tipoIngresos: 'tipo_ingresos', afiliacion: 'afiliacion', tiempoTrabajoMeses: 'tiempo_trabajo_meses',
        numeroTrabajadores: 'numero_trabajadores', horasTrabajo: 'horas_trabajo', tiempoMercadoMeses: 'tiempo_mercado_meses', localPropio: 'local_propio',
        productos: 'productos', direccion: 'direccion', referenciaUbicacion: 'referencia_ubicacion', provincia: 'provincia', canton: 'canton',
        parroquia: 'parroquia', barrio: 'barrio', telefono: 'telefono', correo: 'correo', ventasAnuales: 'ventas_anuales',
    ]
    static final Map<String, String> CONYUGE = [
        cedula: 'cedula', apellidos: 'apellidos', nombres: 'nombres', fechaNacimiento: 'fecha_nacimiento', nacionalidad: 'nacionalidad',
        instruccion: 'instruccion', profesion: 'profesion', condicionLaboral: 'condicion_laboral', actividad: 'actividad', empresa: 'empresa',
        cargo: 'cargo', tiempoTrabajoMeses: 'tiempo_trabajo_meses', telefonoTrabajo: 'telefono_trabajo', celular: 'celular', correo: 'correo',
    ]
    static final Map<String, String> REFERENCIA = [
        tipo: 'tipo', nombre: 'nombre', tipoCuenta: 'tipo_cuenta', numeroCuenta: 'numero_cuenta', direccion: 'direccion', telefono: 'telefono',
        empresaTrabajo: 'empresa_trabajo', telefonoEmpresa: 'telefono_empresa', parentesco: 'parentesco',
    ]
    static final Map<String, String> BIEN = [tipo: 'tipo', descripcion: 'descripcion', valorComercial: 'valor_comercial', hipotecado: 'hipotecado', institucion: 'institucion']
    static final Map<String, String> SITUACION = [
        'efectivo', 'bancos', 'mobiliario', 'vehiculos', 'bienes_inmuebles', 'cuentas_por_cobrar', 'otros_activos',
        'cuentas_por_pagar', 'deudas_sfn_microcredito', 'deudas_sfn_consumo', 'deudas_sfn_comercial', 'deudas_sfn_vivienda', 'deudas_sector_comercial', 'otros_pasivos',
        'sueldo', 'sueldo_conyuge', 'arriendos', 'pension_jubilacion', 'comisiones', 'remesas_intereses', 'ingreso_ventas', 'ingreso_ventas_conyuge', 'otros_ingresos',
        'alimentacion', 'arriendo', 'servicios_basicos', 'gastos_financieros', 'transporte', 'educacion', 'salud', 'vestimenta', 'otros_egresos',
    ].collectEntries { [(it.split('_').toList().withIndex().collect { p, i -> i ? p.capitalize() : p }.join('')): it] }

    /** Por sección, campo: [nombre para el usuario, valores del CHECK de 01_esquema.sql o cifras enteras de la columna]. */
    static final Map<String, Map<String, List>> VALORES = [
        solicitud : [tipoPago: ['tipo de pago', ['FIJO', 'VARIABLE']], calidad: ['calidad (deudor o garante)', ['DEUDOR', 'GARANTE']]],
        socio     : [
            sexo: ['sexo', ['F', 'M']], estadoCivil: ['estado civil', ['SOLTERO', 'CASADO', 'DIVORCIADO', 'VIUDO', 'UNION_LIBRE']],
            cargasFamiliares: ['cargas familiares', 2], separacionBienes: ['separación de bienes', ['S', 'N']],
            instruccion: ['instrucción', ['PRIMARIA', 'SECUNDARIA', 'TECNICO', 'UNIVERSITARIO', 'CUARTO_NIVEL', 'NINGUNA']],
            tipoVivienda: ['tipo de vivienda', ['PROPIA', 'ARRENDADA', 'FAMILIAR', 'HIPOTECADA', 'PRESTADA']],
            tiempoResidenciaMeses: ['tiempo de residencia', 4],
        ],
        actividad : [
            condicion: ['condición laboral', ['EMPLEADO_PUBLICO', 'EMPLEADO_PRIVADO', 'NEGOCIO_PROPIO', 'HONORARIOS', 'COMERCIANTE', 'JUBILADO', 'QUEHACERES_DOMESTICOS', 'OTROS']],
            sector: ['sector', ['SERVICIO', 'PRODUCCION', 'COMERCIO', 'AGRICULTURA', 'OTROS']],
            tipoContratacion: ['tipo de contratación', ['CONTRATO', 'NOMBRAMIENTO']], tipoIngresos: ['tipo de ingresos', ['FIJO', 'VARIABLE']],
            afiliacion: ['afiliación', ['IESS', 'ISSFA', 'ISSPOL', 'NINGUNO']], tiempoTrabajoMeses: ['tiempo de trabajo', 4],
            numeroTrabajadores: ['número de trabajadores', 4], horasTrabajo: ['horas de trabajo', 2], tiempoMercadoMeses: ['tiempo en el mercado', 4],
            localPropio: ['local propio', ['S', 'N']], ventasAnuales: ['ventas anuales', 12],
        ],
        conyuge   : [tiempoTrabajoMeses: ['tiempo de trabajo del cónyuge', 4]],
        referencia: [
            tipo: ['tipo de referencia', ['CUENTA_BANCARIA', 'TARJETA_CREDITO', 'COMERCIAL', 'PERSONAL']], tipoCuenta: ['tipo de cuenta', ['CORRIENTE', 'AHORROS']],
        ],
        bien      : [
            tipo: ['tipo de bien', ['CASA', 'DEPARTAMENTO', 'LOTE', 'LOCAL', 'VEHICULO', 'OTRO']],
            valorComercial: ['valor comercial de los bienes', 10], hipotecado: ['si el bien está hipotecado', ['S', 'N']],
        ],
        situacion : SITUACION.collectEntries { campo, columna -> [campo, [columna.replace('_', ' ').replace(' sfn ', ' SFN '), 10]] },
        croquis   : [casaLat: ['latitud de la casa', 3], casaLng: ['longitud de la casa', 3], negocioLat: ['latitud del negocio', 3], negocioLng: ['longitud del negocio', 3]],
    ]
    /** Texto libre, campo: [nombre para el usuario, largo de la columna en 01_esquema.sql, igual en todas las tablas]. */
    static final Map<String, List> LARGOS = [
        actividad: ['actividad', 150], actividadEmpresa: ['actividad de la empresa', 120], apellidos: ['apellidos', 80], barrio: ['barrio', 60],
        callePrincipal: ['calle principal', 80], calleTransversal: ['calle transversal', 80], canton: ['cantón', 40], cargo: ['cargo', 80],
        cedula: ['cédula', 13], celular: ['celular', 15], condicionLaboral: ['condición laboral', 25], correo: ['correo', 120],
        descripcion: ['descripción', 250], direccion: ['dirección', 250], empresa: ['empresa', 120], empresaTrabajo: ['empresa donde trabaja', 120],
        institucion: ['institución', 120], instruccion: ['instrucción', 15], nacionalidad: ['nacionalidad', 30], nombre: ['nombre', 150],
        nombres: ['nombres', 60], numeroCasa: ['número de casa', 10], numeroCuenta: ['número de cuenta', 30], parentesco: ['parentesco', 40],
        parroquia: ['parroquia', 40], pasaporte: ['pasaporte', 20], productos: ['productos', 300], profesion: ['profesión', 80],
        provincia: ['provincia', 40], referenciaUbicacion: ['referencia de ubicación', 200], telefono: ['teléfono', 15],
        telefonoEmpresa: ['teléfono de la empresa', 15], telefonoTrabajo: ['teléfono del trabajo', 15],
    ]
    /** Por sección con texto libre: [cómo se nombra en el mensaje, campos que se guardan]. */
    static final Map<String, List> TEXTOS = [
        socio     : [' del socio', SOCIO_EDITABLE.keySet() + CONTACTO.keySet()], actividad: [' de la actividad económica', ACTIVIDAD.keySet()],
        conyuge   : [' del cónyuge', CONYUGE.keySet()], referencia: [' de la referencia', REFERENCIA.keySet()], bien: [' del bien', BIEN.keySet()],
        autorizacion: [' de la autorización', ['celular', 'correo'] as Set],
    ]

    static Map<String, Object> columnas(Map datos, Map<String, String> mapa, boolean numeros = false) {
        Map<String, Object> r = [:]
        mapa.each { campo, col ->
            if (!datos.containsKey(campo)) return
            def v = datos[campo]
            if (v instanceof String) v = v.trim() ?: null
            if (v instanceof Boolean) v = v ? 'S' : 'N'
            if (numeros) v = Montos.leer(v, campo) ?: 0.0G
            if (col == 'fecha_nacimiento' && v) v = LocalDate.parse(v as String)
            r[col] = v
        }
        r
    }
}
