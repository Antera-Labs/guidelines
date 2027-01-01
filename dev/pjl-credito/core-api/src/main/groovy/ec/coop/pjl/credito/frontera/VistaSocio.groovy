package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.entidad.DetalleListas
import groovy.transform.CompileStatic

/**
 * Lo que la app entrega al socio de sus propias filas: listas blancas de campos. Un campo nuevo en una vista o en una tabla no
 * llega a la app mientras no se añada aquí. Quedan fuera el puntaje y las probabilidades, la categoría de riesgo, los nombres y
 * notas del personal, la IP, las huellas y el detalle de las listas de control.
 */
@CompileStatic
final class VistaSocio {

    private static final List<String> SOLICITUD = [
        'idSolicitud', 'numero', 'idProducto', 'producto', 'montoSolicitado', 'plazoMeses', 'destino', 'canal', 'agencia',
        'idEtapa', 'etapa', 'idSubetapa', 'subetapa', 'estado', 'dictamen', 'tipoOperacion', 'fechaSolicitud', 'fechaEtapa', 'fechaCierre',
        'montoAprobado', 'cuotaMensual', 'tasaNominal', 'impugnable'].asImmutable()
    private static final List<String> CONDICION = [
        'montoAprobado', 'plazoMeses', 'tasaNominal', 'tasaEfectiva', 'cuotaMensual', 'tipoGarantia', 'detalleGarantia', 'seguroDesgravamen',
        'aceptadaSocio', 'fechaAceptacion', 'contratoFirmado', 'pagareFirmado', 'montoEsperado', 'version'].asImmutable()
    private static final List<String> DOCUMENTO = ['idDocumento', 'tipo', 'nombreArchivo', 'tipoMime', 'tamanoBytes', 'estado', 'fechaCarga'].asImmutable()
    private static final List<String> EVENTO = ['idHistorial', 'idEtapa', 'etapa', 'idSubetapa', 'subetapa', 'evento', 'detalle', 'fecha'].asImmutable()
    private static final List<String> CREDITO = [
        'idCredito', 'numeroOperacion', 'idSolicitud', 'producto', 'agencia', 'monto', 'plazoMeses', 'tasaNominal', 'cuotaMensual', 'saldoCapital',
        'diasMora', 'estado', 'cuotasPagadas', 'cuotasVencidas', 'proximoVencimiento', 'proximaCuota', 'montoVencido', 'fechaDesembolso',
        'fechaVencimiento'].asImmutable()
    private static final List<String> PAGO = [
        'idPago', 'fechaPago', 'monto', 'canal', 'referencia', 'comprobante', 'aplicadoCapital', 'aplicadoInteres', 'aplicadoMora'].asImmutable()
    private static final List<String> CUENTA = ['numero', 'tipo', 'nombre', 'saldo', 'estado'].asImmutable()
    private static final List<String> AUTORIZACION = [
        'idConsentimiento', 'versionTexto', 'fechaOtorgamiento', 'vigenteHasta', 'canal', 'verificadoBiometria', 'metodoVerificacion'].asImmutable()

    private VistaSocio() {}

    private static Map elegir(Map fila, List<String> campos) { fila == null ? null : fila.subMap(campos) }

    private static List<Map> cada(Object filas, List<String> campos) {
        ((filas ?: []) as List<Map>).collect { Map f -> elegir(f, campos) }
    }

    static Map solicitud(Map s) { elegir(s, SOLICITUD) }

    static List<Map> solicitudes(List<Map> filas) { cada(filas, SOLICITUD) }

    static Map condicion(Map c) { elegir(c, CONDICION) }

    static List<Map> documentos(List<Map> filas) { cada(filas, DOCUMENTO) }

    static List<Map> lineaTiempo(List<Map> filas) { cada(filas, EVENTO).collect { Map e -> DetalleListas.sinListas(e) } }

    /** Una coincidencia en listas de control se muestra como un caso en revisión. */
    static Map identidad(Map kyc) {
        if (kyc == null) return null
        elegir(kyc, ['datosValidados', 'codigoDactilarValidado']) + [resultado: kyc.resultado == 'RECHAZADO' ? 'EN_REVISION' : kyc.resultado]
    }

    /** De la evaluación solo se conoce el dictamen. */
    static Map envio(Map r) { [resultado: elegir(r.resultado as Map, ['dictamen']), solicitud: solicitud(r.solicitud as Map)] }

    static Map credito(Map c) { elegir(c, CREDITO) }

    static List<Map> creditos(List<Map> filas) { cada(filas, CREDITO) }

    static Map detalleCredito(Map d) {
        credito(d) + [tabla: d.tabla, pagos: cada(d.pagos, PAGO), totalAdeudado: d.totalAdeudado]
    }

    static Map pago(Map p) { elegir(p, ['idPago', 'referencia', 'monto']) + [credito: credito(p.credito as Map)] }

    static List<Map> cuentas(Object cuentas) { cada(cuentas, CUENTA) }

    static Map autorizacion(Map c) { elegir(c, AUTORIZACION) }
}
