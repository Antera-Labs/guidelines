package ec.coop.pjl.credito.frontera

/**
 * Roles que pueden LEER datos personales en la Web Trx (mínimo privilegio: OWASP A01, LOPDP Art. 10 lit. e y g).
 * Cada lectura se abre solo a los roles que ya actúan sobre ese dato; las escrituras declaran los suyos en su método. ADMIN
 * administra cuentas y parámetros: lee, pero no interviene en un crédito. Dentro de cada rol, qué registros alcanza lo decide
 * entidad/Alcance.groovy.
 * La matriz definitiva la aprueba la cooperativa. Si cambia aquí, cambia también en scripts/generar_contratos.py
 * y en LEE_EXPEDIENTE y LEE_CARTERA de web-trx/src/app/nucleo/api.ts.
 */
final class Acceso {

    private Acceso() {}

    static final String PERSONAL = "hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','JEFE_AGENCIA','CARTERA','COBRANZA','CUMPLIMIENTO','ADMIN')"
    /** Cualquier sesión válida: el personal y el socio («autenticado» en el contrato). */
    static final String SESION = "hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','JEFE_AGENCIA','CARTERA','COBRANZA','CUMPLIMIENTO','ADMIN','SOCIO')"
    /** Cuentas y saldos del core: solo quien llena la solicitud. */
    static final String CORE = "hasAnyRole('ASESOR','ANALISTA')"
    /** Bandeja, expediente y documentos: quien origina, decide, formaliza o controla PLA/FT. */
    static final String EXPEDIENTE = "hasAnyRole('ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','JEFE_AGENCIA','CUMPLIMIENTO','ADMIN')"
    /** Créditos vigentes: quien cobra, gestiona o supervisa la cartera. */
    static final String CARTERA = "hasAnyRole('CARTERA','COBRANZA','OPERACIONES','RIESGO','ANALISTA','COMITE','JEFE_AGENCIA','ADMIN')"
    static final String ASIGNACION = "hasRole('CARTERA')"
    static final String COBRANZA = "hasAnyRole('COBRANZA','CARTERA','ADMIN')"
    static final String ALERTAS = "hasAnyRole('COBRANZA','CARTERA','RIESGO','ADMIN')"
    static final String PROVISIONES = "hasAnyRole('CARTERA','RIESGO','ANALISTA','COMITE','JEFE_AGENCIA','ADMIN')"

    /** ¿El rol figura en la expresión? Para recortar respuestas que mezclan datos (el panel). */
    static boolean permite(String expresion, String rol) { rol && expresion.contains("'${rol}'".toString()) }
}
