package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertNotNull
import static org.junit.jupiter.api.Assertions.assertThrows
import static org.junit.jupiter.api.Assertions.assertTrue

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import ec.coop.pjl.credito.comun.ErrorNegocio
import ec.coop.pjl.credito.control.AutenticacionServicio
import ec.coop.pjl.credito.control.BloqueoAcceso
import ec.coop.pjl.credito.entidad.Bd
import ec.coop.pjl.credito.entidad.SocioRepositorio
import org.junit.jupiter.api.Test
import org.springframework.dao.DuplicateKeyException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

/** Ingreso local del personal con el proveedor de identidad activo, y nombre de ingreso elegido por el socio. */
class IngresoAliasTest {

    static class BdFalsa extends Bd {
        final List<Map> cuentas = [
                [idUsuario: 1L, usuario: 'ana', rol: 'ANALISTA', nombreCompleto: 'Ana', claveHash: 'h:clave', emergencia: false],
                [idUsuario: 2L, usuario: 'guardia', rol: 'ADMIN', nombreCompleto: 'Guardia', claveHash: 'h:clave', emergencia: true],
                [idUsuario: 3L, usuario: '1100000007', rol: 'SOCIO', idSocio: 4L, nombreCompleto: 'Rosa', claveHash: 'h:clave', emergencia: false, alias: null],
                [idUsuario: 4L, usuario: '1100000015', rol: 'SOCIO', idSocio: 5L, nombreCompleto: 'Juan', claveHash: 'h:clave', emergencia: false, alias: 'juan.vega']]
        final List<String> bitacora = []
        final List avisos = []
        int fallos = 0
        boolean carrera = false

        BdFalsa() { super(null) }

        @Override
        Map<String, Object> uno(String sql, Map p = [:]) {
            def c = null
            if (sql.contains('LOWER(alias) = LOWER(:u)')) c = cuentas.find { it.alias && it.alias.equalsIgnoreCase(p.u as String) }
            else if (sql.contains('WHERE usuario = :u')) c = cuentas.find { it.usuario == p.u }
            else if (sql.contains('id_usuario = :id')) c = cuentas.find { it.idUsuario == p.id }
            c == null ? null : new HashMap(c) as Map<String, Object>
        }

        @Override
        Object valor(String sql, Map p = [:]) {
            if (!sql.contains('LOWER(usuario) = LOWER(:a)')) return null
            carrera ? 0 : cuentas.count { it.idUsuario != p.id && (it.usuario.equalsIgnoreCase(p.a as String) || it.alias?.equalsIgnoreCase(p.a as String)) }
        }

        @Override
        int ejecutar(String sql, Map p = [:]) {
            if (sql.contains('INTO int_aviso')) avisos << [p.s, p.t, p.r]
            if (p.id == BloqueoAcceso.NADIE) return 0
            if (sql.contains('SET alias = :a')) {
                if (carrera) throw new DuplicateKeyException('UK_USUARIO_ALIAS')
                cuentas.find { it.idUsuario == p.id }.alias = p.a
            }
            if (sql.contains('intentos_fallidos + 1')) fallos++
            sql.contains('SET intentos_fallidos = :maximo + 1') ? 0 : 1   // ningún fallo llega aquí al bloqueo
        }

        @Override
        void auditar(String usuario, String accion, String entidad, Object id, String detalle, String ip) { bitacora << "${usuario} ${accion}".toString() }
    }

    final BdFalsa bd = new BdFalsa()
    final AutenticacionServicio servicio = nuevo()

    private AutenticacionServicio nuevo() {
        def encoder = new PasswordEncoder() {
            String encode(CharSequence c) { "h:${c}" }
            boolean matches(CharSequence c, String h) { h == "h:${c}" }
        }
        def jwt = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(IdpFederadoTest.clave(DecodificadorJwtTest.par(), 'k', true))))
        new AutenticacionServicio(new SocioRepositorio(bd), encoder, jwt, bd, new BloqueoAcceso(bd, 15, 30), null, 15L)
    }

    private static List rechazo(Closure accion) {
        def e = assertThrows(ErrorNegocio) { accion() }
        [e.estado.value(), e.codigo, e.message]
    }

    private static Jwt sesion(Long idUsuario, String usuario) {
        Jwt.withTokenValue('t').header('alg', 'none').subject(usuario).claim('ver', 0L).claim('idUsuario', idUsuario).claim('rol', 'SOCIO').build()
    }

    @Test
    void conElIdpActivoElPersonalNoEntraConClaveLocalSalvoLaCuentaDeEmergencia() {
        assertNotNull(servicio.login('ana', 'clave', 'web').token)
        servicio.idpUri = 'https://idp.test/certs'
        assertEquals([403, 'INGRESO_LOCAL_CERRADO'], rechazo { servicio.login('ana', 'clave', 'web') }.take(2))
        assertEquals('ana LOGIN_LOCAL_CERRADO', bd.bitacora.last())
        assertEquals([401, 'CREDENCIALES'], rechazo { servicio.login('ana', 'mala', 'web') }.take(2), 'sin la clave no se sabe nada de la cuenta')
        assertNotNull(servicio.login('guardia', 'clave', 'web').token)
        assertTrue(bd.bitacora.contains('guardia LOGIN_EMERGENCIA'))
        assertNotNull(servicio.login('1100000007', 'clave', 'movil').token, 'el socio no usa el proveedor de identidad')
    }

    @Test
    void conAliasLaCedulaDejaDeServirParaEntrar() {
        assertNotNull(servicio.login('JUAN.vega', 'clave', 'movil').token)
        def errado = rechazo { servicio.login('juan.vega', 'mala', 'movil') }
        int fallos = bd.fallos
        assertEquals(errado, rechazo { servicio.login('1100000015', 'clave', 'movil') })
        assertEquals(fallos, bd.fallos, 'con la cédula nadie puede bloquear esa cuenta')
    }

    @Test
    void elSocioEligeSuAliasConSuClave() {
        Jwt rosa = sesion(3L, '1100000007')
        assertEquals([alias: 'rosa-24'], servicio.definirAlias(rosa, ' rosa-24 ', 'clave'))
        assertEquals('rosa-24', servicio.yo(rosa).alias)
        assertNotNull(servicio.login('rosa-24', 'clave', 'movil').token)
        assertEquals(401, rechazo { servicio.login('1100000007', 'clave', 'movil') }[0])
        assertTrue(bd.bitacora.contains('1100000007 CAMBIAR_ALIAS'))
        assertEquals([4L, 'CONTACTO', 'REALIZADO'], bd.avisos[0], 'el titular se entera de un cambio que no hizo')
    }

    /** Un nombre del personal creado después puede coincidir con el alias de un socio: cada canal entra con su cuenta. */
    @Test
    void siUnUsuarioDelPersonalCoincideConUnAliasCadaCanalEntraConLaSuya() {
        bd.cuentas << [idUsuario: 5L, usuario: 'juan.vega', rol: 'ASESOR', nombreCompleto: 'Juan V.', claveHash: 'h:otra', emergencia: false]
        assertEquals('SOCIO', servicio.login('juan.vega', 'clave', 'movil').usuario.rol)
        assertEquals('ASESOR', servicio.login('juan.vega', 'otra', 'web').usuario.rol)
    }

    @Test
    void elAliasTieneFormaYNoPuedeSerSoloDigitos() {
        ['abc', 'a' * 41, '1100000007', '12345', 'con espacio', 'ñandú', 'a_b_c', 'a@b.com', '', null].each { String a ->
            assertEquals(422, rechazo { servicio.definirAlias(sesion(3L, '1100000007'), a, 'clave') }[0], "${a}")
        }
        assertEquals(0, bd.fallos)
    }

    @Test
    void sinLaClaveNoSeCambiaNiSeSabeSiElAliasExiste() {
        def libre = rechazo { servicio.definirAlias(sesion(3L, '1100000007'), 'libre.1', 'mala') }
        assertEquals(libre, rechazo { servicio.definirAlias(sesion(3L, '1100000007'), 'juan.vega', 'mala') })
        assertEquals([422, 2], [libre[0], bd.fallos])
    }

    @Test
    void unAliasEnUsoResponde409AunqueLleguenDosALaVez() {
        ['JUAN.VEGA', 'guardia'].each { String a ->
            assertEquals([409, 'ALIAS_EN_USO'], rechazo { servicio.definirAlias(sesion(3L, '1100000007'), a, 'clave') }.take(2))
        }
        bd.carrera = true
        assertEquals([409, 'ALIAS_EN_USO'], rechazo { servicio.definirAlias(sesion(3L, '1100000007'), 'rosa.24', 'clave') }.take(2))
    }
}
