package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.integracion.ClamAv
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** Protocolo INSTREAM de ClamAV contra un servidor falso. */
class AntivirusTest {

    /** Archivo de prueba estándar de los antivirus, armado aquí para que no quede escrito en el repositorio. */
    static byte[] eicar() {
        ('*H+H$!ELIF-TSET-' + 'SURIVITNA-' + 'DRADNATS-RACIE$' + '}7)CC7)^P(45XZP\\4[PA@%P!O5X').reverse().bytes
    }

    ServerSocket servidor
    final ByteArrayOutputStream recibido = new ByteArrayOutputStream()

    /** Lee zINSTREAM y sus bloques como clamd, y contesta lo que diga la prueba. */
    private ClamAv conServidor(Closure<String> respuesta) {
        servidor = new ServerSocket(0, 5, InetAddress.getByName('127.0.0.1'))
        Thread.startDaemon {
            while (!servidor.closed) {
                try {
                    servidor.accept().withCloseable { Socket s ->
                        def e = new DataInputStream(s.inputStream)
                        assert new String(e.readNBytes(10), 'US-ASCII') == 'zINSTREAM\0'
                        recibido.reset()
                        for (int n = e.readInt(); n > 0; n = e.readInt()) recibido.write(e.readNBytes(n))
                        String r = respuesta(recibido.toByteArray())
                        if (r != null) s.outputStream.write((r + '\0').bytes)
                    }
                } catch (IOException ignored) { }
            }
        }
        new ClamAv('127.0.0.1', servidor.localPort, 2000)
    }

    @AfterEach
    void cerrar() { servidor?.close() }

    @Test
    void entregaElArchivoCompletoYReconoceLaAmenaza() {
        def antivirus = conServidor { byte[] b -> new String(b, 'ISO-8859-1').contains('EICAR') ? 'stream: Eicar-Test-Signature FOUND' : 'stream: OK' }
        byte[] grande = new byte[200_000]
        new Random(1).nextBytes(grande)
        assertNull(antivirus.amenaza(grande))
        assertTrue(Arrays.equals(grande, recibido.toByteArray()))
        assertEquals(68, eicar().length)
        assertEquals('Eicar-Test-Signature', antivirus.amenaza(eicar()))
    }

    @Test
    void siNoSePuedeRevisarNoSeDaPorLimpio() {
        [{ 'INSTREAM size limit exceeded. ERROR' }, { '' }, { null }].each { Closure<String> r ->
            def e = assertThrows(ErrorNegocio) { conServidor(r).amenaza('x'.bytes) }
            assertEquals([503, 'ANTIVIRUS_NO_DISPONIBLE'], [e.estado.value(), e.codigo])
            servidor.close()
        }
        int cerrado = new ServerSocket(0).withCloseable { it.localPort }
        assertEquals(503, assertThrows(ErrorNegocio) { new ClamAv('127.0.0.1', cerrado, 500).amenaza('x'.bytes) }.estado.value())
    }

    @Test
    void soloSeAdmiteEnLaPropiaMaquina() {
        assertThrows(IllegalStateException) { new ClamAv('10.0.0.5', 3310, 500) }
        assertNotNull(new ClamAv('localhost', 3310, 500))
    }

    @Test
    void sinConfigurarQuedaApagado() {
        assertNull(new ClamAv('', 3310, 500).amenaza(eicar()))
    }
}
