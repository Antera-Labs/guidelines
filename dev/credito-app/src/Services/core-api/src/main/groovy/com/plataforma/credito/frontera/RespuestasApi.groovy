package com.plataforma.credito.frontera

import groovy.transform.CompileStatic
import io.swagger.v3.oas.annotations.media.Schema

@CompileStatic
@Schema(requiredProperties = ['token', 'refreshToken', 'expiraEn', 'usuario'])
class SesionDto {
    String token
    String refreshToken
    Long expiraEn
    UsuarioSesionDto usuario

    SesionDto(Map datos) {
        token = datos.get('token') as String
        refreshToken = datos.get('refreshToken') as String
        expiraEn = datos.get('expiraEn') as Long
        usuario = new UsuarioSesionDto((Map) datos.get('usuario'))
    }
}

@CompileStatic
@Schema(requiredProperties = ['usuario', 'nombre', 'rol', 'agencia'])
class UsuarioSesionDto {
    String usuario
    String nombre
    String rol
    @Schema(nullable = true)
    String agencia
    @Schema(nullable = true)
    Long idSocio

    UsuarioSesionDto(Map datos) {
        usuario = datos.get('usuario') as String
        nombre = datos.get('nombre') as String
        rol = datos.get('rol') as String
        agencia = datos.get('agencia') as String
        idSocio = datos.get('idSocio') as Long
    }
}

@CompileStatic
@Schema(requiredProperties = ['producto', 'tasaNominal', 'tasaEfectiva', 'monto', 'plazoMeses', 'cuota', 'totalIntereses', 'totalPagar', 'tabla', 'nota'])
class SimulacionDto {
    String producto
    BigDecimal tasaNominal
    BigDecimal tasaEfectiva
    BigDecimal monto
    Integer plazoMeses
    BigDecimal cuota
    BigDecimal totalIntereses
    BigDecimal totalPagar
    List<CuotaSimuladaDto> tabla
    String nota

    SimulacionDto(Map datos) {
        producto = datos.get('producto') as String
        tasaNominal = datos.get('tasaNominal') as BigDecimal
        tasaEfectiva = datos.get('tasaEfectiva') as BigDecimal
        monto = datos.get('monto') as BigDecimal
        plazoMeses = datos.get('plazoMeses') as Integer
        cuota = datos.get('cuota') as BigDecimal
        totalIntereses = datos.get('totalIntereses') as BigDecimal
        totalPagar = datos.get('totalPagar') as BigDecimal
        tabla = ((List<Map>) datos.get('tabla')).collect { Map fila -> new CuotaSimuladaDto(fila) }
        nota = datos.get('nota') as String
    }
}

@CompileStatic
@Schema(requiredProperties = ['numero', 'capital', 'interes', 'cuota', 'saldo'])
class CuotaSimuladaDto {
    Integer numero
    BigDecimal capital
    BigDecimal interes
    BigDecimal cuota
    BigDecimal saldo

    CuotaSimuladaDto(Map datos) {
        numero = datos.get('numero') as Integer
        capital = datos.get('capital') as BigDecimal
        interes = datos.get('interes') as BigDecimal
        cuota = datos.get('cuota') as BigDecimal
        saldo = datos.get('saldo') as BigDecimal
    }
}
