package ec.coop.pjl.credito.integracion

import ec.coop.pjl.credito.comun.UsuarioActual
import ec.coop.pjl.credito.entidad.Bd
import groovy.json.JsonSlurperClassic
import groovy.util.logging.Slf4j
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

import java.util.concurrent.ConcurrentHashMap

/**
 * Contratos de respuesta de las integraciones (JSON Schema, subconjunto: type, required, properties, enum,
 * minimum, maximum). Fuente única: resources/contratos-integracion/*.schema.json. Los usa el adaptador al recibir
 * cada respuesta y la prueba de contrato del simulador (tests/e2e). Una respuesta fuera de contrato no entra al
 * proceso de crédito: falla como ErrorIntegracion (502).
 */
class ContratosIntegracion {

    static final List<String> NOMBRES = ['core-socio', 'core-movimiento', 'registro-civil', 'listas-plaft', 'buro', 'central-riesgos']
    private static final Map<String, Map> CACHE = new ConcurrentHashMap<>()

    static Map esquema(String nombre) {
        CACHE.computeIfAbsent(nombre) { String n ->
            new ClassPathResource("contratos-integracion/${n}.schema.json").inputStream.withCloseable {
                new JsonSlurperClassic().parse(new InputStreamReader(it, 'UTF-8')) as Map
            }
        }
    }

    /** Lista de violaciones (vacía si cumple). */
    static List<String> validar(String nombre, Object valor) {
        List<String> errores = []
        revisar(esquema(nombre), valor, '$', errores)
        errores
    }

    private static void revisar(Map esq, Object v, String ruta, List<String> errores) {
        Object tipo = esq.get('type')
        List<String> tipos = tipo instanceof List ? tipo as List<String> : (tipo ? [tipo as String] : [])
        if (v == null) {
            if (tipos && !('null' in tipos)) errores << "${ruta}: nulo no permitido".toString()
            return
        }
        if (tipos && !tipos.any { String nombre -> esDeTipo(v, nombre) }) {
            errores << "${ruta}: se esperaba ${tipos.join('|')}".toString()
            return
        }
        if (esq.get('enum') && !((esq.get('enum') as List).contains(v))) errores << "${ruta}: valor fuera de ${esq.get('enum')}".toString()
        if (v instanceof Number) {
            if (esq.get('minimum') != null && (v as BigDecimal) < (esq.get('minimum') as BigDecimal)) errores << "${ruta}: menor que ${esq.get('minimum')}".toString()
            if (esq.get('maximum') != null && (v as BigDecimal) > (esq.get('maximum') as BigDecimal)) errores << "${ruta}: mayor que ${esq.get('maximum')}".toString()
        }
        if (v instanceof Map) {
            (esq.get('required') as List<String> ?: []).each { String r -> if (!((Map) v).containsKey(r)) errores << "${ruta}.${r}: requerido".toString() }
            (esq.get('properties') as Map<String, Map> ?: [:]).each { String k, Map sub ->
                if (((Map) v).containsKey(k)) revisar(sub, ((Map) v)[k], "${ruta}.${k}", errores)
            }
        }
        if (v instanceof List && esq.get('items') instanceof Map) {
            ((List) v).eachWithIndex { Object x, int i -> revisar(esq.get('items') as Map, x, "${ruta}[${i}]", errores) }
        }
    }

    private static boolean esDeTipo(Object v, String t) {
        switch (t) {
            case 'string': return v instanceof CharSequence
            case 'integer': return v instanceof Integer || v instanceof Long || v instanceof BigInteger ||
                    (v instanceof BigDecimal && ((BigDecimal) v).stripTrailingZeros().scale() <= 0)
            case 'number': return v instanceof Number
            case 'boolean': return v instanceof Boolean
            case 'object': return v instanceof Map
            case 'array': return v instanceof List
            case 'null': return v == null
            default: return false
        }
    }
}

/**
 * Auditoría de integraciones en tb_auditoria, en transacción propia (queda aunque la operación de negocio se
 * revierta). Protección de datos: cédulas, cuentas y otros identificadores numéricos se enmascaran.
 */
@Slf4j
@Component
class AuditoriaIntegracion {

    final Bd bd
    final TransactionTemplate propia

    AuditoriaIntegracion(Bd bd, PlatformTransactionManager tm) {
        this.bd = bd
        this.propia = new TransactionTemplate(tm)
        this.propia.propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /** 1104680132 → 11******32; números de 6 o más dígitos (cédula, RUC, cuenta) nunca se registran completos. */
    static String enmascarar(String texto) {
        texto == null ? null : texto.replaceAll(/\d{6,}/) { String d -> d.take(2) + ('*' * (d.length() - 4)) + d.takeRight(2) }
    }

    void registrar(String sistema, String accion, String ruta, Object[] vars, String detalle) {
        String destino = ruta ?: ''
        (vars ?: [] as Object[]).each { Object v -> destino = destino.replaceFirst(/\{[^}]+\}/, String.valueOf(v)) }
        try {
            propia.executeWithoutResult {
                bd.auditar(UsuarioActual.usuario(), accion.take(60), 'INTEGRACION', sistema.take(40),
                        enmascarar("${destino} · ${detalle ?: ''}".toString()), UsuarioActual.ip())
            }
        } catch (Exception e) {
            log.warn('No se pudo auditar la integración {} ({}): {}', sistema, accion, e.message)
        }
    }
}
