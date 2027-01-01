package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import ec.coop.pjl.credito.control.SegundoFactorServicio
import groovy.transform.CompileStatic
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * Endpoints WebAuthn/FIDO2 para autenticación biométrica local multiplataforma (ADR 0009).
 * Compatible con iOS (Face ID / Touch ID), Android (BiometricPrompt / FIDO2), Huawei (HMS) y Poco/Xiaomi (HyperOS).
 */
@RestController
@RequestMapping('/api/v1/auth/biometria')
@CompileStatic
class BiometriaController {

    final BiometriaWebAuthnServicio biometria
    @Autowired
    SegundoFactorServicio segundoFactor

    BiometriaController(BiometriaWebAuthnServicio biometria) {
        this.biometria = biometria
    }

    private static Long socio() {
        Long id = UsuarioActual.idSocio()
        if (!id) throw ErrorNegocio.prohibido('Solo los socios pueden gestionar credenciales biométricas.')
        id
    }

    @GetMapping('/credenciales')
    @PreAuthorize("hasRole('SOCIO')")
    List<Map<String, Object>> credenciales() {
        biometria.listarCredenciales(socio())
    }

    @DeleteMapping('/credenciales/{id}')
    @PreAuthorize("hasRole('SOCIO')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revocar(@PathVariable Long id, @RequestBody Map datos) {
        biometria.revocarCredencial(socio(), id, datos.clave as String)
    }

    @PostMapping('/registro/opciones')
    @PreAuthorize("hasRole('SOCIO')")
    Map<String, Object> opcionesRegistro() {
        biometria.opcionesRegistro(socio())
    }

    @PostMapping('/registro/verificar')
    @PreAuthorize("hasRole('SOCIO')")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> registrar(@RequestBody Map datos) {
        biometria.registrarCredencial(socio(), datos)
    }

    /** Reto para confirmar un pago o la aceptación de una oferta. */
    @PostMapping('/transaccion/opciones')
    @PreAuthorize("hasRole('SOCIO')")
    Map<String, Object> opcionesTransaccion(@RequestBody Map datos) {
        segundoFactor.opciones(socio(), datos)
    }

    @PostMapping('/verificar/opciones')
    Map<String, Object> opcionesVerificacion(@RequestBody(required = false) Map datos) {
        biometria.opcionesVerificacion(
                datos?.usuario as String,
                datos?.proposito as String,
                UsuarioActual.idSocio())
    }

    @PostMapping('/verificar/validar')
    Map<String, Object> validar(@RequestBody Map datos) {
        biometria.validarVerificacion(datos, UsuarioActual.idSocio())
    }
}
