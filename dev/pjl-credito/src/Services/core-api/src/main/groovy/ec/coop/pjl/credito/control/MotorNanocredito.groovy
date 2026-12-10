package ec.coop.pjl.credito.control

import org.springframework.stereotype.Component

import static ec.coop.pjl.credito.control.MotorScoring.cuotaFrancesa
import static ec.coop.pjl.credito.control.MotorScoring.dec
import static ec.coop.pjl.credito.control.MotorScoring.pdDesdeScoreBuro
import static ec.coop.pjl.credito.control.MotorScoring.scoreDesdePd
import static ec.coop.pjl.credito.control.MotorScoring.valorPresente

/**
 * Nanocrédito digital v2 (módulo «Scoring Nanocrédito Digital v2» de la cooperativa): originación 100 % digital de
 * $50 a $520 y de 1 a 6 meses. Filtros duros, puntaje 0-100, cupos escalonados Oro / Plata / Bronce, contraoferta
 * automática y pricing RAROC propio. La identidad se valida contra el Registro Civil (KYC del SAD v7, sin biometría).
 * «Mujer cabeza de hogar» se aproxima con sexo F, sin cónyuge (soltera, divorciada o viuda) y al menos una carga.
 */
@Component
class MotorNanocredito {

    static final String SUBSEGMENTO = 'Nanocrédito digital'
    static final String MODELO = 'nano-digital-v2'
    static final BigDecimal MONTO_MIN = 50.0G, MONTO_MAX = 520.0G
    static final int PLAZO_MAX = 6
    /** Techos del módulo: consumo para dependientes formales, microcrédito para el resto (TNA). */
    static final BigDecimal TNA_CONSUMO = 15.60G, TNA_MICRO = 25.12G
    static final double FONDEO = 0.065d, GASTO_OPERATIVO_DIGITAL = 0.042d, MARGEN_RAROC = 0.025d
    static final List<Map> NIVELES = [
        [nivel: 'ORO', minimo: 85, cupo: 520.0G, plazo: 6, pd: 0.032d, factorFlujo: 0.18G],
        [nivel: 'PLATA', minimo: 72, cupo: 300.0G, plazo: 4, pd: 0.065d, factorFlujo: 0.20G],
        [nivel: 'BRONCE', minimo: 58, cupo: 150.0G, plazo: 3, pd: 0.11d, factorFlujo: 0.20G],
    ]

    static boolean esNanocredito(Map producto) { producto?.subsegmento == SUBSEGMENTO }

    static BigDecimal tasaPara(int perfil) { perfil == 1 ? TNA_CONSUMO : TNA_MICRO }

    Map evaluar(MotorScoring.Entrada e) {
        BigDecimal tasa = tasaPara(e.perfil)
        BigDecimal cuota = cuotaFrancesa(e.monto, tasa, e.plazo)
        double ingreso = e.ingresos.doubleValue()
        double rci = ingreso > 0 ? cuota.doubleValue() / ingreso : 99d
        double carga = ingreso > 0 ? (e.cuotaSfn.doubleValue() + cuota.doubleValue()) / ingreso : 99d
        double pdBuro = e.pdBuro != null ? e.pdBuro.doubleValue() : pdDesdeScoreBuro(e.scoreBuro)
        boolean buroLimpio = e.moraBuro24m <= 30 && !e.demandaJudicial && e.peorCalificacion != 'E' && e.deudaVencida.compareTo(0.0G) == 0
        boolean rango = e.monto >= MONTO_MIN && e.monto <= MONTO_MAX && e.plazo >= 1 && e.plazo <= PLAZO_MAX

        Map<String, Boolean> filtros = [
            edad              : e.edad >= 21 && e.edad <= 70,
            capacidad         : rci <= 0.25d,
            mora              : buroLimpio,
            sobreendeudamiento: carga <= 0.60d,
            listas            : e.listasOk && e.identidadValidada,
        ] as Map<String, Boolean>

        // Puntaje 0-100
        int ptsBuro = (pdBuro <= 0.04d ? 40 : pdBuro <= 0.08d ? 30 : pdBuro <= 0.14d ? 18 : 10)
        int ptsCapacidad = rci <= 0.12d ? 30 : rci <= 0.18d ? 22 : rci <= 0.25d ? 12 : 0
        double anios = e.tiempoTrabajoMeses / 12d
        String estabilidad = e.perfil in [1, 4] ? 'FORMAL' : e.perfil in [3, 5] ? 'MICROEMPRESARIO' : 'INFORMAL'
        int ptsEstabilidad = estabilidad == 'FORMAL' ? (anios >= 1 ? 20 : 14) : estabilidad == 'MICROEMPRESARIO' ? (anios >= 2 ? 16 : 12) : (anios >= 2 ? 12 : 8)
        boolean cabezaHogar = e.sexo == 'F' && e.estadoCivil in ['SOLTERO', 'DIVORCIADO', 'VIUDO'] && e.cargasFamiliares > 0
        int ptsInclusion = (e.identidadValidada ? 5 : 0) + (cabezaHogar ? 5 : 0)
        int puntaje = ptsBuro + ptsCapacidad + ptsEstabilidad + ptsInclusion
        Map nivel = NIVELES.find { puntaje >= (it.minimo as int) }

        // Cupo: el menor entre el del nivel y el que soporta el flujo
        BigDecimal cupo = 0.0G
        int plazoOferta = e.plazo
        if (nivel) {
            plazoOferta = Math.min(e.plazo, nivel.plazo as int)
            BigDecimal cuotaFlujo = e.ingresos * (nivel.factorFlujo as BigDecimal)
            BigDecimal cupoFlujo = valorPresente(cuotaFlujo, tasa, plazoOferta).setScale(0, java.math.RoundingMode.HALF_UP)
            cupo = [nivel.cupo as BigDecimal, cupoFlujo, e.monto].min()
        }

        String dictamen, motivo, veredicto
        List<String> fallidos = filtros.findAll { !it.value }.keySet().toList()
        if (!rango) {
            dictamen = 'RECHAZADO'; veredicto = 'FUERA DEL ALCANCE DEL NANOCRÉDITO'
            motivo = 'El nanocrédito digital es de $50 a $520 y de 1 a 6 meses.'
        } else if (fallidos) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR FILTRO DURO'
            motivo = "No supera los filtros duros del nanocrédito: ${fallidos.join(', ')}.".toString()
        } else if (!nivel) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR PUNTAJE'
            motivo = "Puntaje ${puntaje} bajo el corte mínimo de 58.".toString()
        } else if (cupo < MONTO_MIN) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR CAPACIDAD'
            motivo = String.format('El flujo solo soporta $%,.2f, menos que el mínimo de $50.', cupo)
        } else if (cupo < e.monto || plazoOferta < e.plazo) {
            dictamen = 'APROBADO'; veredicto = 'CONTRAOFERTA AUTOMÁTICA'
            motivo = String.format('Nivel %s (%d puntos): contraoferta de $%,.2f a %d meses.', nivel.nivel, puntaje, cupo, plazoOferta)
        } else {
            dictamen = 'APROBADO'; veredicto = 'APROBADO AUTOMÁTICO'
            motivo = String.format('Nivel %s (%d puntos): aprobado automáticamente.', nivel.nivel, puntaje)
        }

        double pdNivel = nivel ? (nivel.pd as double) : 0.22d
        double pd = 0.5d * pdNivel + 0.5d * pdBuro
        double lgd = e.perfil == 1 ? 0.65d : 0.75d
        double tnaOptima = FONDEO + GASTO_OPERATIVO_DIGITAL + pd * lgd + MARGEN_RAROC
        int score = scoreDesdePd(pd)
        List corte = MotorScoring.CORTES.find { List c -> score >= (int) c[1] }
        List<Map> factores = [
            ['Buró de crédito', String.format('PD %.1f %%', pdBuro * 100), ptsBuro, 40],
            ['Capacidad de pago', String.format('cuota/ingreso %.1f %%', rci * 100), ptsCapacidad, 30],
            ['Estabilidad laboral', String.format('%s, %.1f años', estabilidad.toLowerCase(), anios), ptsEstabilidad, 20],
            ['Arraigo e inclusión', cabezaHogar ? 'mujer cabeza de hogar' : 'identidad validada', ptsInclusion, 10],
        ].collect { List f ->
            double aporte = Math.round(((f[3] as int) / 2d - (f[2] as int)) / 10d * 1000) / 1000d  // menos puntos → más riesgo
            [factor: f[0], valor: "${f[1]} · ${f[2]}/${f[3]} pts".toString(), aporte: aporte, efecto: aporte > 0 ? 'eleva el riesgo' : 'reduce el riesgo']
        }.sort { Map f -> -Math.abs((double) f.aporte) }

        [
            metodologia  : 'NANOCREDITO_DIGITAL_V2',
            cuota        : cuota,
            rci          : dec(Math.min(rci, 99d), 4),
            endeudamiento: dec(Math.min(carga, 99d), 4),
            flujo        : dec(ingreso - e.egresos.doubleValue() - e.cuotaSfn.doubleValue() - cuota.doubleValue(), 2),
            gastoFamiliar: dec(e.egresos, 2),
            filtros      : filtros,
            superaFiltros: rango && !fallidos,
            pd           : dec(pd, 5),
            score        : score,
            categoria    : corte[0],
            puntoCorte   : corte[1],
            modelo       : MODELO,
            factores     : factores,
            dictamen     : dictamen,
            motivo       : motivo,
            oferta       : dictamen == 'APROBADO' ? [monto: cupo, plazo: plazoOferta, tasa: tasa] : null,
            detalle      : [
                metodologia: 'Nanocrédito digital v2 · cupos escalonados',
                veredicto  : veredicto,
                puntaje    : [buro: ptsBuro, capacidad: ptsCapacidad, estabilidad: ptsEstabilidad, inclusion: ptsInclusion,
                              total: puntaje, nivel: nivel?.nivel ?: 'RECHAZO', mujerCabezaHogar: cabezaHogar],
                cupo       : [nivel: nivel?.cupo, plazoNivel: nivel?.plazo, final: cupo, plazo: plazoOferta],
                capacidad  : [ingresos: dec(e.ingresos, 2), cuota: cuota, cuotaSobreIngreso: dec(Math.min(rci, 99d), 4),
                              cargaFinancieraTotal: dec(Math.min(carga, 99d), 4)],
                riesgo     : [pdNivel: pdNivel, pdBuro: dec(pdBuro, 5), pdMaestra: dec(pd, 5)],
                pricing    : [lgd: lgd, perdidaEsperada: dec(pd * lgd, 5), costoFondeo: FONDEO, gastoOperativo: GASTO_OPERATIVO_DIGITAL,
                              margenRaroc: MARGEN_RAROC, tnaOptima: dec(tnaOptima, 5), tasaAplicable: dec(tasa / 100G, 5),
                              cubreTnaOptima: tasa / 100G >= tnaOptima],
            ],
        ]
    }
}
