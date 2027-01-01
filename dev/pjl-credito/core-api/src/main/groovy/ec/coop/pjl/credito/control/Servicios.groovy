package ec.coop.pjl.credito.control

import ec.coop.pjl.seguridad.Cedula
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Alcance
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.CarteraRepositorio
import ec.coop.pjl.credito.entidad.CatalogoRepositorio
import ec.coop.pjl.credito.entidad.SocioRepositorio
import ec.coop.pjl.credito.integracion.AuditoriaIntegracion
import ec.coop.pjl.credito.integracion.CoreBancarioCliente
import ec.coop.pjl.credito.integracion.NubePrivadaCliente
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

import java.math.RoundingMode
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executor

/**
 * LOPDP: autorización de consulta a la central de riesgos y uso de datos personales. Cada firma nombra el texto publicado
 * (LOP_TEXTO) que el socio leyó y su huella se recalcula con los datos de la fila (scripts/verificar_consentimientos.py).
 * Revocar suspende las solicitudes en trámite, sin evaluarlas ni rechazarlas; firmar de nuevo las devuelve a donde estaban.
 */
@Service
class ConsentimientoServicio {

    static final String VERSION_TEXTO = SocioRepositorio.VERSION_CONSENTIMIENTO
    /**
     * Con la acreditación pedida al core (ACREDITANDO) o el crédito desembolsado no se suspende: hay dinero en juego. Tampoco
     * mientras Cumplimiento revisa el caso (BLOQUEADA): ese control es una obligación legal y no depende de la autorización.
     */
    static final List<String> SUSPENDIBLES = ['EN_PROCESO', 'EN_COMITE', 'APROBADA'].asImmutable()
    static final int MINIMO_RESPALDO = 5, MAXIMO_RESPALDO = 120
    static final String EN_DESEMBOLSO = 'Los créditos desembolsados y los desembolsos ya pedidos al core continúan: la cooperativa debe administrar esas obligaciones.'

    final Bd bd
    final SocioRepositorio socios
    @Autowired(required = false) AvisoServicio avisos

    ConsentimientoServicio(Bd bd, SocioRepositorio socios) { this.bd = bd; this.socios = socios }

    static String huella(String texto) { MessageDigest.getInstance('SHA-256').digest(texto.getBytes('UTF-8')).encodeHex().toString() }

    /** Huella de una firma: cédula, versión y huella del texto, momento y canal, tal como quedan en la fila. */
    static String huellaFirma(String cedula, String version, String huellaTexto, String firmadoEn, String canal) {
        huella([cedula, version, huellaTexto, firmadoEn, canal].join('|'))
    }

    @Transactional
    Long firmar(Long idSocio, String canal, Map datos) {
        if (datos?.acepta != true) throw ErrorNegocio.regla('Debes aceptar la autorización para continuar.')
        Map texto = socios.texto('AUTORIZACION')
        if (!texto) throw new IllegalStateException("Falta publicar el texto de la autorización ${VERSION_TEXTO} (LOP_TEXTO).")
        if (datos.versionTexto?.toString() != texto.version || datos.huellaTexto?.toString() != texto.huella) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'TEXTO_DESACTUALIZADO', 'El texto de la autorización cambió. Vuelve a leerlo antes de firmar.')
        }
        socios.bloquear(idSocio)
        if (canal != 'MOVIL' && socios.autorizacionRevocada(idSocio)) {
            throw new ErrorNegocio(HttpStatus.FORBIDDEN, 'REVOCADA_POR_EL_SOCIO', 'El socio revocó su autorización: solo él puede firmarla de nuevo, desde la app.')
        }
        Map socio = socios.porId(idSocio)
        String nombres = "${socio.nombres} ${socio.apellidoPaterno} ${socio.apellidoMaterno ?: ''}".trim()
        String firmadoEn = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString()
        String firma = huellaFirma(socio.cedula as String, texto.version as String, texto.huella as String, firmadoEn, canal)
        String metodo = canal == 'AGENCIA' ? 'PRESENCIAL' : 'CREDENCIALES'
        // Antes de insertar: Oracle admite una sola autorización sin revocar ni reemplazar por socio
        bd.ejecutar("UPDATE tb_consentimiento_lopdp SET reemplazado = 'S' WHERE id_socio = :s AND revocado = 'N' AND reemplazado = 'N'", [s: idSocio])
        // LOPDP Art. 8: el cliente nunca declara verificado_biometria; solo el servidor lo marca tras validar firma WebAuthn.
        Long id = bd.insertar('tb_consentimiento_lopdp', [
            id_socio: idSocio, nombres: nombres, cedula: socio.cedula, celular: datos.celular ?: socio.celular,
            correo: datos.correo ?: socio.correo, actividad_economica: (datos.actividadEconomica as String)?.take(120),
            canal: canal, version_texto: texto.version, huella_texto: texto.huella, firmado_en: firmadoEn, firma_hash: firma,
            ip_origen: UsuarioActual.ip()?.take(45), vigente_hasta: LocalDate.now().plusMonths(24),
            verificado_biometria: 'N', metodo_verificacion: metodo,
        ], 'ID_CONSENTIMIENTO')
        bd.auditar(UsuarioActual.usuario(), 'CONSENTIMIENTO_LOPDP', 'SOCIO', idSocio, "Firma ${firma.take(12)}… (${metodo})", UsuarioActual.ip())
        reanudar(idSocio)
        avisos?.registrar(idSocio, AvisoServicio.AUTORIZACION, AvisoServicio.REALIZADO, "Firma ${id}".toString())
        id
    }

    /** El socio revoca desde la app. La autorización que cerró lleva el resumen de lo que pasó con sus solicitudes. */
    @Transactional
    List<Map> revocar(Long idSocio, Long idConsentimiento) {
        socios.bloquear(idSocio)
        if (!abiertas(idSocio).contains(idConsentimiento)) throw ErrorNegocio.noEncontrado('La autorización vigente')
        Map r = cerrar(idSocio, 'Desde la app')
        socios.consentimientos(idSocio).collect { Map c ->
            (c.idConsentimiento as Long) == idConsentimiento ? c + r.subMap(['solicitudesSuspendidas', 'solicitudesEnDesembolso', 'mensaje']) : c
        }
    }

    /** Revocación pedida en la agencia, con el documento que firmó el socio como respaldo. Solo de la agencia de quien la registra. */
    @Transactional
    Map revocarEnAgencia(Long idSocio, Map datos) {
        exigirDeSuAgencia(idSocio)
        new SeparacionFunciones(bd).exigirCedulasAjenas([socios.porId(idSocio).cedula])
        String respaldo = respaldoObligatorio(datos)
        socios.bloquear(idSocio)
        if (!abiertas(idSocio)) throw ErrorNegocio.noEncontrado('La autorización vigente')
        cerrar(idSocio, "En agencia, respaldo ${AuditoriaIntegracion.enmascarar(respaldo)}".toString())
    }

    void exigirDeSuAgencia(Long idSocio) {
        Map socio = socios.porId(idSocio)
        String agencia = socios.agenciaDelUsuario(UsuarioActual.idUsuario())
        if (!socio || !agencia || socio.agencia != agencia) throw ErrorNegocio.noEncontrado('El socio')
    }

    static String respaldoObligatorio(Map datos) {
        String respaldo = datos?.respaldo?.toString()?.trim()
        if (!respaldo || respaldo.length() < MINIMO_RESPALDO || respaldo.length() > MAXIMO_RESPALDO) {
            throw ErrorNegocio.regla("Indica el respaldo firmado por el socio (entre ${MINIMO_RESPALDO} y ${MAXIMO_RESPALDO} caracteres).")
        }
        respaldo
    }

    /** Autorizaciones sin revocar ni reemplazar. */
    List<Long> abiertas(Long idSocio) {
        bd.lista("SELECT id_consentimiento FROM tb_consentimiento_lopdp WHERE id_socio = :s AND revocado = 'N' AND reemplazado = 'N'", [s: idSocio])
                .collect { (it.idConsentimiento as Number).longValue() }
    }

    /** La solicitud espera, en el estado en que está, a que el socio firme de nuevo. */
    static void suspender(Bd bd, Long id, String subetapa) {
        bd.ejecutar("UPDATE tb_solicitud_credito SET estado_previo = estado, estado = 'SUSPENDIDA' WHERE id_solicitud = :id", [id: id])
        bd.avanzarEtapa(id, subetapa, 'Solicitud suspendida',
                'Revocaste tu autorización de datos. No es un rechazo: si la firmas de nuevo, la solicitud continúa donde estaba.', 'Sistema')
    }

    private Map cerrar(Long idSocio, String origen) {
        List<Long> cerradas = abiertas(idSocio)
        int n = bd.ejecutar('''UPDATE tb_consentimiento_lopdp SET revocado = 'S', fecha_revocacion = LOCALTIMESTAMP
                                WHERE id_socio = :s AND revocado = 'N' AND reemplazado = 'N' ''', [s: idSocio])
        List<Map> enTramite = bd.lista('''SELECT id_solicitud, id_subetapa, estado FROM tb_solicitud_credito
                                           WHERE id_socio = :s AND estado IN (:estados) ORDER BY id_solicitud FOR UPDATE''',
                [s: idSocio, estados: SUSPENDIBLES + ['ACREDITANDO']])
        List<Map> suspendidas = enTramite.findAll { it.estado in SUSPENDIBLES }
        suspendidas.each { Map s -> suspender(bd, (s.idSolicitud as Number).longValue(), s.idSubetapa as String) }
        List<Long> ids = suspendidas.collect { (it.idSolicitud as Number).longValue() }
        List<Long> enDesembolso = enTramite.findAll { it.estado == 'ACREDITANDO' }.collect { (it.idSolicitud as Number).longValue() }
        bd.auditar(UsuarioActual.usuario(), 'REVOCAR_CONSENTIMIENTO', 'SOCIO', idSocio,
                "${origen}. Autorizaciones cerradas: ${n}. Solicitudes suspendidas: ${ids ?: 'ninguna'}".toString(), UsuarioActual.ip())
        avisos?.registrar(idSocio, AvisoServicio.AUTORIZACION, AvisoServicio.REALIZADO, "Revocación ${cerradas.max()}".toString())
        [autorizacionesCerradas: n, solicitudesSuspendidas: ids, solicitudesEnDesembolso: enDesembolso,
         mensaje: (ids ? 'Tus solicitudes en trámite quedaron suspendidas, sin contar como un rechazo. ' : '') + EN_DESEMBOLSO]
    }

    /** Vuelven al estado en que estaban; las que esperaban la evaluación las retoma el programador. */
    private void reanudar(Long idSocio) {
        bd.lista("SELECT id_solicitud, id_subetapa FROM tb_solicitud_credito WHERE id_socio = :s AND estado = 'SUSPENDIDA' ORDER BY id_solicitud FOR UPDATE", [s: idSocio]).each { Map s ->
            Long id = (s.idSolicitud as Number).longValue()
            bd.ejecutar("UPDATE tb_solicitud_credito SET estado = estado_previo, estado_previo = NULL WHERE id_solicitud = :id AND estado = 'SUSPENDIDA'", [id: id])
            bd.avanzarEtapa(id, s.idSubetapa as String, 'Solicitud reanudada', 'Firmaste de nuevo tu autorización de datos.', 'Sistema')
            bd.auditar(UsuarioActual.usuario(), 'REANUDAR_SOLICITUD', 'SOLICITUD', id, null, UsuarioActual.ip())
        }
    }
}

/** CU-06: monitoreo de cartera, pagos, cobranza y provisiones. */
@Slf4j
@Service
class CarteraServicio {

    final Bd bd
    final CarteraRepositorio repo
    final CatalogoRepositorio catalogo
    final SocioRepositorio socios
    final CoreBancarioCliente core
    /** [Objetivo] movimientos contables por la bandeja de salida: sin efecto si la mensajería está desactivada. */
    @Autowired(required = false) ContabilidadServicio contabilidad
    @Autowired OperacionCoreServicio operaciones
    @Autowired SegundoFactorServicio segundoFactor
    /** Aviso al socio de cada pago: su falla nunca cambia el resultado del dinero. */
    @Autowired(required = false) AvisoServicio avisos
    @Value('${pjl.cobranza.dias-mora-demanda:90}') int diasMoraMinimoDemanda = 90
    private final SeparacionFunciones separacion

    CarteraServicio(Bd bd, CarteraRepositorio repo, CatalogoRepositorio catalogo, SocioRepositorio socios, CoreBancarioCliente core) {
        this.separacion = new SeparacionFunciones(bd)
        this.bd = bd; this.repo = repo; this.catalogo = catalogo; this.socios = socios; this.core = core
    }

    Map detalle(Long id) {
        repo.credito(id) + [tabla: repo.tabla(id), pagos: repo.pagos(id), gestiones: repo.gestiones(id),
                            alertas: repo.alertas(idCredito: id), totalAdeudado: repo.totalAdeudado(id)]
    }

    /**
     * Pago de cuota desde la app (canal MOVIL): se valida en Oracle y se deja pedida la operación, se debita la cuenta de ahorros
     * en el core sin transacción abierta y se registra el pago (ver {@link OperacionCoreServicio}). El de ventanilla es
     * {@link #pagarVentanilla}.
     *
     * El reintento no cobra dos veces: la referencia sale de la clave que envía la app, así que devuelve el pago ya registrado
     * o retoma el débito con la misma Idempotency-Key. Mientras haya un débito sin confirmar no se pide otro (409). Si la app
     * perdió la clave, lo termina con soloConfirmar: retoma el débito abierto por ese monto y nunca pide uno nuevo.
     *
     * Un débito nuevo exige antes el segundo factor del socio; terminar uno ya pedido, no. La clave vale para un solo monto.
     */
    Map pagar(Long idCredito, BigDecimal monto, String canal, Long idSocioPropietario = null, String clave = null,
              boolean soloConfirmar = false, Map confirmacion = null) {
        Map cr = repo.credito(idCredito)
        // Canal del socio: lo ajeno responde igual que lo inexistente (404), sin revelar que existe
        if (!cr || (idSocioPropietario != null && (cr.idSocio as Long) != idSocioPropietario)) throw ErrorNegocio.noEncontrado('El crédito')
        monto = montoPositivo(monto)
        if (canal != 'MOVIL') throw ErrorNegocio.regla('El pago en ventanilla se registra con su comprobante.')

        String referencia = referenciaApp(idCredito, monto, clave)
        Map previo = pagoRegistrado(idCredito, referencia, monto)
        if (previo) return previo
        // Terminar un débito ya pedido nunca cobra otro monto: el que se retoma es el que quedó abierto
        if (!soloConfirmar) exigirMismoMonto(idCredito, monto, clave, referencia)
        // Un débito ya pedido se termina con su propia cuenta, aunque el core no responda consultas. Se decide bajo bloqueo
        String cuenta = null
        if (!soloConfirmar && !operaciones.debitoAbierto(idCredito)) {
            segundoFactor.exigir(cr.idSocio as Long, SegundoFactorServicio.PAGO, idCredito, monto, confirmacion)
            cuenta = cuentaAhorros(cr.idSocio as Long)
        }
        Map paso = operaciones.enTransaccion { prepararDebito(idCredito, monto, clave, cuenta, soloConfirmar) }
        paso.registrado ?: debitarYRegistrar(idCredito, cr.idSocio as Long, paso)
    }

    /**
     * Pago recibido en ventanilla. Lleva el número del comprobante entregado al socio, que no se repite, y una clave por pago:
     * reenviarla devuelve el pago ya registrado.
     */
    Map pagarVentanilla(Long idCredito, BigDecimal monto, String comprobante, String clave) {
        BigDecimal valor = montoPositivo(monto)
        String recibo = comprobanteValido(comprobante)
        if (!(clave ==~ /[A-Za-z0-9-]{16,64}/)) throw ErrorNegocio.regla('Falta la clave del pago (clave). Actualiza la página e intenta de nuevo.')
        repo.credito(idCredito)
        separacion.exigirSinInteresEnCredito(idCredito)
        operaciones.enTransaccion {
            comprobantesDeUnoEnUno()
            registrarConComprobante(idCredito, valor, recibo, clave)
        }
    }

    /**
     * Registra un pago del personal, en la transacción de quien llama. El crédito queda bloqueado, así que dos envíos de la
     * misma clave no corren a la vez.
     * @param idRecaudo el recaudo que se confirma, dueño del comprobante; null si el pago es de ventanilla
     */
    Map registrarConComprobante(Long idCredito, BigDecimal monto, String comprobante, String clave, Long idRecaudo = null) {
        repo.bloquear(idCredito)
        Map previo = bd.uno('SELECT id_pago, id_credito, monto, referencia, comprobante FROM tb_pago WHERE clave_idempotencia = :clave', [clave: clave])
        if (previo) {
            boolean mismo = (previo.idCredito as Long) == idCredito && previo.comprobante == comprobante
            if ((previo.monto as BigDecimal).compareTo(monto) != 0) throw claveReutilizada()
            if (!mismo) throw claveRepetida()
            return [idPago: previo.idPago, referencia: previo.referencia, monto: monto, comprobante: comprobante, credito: repo.credito(idCredito)]
        }
        exigirComprobanteLibre(comprobante, idRecaudo)
        byte[] huella = MessageDigest.getInstance('SHA-256').digest(clave.getBytes('UTF-8'))
        Map pago = registrarPago(idCredito, monto, 'VENTANILLA', "VEN-${huella.encodeHex().toString().take(16).toUpperCase()}")
        try {
            bd.ejecutar('UPDATE tb_pago SET comprobante = :comprobante, clave_idempotencia = :clave WHERE id_pago = :id',
                    [comprobante: comprobante, clave: clave, id: pago.idPago])
        } catch (DuplicateKeyException e) {      // la misma clave o el mismo número entró a la vez en otro crédito: se deshace este pago
            throw e.message?.toUpperCase(Locale.ROOT)?.contains('UK_PAGO_CLAVE') ? claveRepetida() : comprobanteRepetido()
        }
        pago + [comprobante: comprobante]
    }

    /**
     * Ventanilla y recaudo miran la tabla del otro para saber si un comprobante está libre: se atienden de uno en uno hasta el fin
     * de la transacción. Va antes de cualquier otro bloqueo para no cruzarse con quien ya tiene el crédito.
     */
    void comprobantesDeUnoEnUno() { bd.ejecutar('LOCK TABLE cob_recaudo IN SHARE ROW EXCLUSIVE MODE') }

    /** Un comprobante respalda un solo pago, sea de ventanilla o de un recaudo que no se rechazó. */
    void exigirComprobanteLibre(String comprobante, Long idRecaudo = null) {
        Map usado = bd.uno('''SELECT 1 AS ok FROM tb_pago WHERE comprobante = :comprobante
                              UNION ALL
                              SELECT 1 FROM cob_recaudo WHERE comprobante = :comprobante AND estado <> 'RECHAZADO' AND id_recaudo <> :propio''',
                [comprobante: comprobante, propio: idRecaudo ?: 0L])
        if (usado) throw comprobanteRepetido()
    }

    private static ErrorNegocio claveReutilizada() {
        new ErrorNegocio(HttpStatus.UNPROCESSABLE_ENTITY, 'CLAVE_REUTILIZADA', 'La clave de este pago ya se usó con otro monto. Revisa tus pagos y empieza uno nuevo.')
    }

    /** La clave que envió la app ya pidió otro monto en este crédito: no es un reintento, así que no se cobra nada. */
    private void exigirMismoMonto(Long idCredito, BigDecimal monto, String clave, String referencia) {
        boolean reutilizada = repo.cobrosApp(idCredito).any { Map c ->
            BigDecimal anterior = (c.monto as BigDecimal).setScale(2, RoundingMode.HALF_UP)
            c.referencia != referencia && anterior.compareTo(monto) != 0 && referenciaApp(idCredito, anterior, clave) == c.referencia
        }
        if (reutilizada) throw claveReutilizada()
    }

    private static ErrorNegocio claveRepetida() {
        ErrorNegocio.conflicto('Esa clave ya se usó en otro pago. Actualiza la página antes de registrar uno nuevo.')
    }

    static ErrorNegocio comprobanteRepetido() {
        new ErrorNegocio(HttpStatus.CONFLICT, 'COMPROBANTE_REPETIDO', 'Ese comprobante ya respalda otro pago.')
    }

    static BigDecimal montoPositivo(BigDecimal monto) {
        if (monto == null || monto <= 0.0G) throw ErrorNegocio.regla('Ingresa un monto mayor que cero.')
        monto.setScale(2, RoundingMode.HALF_UP)
    }

    /** Sin distinguir mayúsculas: «a-1» y «A-1» son el mismo recibo. */
    static String comprobanteValido(String comprobante) {
        String recibo = comprobante?.trim()?.toUpperCase(Locale.ROOT)
        if (!recibo) throw ErrorNegocio.regla('Indica el número del comprobante (comprobante).')
        if (!(recibo ==~ '[A-Z0-9][A-Z0-9./-]{2,39}')) throw ErrorNegocio.regla('El comprobante debe tener entre 3 y 40 letras, números, puntos, guiones o barras.')
        recibo
    }

    /** Débito pedido al core que falta registrar, para que la app muestre y repita ese monto; null si no hay. */
    Map pagoPorConfirmar(Long idCredito) {
        Map d = operaciones.debitoAbierto(idCredito)
        d ? [monto: d.monto, estado: d.estado] : null
    }

    private Map pagoRegistrado(Long idCredito, String referencia, BigDecimal monto) {
        Map previo = repo.pago(idCredito, referencia)
        previo ? [idPago: previo.idPago, referencia: referencia, monto: monto, credito: repo.credito(idCredito)] : null
    }

    private String cuentaAhorros(Long idSocio) {
        Map ficha = core.socio(socios.porId(idSocio).cedula as String)
        String cuenta = ((ficha?.cuentas ?: []) as List<Map>).find { it.tipo == 'AHORRO_VISTA' && it.estado == 'ACTIVA' }?.numero
        if (!cuenta) throw ErrorNegocio.regla('No encontramos una cuenta de ahorros activa.')
        cuenta
    }

    /** Paso 1: con el crédito bloqueado, comprueba que el pago se podrá registrar y deja pedido el débito. */
    private Map prepararDebito(Long idCredito, BigDecimal monto, String claveApp, String cuenta, boolean soloConfirmar) {
        String referencia = referenciaApp(idCredito, monto, claveApp)
        repo.bloquear(idCredito)                  // dos envíos del mismo pago no corren a la vez
        Map previo = pagoRegistrado(idCredito, referencia, monto)
        if (previo) return [registrado: previo]
        if (!soloConfirmar) exigirMismoMonto(idCredito, monto, claveApp, referencia)
        Map abierto = operaciones.debitoAbierto(idCredito)
        String clave = "DEB-${referencia}"
        if (abierto) {
            BigDecimal pedido = abierto.monto as BigDecimal
            if (abierto.claveIdempotencia == clave || (soloConfirmar && pedido.compareTo(monto) == 0)) return operaciones.retomar(abierto)
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'PAGO_POR_CONFIRMAR',
                    "Tienes un pago de \$${pedido.setScale(2)} por confirmar en este crédito. Confírmalo antes de hacer otro.".toString())
        }
        if (soloConfirmar) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, 'PAGO_RESUELTO', 'Ese pago ya no está por confirmar. Revisa tus pagos antes de hacer otro.')
        }
        if (!cuenta) throw ErrorNegocio.conflicto('El estado de tu pago cambió. Revisa tus pagos e intenta de nuevo.')
        bd.llamar('pkg_credito.validar_pago', [idCredito, monto, referencia])
        operaciones.abrir(clave, OperacionCoreServicio.DEBITO, [id_credito: idCredito], cuenta, monto, operaciones.ahora())
    }

    /** Pasos 2 y 3. PKG_CREDITO reserva lo debitado, así que otro pago no puede impedir que este se registre. */
    private Map debitarYRegistrar(Long idCredito, Long idSocio, Map intento) {
        String cuenta = intento.cuenta, referencia = (intento.clave as String).substring('DEB-'.length())
        BigDecimal monto = intento.monto as BigDecimal
        boolean rechazado = false
        String comprobante
        try {
            comprobante = operaciones.pedir(intento, { core.debitar(cuenta, monto, referencia) }, {
                rechazado = true
                avisar(idSocio, AvisoServicio.RECHAZADO, referencia, monto)
            })
        } catch (Exception e) {
            if (!rechazado) avisarPorConfirmar(idSocio, referencia, monto)
            throw e
        }
        try {
            operaciones.enTransaccion {
                repo.bloquear(idCredito)
                Map pago = pagoRegistrado(idCredito, referencia, monto) ?: registrarPago(idCredito, monto, 'MOVIL', referencia)
                operaciones.confirmar(intento, comprobante)
                pago
            }
        } catch (Exception e) {
            RuntimeException pendiente = operaciones.pendienteDeRegistro(intento,
                    'Tu pago se cobró, pero falta registrarlo. Confírmalo de nuevo en unos minutos: no se cobra otra vez.', e)
            avisarPorConfirmar(idSocio, referencia, monto)
            throw pendiente
        }
    }

    /** En la transacción en curso: si el aviso no se puede escribir, se anota y el dinero sigue su camino. */
    private void avisar(Long idSocio, String resultado, String referencia, BigDecimal monto) {
        try {
            avisos?.registrar(idSocio, AvisoServicio.PAGO, resultado, referencia, monto)
        } catch (Exception e) {
            log.error('No se pudo registrar el aviso {} del pago {}', resultado, referencia, e)
        }
    }

    /** En transacción aparte: la del pago no existe o ya se revirtió. */
    private void avisarPorConfirmar(Long idSocio, String referencia, BigDecimal monto) {
        try {
            operaciones.enTransaccion { avisar(idSocio, AvisoServicio.POR_CONFIRMAR, referencia, monto) }
        } catch (Exception e) {
            log.error('No se pudo registrar el aviso del pago por confirmar {}', referencia, e)
        }
    }

    private Map registrarPago(Long idCredito, BigDecimal monto, String canal, String referencia) {
        def r = bd.llamar('pkg_credito.registrar_pago', [idCredito, monto, canal, referencia, UsuarioActual.nombre().take(40)], [Bd.NUMERO])
        Long idPago = (r[0] as Number).longValue()
        bd.auditar(UsuarioActual.usuario(), 'PAGO', 'CREDITO', idCredito, "Pago ${monto} canal ${canal}", UsuarioActual.ip())
        contabilidad?.pago(idPago)
        Map credito = repo.credito(idCredito)
        avisar(credito?.idSocio as Long, AvisoServicio.REALIZADO, referencia, monto)
        [idPago: idPago, referencia: referencia, monto: monto, credito: credito]
    }

    /** Misma clave, crédito y monto → misma referencia. El monto forma parte de ella: lo cobrado y lo registrado siempre coinciden. */
    private static String referenciaApp(Long idCredito, BigDecimal monto, String clave) {
        if (!(clave ==~ /[A-Za-z0-9-]{16,64}/)) throw ErrorNegocio.regla('No pudimos identificar tu pago. Actualiza la app e intenta de nuevo.')
        byte[] huella = MessageDigest.getInstance('SHA-256').digest("${idCredito}|${monto.toPlainString()}|${clave}".getBytes('UTF-8'))
        "APP-${huella.encodeHex().toString().take(16).toUpperCase()}"
    }

    /**
     * POST /cobranzas (SD-06, CU-6.2): el analista de cartera asigna el caso a un gestor de cobranza,
     * normalmente a partir de una alerta de deterioro.
     */
    @Transactional
    Map asignarCobranza(Map a) {
        Long idCredito = Montos.identificador(a?.idCredito, 'crédito')
        if (!idCredito) throw ErrorNegocio.regla('Indica el crédito (idCredito).')
        Map cr = repo.credito(idCredito)
        if (!cr) throw ErrorNegocio.noEncontrado('El crédito')
        separacion.exigirSinInteresEnCredito(idCredito)
        if (cr.estado == 'CANCELADO') throw ErrorNegocio.conflicto('El crédito está cancelado.')
        Long gestor = Montos.identificador(a.idGestor, 'gestor') ?: bd.uno("SELECT MIN(id_usuario) AS id FROM tb_usuario WHERE rol = 'COBRANZA' AND activo = 'S'", [:])?.id as Long
        if (!gestor || !bd.uno("SELECT 1 AS ok FROM tb_usuario WHERE id_usuario = :u AND rol = 'COBRANZA' AND activo = 'S'", [u: gestor])) {
            throw ErrorNegocio.regla('El gestor indicado no tiene el rol de cobranza.')
        }
        Long idAlerta = Montos.identificador(a.idAlerta, 'alerta')
        if (idAlerta && !bd.uno('SELECT 1 AS ok FROM tb_alerta_cartera WHERE id_alerta = :a AND id_credito = :c', [a: idAlerta, c: idCredito])) {
            throw ErrorNegocio.noEncontrado('La alerta')
        }
        String fase = a.fase ?: (cr.faseCobranza ?: 'PREVENTIVA')
        if (!(fase in ['PREVENTIVA', 'TEMPRANA', 'JUDICIAL'])) throw ErrorNegocio.regla('Fase de cobranza no válida.')
        Long id = bd.insertar('tb_gestion_cobranza', [
            id_credito: idCredito, id_alerta: idAlerta, fase: fase, estado: 'ASIGNADA', id_usuario: gestor,
            id_asignado_por: UsuarioActual.idUsuario(), fecha_asignacion: java.time.LocalDateTime.now(),
            observacion: (a.observacion as String)?.take(500),
        ], 'ID_GESTION')
        bd.auditar(UsuarioActual.usuario(), 'ASIGNAR_COBRANZA', 'CREDITO', idCredito, "Gestión ${id}".toString(), UsuarioActual.ip())
        repo.gestion(id)
    }

    /** PUT /cobranzas/{id} (SD-06, CU-6.2): el gestor ejecuta la gestión preventiva, temprana o judicial. */
    @Transactional
    Map ejecutarCobranza(Long idGestion, Map g) {
        Map gestion = repo.gestion(idGestion)
        // Un caso de otro gestor responde igual que uno que no existe
        if (!gestion || (Alcance.porGestion() && (gestion.idUsuario as Long) != UsuarioActual.idUsuario())) {
            throw ErrorNegocio.noEncontrado('La gestión de cobranza')
        }
        if (gestion.estado != 'ASIGNADA') throw ErrorNegocio.conflicto('La gestión ya fue ejecutada.')
        Long idCredito = gestion.idCredito as Long
        separacion.exigirSinInteresEnCredito(idCredito)
        if (!(g.accion in ['LLAMADA', 'MENSAJE', 'VISITA', 'NOTIFICACION', 'ACUERDO_PAGO', 'DEMANDA'])) throw ErrorNegocio.regla('Acción de cobranza no válida.')
        if (!(g.resultado in ['CONTACTADO', 'NO_CONTACTADO', 'PROMESA_PAGO', 'PAGO_REALIZADO', 'RENUENTE'])) throw ErrorNegocio.regla('Resultado no válido.')
        boolean exigeFecha = g.resultado == 'PROMESA_PAGO' || g.accion == 'ACUERDO_PAGO'
        if (exigeFecha && !g.fechaCompromiso) throw ErrorNegocio.regla('Indica la fecha del compromiso de pago.')
        LocalDate fechaCompromiso = null
        if (g.fechaCompromiso) {
            try {
                fechaCompromiso = LocalDate.parse(g.fechaCompromiso.toString().trim())
            } catch (DateTimeParseException ignored) {
                throw ErrorNegocio.regla('La fecha de compromiso no es válida (formato AAAA-MM-DD).')
            }
        }
        BigDecimal montoCompromiso = Montos.leer(g.montoCompromiso?.toString()?.trim() ? g.montoCompromiso : null, 'monto del compromiso', Montos.DECIMALES, false, 10)   // NUMBER(12,2)
        if (g.accion == 'ACUERDO_PAGO') {
            LocalDate hoy = LocalDate.now(ZoneId.of('America/Guayaquil'))
            if (!fechaCompromiso.isAfter(hoy)) {
                throw ErrorNegocio.regla('La fecha del acuerdo de pago debe ser posterior a hoy.')
            }
            if (montoCompromiso == null || montoCompromiso <= 0.0G) {
                throw ErrorNegocio.regla('Indica un monto positivo para el acuerdo de pago.')
            }
        }
        repo.bloquear(idCredito)
        Map cr = repo.credito(idCredito)
        if (cr.estado == 'CANCELADO') throw ErrorNegocio.conflicto('El crédito está cancelado y no admite gestión de cobranza.')
        if (g.accion == 'DEMANDA' && ((cr.diasMora ?: 0) as int) <= diasMoraMinimoDemanda) {
            throw ErrorNegocio.regla("La demanda judicial requiere superar ${diasMoraMinimoDemanda} días de mora.")
        }
        int actualizadas = bd.ejecutar('''UPDATE tb_gestion_cobranza SET estado = 'EJECUTADA', fase = :f, accion = :a, resultado = :r, fecha_compromiso = :fc,
                              monto_compromiso = :mc, observacion = NVL(:o, observacion), id_usuario = NVL(:u, id_usuario), fecha = LOCALTIMESTAMP
                       WHERE id_gestion = :id AND estado = 'ASIGNADA' ''',
                [f: g.accion == 'DEMANDA' ? 'JUDICIAL' : (g.fase ?: gestion.fase), a: g.accion, r: g.resultado,
                 fc: fechaCompromiso, mc: montoCompromiso,
                 o: (g.observacion as String)?.take(500), u: UsuarioActual.rol() == 'COBRANZA' ? UsuarioActual.idUsuario() : null, id: idGestion])
        if (actualizadas == 0) throw ErrorNegocio.conflicto('La gestión ya fue ejecutada.')
        if (g.accion == 'DEMANDA') bd.ejecutar("UPDATE tb_credito SET estado = 'JUDICIAL' WHERE id_credito = :id", [id: idCredito])
        if (gestion.idAlerta) bd.ejecutar("UPDATE tb_alerta_cartera SET atendida = 'S', atendida_por = :u, fecha_atencion = LOCALTIMESTAMP WHERE id_alerta = :a AND atendida = 'N'", [a: gestion.idAlerta, u: UsuarioActual.idUsuario()])
        if (g.resultado in ['PROMESA_PAGO', 'PAGO_REALIZADO']) {
            bd.ejecutar("UPDATE tb_alerta_cartera SET atendida = 'S', atendida_por = :u, fecha_atencion = LOCALTIMESTAMP WHERE id_credito = :id AND atendida = 'N'", [id: idCredito, u: UsuarioActual.idUsuario()])
        }
        bd.auditar(UsuarioActual.usuario(), 'EJECUTAR_COBRANZA', 'CREDITO', idCredito, "Gestión ${idGestion}".toString(), UsuarioActual.ip())
        repo.gestion(idGestion)
    }

    @Transactional
    void atenderAlerta(Long idAlerta) {
        Map alerta = bd.uno('SELECT id_alerta, id_credito, atendida FROM tb_alerta_cartera WHERE id_alerta = :id', [id: idAlerta])
        if (!alerta || (Alcance.porGestion() && !repo.asignado(alerta.idCredito as Long))) throw ErrorNegocio.noEncontrado('La alerta')
        if (alerta.atendida in ['S', true]) throw ErrorNegocio.conflicto('La alerta ya fue atendida.')
        separacion.exigirSinInteresEnCredito(alerta.idCredito as Long)
        int n = bd.ejecutar("UPDATE tb_alerta_cartera SET atendida = 'S', atendida_por = :u, fecha_atencion = LOCALTIMESTAMP WHERE id_alerta = :id AND atendida = 'N'",
                [id: idAlerta, u: UsuarioActual.idUsuario()])
        if (n == 0) throw ErrorNegocio.conflicto('La alerta ya fue atendida.')
        bd.auditar(UsuarioActual.usuario(), 'ATENDER_ALERTA', 'ALERTA', idAlerta, "Crédito ${alerta.idCredito}".toString(), UsuarioActual.ip())
    }

    /** CU-6.2: listado de visitas en mora mayor a 90 días acotado al gestor cuando el rol es COBRANZA. */
    List<Map> visitasCobranza() {
        // Una sesión de cobranza sin cuenta enlazada no tiene casos: -1 no es ninguna
        Long idGestor = Alcance.porGestion() ? (UsuarioActual.idUsuario() ?: -1L) : null
        List<Map> filas = repo.moraCuatroMeses(idGestor).collect { Map f ->
            Map copia = new LinkedHashMap(f)
            if (copia.cedula) copia.cedula = Cedula.enmascarar(copia.cedula as String)
            copia
        }
        bd.auditar(UsuarioActual.usuario(), 'CONSULTA_VISITAS', 'CARTERA', null, "Registros: ${filas.size()}".toString(), UsuarioActual.ip())
        filas
    }

    @Transactional
    Map monitorear() {
        bd.llamar('pkg_credito.actualizar_cartera', [])
        bd.auditar(UsuarioActual.usuario(), 'MONITOREO_CARTERA', 'CARTERA', null, null, UsuarioActual.ip())
        catalogo.indicadores()
    }

    Map provisiones(String periodo) {
        List<String> periodos = catalogo.periodosProvision()
        // El día 1 se cierra el mes anterior: sin período pedido se muestra el último calculado
        String p = periodo ?: (periodos ? periodos.first() : YearMonth.now().toString())
        def filas = catalogo.provisiones(p)
        [periodo: p, periodos: periodos, categorias: filas,
         total: [creditos: filas.sum { it.creditos } ?: 0, ead: filas.sum { it.ead } ?: 0, perdidaEsperada: filas.sum { it.perdidaEsperada } ?: 0]]
    }

    @Transactional
    Map calcularProvisiones(String periodo) {
        String p = periodo ?: YearMonth.now().toString()
        if (!(p ==~ /\d{4}-\d{2}/)) throw ErrorNegocio.regla('El período debe tener el formato AAAA-MM.')
        bd.llamar('pkg_credito.calcular_provisiones', [p])
        bd.auditar(UsuarioActual.usuario(), 'CALCULO_PROVISIONES', 'CARTERA', p, null, UsuarioActual.ip())
        Map resumen = provisiones(p)
        contabilidad?.provision(p, resumen.categorias as List<Map>)
        resumen
    }
}

/** Autenticación con JWT firmado con RSA (RS256, SAD §12.1). */
@Slf4j
@Service
class AutenticacionServicio {

    final SocioRepositorio socios
    final PasswordEncoder encoder
    final JwtEncoder jwt
    final Bd bd
    final BloqueoAcceso bloqueo
    final RecuperacionClaveServicio avisos
    final long minutos
    /** Se compara cuando no hay cuenta, para que la respuesta no sea inmediata y la delate. */
    private final String hashFicticio
    /** Un hash heredado (PBKDF2) tarda distinto que uno BCrypt: en cada rechazo se calcula uno de cada clase, sea cual sea el de la cuenta. */
    PasswordEncoder heredado = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()
    private static final String HASH_HEREDADO = '00' * 48
    /** El aviso de bloqueo sale después de responder: solo ocurre si la cuenta existe. */
    Executor segundoPlano = { Runnable r -> Thread.ofVirtual().name('aviso-bloqueo').start(r) } as Executor
    @Autowired(required = false) HuellaUsuario huellas = new HuellaUsuario()
    /** Duración máxima de la sesión, la misma que aplica SesionServicio. */
    @Value('${pjl.jwt.maximo-horas:8}')
    long maximoHoras = 8
    /** La clave se renueva al menos una vez al año. */
    @Value('${pjl.acceso.clave-dias:365}')
    long claveDias = 365
    @Autowired(required = false) MetricasSeguridad metricas
    /** Con un proveedor de identidad activo, el personal entra solo por él. */
    @Value('${pjl.seguridad.idp.jwk-set-uri:}')
    String idpUri
    private static final List<String> APLICACIONES = ['web', 'movil']
    private static final String ALIAS = '[A-Za-z0-9.-]{4,40}'

    AutenticacionServicio(SocioRepositorio socios, PasswordEncoder encoder, JwtEncoder jwt, Bd bd, BloqueoAcceso bloqueo,
                          RecuperacionClaveServicio avisos, @Value('${pjl.jwt.minutos:15}') long minutos) {
        this.socios = socios; this.encoder = encoder; this.jwt = jwt; this.bd = bd; this.bloqueo = bloqueo
        this.avisos = avisos; this.minutos = minutos
        this.hashFicticio = encoder.encode(UUID.randomUUID().toString())
    }

    Map login(String usuario, String clave, String app) {
        if (!(app in APLICACIONES)) throw new ErrorNegocio(HttpStatus.BAD_REQUEST, 'DATO_NO_VALIDO', 'La aplicación debe ser web o movil.')
        String ip = UsuarioActual.ip()
        bloqueo.exigirIp(ip, huellas.de(usuario))
        // Sin clave no se busca la cuenta (la respuesta no puede delatarla) ni se gasta un intento
        if (!clave) rechazar(null, false, usuario, app, ip)
        Map u = SesionServicio.cuentaDeIngreso(bd, socios, usuario?.trim() ?: '-', app == 'movil')
        // También con la cuenta bloqueada se compara su propio hash: tarda lo mismo que cualquier fallo y se descarta
        boolean coincide = encoder.matches(clave, u ? u.claveHash as String : hashFicticio)
        if (!u || !coincide) {
            boolean bloqueada = bloqueo.registrarFallo(u ? u.idUsuario as Long : BloqueoAcceso.NADIE)
            compararConElOtro(clave, u)
            rechazar(u, u && bloqueada, usuario, app, ip)
        }
        if (!bloqueo.aceptar(u.idUsuario as Long)) {
            compararConElOtro(clave, u)
            rechazar(u, false, usuario, app, ip)
        }
        boolean esSocio = u.rol == 'SOCIO'
        if (esSocio != (app == 'movil')) bd.auditar(u.usuario as String, 'LOGIN_APP_EQUIVOCADA', 'USUARIO', u.idUsuario, app, ip)
        if (app == 'movil' && !esSocio) throw ErrorNegocio.prohibido('La app móvil es solo para socios. Usa la Web Trx.')
        if (app == 'web' && esSocio) throw ErrorNegocio.prohibido('La Web Trx es para el personal de la cooperativa. Usa la app del socio.')
        if (!esSocio && idpUri?.trim()) exigirEmergencia(u, ip)
        String token = SesionServicio.emitir(jwt, u, minutos)
        // SAD §12: las claves se guardan con BCrypt; un hash heredado (p. ej. PBKDF2 de los datos de prueba) se
        // reemplaza por uno BCrypt en el primer ingreso correcto.
        if (encoder.upgradeEncoding(u.claveHash as String)) {
            // Solo si nadie la cambió mientras tanto: no se repone una clave vieja sobre una recién restablecida
            bd.ejecutar('UPDATE tb_usuario SET clave_hash = :h WHERE id_usuario = :id AND clave_hash = :anterior',
                    [h: encoder.encode(clave), id: u.idUsuario, anterior: u.claveHash])
        }
        SesionServicio.anotarIngreso(bd, u)
        bd.auditar(u.usuario as String, 'LOGIN', 'USUARIO', u.idUsuario, app, UsuarioActual.ip())
        LocalDateTime vence = SesionServicio.claveVence(u.claveCambiada, claveDias)
        [token: token, expiraEn: minutos * 60, ingresoAnterior: SesionServicio.ingresoAnterior(u.ultimoAcceso, maximoHoras),
         debeCambiarClave: vence != null && !vence.isAfter(LocalDateTime.now()),
         usuario: [usuario: esSocio ? Cedula.enmascarar(u.usuario as String) : u.usuario, nombre: u.nombreCompleto, rol: u.rol, agencia: u.agencia, idSocio: u.idSocio]]
    }

    private void compararConElOtro(String clave, Map u) {
        if (u && encoder.upgradeEncoding(u.claveHash as String)) encoder.matches(clave, hashFicticio) else heredado.matches(clave, HASH_HEREDADO)
    }

    /** Con el proveedor de identidad activo, la clave local queda para las cuentas de emergencia, y cada uso se registra. */
    private void exigirEmergencia(Map u, String ip) {
        if (u.emergencia in [true, 'S']) {
            log.warn('Ingreso local con la cuenta de emergencia {}', u.usuario)
            bd.auditar(u.usuario as String, 'LOGIN_EMERGENCIA', 'USUARIO', u.idUsuario, null, ip)
            return
        }
        bd.auditar(u.usuario as String, 'LOGIN_LOCAL_CERRADO', 'USUARIO', u.idUsuario, null, ip)
        throw new ErrorNegocio(HttpStatus.FORBIDDEN, 'INGRESO_LOCAL_CERRADO', 'El personal ingresa con el proveedor de identidad de la cooperativa.')
    }

    /** Datos de la sesión, con el ingreso anterior y el vencimiento de la clave que guarda la cuenta. */
    Map yo(Jwt j) {
        Object id = j.getClaim(SesionServicio.VERSION) == null ? null : j.getClaim('idUsuario')
        Map cuenta = id == null ? null : bd.uno('SELECT ingreso_anterior, clave_cambiada, alias FROM tb_usuario WHERE id_usuario = :id', [id: id])
        [usuario: j.subject, nombre: j.getClaim('nombre'), rol: j.getClaim('rol'), agencia: j.getClaim('agencia'), idSocio: j.getClaim('idSocio'),
         alias: cuenta?.alias, ingresoAnterior: cuenta?.ingresoAnterior, claveVence: SesionServicio.claveVence(cuenta?.claveCambiada, claveDias)]
    }

    /**
     * Cambio de la clave propia. La clave actual se comprueba con el mismo tope de intentos que el ingreso; responde 422 y no
     * 401, que las apps toman como sesión terminada. Cierra las demás sesiones y devuelve el token con el que sigue esta.
     * Los rechazos se confirman igual: el fallo contado y su registro no se revierten.
     */
    @Transactional(noRollbackFor = ErrorNegocio)
    Map cambiarClave(Jwt actual, String claveActual, String claveNueva) {
        String ip = UsuarioActual.ip()
        Map u = comprobarClave(actual, claveActual, 'CAMBIAR_CLAVE_FALLIDO', ip)
        Long id = u.idUsuario as Long
        long version = (actual.getClaim(SesionServicio.VERSION) as Number).longValue()
        String problema = RecuperacionClaveServicio.problemaDeClave(claveNueva, u.usuario as String)
        if (problema) throw ErrorNegocio.regla(problema)
        if (encoder.matches(claveNueva, u.claveHash as String)) throw ErrorNegocio.regla('La nueva clave debe ser distinta de la actual.')
        int cambiadas = bd.ejecutar('''UPDATE tb_usuario SET clave_hash = :h, clave_cambiada = LOCALTIMESTAMP, version_sesion = version_sesion + 1
                                        WHERE id_usuario = :id AND activo = 'S' AND clave_hash = :anterior AND version_sesion = :v''',
                [h: encoder.encode(claveNueva), id: id, anterior: u.claveHash, v: version])
        if (cambiadas != 1) throw ErrorNegocio.conflicto('Tu clave o tu sesión cambiaron mientras tanto. Ingresa de nuevo.')
        // Igual que al recuperarla: no quedan enlaces pendientes ni huellas enroladas con la clave anterior
        bd.ejecutar('UPDATE tb_recuperacion_clave SET usado = LOCALTIMESTAMP WHERE id_usuario = :id AND usado IS NULL', [id: id])
        bd.ejecutar('''UPDATE tb_credencial_webauthn SET activa = 'N'
                        WHERE id_socio = (SELECT id_socio FROM tb_usuario WHERE id_usuario = :id) AND activa = 'S' ''', [id: id])
        bd.auditar(u.usuario as String, 'CAMBIAR_CLAVE', 'USUARIO', id, null, ip)
        if (u.rol == 'SOCIO' && u.idSocio) {
            new AvisoServicio(bd).registrar(u.idSocio as Long, AvisoServicio.CLAVE, AvisoServicio.REALIZADO, "CLV-${UUID.randomUUID()}".toString())
        } else {
            avisos.avisarCambioDeClave(u.nombreCompleto as String, u.correo as String)
        }
        Map sesionNueva = u + [versionSesion: version + 1]
        [token: SesionServicio.emitir(jwt, sesionNueva, minutos), expiraEn: minutos * 60]
    }

    /**
     * Nombre con el que ingresa el socio en lugar de su cédula, que otras personas conocen. Pide la clave actual, y solo con
     * ella correcta se responde si el alias está libre.
     */
    @Transactional(noRollbackFor = ErrorNegocio)
    Map definirAlias(Jwt actual, String alias, String claveActual) {
        String nuevo = alias?.trim()
        if (!nuevo?.matches(ALIAS) || nuevo.matches('[0-9]+')) {
            throw ErrorNegocio.regla('El alias lleva de 4 a 40 caracteres: letras sin tilde, números, punto o guion, y no puede ser solo números.')
        }
        String ip = UsuarioActual.ip()
        Map u = comprobarClave(actual, claveActual, 'CAMBIAR_ALIAS_FALLIDO', ip)
        if (u.rol != 'SOCIO') throw ErrorNegocio.prohibido('El alias es solo para los socios.')
        Number ocupado = bd.valor('SELECT COUNT(*) FROM tb_usuario WHERE id_usuario <> :id AND (LOWER(usuario) = LOWER(:a) OR LOWER(alias) = LOWER(:a))',
                [id: u.idUsuario, a: nuevo]) as Number
        if (ocupado) throw aliasEnUso()
        try {
            bd.ejecutar('UPDATE tb_usuario SET alias = :a WHERE id_usuario = :id', [a: nuevo, id: u.idUsuario])
        } catch (DuplicateKeyException ignored) {   // otro socio lo tomó entre la consulta y el cambio
            throw aliasEnUso()
        }
        bd.auditar(u.usuario as String, 'CAMBIAR_ALIAS', 'USUARIO', u.idUsuario, null, ip)
        if (u.idSocio) new AvisoServicio(bd).registrar(u.idSocio as Long, AvisoServicio.CONTACTO, AvisoServicio.REALIZADO, "ALIAS-${UUID.randomUUID()}".toString())
        [alias: nuevo]
    }

    private static ErrorNegocio aliasEnUso() { new ErrorNegocio(HttpStatus.CONFLICT, 'ALIAS_EN_USO', 'Ese alias no está disponible. Elige otro.') }

    /** La cuenta de la sesión, si la clave actual es correcta. Los fallos cuentan para el mismo bloqueo que el ingreso. */
    private Map comprobarClave(Jwt actual, String claveActual, String accionFallo, String ip) {
        if (actual.getClaim(SesionServicio.VERSION) == null) {
            throw ErrorNegocio.conflicto('La clave de esta cuenta la administra el proveedor de identidad.')
        }
        bloqueo.exigirIp(ip, actual.subject)
        if (!claveActual) throw ErrorNegocio.regla('Escribe tu clave actual.')
        Map u = socios.usuario(actual.subject)
        if (!u) throw ErrorNegocio.noEncontrado('La cuenta')
        Long id = u.idUsuario as Long
        String rechazo = "La clave actual no es correcta. Tras ${BloqueoAcceso.MAX_INTENTOS} intentos fallidos, el acceso se bloquea ${bloqueo.minutos} minutos.".toString()
        if (!encoder.matches(claveActual, u.claveHash as String)) {
            boolean recienBloqueada = bloqueo.registrarFallo(id)
            bloqueo.falloDesde(ip)
            bd.auditar(u.usuario as String, accionFallo, 'USUARIO', id, null, ip)
            if (recienBloqueada) avisarBloqueo(u, ip)
            throw ErrorNegocio.regla(rechazo)
        }
        // Antes que cualquier otra regla: bloqueada la cuenta, nada dice si la clave era la correcta
        if (!bloqueo.aceptar(id)) throw ErrorNegocio.regla(rechazo)
        u
    }

    private void avisarBloqueo(Map u, String ip) {
        bd.auditar(u.usuario as String, 'LOGIN_BLOQUEADO', 'USUARIO', u.idUsuario, "${bloqueo.minutos} minutos".toString(), ip)
        String correo = u.correo ?: (u.idSocio ? socios.porId(u.idSocio as Long)?.correo : null)
        avisos.avisarBloqueo(u, correo, bloqueo.minutos, ip)
    }

    /** El mensaje es siempre el mismo: no dice si la cuenta existe ni si está bloqueada. Al titular se le avisa por correo. */
    private void rechazar(Map u, boolean recienBloqueada, String usuario, String app, String ip) {
        bloqueo.falloDesde(ip)
        metricas?.ingresoFallido(app)
        // Lo escrito solo se guarda si es una cuenta: puede ser una clave puesta en el campo equivocado
        bd.auditar(u ? u.usuario as String : huellas.de(usuario), 'LOGIN_FALLIDO', 'USUARIO', u?.idUsuario, app, ip)
        if (recienBloqueada) {
            segundoPlano.execute {
                try {
                    avisarBloqueo(u, ip)
                } catch (RuntimeException e) {
                    log.error('No se pudo avisar del bloqueo de una cuenta ({})', e.class.simpleName)
                }
            }
        }
        throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, 'CREDENCIALES',
                "Usuario o clave incorrectos. Tras ${BloqueoAcceso.MAX_INTENTOS} intentos fallidos, el acceso se bloquea ${bloqueo.minutos} minutos.".toString())
    }
}

/** Información no transaccional servida desde la nube privada. */
@Service
class InformacionServicio {

    final NubePrivadaCliente nube

    InformacionServicio(NubePrivadaCliente nube) { this.nube = nube }

    Map productos() { nube.informacion('productos') ?: [productos: []] }

    Map agencias() { nube.informacion('agencias') ?: [agencias: []] }

    Map avisos() { nube.informacion('avisos') ?: [avisos: []] }

    /** Simulador con el tarifario publicado (sin tocar la base transaccional). */
    Map simular(Long idProducto, BigDecimal monto, Integer plazo) {
        Map p = (productos().productos as List<Map>).find { (it.id as Long) == idProducto }
        if (!p) throw ErrorNegocio.noEncontrado('El producto')
        if (monto == null || monto < (p.montoMinimo as BigDecimal) || monto > (p.montoMaximo as BigDecimal)) {
            throw ErrorNegocio.regla(String.format('El monto debe estar entre $%,.2f y $%,.2f.', p.montoMinimo as BigDecimal, p.montoMaximo as BigDecimal))
        }
        if (!plazo || plazo < 1 || plazo > (p.plazoMaximoMeses as Integer)) throw ErrorNegocio.regla("El plazo máximo es ${p.plazoMaximoMeses} meses.")
        BigDecimal tasa = p.tasaReferencial as BigDecimal
        BigDecimal cuota = MotorScoring.cuotaFrancesa(monto, tasa, plazo)
        BigDecimal total = cuota * plazo
        BigDecimal i = tasa / 1200.0G
        BigDecimal saldo = monto
        def tabla = (1..plazo).collect { int n ->
            BigDecimal interes = (saldo * i).setScale(2, RoundingMode.HALF_UP)
            BigDecimal capital = n == plazo ? saldo : cuota - interes
            saldo -= capital
            [numero: n, capital: capital, interes: interes, cuota: capital + interes, saldo: saldo.max(0.0G)]
        }
        [producto: p.nombre, tasaNominal: tasa,
         tasaEfectiva: BigDecimal.valueOf((Math.pow(1 + tasa.doubleValue() / 1200, 12) - 1) * 100).setScale(2, RoundingMode.HALF_UP),
         monto: monto, plazoMeses: plazo, cuota: cuota, totalIntereses: (total - monto).setScale(2, RoundingMode.HALF_UP),
         totalPagar: total.setScale(2, RoundingMode.HALF_UP), tabla: tabla,
         nota: 'Valores referenciales con el tarifario publicado. La tasa final depende de la evaluación de riesgo.']
    }
}
