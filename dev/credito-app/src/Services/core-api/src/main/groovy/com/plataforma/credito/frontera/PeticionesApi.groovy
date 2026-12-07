package com.plataforma.credito.frontera

import groovy.transform.CompileStatic
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Valid
import jakarta.validation.Validator
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import org.codehaus.groovy.runtime.DefaultGroovyMethods

/** Modelos del cuerpo JSON. Los servicios conservan sus mapas de dominio. */
@CompileStatic
final class PeticionesApi {
    private PeticionesApi() {}

    @CompileStatic
    static class LimitesBandeja {
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(6) Integer etapa
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(500) Integer limite
    }

    static void validar(Object dto, Validator validator) {
        def errores = validator.validate(dto)
        if (!errores.empty) throw new ConstraintViolationException(errores)
    }

    static Map<String, Object> mapa(Object dto, Validator validator) {
        validar(dto, validator)
        mapa(dto)
    }

    static Map<String, Object> mapa(Object dto) {
        Map<String, Object> datos = new LinkedHashMap<>(DefaultGroovyMethods.getProperties(dto))
        datos.remove('class')
        Object autorizacion = datos.get('autorizacion')
        if (autorizacion instanceof Consentimiento) datos.put('autorizacion', mapa(autorizacion))
        datos
    }

    @CompileStatic
    static class Login {
        String usuario
        String clave
        @Pattern(regexp = 'web|movil') String app
    }

    @CompileStatic
    static class UsuarioRecuperacion {
        String usuario
    }

    @CompileStatic
    static class VerificarEnlace {
        String token
    }

    @CompileStatic
    static class RestablecerClave {
        String token
        String clave
    }

    @CompileStatic
    static class Refresh {
        @NotBlank String refreshToken
    }

    @CompileStatic
    static class Simulacion {
        @NotNull @Positive Long idProducto
        @NotNull @Positive BigDecimal monto
        @NotNull @Positive Integer plazoMeses
    }

    @CompileStatic
    static class Pago {
        @NotNull @Positive BigDecimal monto
    }

    @CompileStatic
    static class Solicitud {
        @NotBlank String cedula
        @NotNull @Positive Long idProducto
        @NotNull @Positive BigDecimal monto
        @NotNull @Positive Integer plazoMeses
        @NotBlank String destino
        String tipoPago
        String calidad
        String observaciones
        Map<String, Object> socio
        @Valid Consentimiento autorizacion
        Map<String, Object> declaraciones
        Map<String, Object> croquis
        List<Map<String, Object>> actividades
        Map<String, Object> conyuge
        List<Map<String, Object>> referencias
        List<Map<String, Object>> bienes
        Map<String, Object> situacion
    }

    @CompileStatic
    static class SolicitudMovil {
        @NotNull @Positive Long idProducto
        @NotNull @Positive BigDecimal monto
        @NotNull @Positive Integer plazoMeses
        @NotBlank String destino
        @Valid Consentimiento autorizacion
        Boolean esPep
        Map<String, Object> actividad
        Map<String, Object> ingresos
        Map<String, Object> egresos
        BigDecimal ahorros
        BigDecimal bienesInmuebles
        BigDecimal vehiculos
        BigDecimal deudas
    }

    @CompileStatic
    static class Consentimiento {
        Boolean acepta
        String celular
        String correo
        String actividadEconomica
    }

    @CompileStatic
    static class ResolucionComite {
        @NotBlank String dictamen
        @NotBlank String motivo
        BigDecimal montoAprobado
        Integer plazoMeses
    }

    @CompileStatic
    static class Condiciones {
        BigDecimal montoAprobado
        Integer plazoMeses
        String tipoGarantia
        String detalleGarantia
    }

    @CompileStatic
    static class Formalizacion {
        Boolean contratoFirmado
        Boolean pagareFirmado
        Boolean garantiasConstituidas
    }

    @CompileStatic
    static class Gestion {
        @NotBlank String accion
        @NotBlank String resultado
        String fase
        String fechaCompromiso
        BigDecimal montoCompromiso
        String observacion
    }

    @CompileStatic
    static class Periodo {
        String periodo
    }
}
