package ec.coop.pjl.credito.control

import static ec.coop.pjl.credito.control.MotorScoring.cuotaFrancesa
import static ec.coop.pjl.credito.control.MotorScoring.dec
import static ec.coop.pjl.credito.control.MotorScoring.pdDelBuro
import static ec.coop.pjl.credito.control.MotorScoring.scoreDesdePd
import static ec.coop.pjl.credito.control.MotorScoring.sinHistorialBuro
import static ec.coop.pjl.credito.control.MotorScoring.valorPresente

import ec.coop.pjl.credito.comun.ErrorNegocio
import org.springframework.stereotype.Component

/**
 * Producto 25 · Nanocrédito Digital v2 (SAD v2.3.0 §4.4 / ADR 0009), originación digital con validación
 * de cédula + código dactilar (Filtro 4 — Knock-Out) y biometría local WebAuthn/FIDO2 en dispositivo.
 *
 *  Elegibilidad (knock-out, §4.4)  socio activo, cédula y código dactilar validados en el Registro Civil,
 *                                   sin mora vigente (buró y operaciones propias), sin alertas PLA/FT,
 *                                   consentimiento LOPDP vigente (verificado con biometría local o fallback OTP)
 *                                   y antigüedad mínima cumplida; más los filtros duros del módulo v2 (edad,
 *                                   capacidad, carga financiera)
 *  Puntaje y niveles               puntaje 0-100 del módulo «Scoring Nanocrédito Digital v2» → Oro / Plata / Bronce
 *  Score híbrido                   PD maestra = 0,60 · PD interna (PD del nivel) + 0,40 · PD del buró (SAD §4.3)
 *  Condiciones automáticas         monto máximo, plazo y tasa por nivel, parametrizados en Oracle
 *                                   (tb_producto_credito.parametros_json del Producto 25): este motor no los fija.
 *
 * Parámetros institucionales pendientes (NULL en Oracle): si la antigüedad mínima no está definida el filtro no se
 * puede verificar y el caso va a verificación manual (zona gris) en lugar de aprobarse solo; nunca se inventa el valor.
 * Sin historial en el buró faltan 40 de los 100 puntos: el puntaje no es comparable con el corte ni con los niveles, así que
 * no hay nivel, PD, score, categoría ni TNA óptima (quedan sin valor) y el caso va a verificación manual (ADR 0008).
 * «Mujer cabeza de hogar» se aproxima con sexo F, sin cónyuge y al menos una carga familiar (módulo v2).
 */
@Component
class MotorNanocredito {

    static final String SUBSEGMENTO = 'Nanocrédito digital'
    /** Modelo con la combinación 60/40 del SAD v2.1.0 (el módulo v2 original combinaba 50/50: «nano-digital-v2»). */
    static final String MODELO = 'nano-digital-v2-h6040'
    /** Evaluación sin PD determinada: distingue en Oracle las filas cuyos indicadores de riesgo no existen. */
    static final String MODELO_SIN_PD = 'nano-digital-v2-sin-pd'
    static final String MOTIVO_SIN_PD = 'El buró no tiene historial del socio: la PD no se puede determinar y el caso requiere verificación manual.'
    /** Único rechazo del nanocrédito que depende del puntaje: el comité puede aprobarlo si el socio lo impugna. */
    static final String RECHAZO_PUNTAJE = 'RECHAZO POR PUNTAJE'
    static final double PESO_INTERNA = 0.60d, PESO_BURO = 0.40d
    /** Módulo v2, dimensión «Buró externo»: −5 puntos con más de 3 consultas en los últimos 30 días. */
    static final int MAX_CONSULTAS_30D = 3, PENALIZACION_CONSULTAS = 5

    static boolean esNanocredito(Map producto) { producto?.subsegmento == SUBSEGMENTO }

    /** Reglas del Producto 25 leídas de Oracle (v_tarifario.parametros_json). */
    static Map parametros(Map producto) {
        Map p = producto?.parametrosJson instanceof Map ? (Map) producto.parametrosJson : null
        if (!p?.niveles) throw new IllegalStateException('El Producto 25 no tiene sus parámetros en Oracle (tb_producto_credito.parametros_json).')
        if (!((p.niveles as List<Map>)*.pd_nivel + [p.pd_sin_nivel]).every { MotorScoring.pdValida(it) }) {
            throw new IllegalStateException('El Producto 25 tiene en Oracle una PD que no está entre 0 y 1 (tb_producto_credito.parametros_json).')
        }
        p
    }

    /** Tasa por perfil: dependientes formales con la tasa de consumo, el resto con la de microcrédito (Oracle). */
    static BigDecimal tasaPara(Map producto, int perfil) {
        Map p = parametros(producto)
        new BigDecimal((perfil == 1 ? p.tasa_dependiente_formal : p.tasa_otros_perfiles).toString()).setScale(2, java.math.RoundingMode.HALF_UP)
    }

    /** Capital en USD, con el mismo plazo y redondeo del módulo v2. */
    private static BigDecimal porFlujo(BigDecimal ingresos, BigDecimal tasa, int plazo, Map nivel) {
        BigDecimal cuota = ingresos * new BigDecimal(nivel.factor_flujo.toString())
        valorPresente(cuota, tasa, Math.min(plazo, nivel.plazo_max as int)).setScale(0, java.math.RoundingMode.HALF_UP)
    }

    /** Cuotas máximas que admiten los filtros del producto: por cuota/ingreso y por carga financiera total. */
    private static Map<String, BigDecimal> topesDeCuota(MotorScoring.Entrada e, Map filtros) {
        [capacidad         : e.ingresos * new BigDecimal(filtros.cuota_ingreso_max.toString()),
         sobreendeudamiento: e.ingresos * new BigDecimal(filtros.carga_financiera_max.toString()) - e.cuotaSfn]
    }

    /** Mayor capital en USD enteros cuya cuota, ya redondeada al centavo, no supera {@code tope}. */
    private static BigDecimal porCuota(BigDecimal tope, BigDecimal tasa, int plazo) {
        BigDecimal cuota = tope.setScale(2, java.math.RoundingMode.FLOOR)
        if (cuota <= 0) return 0.0G
        BigDecimal capital = valorPresente(cuota, tasa, plazo).setScale(0, java.math.RoundingMode.FLOOR)
        cuotaFrancesa(capital + 1, tasa, plazo) <= cuota ? capital + 1 : capital
    }

    /** CU-4.2 y CU-4.3 conservan el límite evaluado y comprueban el plazo y la cuota de la oferta. */
    static void validarOferta(Map ev, MotorScoring.Entrada e, Map producto, BigDecimal tasa) {
        Map det = ev.detalle as Map
        // Sin nivel decide el comité y el tope es el flujo: sin historial en el buró, o un rechazo por puntaje que el socio impugnó
        boolean porPuntaje = det?.veredicto == RECHAZO_PUNTAJE
        boolean sinNivel = ev.modelo == MODELO_SIN_PD || porPuntaje
        BigDecimal limite = (sinNivel ? det?.cupo?.flujo : det?.cupo?.final) as BigDecimal
        if (!porPuntaje && (limite == null || limite <= 0)) throw ErrorNegocio.regla('No hay capacidad por flujo acreditada para el Nanocrédito.')

        Map p = parametros(producto)
        List<Map> niveles = p.niveles as List<Map>
        if (!sinNivel) {
            niveles = niveles.findAll { it.nivel == det.puntaje?.nivel }
            if (!niveles || e.plazo > (det.cupo.plazoNivel as int)) throw ErrorNegocio.regla('El plazo excede el permitido por el nivel evaluado.')
        }
        BigDecimal actual = niveles.collect { porFlujo(e.ingresos, tasa, e.plazo, it) }.max()
        limite = porPuntaje ? actual : limite.min(actual)
        if (e.monto > limite) throw ErrorNegocio.regla("El Nanocrédito admite hasta USD ${limite} por flujo y cupo al plazo indicado.")

        if (cuotaFrancesa(e.monto, tasa, e.plazo) > topesDeCuota(e, p.filtros as Map).values().min()) {
            throw ErrorNegocio.regla('La cuota o la carga financiera excede la capacidad de pago.')
        }
    }

    Map evaluar(MotorScoring.Entrada e, Map producto) {
        Map p = parametros(producto)
        Map fp = p.filtros as Map
        Map pricing = p.pricing as Map
        List<Map> niveles = (p.niveles as List<Map>).sort { Map n -> -(n.puntaje_min as int) }
        BigDecimal montoMin = producto.montoMinimo as BigDecimal, montoMax = producto.montoMaximo as BigDecimal
        int plazoMax = producto.plazoMaximoMeses as int
        Integer antiguedadMinima = producto.antiguedadMinimaMeses as Integer

        BigDecimal tasa = tasaPara(producto, e.perfil)
        BigDecimal cuota = cuotaFrancesa(e.monto, tasa, e.plazo)
        double ingreso = e.ingresos.doubleValue()
        double rci = ingreso > 0 ? cuota.doubleValue() / ingreso : 99d
        double carga = ingreso > 0 ? (e.cuotaSfn.doubleValue() + cuota.doubleValue()) / ingreso : 99d
        boolean sinBuro = sinHistorialBuro(e)
        boolean buroLimpio = e.moraBuro24m <= (fp.mora_buro_max_dias as int) && !e.demandaJudicial &&
                e.peorCalificacion != 'E' && e.deudaVencida.compareTo(0.0G) == 0
        boolean rango = e.monto >= montoMin && e.monto <= montoMax && e.plazo >= 1 && e.plazo <= plazoMax

        Map<String, BigDecimal> topes = topesDeCuota(e, fp)

        // Elegibilidad del SAD §4.4 + filtros duros del módulo v2
        Map<String, Boolean> filtros = [
            edad              : e.edad == null || e.edad >= (fp.edad_min as int) && e.edad <= (fp.edad_max as int),
            capacidad         : cuota <= topes.capacidad,
            mora              : buroLimpio && !e.moraVigenteInterna,
            sobreendeudamiento: cuota <= topes.sobreendeudamiento,
            listas            : e.listasOk,
            identidad         : e.identidadValidada,
            socioActivo       : e.socioActivo,
        ] as Map<String, Boolean>
        Boolean antiguedadOk = antiguedadMinima == null ? null : e.antiguedadMeses >= antiguedadMinima

        // Puntaje 0-100 (módulo v2)
        boolean muchasConsultas = (e.consultasBuro30d ?: 0) > MAX_CONSULTAS_30D   // sin dato del buró no se penaliza
        double pdBuroPuntaje = pdDelBuro(e, 1d)
        int ptsBuro = sinBuro ? 0 : (pdBuroPuntaje <= 0.04d ? 40 : pdBuroPuntaje <= 0.08d ? 30 : pdBuroPuntaje <= 0.14d ? 18 : 10) - (muchasConsultas ? PENALIZACION_CONSULTAS : 0)
        int ptsCapacidad = rci <= 0.12d ? 30 : rci <= 0.18d ? 22 : rci <= 0.25d ? 12 : 0
        double anios = e.tiempoTrabajoMeses / 12d
        String estabilidad = e.perfil in [1, 4] ? 'FORMAL' : e.perfil in [3, 5] ? 'MICROEMPRESARIO' : 'INFORMAL'
        int ptsEstabilidad = estabilidad == 'FORMAL' ? (anios >= 1 ? 20 : 14) : estabilidad == 'MICROEMPRESARIO' ? (anios >= 2 ? 16 : 12) : (anios >= 2 ? 12 : 8)
        // null = falta el sexo o el estado civil y sin él no se sabe: vale el punto medio de 0 a 5 (2,5; el puntaje es entero, así que 3)
        boolean descartada = e.cargasFamiliares <= 0 || (e.sexo && e.sexo != 'F') || (e.estadoCivil && !(e.estadoCivil in ['SOLTERO', 'DIVORCIADO', 'VIUDO']))
        Boolean cabezaHogar = descartada ? false : e.sexo && e.estadoCivil ? true : null
        int ptsInclusion = (e.identidadValidada ? 5 : 0) + (cabezaHogar == null ? 3 : cabezaHogar ? 5 : 0)
        int puntaje = ptsBuro + ptsCapacidad + ptsEstabilidad + ptsInclusion
        // Como la hoja (E29), un knock-out no tiene nivel: su PD interna es la de «sin nivel»
        boolean elegible = rango && e.consentimientoVigente && filtros.values().every()
        Map nivel = elegible && !sinBuro && puntaje >= (p.puntaje_corte as int) ? niveles.find { puntaje >= (it.puntaje_min as int) } : null

        // Cupo: el menor entre el del nivel, el que soporta el flujo y el pedido
        def flujoCon = { Map n -> porFlujo(e.ingresos, tasa, e.plazo, n) }
        BigDecimal cupo = 0.0G, cupoFlujo = null, cupoCarga = null
        int plazoOferta = e.plazo
        if (nivel) {
            plazoOferta = Math.min(e.plazo, nivel.plazo_max as int)
            cupo = [new BigDecimal(nivel.monto_max.toString()).setScale(2), flujoCon(nivel), e.monto].min()
            // Un plazo más corto sube la cuota: si la oferta ya no cabe en los límites, se ofrece el capital que sí cabe
            BigDecimal tope = topes.values().min()
            if (cuotaFrancesa(cupo, tasa, plazoOferta) > tope) cupo = cupoCarga = porCuota(tope, tasa, plazoOferta)
        } else if (sinBuro && elegible) {
            // Sin nivel, la capacidad se mide con el nivel más favorable: si ni ese alcanza el mínimo, ningún dato del buró lo cambiaría
            cupoFlujo = niveles.collect(flujoCon).max()
            cupo = [cupoFlujo, e.monto].min()
        }

        String dictamen, motivo, veredicto
        List<String> fallidos = filtros.findAll { !it.value }.keySet().toList()
        if (!e.consentimientoVigente) {
            // Revocar o dejar vencer la autorización no es un motivo de rechazo: el caso espera
            dictamen = 'SUJETO_VERIFICACION'; veredicto = 'SIN AUTORIZACIÓN VIGENTE'
            motivo = 'El socio no tiene una autorización de datos vigente: el caso no se decide hasta que la firme.'
        } else if (!rango) {
            dictamen = 'RECHAZADO'; veredicto = 'FUERA DEL ALCANCE DEL NANOCRÉDITO'
            motivo = String.format('El Nanocrédito Digital es de $%,.2f a $%,.2f y de 1 a %d meses.', montoMin, montoMax, plazoMax)
        } else if (fallidos) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR ELEGIBILIDAD'
            motivo = "No cumple la elegibilidad del Nanocrédito: ${fallidos.join(', ')}.".toString()
        } else if (!nivel && !sinBuro) {
            dictamen = 'RECHAZADO'; veredicto = RECHAZO_PUNTAJE
            motivo = "Puntaje ${puntaje} bajo el corte mínimo de ${p.puntaje_corte}.".toString()
        } else if (cupo < montoMin) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR CAPACIDAD'
            motivo = cupoCarga == null ? String.format('El flujo solo soporta $%,.2f, menos que el mínimo de $%,.2f.', cupo, montoMin)
                    : String.format('Con sus otras cuotas, la capacidad de pago solo soporta $%,.2f a %d meses (plazo máximo del nivel %s), menos que el mínimo de $%,.2f.',
                        cupo, plazoOferta, nivel.nivel, montoMin)
        } else if (antiguedadOk == false) {
            dictamen = 'RECHAZADO'; veredicto = 'RECHAZO POR ELEGIBILIDAD'
            motivo = "No cumple la antigüedad mínima de ${antiguedadMinima} meses como socio.".toString()
        } else if (sinBuro) {
            dictamen = 'SUJETO_VERIFICACION'; veredicto = MotorScoring.VEREDICTO_SIN_BURO
            motivo = MOTIVO_SIN_PD
        } else if (antiguedadOk == null) {
            dictamen = 'SUJETO_VERIFICACION'; veredicto = 'ZONA GRIS: PARÁMETRO INSTITUCIONAL PENDIENTE'
            motivo = 'La antigüedad mínima del Producto 25 no está parametrizada en Oracle: el caso requiere verificación manual.'
        } else if (cupo < e.monto || plazoOferta < e.plazo) {
            dictamen = 'APROBADO'; veredicto = 'CONTRAOFERTA AUTOMÁTICA'
            motivo = String.format('Nivel %s (%d puntos): contraoferta de $%,.2f a %d meses.', nivel.nivel, puntaje, cupo, plazoOferta) +
                    (cupoCarga == null ? '' : ' El monto se ajustó a la capacidad de pago con el plazo del nivel.')
        } else {
            dictamen = 'APROBADO'; veredicto = 'APROBADO AUTOMÁTICO'
            motivo = String.format('Nivel %s (%d puntos): aprobado automáticamente.', nivel.nivel, puntaje)
        }

        // pd_sin_nivel es la PD de quien no alcanza el corte; sin buró no se sabe si lo alcanza, así que no hay PD
        Double pdInterna = sinBuro ? null : nivel ? (nivel.pd_nivel as double) : (p.pd_sin_nivel as double)
        Double pdBuro = sinBuro ? null : pdDelBuro(e, pdInterna)
        Double pd = sinBuro ? null : PESO_INTERNA * pdInterna + PESO_BURO * pdBuro
        Map lgdP = p.lgd as Map
        double lgd = e.perfil == 1 ? (lgdP.dependiente_formal as double) : (lgdP.otros_perfiles as double)
        double fondeo = pricing.costo_fondeo as double, gasto = pricing.gasto_operativo_digital as double
        Map m = MotorScoring.margenRaroc(e, pricing.margen_raroc as double)
        double margen = m.margen as double
        Double tnaOptima = sinBuro ? null : fondeo + gasto + pd * lgd + margen
        Double margenNeto = sinBuro ? null : tasa.doubleValue() / 100 - fondeo - gasto - pd * lgd
        Integer score = sinBuro ? null : scoreDesdePd(pd)
        List corte = sinBuro ? null : MotorScoring.CORTES.find { List c -> score >= (int) c[1] }
        def red = { Double x -> x == null ? null : dec(x, 5) }
        List<List> dimensiones = [
            ['Buró de crédito', sinBuro ? '' : String.format('PD %.1f %%', pdBuro * 100) + (muchasConsultas ? ", ${e.consultasBuro30d} consultas en 30 días" : ''), ptsBuro, 40],
            ['Capacidad de pago', String.format('cuota/ingreso %.1f %%', rci * 100), ptsCapacidad, 30],
            ['Estabilidad laboral', String.format('%s, %.1f años', estabilidad.toLowerCase(), anios), ptsEstabilidad, 20],
            ['Arraigo e inclusión', cabezaHogar == null ? MotorScoring.SIN_DATO : cabezaHogar ? 'mujer cabeza de hogar' : 'identidad validada', ptsInclusion, 10],
        ].findAll { List f -> !(sinBuro && f[0] == 'Buró de crédito') }                       // sin dato no hay aporte
        List<Map> factores = dimensiones.collect { List f ->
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
            pd           : red(pd),
            pdInterna    : red(pdInterna),
            pdBuro       : red(pdBuro),
            tasaRaroc    : tasa,
            score        : score,
            categoria    : corte?.get(0),
            puntoCorte   : corte?.get(1),
            modelo       : sinBuro ? MODELO_SIN_PD : MODELO,
            factores     : factores,
            dictamen     : dictamen,
            motivo       : motivo,
            oferta       : dictamen == 'APROBADO' ? [monto: cupo, plazo: plazoOferta, tasa: tasa] : null,
            detalle      : [
                metodologia: 'Nanocrédito Digital v2 · Producto 25 · niveles Oro/Plata/Bronce (parámetros en Oracle)',
                veredicto  : veredicto,
                elegibilidad: filtros + [consentimiento: e.consentimientoVigente, antiguedadMinima: antiguedadOk == null ? 'NO_PARAMETRIZADA' : antiguedadOk],
                puntaje    : [buro: ptsBuro, consultasBuro30d: e.consultasBuro30d == null ? 'NO_INFORMADO' : e.consultasBuro30d, capacidad: ptsCapacidad, estabilidad: ptsEstabilidad, inclusion: ptsInclusion,
                              total: puntaje, nivel: nivel?.nivel ?: (dictamen == 'RECHAZADO' ? 'RECHAZO' : 'SIN_NIVEL'), mujerCabezaHogar: cabezaHogar] + (sinBuro ? [maximo: dimensiones.sum { it[3] as int }] : [:]),
                cupo       : [nivel: nivel?.monto_max, plazoNivel: nivel?.plazo_max, final: sinBuro ? null : cupo, plazo: plazoOferta] +
                              (sinBuro ? [flujo: cupoFlujo] : [:]) + (cupoCarga == null ? [:] : [cargaFinanciera: cupoCarga, cuotaMaxima: dec(topes.values().min(), 2)]),
                capacidad  : [ingresos: dec(e.ingresos, 2), cuota: cuota, cuotaSobreIngreso: dec(Math.min(rci, 99d), 4),
                              cargaFinancieraTotal: dec(Math.min(carga, 99d), 4)],
                riesgo     : [fuentePdInterna: sinBuro ? 'NO_DETERMINADA' : 'NIVEL_NANOCREDITO', pdNivel: red(pdInterna), pdInterna: red(pdInterna),
                              pdBuro: red(pdBuro), fuentePdBuro: sinBuro ? 'SIN_HISTORIAL' : 'BURO', pdMaestra: red(pd),
                              pesos: sinBuro ? null : [interna: PESO_INTERNA, buro: PESO_BURO]],
                pricing    : [lgd: lgd, perdidaEsperada: sinBuro ? null : dec(pd * lgd, 5), costoFondeo: fondeo, gastoOperativo: gasto,
                              margenRaroc: dec(margen, 5), fuenteMargen: m.fuente, tnaOptima: red(tnaOptima), tasaAplicable: dec(tasa / 100G, 5),
                              cubreTnaOptima: sinBuro ? null : tasa / 100G >= tnaOptima, margenNeto: red(margenNeto),
                              raroc: sinBuro ? null : MotorScoring.raroc(e, margenNeto), nota: m.nota],
            ],
        ]
    }
}
