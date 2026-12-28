package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertTrue

import ec.coop.pjl.credito.config.SeguridadConfig
import ec.coop.pjl.credito.frontera.Acceso
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.yaml.snakeyaml.Yaml

import java.nio.file.Files
import java.nio.file.Path

/** Cada endpoint del personal declara sus roles, y son los mismos que publica el contrato (OWASP A01). */
class AccesoLecturasTest {

    static final List<String> SIN_ROL = ['/api/v1/auth', '/api/v1/info', '/api/v1/movil']

    /** «verbo ruta» → roles de @PreAuthorize (del método o de la clase); null si no declara. */
    static Map<String, Set<String>> rolesDelCodigo() {
        def escaner = new ClassPathScanningCandidateComponentProvider(false)
        escaner.addIncludeFilter(new AnnotationTypeFilter(RestController))
        Map<String, Set<String>> r = [:]
        escaner.findCandidateComponents('ec.coop.pjl.credito.frontera').each { bd ->
            Class<?> c = AccesoLecturasTest.classLoader.loadClass(bd.beanClassName)
            String base = AnnotatedElementUtils.findMergedAnnotation(c, RequestMapping)?.path()?.toList()?.getAt(0) ?: ''
            if (!base.startsWith('/api/v1') || SIN_ROL.any { base.startsWith(it) }) return
            c.declaredMethods.each { m ->
                def rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping)
                if (!rm) return
                String expresion = (m.getAnnotation(PreAuthorize) ?: c.getAnnotation(PreAuthorize))?.value()
                (rm.path().toList() ?: ['']).each { p ->
                    r["${rm.method()[0].name().toLowerCase()} ${(base + p).substring('/api/v1'.length())}".toString()] =
                            expresion == null ? null : (expresion.findAll(/'([A-Z_]+)'/) { it[1] } as Set<String>)
                }
            }
        }
        r
    }

    @Test
    void todoEndpointDelPersonalDeclaraSusRoles() {
        def roles = rolesDelCodigo()
        assertTrue(roles.size() > 25, "se esperaban los endpoints del personal y hay ${roles.size()}")
        assertEquals([], roles.findAll { !it.value }.keySet().toList(), 'Endpoints sin @PreAuthorize')
        assertEquals([], roles.values().flatten().toSet().findAll { !(it in SeguridadConfig.ROLES_PERSONAL) }.toList(), 'Roles que no existen')
    }

    @Test
    void elContratoPublicaLosMismosRoles() {
        Map doc = new Yaml().load(Files.readString(Path.of('../docs/openapi-v1.yaml')))
        rolesDelCodigo().each { op, roles ->
            def (verbo, ruta) = op.split(' ', 2).toList()
            String d = doc.paths[ruta][verbo].description
            Set<String> publicados = (d =~ /Roles: ([^.]+)\./)[0][1].split(',')*.trim() as Set
            assertEquals(roles.toSorted(), publicados.toSorted(), "Roles de «${op}» en openapi-v1.yaml")
        }
    }

    /** AL-53 (US-13): quien aprueba en el comité no fija también la oferta. */
    @Test
    void soloElAnalistaDefineLasCondiciones() {
        assertEquals(['ANALISTA'] as Set, rolesDelCodigo()['put /decisiones/{id}/condiciones'])
    }

    @Test
    void lasLecturasConDatosDeSociosSiguenElMinimoPrivilegio() {
        def r = rolesDelCodigo()
        ['get /solicitudes', 'get /solicitudes/{id}', 'get /solicitudes/{id}/documentos/{idDocumento}/archivo', 'get /core/socios/{cedula}'].each {
            assertFalse(r[it].contains('COBRANZA'), it)
            assertFalse(r[it].contains('CARTERA'), it)
        }
        assertEquals(['ADMIN', 'ANALISTA', 'ASESOR'] as Set, r['get /core/socios/{cedula}'])
        assertFalse(r['get /cartera'].contains('ASESOR'))
        assertFalse(Acceso.permite(Acceso.EXPEDIENTE, 'COBRANZA'))
        assertTrue(Acceso.permite(Acceso.CARTERA, 'COBRANZA'))
        assertFalse(Acceso.permite(Acceso.CARTERA, null))
    }
}
