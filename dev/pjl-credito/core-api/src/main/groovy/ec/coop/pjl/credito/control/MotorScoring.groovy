package ec.coop.pjl.credito.control

import ec.coop.pjl.credito.comun.ErrorNegocio
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

import java.math.RoundingMode

/**
 * Motor de evaluación (CU-03) y matriz de decisión (CU-4.1, CU-4.3) con la metodología KISS GLM v15.0 de la
 * cooperativa (módulo «Scoring, Pricing RAROC v15.0 KISS TNA»):
 *
 *  3.1 Filtros de política   edad, mora vigente (buró u operaciones propias) o demanda, listas PLA/FT; capacidad
 *                            (cuota ≤ 60 % del ingreso líquido en consumo, 50 % en microcrédito) y endeudamiento ≤ 70 %
 *  3.2 Capacidad de pago     ingreso líquido = ingresos − máx(gasto familiar declarado, piso INEC) − cuotas vigentes
 *  3.3 Modelo                PD interna = XGBoost del servicio scoring-ml (cartera histórica) o, si no responde, el
 *                            GLM v15 por segmento; PD maestra = 60 % PD interna + 40 % PD del buró
 *  3.4 Segmentación          índice técnico de las 5 C's (mínimo 65) y categoría A–E por score 0-1000
 *  4.1 Veredicto maestro     apetito de riesgo (4 % × 1,625 consumo, × 1,95 microcrédito), 5 C's y pricing RAROC:
 *                            TNA* = fondeo + gasto operativo + PD × LGD + margen, sin pasar el techo legal
 *  4.3 Condiciones           tasa = máx(tarifario, mín(TNA*, techo)); cupo ajustado a la cuota máxima permisible
 *
 * La tasa la fija el pricing por riesgo: el tarifario es el piso y el techo legal (TEA de la Junta convertida a TNA)
 * el tope. Por eso «la tasa cubre la TNA*» equivale a que la TNA* no supere el techo o que la tarifa ya la cubra.
 */
@Component
class MotorScoring {

    /** Versión del vector de variables que guarda CU-2.3 en tb_feature_vector_local. */
    static final String VERSION_VARIABLES = 'vars-pjl-v3'
    static final String MODELO_GLM = 'glm-kiss-v15'
    static final List<List> CORTES = [['A', 720], ['B', 650], ['C', 580], ['D', 500], ['E', 0]]
    /** Único rechazo que depende solo del riesgo estimado: el comité puede aprobarlo si el socio lo impugna. */
    static final String RECHAZO_RIESGO = 'RECHAZADO: RIESGO EXCEDE APETITO SIN COMPENSACIÓN DE PRICING'
    static final String VEREDICTO_SIN_BURO = 'ZONA GRIS: SOCIO SIN HISTORIAL EN EL BURÓ'
    static final String MOTIVO_SIN_BURO = 'El buró no tiene historial del socio: la PD maestra usa solo la PD interna y el caso requiere verificación manual.'
    static final double ENDEUDAMIENTO_MAXIMO = 0.70d
    static final double INDICE_5C_MINIMO = 65d
    /** Encaje que se retiene en la cuenta de ahorros de los productos que lo requieren (% del monto). */
    static final BigDecimal ENCAJE_AHORRO_PCT = 10.0G

    /** Parámetros institucionales (hoja Evaluador_Scoring_v15, bloque 6, y Matriz_Compensacion). */
    static class Parametros {
        BigDecimal umbralAutomatico = 20000.0G
        double apetitoMora = 0.04d
        double costoFondeo = 0.065d
        double gastoOperativo = 0.038d
        double margenRaroc = 0.015d
        double canastaInec = 558.5d
        int plazoTope = 72
        /** TEA máxima de la Junta por subsegmento; el techo en TNA es 12 × ((1 + TEA)^(1/12) − 1). */
        Map<String, Double> teaMaxima = [CONSUMO: 0.1677d, MINORISTA: 0.255d, SIMPLE: 0.225d, AMPLIADA: 0.205d]
    }

    /** Coeficientes del GLM v15 calibrado (intercepto con mora de 5,62 %): [consumo, microcrédito]. */
    static final Map<String, List<Double>> BETA = [
        intercepto: [-2.821d, -2.745d], ingresosMiles: [-0.045d, -0.052d], deudaMiles: [0.0042d, 0.0038d],
        plazo: [0.0058d, 0.0072d], edad: [-0.0074d, -0.0065d], antiguedad: [-0.032d, -0.048d],
        soltero: [0.1016d, 0.085d], divorciadoViudo: [-0.0443d, -0.031d],
        perfil1: [0.0d, 0.045d], perfil2: [0.095d, 0.11d], perfil3: [0.1376d, 0.0d], perfil4: [-0.065d, -0.085d], perfil5: [0.042d, 0.025d],
        A11: [-0.15d, -0.185d], A12: [-0.293d, -0.34d], A13: [-0.7645d, -0.82d], A16: [-0.85d, -0.88d], A17: [-1.2869d, -1.35d],
        opsCanceladas: [-0.085d, -0.11d], dual: [-0.05d, -0.075d],
    ]
    /** Severidad de pérdida por prelación de la garantía (A17 cubierta al 90 % → 0, back-to-back). */
    static final Map<String, Double> LGD = [NINGUNA: 0.55d, A11: 0.45d, A12: 0.35d, A13: 0.20d, A16: 0.20d, A17: 0.10d]
    /** Topes técnicos de las variables del GLM (no son umbrales de decisión). */
    static final double TOPE_INGRESOS = 20000d, TOPE_DEUDA = 10000000d, TOPE_ANTIGUEDAD_ANIOS = 40d
    static final int TOPE_PLAZO = 360, TOPE_EDAD = 75
    /**
     * Coeficiente neutro: si falta la edad o el estado civil no se supone ninguno. Aportan el punto medio entre lo más y lo
     * menos favorable que esa variable puede aportar: la edad, en la mitad del rango de los filtros (18 a 75 años); el estado
     * civil, a mitad de camino entre SOLTERO y DIVORCIADO o VIUDO (CASADO es la base, 0). El sexo y la provincia no entran al GLM.
     */
    static final double EDAD_NEUTRA = (18 + TOPE_EDAD) / 2d
    static final String SIN_DATO = 'Sin dato (valor neutro)'
    static final List<String> PRELACION = ['NINGUNA', 'A11', 'A12', 'A13', 'A16', 'A17']
    static final List<Double> FACTOR_INEC = [0.4d, 0.65d, 0.85d, 1.0d, 1.15d, 1.3d]
    static final Map<Integer, String> PERFILES = [1: 'Dependiente formal', 2: 'Dependiente informal', 3: 'Independiente / microempresario',
                                                  4: 'Mixto: formal + microempresa', 5: 'Mixto: informal + microempresa']
    static final Map<String, String> NOMBRE_GARANTIA = [NINGUNA: 'Sin garantía (sobre firmas)', A11: 'Garante personal (A11)',
            A12: 'Prendaria (A12)', A13: 'Hipotecaria (A13)', A16: 'Fondo de garantía (A16)', A17: 'Póliza o depósito (A17)']

    final Parametros p

    MotorScoring(Parametros p) { this.p = p }

    @Autowired
    MotorScoring(@Value('${pjl.motor.umbral-automatico:20000}') BigDecimal umbral,
                 @Value('${pjl.motor.apetito-mora:0.04}') double apetito,
                 @Value('${pjl.motor.costo-fondeo:0.065}') double fondeo,
                 @Value('${pjl.motor.gasto-operativo:0.038}') double operativo,
                 @Value('${pjl.motor.margen-raroc:0.015}') double margen,
                 @Value('${pjl.motor.canasta-inec:558.5}') double canasta) {
        this(new Parametros(umbralAutomatico: umbral, apetitoMora: apetito, costoFondeo: fondeo, gastoOperativo: operativo,
                margenRaroc: margen, canastaInec: canasta))
    }

    /** Vector vars-pjl-v3: entrada consolidada de la etapa 2 (datos internos, externos y formulario). */
    static class Entrada {
        BigDecimal monto
        int plazo
        BigDecimal tasa                       // TNA del tarifario (%)
        String segmento = 'CONSUMO'           // CONSUMO | MICROCREDITO
        String subsegmento = ''
        int perfil = 1                        // 1 a 5 (PERFILES)
        String estadoCivil = 'CASADO'         // estado civil, sexo, edad y provincia: null = sin dato, valor neutro
        String sexo = 'M'
        int cargasFamiliares
        Integer edad
        String provincia = ''
        BigDecimal ingresos                   // ingresos netos del hogar ($/mes)
        BigDecimal ingresosFormales = 0.0G    // sueldos y pensión
        BigDecimal ingresosNegocio = 0.0G     // ventas, comisiones y otros
        BigDecimal egresos                    // gasto familiar declarado, sin cuotas de deudas ($/mes)
        BigDecimal cuotaSfn = 0.0G            // cuotas vigentes en el sistema financiero
        BigDecimal activos = 0.0G
        BigDecimal pasivos = 0.0G
        boolean fortaleceActivos
        String garantia = 'NINGUNA'           // NINGUNA, A11, A12, A13, A16, A17
        BigDecimal valorGarantia = 0.0G
        int opsCanceladas
        Integer scoreBuro                     // null = el buró no tiene historial del socio (no se imputa: ADR 0008)
        BigDecimal pdBuro                     // si el buró no la entrega, se deriva del score
        BigDecimal deudaVencida = 0.0G
        int moraBuro24m
        Integer consultasBuro30d              // consultas al buró en los últimos 30 días; null = el buró no las informa
        boolean demandaJudicial
        boolean listasOk = true
        boolean identidadValidada = true
        int moraHistorica
        int antiguedadMeses
        int tiempoTrabajoMeses
        BigDecimal ahorro = 0.0G
        String peorCalificacion
        // Elegibilidad del Nanocrédito Digital v2 (SAD §4.4)
        boolean socioActivo = true            // activo en tb_socio y en el core bancario
        boolean consentimientoVigente = true  // autorización LOPDP firmada y vigente
        boolean moraVigenteInterna            // alguna operación propia con días de mora hoy
        // Controles alrededor del motor (EvaluacionServicio.evaluarMotor)
        boolean ingresoRespaldado = true      // hay un respaldo de ingresos validado por una persona
        BigDecimal exposicionPrevia = 0.0G    // saldo vigente del socio y sus otras solicitudes aprobadas o en comité
        // Parámetros institucionales versionados (PAR_VALOR): null = no definidos por la cooperativa
        boolean buroInformado = true          // false: la fuente no entregó datos; sus ceros no son un historial limpio
        boolean centralInformada = true
        BigDecimal capitalEconomico           // capital económico por unidad de exposición (RAROC completo)
        BigDecimal costoCapital               // costo del capital, hurdle rate anual (RAROC completo)
    }

    /**
     * Margen del pricing: con capital económico y costo del capital vigentes, el cargo de capital del RAROC completo
     * (capital × costo); sin ellos, el margen RAROC del módulo v15 como proxy (10 §A, A-03).
     */
    static Map margenRaroc(Entrada e, double proxy) {
        if (e.capitalEconomico != null && e.costoCapital != null) {
            return [margen: e.capitalEconomico.doubleValue() * e.costoCapital.doubleValue(), fuente: 'RAROC_COMPLETO',
                    nota: 'Margen = capital económico × costo del capital (parámetros institucionales versionados).']
        }
        [margen: proxy, fuente: 'PROXY_V15',
         nota: 'Pérdida esperada PD × LGD y margen RAROC como proxy; el RAROC completo (costo del capital × capital económico) espera los parámetros institucionales.']
    }

    /**
     * RAROC de la operación = (tasa − fondeo − gasto operativo − pérdida esperada) / capital económico, comparado con el
     * costo del capital (hurdle). Sin los parámetros institucionales no se calcula: el margen neto no es un RAROC.
     */
    static Map raroc(Entrada e, double margenNeto) {
        if (e.capitalEconomico == null || e.costoCapital == null || e.capitalEconomico.signum() <= 0) {
            return [raroc: null, costoCapital: e.costoCapital, capitalEconomico: e.capitalEconomico, superaCostoCapital: null]
        }
        double r = margenNeto / e.capitalEconomico.doubleValue()
        [raroc: dec(r, 5), costoCapital: e.costoCapital, capitalEconomico: e.capitalEconomico,
         superaCostoCapital: r + 0.000005d >= e.costoCapital.doubleValue()]
    }

    // ------------------------------------------------------------------ fórmulas financieras
    static BigDecimal cuotaFrancesa(BigDecimal monto, BigDecimal tasaAnual, int plazo) {
        double i = tasaAnual.doubleValue() / 100 / 12
        double c = i == 0 ? monto.doubleValue() / plazo : monto.doubleValue() * i / (1 - Math.pow(1 + i, -plazo))
        BigDecimal.valueOf(c).setScale(2, RoundingMode.HALF_UP)
    }

    static BigDecimal valorPresente(BigDecimal cuota, BigDecimal tasaAnual, int plazo) {
        double i = tasaAnual.doubleValue() / 100 / 12
        BigDecimal.valueOf(i == 0 ? cuota.doubleValue() * plazo : cuota.doubleValue() * (1 - Math.pow(1 + i, -plazo)) / i)
    }

    /** NPER: meses para pagar `monto` con `cuota` a la tasa anual (%); null si la cuota no cubre el interés. */
    static Integer plazoNecesario(BigDecimal monto, BigDecimal cuota, BigDecimal tasaAnual) {
        double i = tasaAnual.doubleValue() / 100 / 12, c = cuota.doubleValue(), m = monto.doubleValue()
        if (c <= 0 || c <= m * i) return null
        (int) Math.ceil(i == 0 ? m / c : -Math.log(1 - m * i / c) / Math.log(1 + i))
    }

    static double tnaDesdeTea(double tea) { 12 * (Math.pow(1 + tea, 1 / 12d) - 1) }

    /** PD del buró derivada del score con los puntos del módulo v15 (score 710 → 18 %, score 820 → 6,5 %). */
    static double pdDesdeScoreBuro(int score) { 1 / (1 + Math.exp(-(5.907d - 0.010455d * score))) }

    /** Una probabilidad estimada es un número entre 0 y 1, sin llegar a ninguno; cualquier otro valor no sirve para decidir. */
    static boolean pdValida(Object pd) {
        pd instanceof Number && ((Number) pd).doubleValue() > 0d && ((Number) pd).doubleValue() < 1d
    }

    /** El buró no tiene score ni PD del socio: ningún motor puede aprobarlo ni rechazarlo por riesgo (ADR 0008). */
    static boolean sinHistorialBuro(Entrada e) { !pdValida(e.pdBuro) && e.scoreBuro == null }

    /**
     * PD del buró: la entregada o la derivada del score. Sin historial es la propia PD interna, de modo que la mezcla
     * 60/40 da la PD interna y el buró no aporta nada; no se inventa un score.
     */
    static double pdDelBuro(Entrada e, double pdInterna) {
        pdValida(e.pdBuro) ? e.pdBuro.doubleValue() : e.scoreBuro != null ? pdDesdeScoreBuro(e.scoreBuro) : pdInterna
    }

    static int scoreDesdePd(double pd) {
        double q = Math.min(Math.max(pd, 0.0005d), 0.9995d)
        (int) Math.max(0, Math.min(1000, Math.round(500 + 72.13475d * Math.log((1 - q) / q))))
    }

    static BigDecimal truncarCentenas(BigDecimal v) { (v / 100G).setScale(0, RoundingMode.FLOOR) * 100G }

    double techoTna(String segmento, String subsegmento) {
        if (segmento != 'MICROCREDITO') return tnaDesdeTea(p.teaMaxima.CONSUMO)
        String s = (subsegmento ?: '').toLowerCase()
        tnaDesdeTea(s.contains('ampliada') ? p.teaMaxima.AMPLIADA : s.contains('simple') ? p.teaMaxima.SIMPLE : p.teaMaxima.MINORISTA)
    }

    /**
     * Tasa (%) ya redondeada a dos decimales sin pasar del techo legal: en el techo se redondea hacia abajo. Un tarifario que
     * por sí mismo supera el techo se conserva como piso y queda señalado en la evaluación (tarifaSuperaTecho).
     */
    private BigDecimal hastaElTecho(BigDecimal redondeada, Entrada e, BigDecimal piso = e.tasa) {
        BigDecimal techo = BigDecimal.valueOf(techoTna(e.segmento, e.subsegmento) * 100)
        piso > techo ? redondeada : redondeada.min(techo.setScale(2, RoundingMode.FLOOR))
    }

    double pisoInec(int cargasFamiliares) {
        int miembros = Math.max(1, Math.min(6, cargasFamiliares + 1))
        Math.round(p.canastaInec * FACTOR_INEC[miembros - 1] * 100) / 100d
    }

    /**
     * Garantía con la que se evalúa la operación. Solo un depósito a plazo fijo pignorable es autoliquidable (A17,
     * back-to-back si cubre el monto con margen de 10 %). En los productos con ahorro a la vista cuenta únicamente el encaje
     * que se retiene, sin exceder el saldo. En los demás, la garantía registrada con respaldo validado ([codigo, valor]);
     * lo que solo está declarado no puntúa: la garantía que se vaya a exigir se define en 4.3.
     */
    Map garantiaPropuesta(BigDecimal monto, Map producto, BigDecimal depositos, BigDecimal ahorroVista, Map respaldada = null) {
        if (conDepositoAPlazo(producto)) return [codigo: 'A17', valor: depositos ?: 0.0G]
        if (producto.requiereAhorro) {
            BigDecimal encaje = (monto * ENCAJE_AHORRO_PCT / 100G).setScale(2, RoundingMode.HALF_UP)
            return [codigo: 'NINGUNA', valor: encaje.min(ahorroVista ?: 0.0G)]
        }
        if (respaldada?.codigo) return [codigo: respaldada.codigo, valor: respaldada.valor as BigDecimal]
        [codigo: 'NINGUNA', valor: 0.0G]
    }

    /** Producto garantizado con el depósito a plazo fijo del socio (p. ej. Credit on Demand, hasta el 90 % del DPF). */
    static boolean conDepositoAPlazo(Map producto) {
        "${producto?.rangoVentas ?: ''} ${producto?.descripcion ?: ''}".toLowerCase().contains('plazo fijo')
    }

    // ------------------------------------------------------------------ GLM v15
    Map glm(Entrada e) {
        int s = e.segmento == 'MICROCREDITO' ? 1 : 0
        def b = { String k -> BETA[k][s] }
        if (e.ingresos <= 0) return [z: 10.5d, pd: 1 / (1 + Math.exp(-10.5d)), aportes: []]
        // Fuera de estos topes el modelo no extrapola: un dato desmesurado no puede llevar la PD a cero
        double antig = Math.min(e.tiempoTrabajoMeses / 12d, e.edad == null ? TOPE_ANTIGUEDAD_ANIOS : Math.min(TOPE_ANTIGUEDAD_ANIOS, Math.max(0, e.edad - 15) as double))
        double ingresos = Math.min(e.ingresos.doubleValue(), TOPE_INGRESOS)
        double deuda = Math.min(e.pasivos.doubleValue(), TOPE_DEUDA)
        int plazo = Math.min(e.plazo, TOPE_PLAZO)
        double edad = e.edad == null ? EDAD_NEUTRA : Math.min(e.edad, TOPE_EDAD)
        double civil = !e.estadoCivil ? (b('soltero') + b('divorciadoViudo')) / 2 :
                e.estadoCivil == 'SOLTERO' ? b('soltero') : e.estadoCivil in ['DIVORCIADO', 'VIUDO'] ? b('divorciadoViudo') : 0d
        boolean dual = e.ingresosFormales > 0 && e.ingresosNegocio > 0
        List<List> aportes = [
            ['Ingresos netos del hogar', String.format('$%,.2f', e.ingresos), b('ingresosMiles') * ingresos / 1000],
            ['Deuda actual', String.format('$%,.2f', e.pasivos), b('deudaMiles') * deuda / 1000],
            ['Plazo', "${e.plazo} meses".toString(), b('plazo') * plazo],
            ['Edad', e.edad == null ? SIN_DATO : "${e.edad} años".toString(), b('edad') * edad],
            ['Antigüedad en la actividad', String.format('%.1f años', antig), b('antiguedad') * antig],
            ['Estado civil', e.estadoCivil ?: SIN_DATO, civil],
            ['Perfil laboral', PERFILES[e.perfil], b("perfil${e.perfil}".toString())],
            ['Garantía', NOMBRE_GARANTIA[e.garantia], e.garantia == 'NINGUNA' ? 0d : b(e.garantia)],
            ['Créditos cancelados en la cooperativa', String.valueOf(e.opsCanceladas), b('opsCanceladas') * Math.min(e.opsCanceladas, 5)],
            ['Ingresos diversificados', dual ? 'Sí' : 'No', dual ? b('dual') : 0d],
        ]
        double z = b('intercepto') + (double) aportes.sum { List a -> (double) a[2] }
        [z: z, pd: 1 / (1 + Math.exp(-z)), aportes: aportes]
    }

    // ------------------------------------------------------------------ evaluación completa
    /** @param respuestaMl respuesta del servicio scoring-ml ({pd, modelo, factores}); null si no respondió. Sin una PD válida no se usa */
    Map evaluar(Entrada e, Map respuestaMl = null) {
        Map ml = pdValida(respuestaMl?.pd) ? respuestaMl : null
        boolean consumo = e.segmento != 'MICROCREDITO'
        String gar = e.garantia in PRELACION ? e.garantia : 'NINGUNA'
        e.garantia = gar
        boolean backToBack = gar == 'A17' && e.valorGarantia > 0 && e.monto <= e.valorGarantia * 0.9G

        // 3.2 Capacidad de pago y solvencia
        BigDecimal cuota = cuotaFrancesa(e.monto, e.tasa, e.plazo)
        double piso = pisoInec(e.cargasFamiliares)
        double gastoFamiliar = Math.max(e.egresos.doubleValue(), piso)
        double ingresoLiquido = e.ingresos.doubleValue() - gastoFamiliar - e.cuotaSfn.doubleValue()
        double factorCuota = consumo ? 0.6d : 0.5d
        double cuotaMaxima = Math.max(0d, Math.round(ingresoLiquido * factorCuota * 100) / 100d)
        double rci = ingresoLiquido > 0 ? cuota.doubleValue() / ingresoLiquido : 99d
        double activoProy = e.activos.doubleValue() + (e.fortaleceActivos ? e.monto.doubleValue() : 0d)
        double pasivoProy = e.pasivos.doubleValue() + e.monto.doubleValue()
        double endeud = activoProy > 0 ? pasivoProy / activoProy : 99d
        boolean capacidadOk = ingresoLiquido > 0 && cuota.doubleValue() <= cuotaMaxima

        Map<String, Boolean> filtros = [
            edad              : e.edad == null || (e.edad >= 18 && e.edad + e.plazo / 12.0d <= 75),
            capacidad         : capacidadOk,
            // SAD CU-3.1 «verificación de mora vigente»: la del sistema financiero y la de la propia cooperativa
            mora              : e.deudaVencida.compareTo(0.0G) == 0 && !e.demandaJudicial && !e.moraVigenteInterna,
            sobreendeudamiento: endeud <= ENDEUDAMIENTO_MAXIMO,
            listas            : e.listasOk,
            socioActivo       : e.socioActivo,
        ]

        // 3.3 PD interna (ML o GLM), PD del buró y PD maestra
        Map g = glm(e)
        double pdGlm = (double) g.pd
        Double pdMl = ml ? (ml.pd as double) : null
        double pdInterna = pdMl != null ? pdMl : pdGlm
        boolean sinBuro = sinHistorialBuro(e)
        double pdBuro = pdDelBuro(e, pdInterna)
        double pdMaestra = 0.6d * pdInterna + 0.4d * pdBuro
        double corte = p.apetitoMora * (consumo ? 1.625d : 1.95d)
        String estadistico = backToBack ? 'BACK_TO_BACK' : pdMaestra <= corte ? 'DENTRO_DE_APETITO' :
                pdMaestra <= corte + 0.02d ? 'CONDICIONADO' : 'EXCEDE_APETITO'

        // 3.4 Índice técnico de las 5 C's
        double antig = e.tiempoTrabajoMeses / 12d
        double cobertura = e.monto > 0 ? e.valorGarantia.doubleValue() / e.monto.doubleValue() : 0d
        Map<String, Double> c5 = [
            caracter   : acotar((1 - Math.min(pdBuro / 0.2d, 1d)) * 80 + Math.min(e.opsCanceladas, 5) * 4),
            capacidad  : !capacidadOk ? 0d :
                    Math.min(100d, Math.max(60d, (1 - (Math.max(0d, rci - 0.3d) / Math.max(0.01d, factorCuota - 0.3d)) * 0.4d) * 100)),
            capital    : endeud > ENDEUDAMIENTO_MAXIMO ? 0d : acotar((1 - (endeud / ENDEUDAMIENTO_MAXIMO) * 0.45d) * 100),
            colateral  : backToBack ? 100d : Math.min(100d, Math.min(cobertura / 1.25d, 1d) * 70 + PRELACION.indexOf(gar) * 6),
            condiciones: Math.min(100d, Math.min(antig / 5d, 1d) * 70 + (e.perfil in [1, 4] ? 30 : e.perfil == 3 ? 20 : 10)),
        ]
        Map<String, Double> pesos = [caracter: 0.25d, capacidad: 0.30d, capital: 0.20d, colateral: 0.15d, condiciones: 0.10d]
        double indice = (double) pesos.collect { k, w -> w * c5[k] }.sum()

        // Pricing RAROC en TNA
        double lgd = backToBack ? 0d : LGD[gar]
        double perdidaEsperada = pdMaestra * lgd
        Map margen = margenRaroc(e, p.margenRaroc)
        double tnaOptima = p.costoFondeo + p.gastoOperativo + perdidaEsperada + (margen.margen as double)      // pricing
        double techo = techoTna(e.segmento, e.subsegmento)
        double tarifa = e.tasa.doubleValue() / 100
        double tasaAplicable = Math.max(tarifa, Math.min(tnaOptima, techo))
        boolean cubreTasa = tasaAplicable + 0.000005d >= tnaOptima
        double margenNeto = tasaAplicable - p.costoFondeo - p.gastoOperativo - perdidaEsperada

        // 4.1 Veredicto maestro
        Map v = veredicto(filtros, sinBuro, backToBack, estadistico, indice, cubreTasa, tasaAplicable > tarifa + 0.000005d, e.monto)
        int score = scoreDesdePd(pdMaestra)
        List corteCat = CORTES.find { List c -> score >= (int) c[1] }

        List<Map> factores = ml?.factores ? (ml.factores as List<Map>).collect { Map f ->
            [factor: f.factor, valor: f.valor, aporte: f.aporte, efecto: f.efecto]
        } : (g.aportes as List<List>).collect { List a ->
            [factor: a[0], valor: a[1], aporte: Math.round((double) a[2] * 1000) / 1000.0d, efecto: ((double) a[2]) > 0 ? 'eleva el riesgo' : 'reduce el riesgo']
        }.sort { Map f -> -Math.abs((double) f.aporte) }

        BigDecimal tasaPct = BigDecimal.valueOf(tasaAplicable * 100)
        BigDecimal cuotaMax = BigDecimal.valueOf(cuotaMaxima)
        BigDecimal montoMaxPlazo = cuotaMaxima > 0 ? truncarCentenas(valorPresente(cuotaMax, tasaPct, e.plazo)) : 0.0G
        BigDecimal montoMaxTope = cuotaMaxima > 0 ? truncarCentenas(valorPresente(cuotaMax, tasaPct, p.plazoTope)) : 0.0G
        Integer plazoMinimo = plazoNecesario(e.monto, cuotaMax, tasaPct)
        String motivo = v.motivo as String
        if (!capacidadOk && cuotaMaxima > 0 && (!backToBack || sinBuro)) {
            motivo += String.format(' Alternativa: hasta $%,.2f a %d meses', montoMaxPlazo, e.plazo) +
                    (plazoMinimo != null && plazoMinimo <= p.plazoTope ? ", o el monto pedido a ${plazoMinimo} meses." : '.')
        }

        [
            metodologia  : 'KISS_GLM_V15',
            cuota        : cuota,
            rci          : dec(Math.min(rci, 99d), 4),
            endeudamiento: dec(Math.min(endeud, 99d), 4),
            flujo        : dec(ingresoLiquido - cuota.doubleValue(), 2),
            gastoFamiliar: dec(gastoFamiliar, 2),
            filtros      : filtros,
            superaFiltros: filtros.values().every(),
            pd           : dec(pdMaestra, 5),
            pdInterna    : dec(pdInterna, 5),
            pdBuro       : dec(pdBuro, 5),
            tasaRaroc    : hastaElTecho(dec(tasaAplicable * 100, 2), e),
            score        : score,
            categoria    : corteCat[0],
            puntoCorte   : corteCat[1],
            modelo       : (pdMl != null ? "${ml.modelo}+glm-v15".toString() : MODELO_GLM).take(40),
            factores     : factores,
            dictamen     : v.dictamen,
            motivo       : motivo,
            detalle      : [
                metodologia: 'KISS GLM v15.0 · pricing RAROC en TNA',
                veredicto  : v.veredicto,
                capacidad  : [ingresos: dec(e.ingresos, 2), gastoFamiliarDeclarado: dec(e.egresos, 2), pisoInec: dec(piso, 2),
                              gastoFamiliarEfectivo: dec(gastoFamiliar, 2), cuotasVigentes: dec(e.cuotaSfn, 2),
                              ingresoLiquido: dec(ingresoLiquido, 2), factorCuota: factorCuota, cuotaMaxima: dec(cuotaMaxima, 2),
                              cuota: cuota, cuotaSobreIngresoLiquido: dec(Math.min(rci, 99d), 4)],
                solvencia  : [activoProyectado: dec(activoProy, 2), pasivoProyectado: dec(pasivoProy, 2),
                              endeudamientoProyectado: dec(Math.min(endeud, 99d), 4), limite: ENDEUDAMIENTO_MAXIMO],
                riesgo     : [fuentePdInterna: pdMl != null ? 'XGBOOST' : 'GLM', pdInterna: dec(pdInterna, 5),
                              pdModeloMl: pdMl != null ? dec(pdMl, 5) : null, modeloMl: ml?.modelo, pdGlm: dec(pdGlm, 5),
                              pdBuro: dec(pdBuro, 5), fuentePdBuro: sinBuro ? 'SIN_HISTORIAL' : 'BURO',
                              pesos: [interna: sinBuro ? 1.0d : 0.6d, buro: sinBuro ? 0.0d : 0.4d],
                              pdMaestra: dec(pdMaestra, 5), corteApetito: dec(corte, 5),
                              dictamenEstadistico: estadistico],
                cincoC     : (c5.collectEntries { k, x -> [(k): [puntos: dec(x, 1), peso: pesos[k]]] }) +
                             [indice: dec(indice, 2), minimo: INDICE_5C_MINIMO,
                              perfil: indice >= 75 ? 'A (solvente)' : indice >= INDICE_5C_MINIMO ? 'B (viable)' : 'C (débil)'],
                pricing    : [garantia: gar, lgd: lgd, perdidaEsperada: dec(perdidaEsperada, 5), costoFondeo: p.costoFondeo,
                              gastoOperativo: p.gastoOperativo, margenRaroc: dec(margen.margen as double, 5), fuenteMargen: margen.fuente,
                              tnaOptima: dec(tnaOptima, 5),
                              tarifa: dec(tarifa, 5), techoLegal: dec(techo, 5), tasaAplicable: dec(tasaAplicable, 5),
                              cubreTnaOptima: cubreTasa, tarifaSuperaTecho: tarifa > techo + 0.00005d,
                              margenNeto: dec(margenNeto, 5), raroc: raroc(e, margenNeto), nota: margen.nota],
                oferta     : [montoMaximoAlPlazo: montoMaxPlazo, plazoMinimoViable: plazoMinimo, montoMaximoAlPlazoTope: montoMaxTope,
                              plazoTope: p.plazoTope],
            ],
        ]
    }

    private Map veredicto(Map<String, Boolean> f, boolean sinBuro, boolean backToBack, String estadistico, double indice,
                          boolean cubreTasa, boolean tasaAjustada, BigDecimal monto) {
        List<String> politica = [edad: 'edad', mora: 'mora', listas: 'listas', socioActivo: 'socio inactivo en la cooperativa']
                .findAll { String filtro, String texto -> f[filtro] == false }.values().toList()
        if (politica) {
            return [dictamen: 'RECHAZADO', veredicto: 'NEGADO POR POLÍTICA',
                    motivo  : "No supera los filtros de política: ${politica.join(', ')}.".toString()]
        }
        // Sin buró los filtros objetivos siguen rechazando, también con póliza; lo que dependa del riesgo lo decide una persona
        if (sinBuro && f.capacidad && f.sobreendeudamiento) {
            return [dictamen: 'SUJETO_VERIFICACION', veredicto: VEREDICTO_SIN_BURO, motivo: MOTIVO_SIN_BURO]
        }
        if (backToBack && !sinBuro) {
            return aprobar('APROBACIÓN AUTÓNOMA / BACK-TO-BACK PÓLIZA',
                    'Garantía autoliquidable: el monto no supera el 90 % de la póliza o depósito.', monto)
        }
        if (!f.capacidad || !f.sobreendeudamiento) {
            List<String> r = []
            if (!f.capacidad) r << 'la cuota supera la máxima permisible del ingreso líquido'
            if (!f.sobreendeudamiento) r << 'el endeudamiento proyectado supera el 70 %'
            return [dictamen: 'RECHAZADO', veredicto: 'NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD',
                    motivo  : "Negado por política financiera: ${r.join(' y ')}.".toString()]
        }
        boolean dentro = estadistico == 'DENTRO_DE_APETITO'
        boolean cincoC = indice >= INDICE_5C_MINIMO
        String i5 = String.format('5 C\'s de %.1f puntos', indice)
        if (dentro && cincoC && cubreTasa) {
            return aprobar('APROBACIÓN AUTÓNOMA / FÁBRICA DE CRÉDITO',
                    "PD maestra dentro del apetito de riesgo y ${i5}${tasaAjustada ? '; la tasa se ajusta a la TNA óptima por riesgo' : ''}.".toString(), monto)
        }
        if (dentro && cincoC) {
            return [dictamen: 'SUJETO_VERIFICACION', veredicto: 'APROBACIÓN CONDICIONADA A AJUSTE DE TASA (GERENCIA)',
                    motivo  : "Dentro del apetito y ${i5}, pero la TNA óptima supera el techo legal: reforzar la garantía.".toString()]
        }
        if (cincoC && cubreTasa) {
            return [dictamen: 'SUJETO_VERIFICACION', veredicto: 'VIABLE POR COMPENSACIÓN DE PRICING Y CAPACIDAD (GERENCIA / COMITÉ)',
                    motivo  : "La PD maestra excede el apetito, pero el pricing la compensa y ${i5}: decide el comité.".toString()]
        }
        // Cada motivo nombra solo lo que falló
        List<String> causas = []
        if (!dentro) causas << 'la PD maestra excede el apetito de riesgo'
        if (!cincoC) causas << "${i5} bajo el mínimo de 65".toString()
        if (cubreTasa) {
            return [dictamen: 'SUJETO_VERIFICACION', veredicto: 'COMITÉ DE CRÉDITO: RIESGO COMPENSADO POR PRICING (REFORZAR GARANTÍA / 5 C\'s)',
                    motivo  : "${enumerar(causas)}: el comité debe reforzar la garantía.".toString()]
        }
        [dictamen: 'RECHAZADO', veredicto: RECHAZO_RIESGO,
         motivo  : "${enumerar(causas + ['la TNA óptima supera el techo legal de la tasa'])}.".toString()]
    }

    /** «La primera, la segunda y la tercera». */
    private static String enumerar(List<String> partes) {
        String texto = partes.size() > 1 ? "${partes.init().join(', ')} y ${partes.last()}" : partes[0]
        texto[0].toUpperCase() + texto.substring(1)
    }

    private Map aprobar(String veredicto, String motivo, BigDecimal monto) {
        if (monto > p.umbralAutomatico) {
            return [dictamen: 'SUJETO_VERIFICACION', veredicto: veredicto,
                    motivo  : motivo + String.format(' El monto supera $%,.2f: lo resuelve el comité.', p.umbralAutomatico)]
        }
        [dictamen: 'APROBADO', veredicto: veredicto, motivo: motivo]
    }

    /**
     * 4.3 Condiciones: tasa del pricing (tarifario como piso, techo legal como tope) y garantía según la evaluada. Si la
     * cuota pasa la máxima permisible responde 422 con el monto que sí cabe (alternativa A del módulo v15): no baja el
     * monto por su cuenta, porque la oferta le llega al socio en cuanto se guarda.
     */
    Map condiciones(Map ev, Entrada e, Map producto, List<String> tiposBien) {
        Map det = ev.detalle as Map ?: [:]
        Map pr = det.pricing as Map
        boolean nano = MotorNanocredito.esNanocredito(producto)
        BigDecimal tasaPiso = nano ? MotorNanocredito.tasaPara(producto, e.perfil) : e.tasa
        BigDecimal tasa = pr ? [e.tasa, (pr.tasaAplicable as BigDecimal) * 100G].max() : e.tasa
        tasa = hastaElTecho(tasa.setScale(2, RoundingMode.CEILING), e, tasaPiso)
        BigDecimal monto = e.monto
        BigDecimal cuotaMax = (det.capacidad as Map)?.cuotaMaxima as BigDecimal
        if (nano) MotorNanocredito.validarOferta(ev, e, producto, tasa)
        boolean exento = det.riesgo?.dictamenEstadistico == 'BACK_TO_BACK' && !sinHistorialBuro(e)
        if (!nano && !exento && cuotaMax == null) throw ErrorNegocio.regla('No consta la cuota máxima de la evaluación.')
        if (!nano && !exento && cuotaFrancesa(monto, tasa, e.plazo) > cuotaMax) {
            BigDecimal maximo = [(producto.montoMinimo as BigDecimal), truncarCentenas(valorPresente(cuotaMax, tasa, e.plazo))].max()
            boolean cabe = cuotaFrancesa(maximo, tasa, e.plazo) <= cuotaMax
            throw ErrorNegocio.regla(String.format('La cuota de $%,.2f supera la capacidad de pago ($%,.2f). ', cuotaFrancesa(monto, tasa, e.plazo), cuotaMax) +
                    "A ${e.plazo} ${e.plazo == 1 ? 'mes' : 'meses'}" +
                    (cabe ? String.format(', el monto máximo es $%,.2f.', maximo) : ' no cabe ni con el monto mínimo del producto.'))
        }
        BigDecimal cuota = cuotaFrancesa(monto, tasa, e.plazo)
        String garantia
        String detalle
        BigDecimal encaje = 0.0G
        if (producto.requiereAhorro) {
            garantia = 'AHORRO_ENCAJE'; detalle = 'Encaje del 10 % en la cuenta de ahorros'; encaje = ENCAJE_AHORRO_PCT
        } else if (e.garantia == 'A17') {
            garantia = 'AHORRO_ENCAJE'; detalle = 'Pignoración del depósito a plazo fijo (hasta el 90 % de su valor)'
        } else if (e.garantia == 'A13' || (monto > p.umbralAutomatico && tiposBien.any { it in ['CASA', 'LOTE', 'DEPARTAMENTO', 'LOCAL'] })) {
            garantia = 'HIPOTECARIA'; detalle = 'Hipoteca abierta sobre el inmueble declarado'
        } else if (e.garantia == 'A12' || (monto > p.umbralAutomatico && 'VEHICULO' in tiposBien)) {
            garantia = 'PRENDARIA'; detalle = 'Prenda sobre el vehículo declarado'
        } else if (monto <= 3000.0G && !(e.garantia == 'A11' && e.valorGarantia > 0)) {
            garantia = 'SOBRE_FIRMAS'; detalle = 'Firma del deudor y cónyuge'
        } else if (monto <= p.umbralAutomatico) {
            garantia = 'GARANTE_PERSONAL'; detalle = 'Un garante personal con ingresos demostrables'
        } else {
            garantia = 'GARANTE_PERSONAL'; detalle = 'Dos garantes personales'
        }
        BigDecimal tea = BigDecimal.valueOf((Math.pow(1 + tasa.doubleValue() / 1200, 12) - 1) * 100).setScale(2, RoundingMode.HALF_UP)
        [monto: monto.setScale(2, RoundingMode.HALF_UP), plazo: e.plazo, tasa: tasa, tea: tea, cuota: cuota,
         garantia: garantia, detalle: detalle, encaje: encaje]
    }

    static double acotar(double x) { Math.max(0d, Math.min(100d, x)) }

    static BigDecimal dec(Object x, int escala) { new BigDecimal(x.toString()).setScale(escala, RoundingMode.HALF_UP) }
}
