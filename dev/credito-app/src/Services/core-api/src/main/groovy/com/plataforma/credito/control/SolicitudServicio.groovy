package com.plataforma.credito.control

import com.plataforma.credito.comun.Cedula
import com.plataforma.credito.comun.ErrorIntegracion
import com.plataforma.credito.comun.ErrorNegocio
import com.plataforma.credito.comun.UsuarioActual
import com.plataforma.credito.entidad.Bd
import com.plataforma.credito.entidad.CatalogoRepositorio
import com.plataforma.credito.entidad.SocioRepositorio
import com.plataforma.credito.entidad.SolicitudRepositorio
import com.plataforma.credito.entidad.Transaccion
import com.plataforma.credito.integracion.CoreBancarioCliente
import com.plataforma.credito.integracion.NubePrivadaCliente
import com.plataforma.credito.integracion.ServiciosExternosCliente
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile

import java.security.MessageDigest
import java.time.LocalDate

/**
 * Value Stream de crédito, etapas 1 a 5 (CU-01 … CU-05).
 * Lecturas por vistas; cada transición se registra con PKG_CREDITO.AVANZAR_ETAPA.
 * Los pasos que llaman al core, al buró o a la nube lo hacen antes de abrir una transacción
 * corta (Transaccion) que bloquea la solicitud y vuelve a validar su estado.
 */
@Slf4j
@Service
class SolicitudServicio {

    static final List<String> ORDEN = ['1.1', '1.2', '1.3', '2.1', '2.2', '2.3', '3.1', '3.2', '3.3', '3.4', '4.1', '4.2', '4.3', '5.1', '5.2', '6.1', '6.2', '6.3']
    static final List<String> TIPOS_DOCUMENTO = ['CEDULA', 'ROL_PAGOS', 'DECLARACION_SRI', 'RUC_RISE', 'PLANILLA_SERVICIO', 'RESPALDO_GARANTIA', 'CONTRATO', 'PAGARE', 'OTRO']
    static final List<String> MIME_PERMITIDOS = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp']

    final Bd bd
    final SolicitudRepositorio repo
    final SocioRepositorio socios
    final CatalogoRepositorio catalogo
    final MotorScoring motor
    final CoreBancarioCliente core
    final ServiciosExternosCliente externos
    final NubePrivadaCliente nube
    final ConsentimientoServicio consentimientos
    final Transaccion tx

    SolicitudServicio(Bd bd, SolicitudRepositorio repo, SocioRepositorio socios, CatalogoRepositorio catalogo, MotorScoring motor,
                      CoreBancarioCliente core, ServiciosExternosCliente externos, NubePrivadaCliente nube,
                      ConsentimientoServicio consentimientos, Transaccion tx) {
        this.bd = bd; this.repo = repo; this.socios = socios; this.catalogo = catalogo; this.motor = motor
        this.core = core; this.externos = externos; this.nube = nube; this.consentimientos = consentimientos; this.tx = tx
    }

    static int idx(String sub) { ORDEN.indexOf(sub) }

    // ================================================================ lecturas
    Map expedienteCompleto(Long id) {
        repo.expediente(id) + repo.detalle(id)
    }

    /** Roles que no reciben el detalle del buró y de la central de riesgos (T05). */
    static final List<String> SIN_DETALLE_BURO = ['COBRANZA']

    /** Lectura del expediente por el personal: queda en la bitácora y se filtra según el rol (T05). */
    Map consultarExpediente(Long id) {
        Map e = expedienteCompleto(id)
        bd.auditar(UsuarioActual.usuario(), 'LECTURA_EXPEDIENTE', 'SOLICITUD', id, null, UsuarioActual.ip())
        UsuarioActual.rol() in SIN_DETALLE_BURO ? e.findAll { it.key != 'externos' } : e
    }

    // ================================================================ 1.1 Recepción de solicitud
    Map crear(Map f, String canal) {
        String cedula = (f.cedula as String)?.trim()
        if (!Cedula.valida(cedula)) throw ErrorNegocio.regla('La cédula no es válida.')
        Map producto = catalogo.producto(f.idProducto as Long)
        BigDecimal monto = new BigDecimal(f.monto.toString())
        int plazo = f.plazoMeses as Integer
        if (monto < (producto.montoMinimo as BigDecimal) || monto > (producto.montoMaximo as BigDecimal)) {
            throw ErrorNegocio.regla(String.format('El monto debe estar entre $%,.2f y $%,.2f para %s.', producto.montoMinimo, producto.montoMaximo, producto.nombre))
        }
        if (plazo < 1 || plazo > (producto.plazoMaximoMeses as Integer)) {
            throw ErrorNegocio.regla("El plazo máximo de ${producto.nombre} es ${producto.plazoMaximoMeses} meses.")
        }
        if (!(f.destino as String)?.trim()) throw ErrorNegocio.regla('Indica el destino del crédito.')
        bienesDeclarados(f)

        // Socio nuevo: el core se consulta antes de abrir la transacción
        Map enCore = socios.porCedula(cedula) ? null : core.socio(cedula)
        Long id = tx.en { registrarSolicitud(f, canal, cedula, producto, monto, plazo, enCore) }
        repo.cabecera(id)
    }

    /**
     * Bienes que se guardan: los que tienen tipo y descripción. M3: valor_comercial es obligatorio y >= 0
     * en tb_bien; sin esta validación el alta fallaba con 503 al violar la restricción.
     */
    static List<Map> bienesDeclarados(Map f) {
        List<Map> bienes = ((f.bienes ?: []) as List<Map>).findAll { it.tipo && it.descripcion }
        if (bienes.any { !(it.valorComercial?.toString()?.isBigDecimal()) || new BigDecimal(it.valorComercial.toString()) < 0.0G }) {
            throw ErrorNegocio.regla('Cada bien declarado necesita su valor comercial (0 o más).')
        }
        bienes
    }

    private Long registrarSolicitud(Map f, String canal, String cedula, Map producto, BigDecimal monto, int plazo, Map enCore) {
        Map socio = socios.porCedula(cedula) ?: registrarSocio(cedula, enCore, f.socio as Map)
        Long idSocio = socio.idSocio as Long
        if (f.socio) actualizarSocio(idSocio, f.socio as Map)

        Long idConsentimiento = null
        if ((f.autorizacion as Map)?.acepta) {
            idConsentimiento = consentimientos.firmar(idSocio, canal, f.autorizacion as Map)
        } else {
            idConsentimiento = socios.consentimientoVigente(idSocio)?.idConsentimiento as Long
        }

        Map decl = (f.declaraciones ?: [:]) as Map
        Map croquis = (f.croquis ?: [:]) as Map
        Long id = bd.insertar('tb_solicitud_credito', [
            id_socio         : idSocio, id_producto: producto.idProducto, id_consentimiento: idConsentimiento,
            tipo_credito     : producto.segmento, tipo_pago: f.tipoPago ?: 'FIJO', calidad: f.calidad ?: 'DEUDOR',
            destino          : (f.destino as String).trim().take(250), monto_solicitado: monto, plazo_meses: plazo,
            canal            : canal, agencia: socio.agencia ?: 'Loja Centro',
            id_asesor        : canal == 'MOVIL' ? null : UsuarioActual.idUsuario(),
            es_pep           : decl.esPep ? 'S' : 'N', declara_licitud: decl.declaraLicitud == false ? 'N' : 'S',
            croquis_casa_lat : croquis.casaLat, croquis_casa_lng: croquis.casaLng,
            croquis_negocio_lat: croquis.negocioLat, croquis_negocio_lng: croquis.negocioLng,
            observaciones    : (f.observaciones as String)?.take(1000),
        ], 'ID_SOLICITUD')

        ((f.actividades ?: []) as List<Map>).eachWithIndex { Map a, int i ->
            if (i < 2) bd.insertar('tb_actividad_economica', columnas(a, ACTIVIDAD) + [id_solicitud: id, orden: i + 1])
        }
        if (f.conyuge && (f.conyuge as Map).nombres) bd.insertar('tb_conyuge', columnas(f.conyuge as Map, CONYUGE) + [id_solicitud: id])
        ((f.referencias ?: []) as List<Map>).findAll { it.nombre }.each { bd.insertar('tb_referencia', columnas(it, REFERENCIA) + [id_solicitud: id]) }
        bienesDeclarados(f).each { bd.insertar('tb_bien', columnas(it, BIEN) + [id_solicitud: id]) }
        bd.insertar('tb_situacion_financiera', columnas((f.situacion ?: [:]) as Map, SITUACION, true) + [id_solicitud: id])

        String actor = canal == 'MOVIL' ? 'Socio (app móvil)' : UsuarioActual.nombre()
        bd.avanzarEtapa(id, '1.1', 'Solicitud registrada',
                String.format('%s por $%,.2f a %d meses. Canal: %s.', producto.nombre, monto, plazo, canal == 'MOVIL' ? 'app móvil' : 'agencia'), actor)
        bd.avanzarEtapa(id, '1.2', 'Validación de identidad (KYC)', 'Pendiente de verificación de cédula, biometría y listas restrictivas.', actor)
        bd.auditar(UsuarioActual.usuario(), 'CREAR_SOLICITUD', 'SOLICITUD', id, "Socio ${Cedula.enmascarar(cedula)}", UsuarioActual.ip())
        id
    }

    private Map registrarSocio(String cedula, Map c, Map datos) {
        if (!c) throw ErrorNegocio.regla('La cédula no corresponde a un socio activo en el core de la institución. Primero registra al socio en el core.')
        if (!datos?.fechaNacimiento) throw ErrorNegocio.regla('Completa la fecha de nacimiento del socio.')
        def ap = (c.apellidos as String).split(' ', 2)
        Long id = bd.insertar('tb_socio', [
            numero_socio    : c.numeroSocio, cedula: cedula, apellido_paterno: ap[0], apellido_materno: ap.length > 1 ? ap[1] : null,
            nombres         : c.nombres, fecha_nacimiento: LocalDate.parse(datos.fechaNacimiento as String),
            agencia         : c.agencia, fecha_ingreso: LocalDate.now().minusMonths((c.antiguedadMeses ?: 0) as Long),
        ], 'ID_SOCIO')
        socios.porId(id)
    }

    private void actualizarSocio(Long idSocio, Map d) {
        def cols = columnas(d, SOCIO_EDITABLE)
        if (!cols) return
        bd.ejecutar("UPDATE tb_socio SET ${cols.keySet().collect { "${it} = :${it}" }.join(', ')} WHERE id_socio = :idSocio",
                cols + [idSocio: idSocio])
    }

    // ================================================================ 1.2 Validación de identidad (KYC)
    Map validarIdentidad(Long id) {
        Map s = repo.estado(id)
        exigirKycPendiente(s)
        String cedula = socios.porId(s.idSocio as Long).cedula

        // Registro Civil, biometría y listas fuera de la transacción (T03)
        Map rc = externos.registroCivil(cedula) ?: [:]
        Map bio = externos.biometria(cedula) ?: [:]
        Map listas = externos.listasRestrictivas(cedula) ?: [:]
        boolean cedulaOk = rc.estadoCedula == 'VIGENTE'
        BigDecimal similitud = bio.similitud != null ? new BigDecimal(bio.similitud.toString()) : 0.0G
        boolean bioOk = similitud >= 90.0G
        boolean listasOk = ['uafe', 'ofac', 'onu'].every { listas[it] == 'SATISFACTORIO' }
        String resultado = !listasOk ? 'RECHAZADO' : (cedulaOk && bioOk ? 'APROBADO' : 'OBSERVADO')

        tx.en {
            exigirKycPendiente(repo.bloquear(id))
            guardarKyc(id, rc, listas, cedulaOk, bioOk, similitud, resultado)
        }
        [resultado: resultado, cedulaVerificada: cedulaOk, similitudBiometrica: similitud, listas: listas, solicitud: repo.cabecera(id)]
    }

    private void exigirKycPendiente(Map s) {
        exigirEstado(s, 'EN_PROCESO')
        // M6: un KYC aprobado no se repite (volver a consultar podría degradarlo y repite consultas externas)
        if (idx(s.idSubetapa as String) > idx('1.3') || repo.kyc(s.idSolicitud as Long)?.resultado == 'APROBADO') {
            throw ErrorNegocio.conflicto('La identidad ya fue validada para esta solicitud.')
        }
    }

    private void guardarKyc(Long id, Map rc, Map listas, boolean cedulaOk, boolean bioOk, BigDecimal similitud, String resultado) {
        bd.ejecutar('DELETE FROM tb_validacion_kyc WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_validacion_kyc', [
            id_solicitud : id, cedula_verificada: cedulaOk, nombre_registro_civil: rc.nombre, biometria_validada: bioOk,
            similitud_biometrica: similitud, lista_uafe: listas.uafe ?: 'NO_SATISFACTORIO', lista_ofac: listas.ofac ?: 'NO_SATISFACTORIO',
            lista_onu    : listas.onu ?: 'NO_SATISFACTORIO', resultado: resultado, id_usuario: UsuarioActual.idUsuario(),
            observaciones: resultado == 'OBSERVADO' ? 'Requiere verificación presencial de identidad.' : null,
        ])
        String actor = UsuarioActual.rol() == 'SOCIO' ? 'Socio (app móvil)' : UsuarioActual.nombre()
        switch (resultado) {
            case 'APROBADO':
                bd.avanzarEtapa(id, '1.3', 'Identidad verificada',
                        String.format('Cédula vigente, biometría %.1f %%, listas UAFE/OFAC/ONU satisfactorias.', similitud), actor)
                break
            case 'OBSERVADO':
                bd.avanzarEtapa(id, '1.2', 'Identidad observada', 'No se pudo confirmar la identidad en línea. Acércate a tu agencia con tu cédula.', actor)
                break
            default:
                cerrar(id, 'RECHAZADO')
                bd.avanzarEtapa(id, '1.2', 'Solicitud cerrada', 'La solicitud no puede continuar. Tu asesor te explicará las alternativas.', 'Oficial de cumplimiento')
        }
        bd.auditar(UsuarioActual.usuario(), 'KYC', 'SOLICITUD', id, "Resultado ${resultado}", UsuarioActual.ip())
    }

    // ================================================================ 1.3 Recolección documental
    List<Map> registrarDocumento(Long id, String tipo, MultipartFile archivo) {
        if (!(tipo in TIPOS_DOCUMENTO)) throw ErrorNegocio.regla('Tipo de documento no válido.')
        if (!archivo || archivo.empty) throw ErrorNegocio.regla('Adjunta un archivo.')
        String mime = archivo.contentType ?: 'application/octet-stream'
        if (!(mime in MIME_PERMITIDOS)) throw ErrorNegocio.regla('Formato no permitido. Usa PDF, JPG, PNG o WEBP.')
        Map s = repo.estado(id)
        exigirAdmiteDocumentos(s)
        Map socio = socios.porId(s.idSocio as Long)
        byte[] bytes = archivo.bytes
        String ext = [('application/pdf'): 'pdf', ('image/jpeg'): 'jpg', ('image/png'): 'png', ('image/webp'): 'webp'][mime]
        String nombre = "${tipo.toLowerCase().replace('_', '-')}-${System.currentTimeMillis()}.${ext}"
        // Subida a la nube privada fuera de la transacción (T03)
        String uri = nube.guardarDocumento(socio.cedula as String, id, nombre, bytes, mime)
        tx.en {
            exigirAdmiteDocumentos(repo.bloquear(id))
            bd.insertar('tb_documento', [
                id_solicitud : id, tipo: tipo, nombre_archivo: (archivo.originalFilename ?: nombre).replaceAll(/[^\w.\- ]/, '_').take(200),
                tipo_mime    : mime, tamano_bytes: bytes.length, uri_expediente: uri,
                hash_sha256  : MessageDigest.getInstance('SHA-256').digest(bytes).encodeHex().toString(),
                cargado_por  : UsuarioActual.usuario().take(40),
            ])
        }
        repo.documentos(id)
    }

    private static void exigirAdmiteDocumentos(Map s) {
        if (!(s.estado in ['EN_PROCESO', 'APROBADA'])) throw ErrorNegocio.conflicto('La solicitud ya no admite documentos.')
    }

    /** Archivo de un documento del expediente digital; cada descarga queda en la bitácora (LOPDP). */
    Map descargarDocumento(Long id, Long idDocumento) {
        Map d = bd.uno('SELECT nombre_archivo, tipo_mime, uri_expediente FROM tb_documento WHERE id_documento = :d AND id_solicitud = :id',
                [d: idDocumento, id: id])
        if (!d) throw ErrorNegocio.noEncontrado('El documento')
        Map archivo = nube.leerDocumento(d.uriExpediente as String)
        if (!archivo?.contenido) throw ErrorNegocio.noEncontrado('El archivo en el expediente digital')
        bd.auditar(UsuarioActual.usuario(), 'DESCARGA_DOCUMENTO', 'DOCUMENTO', idDocumento, "Solicitud ${id}".toString(), UsuarioActual.ip())
        [nombre: d.nombreArchivo, mime: d.tipoMime ?: archivo.mime ?: 'application/octet-stream', contenido: archivo.contenido]
    }

    // ================================================================ 2 → 3 → 4.1 Motor automático
    /**
     * Ejecuta, desde la subetapa actual, la recolección de datos internos (core), la consulta externa
     * (buró y SB/SEPS, solo con consentimiento LOPDP), la integración, el scoring y la matriz de decisión.
     */
    Map procesar(Long id) {
        Map s = repo.estado(id)
        exigirEstado(s, 'EN_PROCESO')
        String sub = s.idSubetapa
        if (idx(sub) < idx('1.3')) throw ErrorNegocio.regla('Primero valida la identidad del socio (KYC).')
        if (idx(sub) <= idx('1.3')) exigirDocumentos(id)
        Map socio = socios.porId(s.idSocio as Long)
        String cedula = socio.cedula

        // Core, buró y central de riesgos fuera de la transacción (T03)
        Map enCore = null
        Map buro = null
        Map central = null
        try {
            if (idx(sub) <= idx('2.1')) {
                enCore = core.socio(cedula)
                if (!enCore) throw ErrorNegocio.regla('El core bancario no reconoce a este socio.')
            }
            if (idx(sub) <= idx('2.2')) {
                // Guardián LOPDP: sin autorización vigente no se consulta información externa
                if (!socios.consentimientoVigente(s.idSocio as Long)) throw ErrorNegocio.sinConsentimiento()
                buro = externos.buro(cedula) ?: [:]
                central = externos.centralRiesgos(cedula) ?: [:]
            }
        } catch (ErrorIntegracion e) {
            log.warn('Procesamiento de solicitud {} en espera por indisponibilidad de {}', id, e.sistema)
            throw new ErrorNegocio(HttpStatus.SERVICE_UNAVAILABLE, 'PROCESAMIENTO_EN_ESPERA',
                "La solicitud sigue en espera porque no se pudo consultar a ${e.sistema}. Vuelve a procesarla en unos minutos.")
        }

        Map ev = tx.en {
            Map actual = repo.bloquear(id)
            exigirEstado(actual, 'EN_PROCESO')
            if (actual.idSubetapa != s.idSubetapa) {
                throw ErrorNegocio.conflicto('La solicitud avanzó mientras se procesaba. Actualiza el expediente.')
            }
            evaluarYDecidir(id, actual, socio, enCore, buro, central)
        }
        [resultado: [dictamen: ev.dictamen, motivo: ev.motivo, score: ev.score, categoria: ev.categoria, pd: ev.pd, rci: ev.rci,
                     filtros: ev.filtros, factores: ev.factores],
         solicitud: repo.cabecera(id)]
    }

    private void exigirDocumentos(Long id) {
        def docs = repo.documentos(id)*.tipo
        def faltan = []
        if (!('CEDULA' in docs)) faltan << 'cédula'
        if (!('PLANILLA_SERVICIO' in docs)) faltan << 'planilla de servicio básico'
        if (!docs.any { it in ['ROL_PAGOS', 'RUC_RISE', 'DECLARACION_SRI'] }) faltan << 'respaldo de ingresos (rol de pagos, RUC/RISE o declaración)'
        if (faltan) throw ErrorNegocio.regla("Faltan documentos: ${faltan.join(', ')}.")
    }

    /** Escrituras de procesar: solo Oracle, con la fila de la solicitud bloqueada. */
    private Map evaluarYDecidir(Long id, Map s, Map socio, Map enCore, Map buro, Map central) {
        String sub = s.idSubetapa
        String actorAuto = 'Motor de decisión'
        if (idx(sub) <= idx('1.3')) {
            bd.ejecutar("UPDATE tb_documento SET estado = 'VALIDADO' WHERE id_solicitud = :id AND estado = 'RECIBIDO'", [id: id])
            bd.avanzarEtapa(id, '2.1', 'Documentos recibidos', 'Expediente digital completo en la nube privada.', UsuarioActual.nombre())
            sub = '2.1'
        }
        if (idx(sub) <= idx('2.1')) {
            guardarDatosInternos(id, enCore)
            sub = '2.2'
        }
        if (idx(sub) <= idx('2.2')) {
            Map consentimiento = socios.consentimientoVigente(s.idSocio as Long)
            if (!consentimiento) throw ErrorNegocio.sinConsentimiento()
            guardarConsultaExterna(id, consentimiento.idConsentimiento as Long, buro, central)
            sub = '2.3'
        }
        // M1: desde aquí todo ocurre en esta transacción, así que cada evento del motor se registra en su
        // propia subetapa (2.3 integración, 3.1 filtros, 3.2 capacidad, 3.3 modelo, 3.4 segmentación, 4.1 matriz).
        // Las de 2.1 y 2.2 marcan la siguiente: si procesar se reanuda, no repite el core ni el buró.
        if (idx(sub) <= idx('2.3')) {
            bd.avanzarEtapa(id, '2.3', 'Datos integrados y depurados', 'Variables normalizadas para el modelo.', actorAuto)
        }
        // ---- 3.1 a 3.4 + 4.1
        Map entradaYCalidad = armarEntrada(id, s, socio)
        MotorScoring.Entrada e = entradaYCalidad.entrada as MotorScoring.Entrada
        Map activo = modeloVigente('ACTIVO')
        if (!activo) throw new IllegalStateException('No hay un modelo de scoring activo y vigente.')
        Map ev = evaluarModelo(e, activo)
        Map sombra = modeloVigente('SOMBRA')
        if (sombra) {
            try {
                Map comparacion = evaluarModelo(e, sombra)
                ev.modeloSombra = comparacion.modelo
                ev.resultadoSombra = comparacion.subMap(['score', 'pd', 'categoria', 'dictamen'])
            } catch (RuntimeException error) {
                log.warn('No se pudo evaluar el modelo sombra {} para la solicitud {}', sombra.version, id, error)
            }
        }
        guardarEvaluacion(id, ev, e, entradaYCalidad)
        bd.avanzarEtapa(id, '3.1', 'Filtros de política', ev.superaFiltros ? 'Supera los filtros de política.' : ev.motivo as String, actorAuto)
        bd.avanzarEtapa(id, '3.2', 'Capacidad de pago analizada',
                String.format('Cuota/ingreso %.1f %%; flujo disponible $%,.2f.', (ev.rci as BigDecimal) * 100, ev.flujo), actorAuto)
        bd.avanzarEtapa(id, '3.3', 'Score calculado', String.format('Score %d, probabilidad de default %.2f %%.', ev.score, (ev.pd as BigDecimal) * 100), actorAuto, false)
        bd.avanzarEtapa(id, '3.4', 'Categoría de riesgo asignada', "Categoría ${ev.categoria} (corte ${ev.puntoCorte}).", actorAuto, false)

        bd.insertar('tb_decision', [
            id_solicitud: id, instancia: 'MATRIZ_AUTOMATICA', dictamen: ev.dictamen,
            cruce_score_monto: String.format('Score %d / $%,.2f', ev.score, e.monto), cumple_politica: ev.superaFiltros,
            motivo: (ev.motivo as String).take(600),
        ])
        switch (ev.dictamen) {
            case 'APROBADO':
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'APROBADA', dictamen = 'APROBADO' WHERE id_solicitud = :id", [id: id])
                bd.avanzarEtapa(id, '4.1', 'Dictamen automático: aprobado', ev.motivo as String, actorAuto)
                definirCondiciones(id, ev, e, s)
                break
            case 'SUJETO_VERIFICACION':
                bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'EN_COMITE', dictamen = 'SUJETO_VERIFICACION' WHERE id_solicitud = :id", [id: id])
                bd.avanzarEtapa(id, '4.2', 'Derivado a revisión de comité', ev.motivo as String, actorAuto)
                break
            default:
                cerrar(id, 'RECHAZADO')
                bd.avanzarEtapa(id, '4.1', 'Dictamen automático: rechazado', ev.motivo as String, actorAuto)
        }
        bd.auditar(UsuarioActual.usuario(), 'MOTOR_EVALUACION', 'SOLICITUD', id, "Dictamen ${ev.dictamen}, score ${ev.score}", UsuarioActual.ip())
        ev
    }

    private static final String PARAMETROS_MODELO = '''SELECT version, parametros, hash,
               LOWER(RAWTOHEX(STANDARD_HASH(parametros, 'SHA256'))) AS hash_calculado
          FROM tb_modelo_scoring'''

    private Map modeloVigente(String estado) {
        bd.uno(PARAMETROS_MODELO + ''' WHERE estado = :estado AND vigente_desde <= LOCALTIMESTAMP
            ORDER BY vigente_desde DESC, version DESC FETCH FIRST 1 ROW ONLY''', [estado: estado])
    }

    private Map evaluarModelo(MotorScoring.Entrada entrada, Map registro) {
        if (registro.hash != registro.hashCalculado) {
            throw new IllegalStateException("Los parámetros del modelo ${registro.version} no coinciden con su hash.")
        }
        Map parametros = new JsonSlurper().parseText(registro.parametros as String) as Map
        motor.evaluar(entrada, registro.version as String, parametros)
    }

    private void guardarDatosInternos(Long id, Map c) {
        Map h = (c.historial ?: [:]) as Map
        def cuentas = (c.cuentas ?: []) as List<Map>
        def saldo = { String tipo -> (cuentas.findAll { it.tipo == tipo }*.saldo.sum() ?: 0) as BigDecimal }
        bd.ejecutar('DELETE FROM tb_datos_internos WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_datos_internos', [
            id_solicitud: id, antiguedad_meses: c.antiguedadMeses ?: 0, saldo_ahorros: saldo('AHORRO_VISTA'),
            saldo_certificados: saldo('CERTIFICADO_APORTACION'), saldo_plazo_fijo: saldo('PLAZO_FIJO'),
            creditos_anteriores: h.creditosAnteriores ?: 0, creditos_cancelados: h.creditosCancelados ?: 0,
            max_dias_mora_historico: h.maxDiasMoraHistorico ?: 0, promedio_dias_mora: h.promedioDiasMora ?: 0,
            comportamiento: h.comportamiento ?: 'SIN_HISTORIAL',
        ])
        bd.avanzarEtapa(id, '2.2', 'Datos internos consultados',
                "Socio desde hace ${c.antiguedadMeses} meses; comportamiento ${((h.comportamiento ?: 'sin historial') as String).replace('_', ' ').toLowerCase()}.", 'Motor de decisión')
    }

    private void guardarConsultaExterna(Long id, Long idCons, Map b, Map cr) {
        bd.ejecutar('DELETE FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id])
        [[fuente: 'BURO_CREDITO', d: b], [fuente: 'CENTRAL_RIESGOS_SEPS', d: cr]].each { Map x ->
            Map d = x.d as Map
            bd.insertar('tb_consulta_externa', [
                id_solicitud: id, id_consentimiento: idCons, fuente: x.fuente, score_buro: x.fuente == 'BURO_CREDITO' ? d.score : null,
                operaciones_activas: d.operacionesActivas ?: 0, deuda_total: d.deudaTotal ?: 0, deuda_vencida: d.deudaVencida ?: 0,
                cuota_mensual_sfn: d.cuotaMensual ?: 0, peor_calificacion: (d.peorCalificacion as String)?.take(2),
                max_dias_mora_24m: d.maxDiasMora24m ?: 0, en_demanda_judicial: d.demandaJudicial ? 'S' : 'N',
            ])
        }
        bd.ejecutar('UPDATE tb_solicitud_credito SET id_consentimiento = :c WHERE id_solicitud = :id AND id_consentimiento IS NULL', [c: idCons, id: id])
        bd.avanzarEtapa(id, '2.3', 'Buró y central de riesgos consultados', 'Consulta autorizada por el socio (LOPDP).', 'Motor de decisión')
    }

    private Map armarEntrada(Long id, Map s, Map socio) {
        Map sf = repo.situacion(id) ?: [:]
        Map di = repo.datosInternos(id) ?: [:]
        List<Map> ext = bd.lista('SELECT * FROM tb_consulta_externa WHERE id_solicitud = :id', [id: id])
        Map buro = ext.find { it.fuente == 'BURO_CREDITO' } ?: [:]
        Map kyc = repo.kyc(id) ?: [:]
        Map producto = catalogo.producto(s.idProducto as Long)
        int imputados = 0
        def num = { Object v, BigDecimal porDefecto ->
            if (v == null || (v as BigDecimal) == 0.0G) { imputados++; return porDefecto }
            v as BigDecimal
        }
        BigDecimal ingresos = num(sf.totalIngresos, 460.0G)          // imputación: salario básico unificado de referencia
        BigDecimal egresos = sf.totalEgresos != null ? sf.totalEgresos as BigDecimal : (ingresos * 0.6G)
        Integer tiempo = repo.tiempoTrabajo(id)
        if (!tiempo) { imputados++; tiempo = 12 }
        def peor = (buro.peorCalificacion as String)?.take(1)
        def fn = socio.fechaNacimiento
        LocalDate nacimiento = fn instanceof LocalDate ? (LocalDate) fn : ((java.time.LocalDateTime) fn).toLocalDate()
        int edad = java.time.Period.between(nacimiento, LocalDate.now()).years
        def e = new MotorScoring.Entrada(
            monto: s.montoSolicitado as BigDecimal, plazo: s.plazoMeses as Integer, tasa: producto.tasaReferencial as BigDecimal,
            ingresos: ingresos, egresos: egresos, cuotaSfn: (buro.cuotaMensualSfn ?: sf.gastosFinancieros ?: 0) as BigDecimal,
            activos: (sf.totalActivos ?: 0) as BigDecimal, pasivos: (sf.totalPasivos ?: 0) as BigDecimal,
            scoreBuro: (buro.scoreBuro ?: 600) as Integer, deudaVencida: (buro.deudaVencida ?: 0) as BigDecimal,
            moraHistorica: (di.maxDiasMoraHistorico ?: 0) as Integer, antiguedadMeses: (di.antiguedadMeses ?: 0) as Integer,
            tiempoTrabajoMeses: tiempo, ahorro: (di.saldoAhorros ?: 0) as BigDecimal, peorCalificacion: peor,
            listasOk: kyc ? (kyc.listaUafe == 'SATISFACTORIO' && kyc.listaOfac == 'SATISFACTORIO' && kyc.listaOnu == 'SATISFACTORIO') : true,
            edad: edad)
        [entrada: e, imputados: imputados, producto: producto]
    }

    private void guardarEvaluacion(Long id, Map ev, MotorScoring.Entrada e, Map extra) {
        Map f = ev.filtros as Map
        int imputados = extra.imputados as int
        bd.ejecutar('DELETE FROM tb_evaluacion WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_evaluacion', [
            id_solicitud: id, calidad_datos_pct: Math.max(70, 100 - imputados * 6), valores_imputados: imputados, inconsistencias_depuradas: 0,
            filtro_edad: f.edad, filtro_capacidad_minima: f.capacidad, filtro_mora_vigente: f.mora,
            filtro_sobreendeudamiento: f.sobreendeudamiento, filtro_listas: f.listas, supera_filtros: ev.superaFiltros,
            ingreso_mensual: e.ingresos, gasto_mensual: e.egresos, cuota_propuesta: ev.cuota, cuotas_sfn: e.cuotaSfn,
            ratio_cuota_ingreso: ev.rci, nivel_endeudamiento: ev.endeudamiento, flujo_disponible: ev.flujo,
            probabilidad_default: ev.pd, score: ev.score, modelo: ev.modelo, categoria_riesgo: ev.categoria,
            punto_corte: ev.puntoCorte, factores: JsonOutput.toJson(ev.factores), modelo_version: ev.modelo,
            modelo_sombra: ev.modeloSombra, resultado_sombra: ev.resultadoSombra ? JsonOutput.toJson(ev.resultadoSombra) : null,
        ])
    }

    /** 4.3 Definición de condiciones y oferta al socio (5.1). */
    private Map definirCondiciones(Long id, Map ev, MotorScoring.Entrada e, Map s) {
        Map producto = catalogo.producto(s.idProducto as Long)
        Map c = motor.condiciones(ev, e, producto, repo.tiposBien(id))
        bd.ejecutar('DELETE FROM tb_condicion_credito WHERE id_solicitud = :id', [id: id])
        bd.insertar('tb_condicion_credito', [
            id_solicitud: id, monto_aprobado: c.monto, plazo_meses: c.plazo, tasa_nominal: c.tasa, tasa_efectiva: c.tea,
            cuota_mensual: c.cuota, tipo_garantia: c.garantia, detalle_garantia: c.detalle, encaje_ahorro_pct: c.encaje,
            definido_por: UsuarioActual.rol() in ['ANALISTA', 'RIESGO', 'COMITE', 'ADMIN'] ? UsuarioActual.idUsuario() : null,
        ])
        bd.avanzarEtapa(id, '4.3', 'Condiciones definidas',
                String.format('$%,.2f a %d meses, tasa %s %%, cuota $%,.2f.', c.monto, c.plazo, (c.tasa as BigDecimal).toPlainString().replace('.', ','), c.cuota),
                UsuarioActual.rol() == 'SOCIO' ? 'Motor de decisión' : UsuarioActual.nombre())
        bd.avanzarEtapa(id, '5.1', 'Oferta enviada al socio', 'Revisa y acepta las condiciones para continuar.', 'Sistema')
        c
    }

    // ================================================================ 4.2 Revisión manual / comité
    @Transactional
    Map resolverComite(Long id, Map r) {
        Map s = repo.bloquear(id)
        exigirEstado(s, 'EN_COMITE')
        String dictamen = r.dictamen
        if (!(dictamen in ['APROBADO', 'RECHAZADO'])) throw ErrorNegocio.regla('El dictamen del comité debe ser APROBADO o RECHAZADO.')
        String motivo = (r.motivo as String)?.trim()
        if (!motivo || motivo.length() < 10) throw ErrorNegocio.regla('Escribe el motivo de la resolución (mínimo 10 caracteres).')
        // C1: el monto y el plazo del comité cumplen las mismas reglas que el ajuste manual, antes de escribir nada
        BigDecimal monto = r.montoAprobado ? new BigDecimal(r.montoAprobado.toString()) : s.montoSolicitado as BigDecimal
        int plazo = (r.plazoMeses ?: s.plazoMeses) as Integer
        if (dictamen == 'APROBADO') validarCondiciones(monto, plazo, s, catalogo.producto(s.idProducto as Long))
        bd.insertar('tb_decision', [
            id_solicitud: id, instancia: 'COMITE', dictamen: dictamen, cumple_politica: dictamen == 'APROBADO',
            cruce_score_monto: null, motivo: motivo.take(600), acta: (r.acta as String)?.take(30),
            votos_favor: r.votosFavor, votos_contra: r.votosContra, id_usuario: UsuarioActual.idUsuario(),
        ])
        if (dictamen == 'APROBADO') {
            bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'APROBADA', dictamen = 'APROBADO' WHERE id_solicitud = :id", [id: id])
            bd.avanzarEtapa(id, '4.2', 'Resolución del comité: aprobado', motivo, 'Comité de crédito')
            Map socio = socios.porId(s.idSocio as Long)
            Map entrada = armarEntrada(id, s, socio)
            MotorScoring.Entrada e = entrada.entrada as MotorScoring.Entrada
            e.monto = monto
            e.plazo = plazo
            String version = bd.valor('SELECT modelo_version FROM tb_evaluacion WHERE id_solicitud = :id', [id: id]) as String
            Map evaluacion = version
                ? evaluarModelo(e, bd.uno(PARAMETROS_MODELO + ' WHERE version = :version', [version: version]))
                : motor.evaluar(e)
            definirCondiciones(id, evaluacion, e, s)
        } else {
            cerrar(id, 'RECHAZADO')
            bd.avanzarEtapa(id, '4.2', 'Resolución del comité: rechazado', motivo, 'Comité de crédito')
        }
        bd.auditar(UsuarioActual.usuario(), 'RESOLUCION_COMITE', 'SOLICITUD', id, dictamen, UsuarioActual.ip())
        expedienteCompleto(id)
    }

    /** Reglas de un monto y plazo fijados a mano (comité o ajuste): nunca más de lo solicitado ni fuera del producto. */
    static void validarCondiciones(BigDecimal monto, int plazo, Map s, Map producto) {
        if (monto > (s.montoSolicitado as BigDecimal)) throw ErrorNegocio.regla('El monto aprobado no puede superar el solicitado.')
        if (monto < (producto.montoMinimo as BigDecimal)) throw ErrorNegocio.regla('El monto es menor al mínimo del producto.')
        if (plazo < 1 || plazo > (producto.plazoMaximoMeses as Integer)) throw ErrorNegocio.regla("El plazo máximo es ${producto.plazoMaximoMeses} meses.")
    }

    // ================================================================ 4.3 Ajuste manual de condiciones
    @Transactional
    Map ajustarCondiciones(Long id, Map a) {
        Map s = repo.bloquear(id)
        exigirEstado(s, 'APROBADA')
        Map c = repo.condicion(id)
        if (!c) throw ErrorNegocio.conflicto('La solicitud aún no tiene condiciones.')
        if (c.aceptadaSocio) throw ErrorNegocio.conflicto('El socio ya aceptó la oferta; no se pueden cambiar las condiciones.')
        Map producto = catalogo.producto(s.idProducto as Long)
        BigDecimal monto = a.montoAprobado ? new BigDecimal(a.montoAprobado.toString()) : c.montoAprobado as BigDecimal
        int plazo = (a.plazoMeses ?: c.plazoMeses) as Integer
        validarCondiciones(monto, plazo, s, producto)
        BigDecimal cuota = MotorScoring.cuotaFrancesa(monto, c.tasaNominal as BigDecimal, plazo)
        bd.ejecutar('''UPDATE tb_condicion_credito SET monto_aprobado = :m, plazo_meses = :p, cuota_mensual = :q,
                         tipo_garantia = NVL(:g, tipo_garantia), detalle_garantia = NVL(:d, detalle_garantia), definido_por = :u, fecha = LOCALTIMESTAMP
                       WHERE id_solicitud = :id''',
                [m: monto, p: plazo, q: cuota, g: a.tipoGarantia, d: (a.detalleGarantia as String)?.take(250), u: UsuarioActual.idUsuario(), id: id])
        bd.avanzarEtapa(id, '5.1', 'Condiciones actualizadas',
                String.format('$%,.2f a %d meses, cuota $%,.2f.', monto, plazo, cuota), UsuarioActual.nombre())
        expedienteCompleto(id)
    }

    // ================================================================ 5.1 Aceptación del cliente
    @Transactional
    Map aceptarOferta(Long id, Long idSocio) {
        Map s = repo.bloquear(id)
        if ((s.idSocio as Long) != idSocio) throw ErrorNegocio.prohibido('Esta solicitud no te pertenece.')
        exigirEstado(s, 'APROBADA')
        Map c = repo.condicion(id)
        if (!c) throw ErrorNegocio.conflicto('La oferta aún no está lista.')
        if (c.aceptadaSocio) throw ErrorNegocio.conflicto('Ya aceptaste esta oferta.')
        bd.ejecutar("UPDATE tb_condicion_credito SET aceptada_socio = 'S', fecha_aceptacion = LOCALTIMESTAMP WHERE id_solicitud = :id", [id: id])
        bd.avanzarEtapa(id, '5.1', 'Oferta aceptada por el socio',
                'Acércate a tu agencia para firmar el contrato y el pagaré, o espera la visita de tu asesor.', 'Socio (app móvil)')
        bd.auditar(UsuarioActual.usuario(), 'ACEPTAR_OFERTA', 'SOLICITUD', id, null, UsuarioActual.ip())
        repo.cabecera(id)
    }

    @Transactional
    Map formalizar(Long id, Map f) {
        Map s = repo.bloquear(id)
        exigirEstado(s, 'APROBADA')
        Map c = repo.condicion(id)
        if (!c?.aceptadaSocio) throw ErrorNegocio.conflicto('El socio todavía no acepta la oferta.')
        bd.ejecutar('''UPDATE tb_condicion_credito SET contrato_firmado = :c, pagare_firmado = :p, garantias_constituidas = :g
                       WHERE id_solicitud = :id''',
                [c: f.contratoFirmado as boolean, p: f.pagareFirmado as boolean, g: f.garantiasConstituidas as boolean, id: id])
        if (f.contratoFirmado && f.pagareFirmado && f.garantiasConstituidas) {
            bd.avanzarEtapa(id, '5.2', 'Contrato y pagaré firmados', 'Garantías constituidas. Listo para desembolso.', UsuarioActual.nombre())
        }
        expedienteCompleto(id)
    }

    // ================================================================ 5.2 Desembolso
    /**
     * Desembolso idempotente (T01), en tres pasos sin llamadas HTTP dentro de una transacción:
     *  1. Reserva: APROBADA → DESEMBOLSANDO con una clave única, que es la referencia de la
     *     acreditación en el core.
     *  2. Acreditación en el core.
     *  3. Registro del crédito con PKG_CREDITO.DESEMBOLSAR.
     * Si el core no responde, la solicitud queda en DESEMBOLSANDO: el reintento del operador o la
     * conciliación repiten la acreditación con la misma clave y el core no acredita dos veces.
     */
    Map desembolsar(Long id) {
        Map s = repo.estado(id)
        if (!(s.estado in ['APROBADA', 'DESEMBOLSANDO'])) throw ErrorNegocio.conflicto('Solo se desembolsan solicitudes aprobadas.')
        exigirFormalizada(repo.condicion(id))
        String cuenta = s.cuentaDesembolso ?: cuentaAhorros(s.idSocio as Long)
        Map reserva = tx.en { reservarDesembolso(id, cuenta) }
        BigDecimal monto = repo.condicion(id).montoAprobado as BigDecimal
        Map acreditacion
        try {
            acreditacion = core.acreditar(reserva.cuenta as String, monto, reserva.clave as String)
        } catch (ErrorNegocio rechazo) {
            // El core rechazó la operación: no hubo acreditación, la solicitud vuelve a APROBADA
            tx.en { liberarDesembolso(id, reserva.clave as String, rechazo.message) }
            throw rechazo
        } catch (ErrorIntegracion sinRespuesta) {
            log.warn('Desembolso {} sin confirmar del core: {}', reserva.clave, sinRespuesta.message)
            bd.auditar(UsuarioActual.usuario(), 'DESEMBOLSO_SIN_CONFIRMAR', 'SOLICITUD', id, "Referencia ${reserva.clave}", UsuarioActual.ip())
            throw new ErrorNegocio(HttpStatus.GATEWAY_TIMEOUT, 'DESEMBOLSO_PENDIENTE',
                    'El core bancario no confirmó la acreditación. La solicitud queda en conciliación: vuelve a intentar el desembolso en unos minutos; el core no acreditará dos veces.')
        }
        Long idCredito = tx.en {
            completarDesembolso(id, reserva.clave as String, reserva.cuenta as String, acreditacion?.comprobante as String, UsuarioActual.nombre())
        }
        [idCredito: idCredito, numeroOperacion: 'OP-' + idCredito.toString().padLeft(8, '0'), comprobante: acreditacion?.comprobante,
         solicitud: repo.cabecera(id)]
    }

    /** Conciliación: resuelve los desembolsos que el core no confirmó hace más de `minutos`. */
    void conciliarDesembolsos(int minutos) {
        repo.desembolsosSinConfirmar(minutos).each { Long id ->
            try {
                conciliarDesembolso(id)
            } catch (Exception e) {
                log.error('No se pudo conciliar el desembolso de la solicitud {}', id, e)
            }
        }
    }

    /** Si el core tiene la acreditación, registra el crédito; si no la tiene, la solicitud vuelve a APROBADA. */
    void conciliarDesembolso(Long id) {
        Map s = repo.estado(id)
        if (s.estado != 'DESEMBOLSANDO') return
        Map operacion = core.operacion(s.claveDesembolso as String)
        tx.en {
            Map actual = repo.bloquear(id)
            if (actual.estado != 'DESEMBOLSANDO' || actual.claveDesembolso != s.claveDesembolso) return
            if (operacion) {
                completarDesembolso(id, s.claveDesembolso as String, s.cuentaDesembolso as String, operacion.comprobante as String, 'Conciliación automática')
            } else if (actual.inicioDesembolso == s.inicioDesembolso) {
                // Un reintento del operador renueva inicio_desembolso: esa acreditación puede estar en curso
                liberarDesembolso(id, s.claveDesembolso as String, 'El core no registró la acreditación.')
            }
        }
    }

    private String cuentaAhorros(Long idSocio) {
        Map c = core.socio(socios.porId(idSocio).cedula as String)
        String cuenta = ((c?.cuentas ?: []) as List<Map>).find { it.tipo == 'AHORRO_VISTA' }?.numero
        if (!cuenta) throw ErrorNegocio.regla('El socio no tiene una cuenta de ahorros activa en el core para acreditar el crédito.')
        cuenta
    }

    /** C2: no se desembolsa sin aceptación, contrato, pagaré y garantías (lo mismo que exige PKG_CREDITO). */
    private static void exigirFormalizada(Map c) {
        if (!c) throw ErrorNegocio.conflicto('La solicitud no tiene condiciones definidas.')
        List<String> falta = []
        if (!c.aceptadaSocio) falta << 'la aceptación del socio'
        if (!c.contratoFirmado) falta << 'el contrato firmado'
        if (!c.pagareFirmado) falta << 'el pagaré firmado'
        if (!c.garantiasConstituidas) falta << 'la constitución de garantías'
        if (falta) throw ErrorNegocio.regla("Para desembolsar falta ${falta.join(', ')}.")
    }

    private Map reservarDesembolso(Long id, String cuenta) {
        Map s = repo.bloquear(id)
        if (s.estado == 'DESEMBOLSANDO') {
            // Reintento: misma clave y cuenta; se renueva la marca para que la conciliación no lo libere en paralelo
            bd.ejecutar('UPDATE tb_solicitud_credito SET inicio_desembolso = LOCALTIMESTAMP WHERE id_solicitud = :id', [id: id])
            return [clave: s.claveDesembolso, cuenta: s.cuentaDesembolso]
        }
        if (s.estado != 'APROBADA') throw ErrorNegocio.conflicto('Solo se desembolsan solicitudes aprobadas.')
        exigirFormalizada(repo.condicion(id))
        String clave = "DES-${id}-${UUID.randomUUID().toString().take(8)}"
        bd.ejecutar('''UPDATE tb_solicitud_credito
                          SET estado = 'DESEMBOLSANDO', clave_desembolso = :k, cuenta_desembolso = :c, inicio_desembolso = LOCALTIMESTAMP
                        WHERE id_solicitud = :id''', [k: clave, c: cuenta, id: id])
        bd.auditar(UsuarioActual.usuario(), 'DESEMBOLSO_INICIADO', 'SOLICITUD', id, "Referencia ${clave}", UsuarioActual.ip())
        [clave: clave, cuenta: cuenta]
    }

    private void liberarDesembolso(Long id, String clave, String motivo) {
        Map s = repo.bloquear(id)
        if (s.estado != 'DESEMBOLSANDO' || s.claveDesembolso != clave) return
        bd.ejecutar('''UPDATE tb_solicitud_credito
                          SET estado = 'APROBADA', clave_desembolso = NULL, cuenta_desembolso = NULL, inicio_desembolso = NULL
                        WHERE id_solicitud = :id''', [id: id])
        bd.auditar(UsuarioActual.usuario(), 'DESEMBOLSO_NO_ACREDITADO', 'SOLICITUD', id, "Referencia ${clave}: ${motivo}", UsuarioActual.ip())
    }

    private Long completarDesembolso(Long id, String clave, String cuenta, String comprobante, String actor) {
        Map s = repo.bloquear(id)
        if (s.estado == 'DESEMBOLSADA') throw ErrorNegocio.conflicto('La solicitud ya fue desembolsada.')
        if (s.estado != 'DESEMBOLSANDO' || s.claveDesembolso != clave) {
            throw ErrorNegocio.conflicto('El desembolso cambió de estado mientras se acreditaba. Actualiza el expediente.')
        }
        def r = bd.llamar('pkg_credito.desembolsar', [id, cuenta, actor], [Bd.NUMERO])
        Long idCredito = (r[0] as Number).longValue()
        bd.auditar(UsuarioActual.usuario(), 'DESEMBOLSO', 'CREDITO', idCredito, "Comprobante ${comprobante}, referencia ${clave}", UsuarioActual.ip())
        idCredito
    }

    // ================================================================ utilidades
    private void cerrar(Long id, String dictamen) {
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado = 'RECHAZADA', dictamen = :d, fecha_cierre = LOCALTIMESTAMP WHERE id_solicitud = :id",
                [d: dictamen, id: id])
    }

    private static void exigirEstado(Map s, String estado) {
        if (s.estado != estado) {
            throw ErrorNegocio.conflicto("La solicitud está en estado ${(s.estado as String).replace('_', ' ').toLowerCase()} y no admite esta acción.")
        }
    }

    // Mapeo camelCase (formulario) → columnas, solo para campos permitidos
    static final Map<String, String> SOCIO_EDITABLE = [
        estadoCivil: 'estado_civil', cargasFamiliares: 'cargas_familiares', separacionBienes: 'separacion_bienes', instruccion: 'instruccion',
        profesion: 'profesion', tipoVivienda: 'tipo_vivienda', tiempoResidenciaMeses: 'tiempo_residencia_meses', callePrincipal: 'calle_principal',
        calleTransversal: 'calle_transversal', numeroCasa: 'numero_casa', referenciaUbicacion: 'referencia_ubicacion', provincia: 'provincia',
        canton: 'canton', parroquia: 'parroquia', barrio: 'barrio', telefono: 'telefono', celular: 'celular', correo: 'correo', sexo: 'sexo',
        pasaporte: 'pasaporte',
    ]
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

    static Map<String, Object> columnas(Map datos, Map<String, String> mapa, boolean numeros = false) {
        Map<String, Object> r = [:]
        mapa.each { campo, col ->
            if (!datos.containsKey(campo)) return
            def v = datos[campo]
            if (v instanceof String) v = v.trim() ?: null
            if (v instanceof Boolean) v = v ? 'S' : 'N'
            if (numeros) v = v == null ? 0.0G : new BigDecimal(v.toString())
            if (col == 'fecha_nacimiento' && v) v = LocalDate.parse(v as String)
            r[col] = v
        }
        r
    }
}
