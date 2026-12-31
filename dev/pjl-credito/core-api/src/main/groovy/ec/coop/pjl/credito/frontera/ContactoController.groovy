package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.Montos
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.ContactoServicio
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Cambio de correo o celular del socio, confirmado con un código: en la agencia o por él mismo desde la app. */
@RestController
@RequestMapping('/api/v1')
class ContactoController {

    final ContactoServicio contacto

    ContactoController(ContactoServicio contacto) { this.contacto = contacto }

    @PostMapping('/socios/{id}/contacto')
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ASESOR','JEFE_AGENCIA')")
    Map pedir(@PathVariable Long id, @RequestBody Map d) { contacto.pedir(id, d) }

    @PostMapping('/socios/{id}/contacto/confirmacion')
    @PreAuthorize("hasAnyRole('ASESOR','JEFE_AGENCIA')")
    Map confirmar(@PathVariable Long id, @RequestBody Map d) { contacto.confirmar(id, Montos.identificador(d.idCambio, 'cambio'), d.codigo as String) }

    @PostMapping('/movil/contacto')
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('SOCIO')")
    Map pedirPropio(@RequestBody Map d) { contacto.pedir(socio(), d) }

    @PostMapping('/movil/contacto/confirmacion')
    @PreAuthorize("hasRole('SOCIO')")
    Map confirmarPropio(@RequestBody Map d) { contacto.confirmar(socio(), Montos.identificador(d.idCambio, 'cambio'), d.codigo as String) }

    private static Long socio() {
        Long id = UsuarioActual.idSocio()
        if (!id) throw ErrorNegocio.prohibido('Tu sesión no está asociada a un socio.')
        id
    }
}
