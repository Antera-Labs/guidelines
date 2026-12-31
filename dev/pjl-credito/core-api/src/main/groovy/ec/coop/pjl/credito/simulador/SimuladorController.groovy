package ec.coop.pjl.credito.simulador

import ec.coop.pjl.credito.comun.Montos
import groovy.json.JsonSlurperClassic
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.core.io.ClassPathResource
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * SIMULADORES DE DESARROLLO (perfil "simulador").
 * Imitan los contratos de: core bancario, servicios externos y nube privada.
 * Sus datos salen del mismo generador que la base Oracle de prueba.
 * En producción el perfil no se activa y los clientes apuntan a los sistemas reales.
 */
@Slf4j
@Profile('simulador')
@RestController
@RequestMapping('/sim')
class SimuladorController {

    private final Map<String, Map> core
    private final Map<String, Map> externos
    private final Map<String, BigDecimal> saldos = new ConcurrentHashMap<>()
    private final Map<String, Map> coincidenciasUat = new ConcurrentHashMap<>()
    private final Set<String> sinHistorialUat = ConcurrentHashMap.newKeySet()
    /** Idempotency-Key → respuesta: una operación repetida devuelve la misma respuesta sin volver a mover saldo. */
    private final Map<String, Object> operaciones = new ConcurrentHashMap<>()
    /** Falla pedida para las próximas operaciones de dinero (solo UAT); vacío = responde con normalidad. */
    private Map falla = [:]
    private final Path expediente

    SimuladorController(@Value('${pjl.integraciones.expediente-dir}') String dir) {
        core = leer('simulador/core-bancario.json') as Map<String, Map>
        externos = leer('simulador/externos.json') as Map<String, Map>
        core.values().each { s -> s.cuentas.each { c -> saldos[c.numero as String] = new BigDecimal(c.saldo.toString()) } }
        expediente = Path.of(dir)
        Files.createDirectories(expediente)
        log.info('Simuladores activos: {} socios en el core, expediente en {}', core.size(), expediente)
    }

    // JsonSlurperClassic: los mapas perezosos de JsonSlurper no admiten lecturas simultáneas (buró y central van en paralelo)
    private static Object leer(String ruta) {
        new ClassPathResource(ruta).inputStream.withCloseable { new JsonSlurperClassic().parse(new InputStreamReader(it, 'UTF-8')) }
    }

    // ------------------------------------------------------------ core bancario
    @GetMapping('/core/socios/{cedula}')
    ResponseEntity<Map> socio(@PathVariable String cedula) {
        Map s = core[cedula]
        if (!s) return ResponseEntity.notFound().build()
        def copia = new LinkedHashMap(s)
        copia.cuentas = s.cuentas.collect { c -> c + [saldo: saldos[c.numero as String]] }
        ResponseEntity.ok(copia)
    }

    @PostMapping('/core/cuentas/{numero}/acreditaciones')
    ResponseEntity<Object> acreditar(@PathVariable String numero, @RequestBody Map cuerpo,
                                     @RequestHeader(value = 'Idempotency-Key', required = false) String clave) {
        conFalla {
            repetida(clave) ?: registrar(clave, {
                def monto = Montos.leer(cuerpo.monto, 'monto')
                def nuevo = saldos.merge(numero, monto) { a, b -> a + b }
                ResponseEntity.ok([cuenta: numero, saldo: nuevo, monto: monto, referencia: cuerpo.referencia,
                                   comprobante: comprobante(numero, cuerpo)] as Object)
            })
        }
    }

    @PostMapping('/core/cuentas/{numero}/debitos')
    ResponseEntity<Object> debitar(@PathVariable String numero, @RequestBody Map cuerpo,
                                   @RequestHeader(value = 'Idempotency-Key', required = false) String clave) {
        conFalla { repetida(clave) ?: registrar(clave, { debitarUnaVez(numero, cuerpo) }) }
    }

    /**
     * Solo UAT: las próximas «veces» acreditaciones o débitos fallan. LENTA opera y responde tras «ms»; las demás no mueven
     * dinero: VACIA (204), REDIRIGIDA (302), HTML, OTRA_CUENTA y RECHAZO (422). Cualquier otro modo la quita.
     */
    @PutMapping('/core/fallas')
    synchronized Map marcarFalla(@RequestBody Map f) {
        falla = f.modo in ['LENTA', 'VACIA', 'REDIRIGIDA', 'HTML', 'OTRA_CUENTA', 'RECHAZO'] ?
                [modo: f.modo, veces: (f.veces ?: 1) as int, ms: Math.max(0L, Math.min((f.ms ?: 7000) as long, 30000L))] : [:]
        log.warn('Simulador UAT: falla del core fijada en {}', falla)
        falla
    }

    private synchronized Map tomarFalla() {
        if (!falla) return [:]
        Map actual = falla
        falla = (actual.veces as int) > 1 ? actual + [veces: (actual.veces as int) - 1] : [:]
        actual
    }

    private ResponseEntity<Object> conFalla(Closure<ResponseEntity<Object>> operar) {
        Map f = tomarFalla()
        switch (f.modo) {
            case 'LENTA':
                ResponseEntity<Object> r = operar.call()
                Thread.sleep(f.ms as long)
                return r
            case 'VACIA': return ResponseEntity.noContent().build()
            case 'REDIRIGIDA': return ResponseEntity.status(HttpStatus.FOUND).header('Location', '/ingreso').build()
            case 'HTML': return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body('<html><body>Mantenimiento</body></html>' as Object)
            case 'OTRA_CUENTA': return ResponseEntity.ok([cuenta: '999999999', comprobante: 'CB-OTRA'] as Object)
            case 'RECHAZO':
                return ResponseEntity.unprocessableEntity().body(ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                        'La cuenta no admite movimientos.') as Object)
            default: return operar.call()
        }
    }

    private ResponseEntity<Object> repetida(String clave) {
        Object previa = clave ? operaciones[clave] : null
        previa ? ResponseEntity.ok().header('Idempotent-Replayed', 'true').body(previa) : null
    }

    private synchronized ResponseEntity<Object> registrar(String clave, Closure<ResponseEntity<Object>> operar) {
        ResponseEntity<Object> previa = repetida(clave)
        if (previa) return previa
        ResponseEntity<Object> r = operar.call()
        if (clave && r.statusCode.is2xxSuccessful()) operaciones[clave] = r.body
        r
    }

    private ResponseEntity<Object> debitarUnaVez(String numero, Map cuerpo) {
        def monto = Montos.leer(cuerpo.monto, 'monto')
        def actual = saldos[numero]
        if (actual == null) return ResponseEntity.notFound().build()
        if (actual < monto) {
            def p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, 'Saldo insuficiente en la cuenta de ahorros.')
            return ResponseEntity.unprocessableEntity().body(p)
        }
        saldos[numero] = actual - monto
        ResponseEntity.ok([cuenta: numero, saldo: saldos[numero], monto: monto, referencia: cuerpo.referencia, comprobante: comprobante(numero, cuerpo)])
    }

    private static String comprobante(String numero, Map cuerpo) {
        'CB-' + MessageDigest.getInstance('SHA-256').digest("${numero}|${cuerpo}|${System.nanoTime()}".bytes).encodeHex().toString().take(10).toUpperCase()
    }

    // ------------------------------------------------------------ servicios externos
    @GetMapping('/externos/{cedula}/registro-civil')
    Map registroCivil(@PathVariable String cedula) {
        Map base = (externo(cedula).registroCivil ?: [:]) as Map
        base.codigoDactilar ? base : base + [codigoDactilar: ec.coop.pjl.credito.control.BiometriaWebAuthnServicio.codigoDactilarSimulado(cedula)]
    }

    @GetMapping('/externos/{cedula}/listas')
    Map listas(@PathVariable String cedula) { coincidenciasUat[cedula] ?: externo(cedula).listas as Map }

    /**
     * Solo UAT: marca (o limpia) una coincidencia en listas PLA/FT para probar el bloqueo y la derivación a
     * Cumplimiento (KYC → 422). Los datos del simulador no traen coincidencias reales.
     */
    @PutMapping('/externos/{cedula}/listas')
    Map marcarListas(@PathVariable String cedula, @RequestBody Map listas) {
        Map l = [uafe: listas.uafe ?: 'SATISFACTORIO', ofac: listas.ofac ?: 'SATISFACTORIO', onu: listas.onu ?: 'SATISFACTORIO']
        if (l.values().every { it == 'SATISFACTORIO' }) coincidenciasUat.remove(cedula) else coincidenciasUat[cedula] = l
        log.warn('Simulador UAT: listas PLA/FT de {} fijadas en {}', cedula.take(4) + '******', l)
        l
    }

    @GetMapping('/externos/{cedula}/buro')
    ResponseEntity<Map> buro(@PathVariable String cedula) {
        sinHistorialUat.contains(cedula) ? ResponseEntity.notFound().build() : ResponseEntity.ok(externo(cedula).buro as Map)
    }

    /** Solo UAT: simula un socio que el buró no conoce (404), para probar el caso sin historial (ADR 0008). */
    @PutMapping('/externos/{cedula}/buro/historial')
    Map marcarHistorial(@PathVariable String cedula, @RequestBody Map cuerpo) {
        cuerpo.existe == false ? sinHistorialUat.add(cedula) : sinHistorialUat.remove(cedula)
        [existe: !sinHistorialUat.contains(cedula)]
    }

    @GetMapping('/externos/{cedula}/central-riesgos')
    Map central(@PathVariable String cedula) {
        Map b = externo(cedula).buro as Map
        [operacionesActivas: b.operacionesActivas, deudaTotal: b.deudaTotal, deudaVencida: b.deudaVencida,
         cuotaMensual: b.cuotaMensual, peorCalificacion: b.peorCalificacion, maxDiasMora24m: b.maxDiasMora24m,
         demandaJudicial: b.demandaJudicial]
    }

    /** Cédulas desconocidas: respuesta determinista derivada de un hash. */
    private Map externo(String cedula) {
        externos[cedula] ?: {
            int h = Math.abs(cedula.hashCode())
            [registroCivil: [cedula: cedula, nombre: null, fechaNacimiento: null, estadoCedula: 'VIGENTE', condicion: 'CIUDADANO'],
             listas       : [uafe: 'SATISFACTORIO', ofac: 'SATISFACTORIO', onu: 'SATISFACTORIO'],
             buro         : [score: 620 + h % 200, operacionesActivas: h % 3, deudaTotal: 0, deudaVencida: 0,
                             cuotaMensual: 0, peorCalificacion: 'A1', maxDiasMora24m: 0, demandaJudicial: false]]
        }()
    }

    // ------------------------------------------------------------ ESB / Message Queue (solo UAT)
    /** Eventos recibidos por id CloudEvents: un reenvío con el mismo id no se duplica (consumidor idempotente). */
    private final Map<String, Map> eventosEsb = new ConcurrentHashMap<>()

    @PostMapping(value = '/esb/eventos', consumes = ['application/cloudevents+json', 'application/json'])
    ResponseEntity<Map> recibirEvento(@RequestBody Map evento,
                                      @RequestHeader(value = 'Idempotency-Key', required = false) String clave) {
        String id = evento.id as String
        if (!id || evento.specversion != '1.0' || !evento.type) {
            return ResponseEntity.badRequest().body([error: 'No es un CloudEvent 1.0'])
        }
        if (clave && clave != id) return ResponseEntity.badRequest().body([error: 'Idempotency-Key distinta del id del evento'])
        boolean nuevo = eventosEsb.putIfAbsent(id, evento + [recibido: java.time.Instant.now().toString(), entregas: 1]) == null
        if (!nuevo) eventosEsb[id].entregas = (eventosEsb[id].entregas as int) + 1
        ResponseEntity.status(nuevo ? HttpStatus.ACCEPTED : HttpStatus.OK).body([id: id, duplicado: !nuevo])
    }

    @GetMapping('/esb/eventos')
    List<Map> eventosRecibidos(@RequestParam(required = false) String subject) {
        eventosEsb.values().findAll { !subject || it.subject == subject }.sort { it.time as String }
    }

    // ------------------------------------------------------------ nube privada
    @GetMapping('/nube/informacion/{recurso}')
    ResponseEntity<Object> informacion(@PathVariable String recurso) {
        if (!(recurso ==~ /[a-z-]+/)) return ResponseEntity.badRequest().build()
        def r = new ClassPathResource("simulador/nube/${recurso}.json")
        r.exists() ? ResponseEntity.ok(leer("simulador/nube/${recurso}.json")) : ResponseEntity.notFound().build()
    }

    @PutMapping('/nube/expediente/{cedula}/{sol}/{nombre}')
    Map guardar(@PathVariable String cedula, @PathVariable Long sol, @PathVariable String nombre, @RequestBody byte[] contenido) {
        if (!(cedula ==~ /\d{10,13}/) || !(nombre ==~ /[\w.\-]{1,120}/)) throw new IllegalArgumentException('Ruta de expediente inválida.')
        Path destino = expediente.resolve(cedula).resolve(sol.toString())
        Files.createDirectories(destino)
        Files.write(destino.resolve(nombre), contenido)
        [uri: "nube-privada://expediente/${cedula}/${sol}/${nombre}".toString(), bytes: contenido.length]
    }

    @GetMapping('/nube/expediente/{cedula}/{sol}/{nombre}')
    ResponseEntity<byte[]> leerDocumento(@PathVariable String cedula, @PathVariable Long sol, @PathVariable String nombre) {
        if (!(cedula ==~ /\d{10,13}/) || !(nombre ==~ /[\w\-][\w.\-]{0,119}/)) return ResponseEntity.badRequest().build()
        Path archivo = expediente.resolve(cedula).resolve(sol.toString()).resolve(nombre)
        String ext = nombre.substring(nombre.lastIndexOf('.') + 1).toLowerCase()
        MediaType tipo = [pdf: MediaType.APPLICATION_PDF, jpg: MediaType.IMAGE_JPEG, png: MediaType.IMAGE_PNG,
                          webp: MediaType.parseMediaType('image/webp')][ext] ?: MediaType.APPLICATION_OCTET_STREAM
        if (Files.isRegularFile(archivo)) return ResponseEntity.ok().contentType(tipo).body(Files.readAllBytes(archivo))
        // Los documentos de los datos de prueba se registraron sin archivo: se entrega un PDF de muestra.
        if (ext == 'pdf') return ResponseEntity.ok().contentType(tipo).body(pdfMuestra(cedula, sol, nombre))
        ResponseEntity.notFound().build()
    }

    @DeleteMapping('/nube/expediente/{cedula}/{sol}/{nombre}')
    ResponseEntity<Void> borrarDocumento(@PathVariable String cedula, @PathVariable Long sol, @PathVariable String nombre) {
        if (!(cedula ==~ /\d{10,13}/) || !(nombre ==~ /[\w\-][\w.\-]{0,119}/)) return ResponseEntity.badRequest().build()
        Files.deleteIfExists(expediente.resolve(cedula).resolve(sol.toString()).resolve(nombre)) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build()
    }

    /** PDF de una página (Helvetica, WinAnsi) que reemplaza a los archivos que los datos sintéticos no tienen. */
    private static byte[] pdfMuestra(String cedula, Long sol, String nombre) {
        def esc = { String t -> t.replace('\\', '\\\\').replace('(', '\\(').replace(')', '\\)') }
        List<String> lineas = [
            'Documento de muestra',
            "Archivo: ${nombre}".toString(),
            "Solicitud: ${sol}".toString(),
            "Socio: c\u00e9dula terminada en ${cedula.takeRight(4)}".toString(),
            'Expediente digital de la nube privada (simulador de desarrollo).',
            'Los datos de prueba son sint\u00e9ticos y no incluyen el archivo original.',
        ]
        def texto = new StringBuilder("BT /F1 22 Tf 72 740 Td (${esc(lineas[0])}) Tj /F1 12 Tf")
        lineas.drop(1).eachWithIndex { l, i -> texto.append(" 0 ${i == 0 ? -40 : -20} Td (${esc(l)}) Tj") }
        texto.append(' ET')
        byte[] flujo = texto.toString().getBytes('windows-1252')
        List<String> objetos = [
            '<< /Type /Catalog /Pages 2 0 R >>',
            '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
            '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
            '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
        ]
        def salida = new ByteArrayOutputStream()
        def escribir = { Object t -> salida.write(t.toString().getBytes('windows-1252')) }
        List<Integer> posiciones = []
        escribir('%PDF-1.4\n')
        objetos.eachWithIndex { o, i -> posiciones << salida.size(); escribir("${i + 1} 0 obj\n${o}\nendobj\n") }
        posiciones << salida.size()
        escribir("5 0 obj\n<< /Length ${flujo.length} >>\nstream\n"); salida.write(flujo); escribir('\nendstream\nendobj\n')
        int xref = salida.size()
        escribir('xref\n0 6\n0000000000 65535 f \n')
        posiciones.each { escribir(String.format('%010d 00000 n \n', it)) }
        escribir("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n")
        salida.toByteArray()
    }
}
