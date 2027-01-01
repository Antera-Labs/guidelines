package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.control.OperacionCoreServicio
import ec.coop.pjl.credito.integracion.RelevoBandejaSalida
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Lo que quedó sin terminar y necesita a una persona: dinero por confirmar con el core y mensajes que el ESB rechazó. */
@RestController
@RequestMapping('/api/v1')
class OperacionesController {

    final OperacionCoreServicio operaciones
    final RelevoBandejaSalida bandeja

    OperacionesController(OperacionCoreServicio operaciones, RelevoBandejaSalida bandeja) {
        this.operaciones = operaciones; this.bandeja = bandeja
    }

    @Lectura(tipo = 'listado', accion = 'CONSULTA_OPERACIONES_CORE', entidad = 'OPERACION_CORE')
    @GetMapping('/operaciones-core')
    @PreAuthorize("hasAnyRole('OPERACIONES','RIESGO')")
    List<Map> operacionesCore() { operaciones.pendientes() }

    @GetMapping('/mensajes-salida')
    @PreAuthorize("hasRole('OPERACIONES')")
    List<Map> mensajes(@RequestParam(defaultValue = 'FALLIDO') String estado) { bandeja.mensajes(estado) }

    @PostMapping('/mensajes-salida/{id}/reenvio')
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OPERACIONES')")
    void reenviar(@PathVariable Long id, @RequestBody Map cuerpo) { bandeja.reenviar(id, cuerpo.motivo as String) }
}
