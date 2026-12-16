package ec.coop.pjl.credito

import ec.coop.pjl.credito.control.MotorNanocredito
import ec.coop.pjl.credito.control.MotorScoring
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

/**
 * Evalúa con los motores reales los vectores de tests/excel/contraste_excel.py, para compararlos con lo que calculan los
 * libros de la cooperativa:  ./gradlew contrasteExcel -Pvectores=<vectores.json> -Psalida=<motor.json>
 */
class ContrasteExcel {

    static void main(String[] args) {
        def motor = new MotorScoring(new MotorScoring.Parametros())
        def nano = new MotorNanocredito()
        Map producto = MotorScoringTest.producto25()
        Map vectores = new JsonSlurper().parse(new File(args[0])) as Map
        new File(args[1]).setText(JsonOutput.toJson([
            v15 : (vectores.v15 as List<Map>).collect { Map v ->
                def e = SensibilidadDictamen.entrada(v)
                motor.evaluar(e) + [z: motor.glm(e).z]
            },
            nano: (vectores.nano as List<Map>).collect { Map v -> nano.evaluar(SensibilidadDictamen.entrada(v), producto) },
        ]), 'UTF-8')
        println "${vectores.v15.size()} solicitudes KISS GLM v15 y ${vectores.nano.size()} Nanocréditos evaluados"
    }
}
