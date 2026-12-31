package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.Entorno
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import ec.coop.pjl.credito.control.SegundoFactorServicio
import groovy.json.JsonOutput
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment

import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

/** Confirmación biométrica de un pago o de la aceptación de una oferta: un reto por operación, de un solo uso. */
class SegundoFactorTest {

    static final String ORIGEN = 'http://localhost:8082'
    static final KeyPair TELEFONO = par()

    final Map env = BiometriaWebAuthnTest.entornoPrueba()
    final BiometriaWebAuthnServicio biometria = env.svc as BiometriaWebAuthnServicio
    final SegundoFactorServicio servicio = nuevo('')
    int contador = 0

    static KeyPair par() {
        def g = KeyPairGenerator.getInstance('EC')
        g.initialize(new ECGenParameterSpec('secp256r1'))
        g.generateKeyPair()
    }

    private SegundoFactorServicio nuevo(String obligatorio, String entorno = 'desarrollo') {
        new SegundoFactorServicio(env.bd, biometria, new Entorno(new MockEnvironment().withProperty('pjl.entorno', entorno)), obligatorio)
    }

    @BeforeEach
    void enrolar() {
        env.creds << [idCredencial: 1L, idSocio: 1L, credentialId: 'tel-1', clavePublicaCose: b64(TELEFONO.public.encoded), algoritmo: 'ES256',
                      signCount: 0L, metodoBiometrico: 'WEBAUTHN_PLATAFORMA', activa: 'S']
    }

    private static String b64(byte[] b) { Base64.urlEncoder.withoutPadding().encodeToString(b) }

    private Map asercion(String reto, KeyPair clave = TELEFONO) {
        byte[] cliente = JsonOutput.toJson([type: 'webauthn.get', challenge: reto, origin: ORIGEN]).getBytes(StandardCharsets.UTF_8)
        byte[] datos = BiometriaWebAuthnTest.authDataCon('localhost', 0x05, ++contador)
        [credentialId: 'tel-1', clientDataJSON: b64(cliente), authenticatorData: b64(datos),
         signature: b64(BiometriaWebAuthnTest.firmarAsercion(clave, datos, cliente))]
    }

    private Map confirmar(String operacion, Object referencia, Object monto) {
        Map r = servicio.opciones(1L, [operacion: operacion, referencia: referencia, monto: monto])
        assertEquals(r.idReto, r.opciones.challenge)
        assertEquals(['tel-1'], r.opciones.allowCredentials*.id)
        [idReto: r.idReto, asercion: asercion(r.idReto as String)]
    }

    private void exige(Long socio, String operacion, Long referencia, BigDecimal monto, Map factor, SegundoFactorServicio s = servicio) {
        def e = assertThrows(ErrorNegocio) { s.exigir(socio, operacion, referencia, monto, factor) }
        assertEquals([403, 'SEGUNDO_FACTOR_REQUERIDO'], [e.estado.value(), e.codigo])
    }

    @Test
    void unaConfirmacionValeUnaVezParaSuOperacion() {
        Map f = confirmar('PAGO', 5, 112)
        servicio.exigir(1L, 'PAGO', 5L, 112.00G, f)
        assertTrue(env.auditoria.any { it.evento == 'SEGUNDO_FACTOR' && it.detalle == 'PAGO|5|112.00' })
        exige(1L, 'PAGO', 5L, 112.00G, f)
        servicio.exigir(1L, 'ACEPTACION', 9L, 5000.50G, confirmar('ACEPTACION', '9', '5000.50'))
    }

    @Test
    void noSirveParaOtroMontoOtroCreditoOtraOperacionNiOtroSocio() {
        exige(1L, 'PAGO', 5L, 113.00G, confirmar('PAGO', 5, 112))
        exige(1L, 'PAGO', 6L, 112.00G, confirmar('PAGO', 5, 112))
        exige(1L, 'ACEPTACION', 5L, 112.00G, confirmar('PAGO', 5, 112))
        exige(2L, 'PAGO', 5L, 112.00G, confirmar('PAGO', 5, 112))
        Map f = confirmar('PAGO', 5, 112)
        exige(1L, 'PAGO', 5L, 112.00G, f + [idReto: 'otro'])
    }

    @Test
    void unaConfirmacionFallidaGastaElReto() {
        Map buena = confirmar('PAGO', 5, 112)
        exige(1L, 'PAGO', 5L, 112.00G, [idReto: buena.idReto, asercion: [:]])
        exige(1L, 'PAGO', 5L, 112.00G, buena)
    }

    @Test
    void siCambiaLaOfertaHayQueConfirmarDeNuevo() {
        Map f = confirmar('ACEPTACION', 9, 5000)
        env.estadoUsuario.versionOferta = 2
        exige(1L, 'ACEPTACION', 9L, 5000.00G, f)
        servicio.exigir(1L, 'ACEPTACION', 9L, 5000.00G, confirmar('ACEPTACION', 9, 5000))
    }

    @Test
    void conCredencialSiempreSeExigeYSinEllaDependeDelEntorno() {
        exige(1L, 'PAGO', 5L, 112.00G, null)
        env.creds.clear()
        servicio.exigir(1L, 'PAGO', 5L, 112.00G, null)   // no lanza
        exige(1L, 'PAGO', 5L, 112.00G, null, nuevo('', 'produccion'))
        exige(1L, 'PAGO', 5L, 112.00G, null, nuevo('true'))
        nuevo('false', 'produccion').exigir(1L, 'PAGO', 5L, 112.00G, null)   // no lanza
        assertThrows(IllegalStateException) { nuevo('quizas') }
        def e = assertThrows(ErrorNegocio) { servicio.opciones(1L, [operacion: 'PAGO', referencia: 5, monto: 112]) }
        assertEquals([403, 'SEGUNDO_FACTOR_REQUERIDO'], [e.estado.value(), e.codigo])
    }

    @Test
    void unaAsercionMalFormadaSeRechazaSinError() {
        Map buena = confirmar('PAGO', 5, 112)
        [[:], [idReto: buena.idReto], [idReto: buena.idReto, asercion: 'x'], [idReto: buena.idReto, asercion: [:]],
         [idReto: buena.idReto, asercion: buena.asercion + [clientDataJSON: '%%%']],
         [idReto: buena.idReto, asercion: buena.asercion + [clientDataJSON: [1]]]].each { Map f -> exige(1L, 'PAGO', 5L, 112.00G, f) }
        ['%%%', b64('basura'.bytes)].each { String firma ->
            Map f = confirmar('PAGO', 5, 112)
            exige(1L, 'PAGO', 5L, 112.00G, [idReto: f.idReto, asercion: f.asercion + [signature: firma]])
        }
        Map ajena = servicio.opciones(1L, [operacion: 'PAGO', referencia: 5, monto: 112])
        exige(1L, 'PAGO', 5L, 112.00G, [idReto: ajena.idReto, asercion: asercion(ajena.idReto as String, par())])
    }

    @Test
    void losDatosDeLaOperacionSeValidan() {
        [[operacion: 'OTRA', referencia: 5, monto: 1], [operacion: 'PAGO', monto: 1], [operacion: 'PAGO', referencia: 5],
         [operacion: 'PAGO', referencia: 5, monto: 0], [operacion: 'PAGO', referencia: 5, monto: '1.005'], null].each { Map d ->
            assertEquals(422, assertThrows(ErrorNegocio) { servicio.opciones(1L, d) }.estado.value(), "${d}")
        }
    }

    @Test
    void losRetosDeIngresoYDeTransaccionNoSeIntercambian() {
        Map tx = servicio.opciones(1L, [operacion: 'PAGO', referencia: 5, monto: 112])
        assertEquals(401, assertThrows(ErrorNegocio) {
            biometria.validarVerificacion(asercion(tx.idReto as String) + [proposito: 'LOGIN'])
        }.estado.value())
        assertEquals(422, assertThrows(ErrorNegocio) {
            biometria.validarVerificacion(asercion(tx.idReto as String) + [proposito: 'TRANSACCION'], 1L)
        }.estado.value())
        String ingreso = biometria.opcionesVerificacion('1145525752', 'LOGIN', null).challenge
        exige(1L, 'PAGO', 5L, 112.00G, [idReto: ingreso, asercion: asercion(ingreso)])
    }

    @Test
    void elIngresoBiometricoTieneTopePorIp() {
        30.times {
            assertEquals(401, assertThrows(ErrorNegocio) { biometria.validarVerificacion([credentialId: "x${it}", clientDataJSON: 'e30',
                    authenticatorData: 'e30', signature: 'e30']) }.estado.value())
        }
        3.times {
            assertEquals(429, assertThrows(ErrorNegocio) { biometria.validarVerificacion(asercion('x')) }.estado.value())
            assertEquals(429, assertThrows(ErrorNegocio) { biometria.opcionesVerificacion('1145525752', 'LOGIN', null) }.estado.value())
        }
        assertEquals(1, env.auditoria.count { it.evento == 'LOGIN_LIMITE_IP' })
        assertNotNull(servicio.opciones(1L, [operacion: 'PAGO', referencia: 5, monto: 112]), 'una sesión abierta no depende de ese tope')
    }
}
