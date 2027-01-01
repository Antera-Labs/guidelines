package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.control.RecaudoServicio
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

/** CU-6.2: el gestor propone lo que recaudó en su caso asignado y Operaciones lo confirma o lo rechaza. */
@RestController
@RequestMapping('/api/v1')
class RecaudoController {

    final RecaudoServicio recaudos

    RecaudoController(RecaudoServicio recaudos) { this.recaudos = recaudos }

    @PostMapping('/cartera/{id}/recaudos')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COBRANZA')")
    Map proponer(@PathVariable Long id, @RequestBody Map r) { recaudos.proponer(id, Montos.leer(r.monto, 'monto'), r.comprobante as String) }

    @Lectura(tipo = 'listado', accion = 'CONSULTA_RECAUDOS', entidad = 'RECAUDO')
    @GetMapping('/recaudos')
    @PreAuthorize("hasAnyRole('OPERACIONES','CARTERA','COBRANZA')")
    List<Map> listar(@RequestParam(required = false) String estado) { recaudos.listar(estado) }

    @PostMapping('/recaudos/{id}/confirmacion')
    @PreAuthorize("hasRole('OPERACIONES')")
    Map confirmar(@PathVariable Long id) { recaudos.confirmar(id) }

    @PostMapping('/recaudos/{id}/rechazo')
    @PreAuthorize("hasRole('OPERACIONES')")
    Map rechazar(@PathVariable Long id, @RequestBody Map d) { recaudos.rechazar(id, d.motivo as String) }
}
