package ec.coop.pjl.credito

import ec.coop.pjl.credito.integracion.ContratosIntegracion
import ec.coop.pjl.credito.simulador.SimuladorController
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

/**
 * El buró y la central de riesgos se consultan en paralelo (CU-2.2) y en el simulador leen el mismo registro. La primera
 * lectura simultánea debe traerlo completo: un mapa a medio cargar terminaba en 502 (respuesta fuera de contrato).
 */
class SimuladorConcurrenciaTest {

    @TempDir
    Path expediente

    @Test
    void 'el buro y la central consultados a la vez cumplen su contrato'() {
        def cedulas = new groovy.json.JsonSlurperClassic()
                .parseText(getClass().getResource('/simulador/externos.json').getText('UTF-8')).keySet() as List<String>
        def hilos = Executors.newFixedThreadPool(2)
        def errores = []
        try {
            100.times {
                def simulador = new SimuladorController(expediente.toString())   // datos recién leídos: solo la primera lectura es sensible
                cedulas.each { String cedula ->
                    def salida = new CyclicBarrier(2)
                    def buro = hilos.submit({ salida.await(); new LinkedHashMap(simulador.buro(cedula).body) } as Callable<Map>)
                    def central = hilos.submit({ salida.await(); simulador.central(cedula) } as Callable<Map>)
                    errores.addAll(ContratosIntegracion.validar('buro', buro.get()))
                    errores.addAll(ContratosIntegracion.validar('central-riesgos', central.get()))
                }
            }
        } finally {
            hilos.shutdownNow()
        }
        assert errores.isEmpty(): "${errores.size()} errores de contrato: ${errores.toUnique()}"
    }
}
