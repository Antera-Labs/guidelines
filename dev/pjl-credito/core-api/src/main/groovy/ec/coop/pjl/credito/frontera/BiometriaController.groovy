package ec.coop.pjl.credito.frontera

import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.control.BiometriaWebAuthnServicio
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * ADR 0009 · Endpoints WebAuthn / FIDO2 del SAD v12 (2.3.0):
 * - POST /api/v1/auth/biometria/registro/opciones
 * - POST /api/v1/auth/biometria/registro/verificar
 * - POST /api/v1/auth/biometria/verificar/opciones
 * - POST /api/v1/auth/biometria/verificar/validar
 */
@RestController
@RequestMapping('/api/v1/auth/biometria')
class BiometriaController {

    final BiometriaWebAuthnServicio biometria

    BiometriaController(BiometriaWebAuthnServicio biometria) {
        this.biometria = biometria
    }

    private static Long socioActual() {
        Long id = UsuarioActual.idSocio()
        if (!id) throw ErrorNegocio.prohibido('Tu sesión no está asociada a un socio.')
        id
    }

    private static String hostDesde(HttpServletRequest req) {
        req.getHeader('X-Forwarded-Host') ?: req.getHeader('Host')
    }

    @GetMapping('/credenciales')
    @PreAuthorize("hasRole('SOCIO')")
    List<Map> credenciales() {
        biometria.credencialesActivas(socioActual())
    }

    @PostMapping('/registro/opciones')
    @PreAuthorize("hasRole('SOCIO')")
    Map<String, Object> opcionesRegistro(HttpServletRequest req) {
        biometria.opcionesRegistro(socioActual(), hostDesde(req))
    }

    @PostMapping('/registro/verificar')
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('SOCIO')")
    Map<String, Object> verificarRegistro(@RequestBody Map<String, Object> cuerpo) {
        biometria.registrarCredencial(socioActual(), cuerpo)
    }

    @PostMapping('/verificar/opciones')
    Map<String, Object> opcionesVerificacion(@RequestBody(required = false) Map<String, Object> cuerpo, HttpServletRequest req) {
        Long idSocio = UsuarioActual.idSocio()
        biometria.opcionesVerificacion(cuerpo?.usuario as String, cuerpo?.proposito as String, idSocio, hostDesde(req))
    }

    @PostMapping('/verificar/validar')
    Map<String, Object> validarVerificacion(@RequestBody Map<String, Object> cuerpo) {
        Long idSocio = UsuarioActual.idSocio()
        biometria.validarVerificacion(cuerpo, idSocio)
    }
}
