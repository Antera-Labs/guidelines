package ec.coop.pjl.credito.control

import static ec.coop.pjl.credito.control.MotorScoring.dec

/**
 * Backtesting del Nanocrédito Digital con las fórmulas de la hoja «Backtesting_Nano» del módulo v2, sobre operaciones
 * maduras: por nivel compara la PD estimada con la mora real y la pérdida esperada con la real (razón A/E), y aparte
 * mide el enfoque «mujer cabeza de hogar». Solo informa: no recalibra ni cambia decisiones.
 *
 *   EL esperada  = monto × PD × LGD            pérdida real = monto × mora × LGD
 *   margen real  = monto × (TNA − fondeo − gasto operativo) × plazo / 12 − pérdida real
 */
class BacktestingNano {

    static final double AE_CALIBRADO = 1.10d, AE_ALERTA = 1.15d

    /** @param ops filas con monto, plazoMeses, tna, pd, puntaje, lgd, cabezaHogar y mora (1/0) */
    static Map calcular(List<Map> ops, Map producto) {
        Map p = MotorNanocredito.parametros(producto)
        List<Map> niveles = (p.niveles as List<Map>).sort(false) { Map n -> -(n.puntaje_min as int) }
        Map pricing = p.pricing as Map
        double costos = (pricing.costo_fondeo as double) + (pricing.gasto_operativo_digital as double)
        List<Map> filas = ops.collect { Map o ->
            double monto = o.monto as double, lgd = o.lgd as double, mora = o.mora as double
            double perdida = monto * mora * lgd
            [nivel: niveles.find { (o.puntaje as int) >= (it.puntaje_min as int) }?.nivel ?: 'RECHAZO', cabezaHogar: o.cabezaHogar as boolean,
             monto: monto, pd: o.pd as double, mora: mora, esperada: monto * (o.pd as double) * lgd, real: perdida,
             margen: monto * ((o.tna as double) - costos) * (o.plazoMeses as int) / 12 - perdida]
        }
        List<Map> porNivel = niveles*.nivel.collect { n -> [nivel: n] + resumen(filas.findAll { it.nivel == n }) }
        Map total = resumen(filas)
        [producto: producto.idProducto, niveles: porNivel, total: total,
         cabezaHogar: [true, false].collect { c -> [cabezaHogar: c] + resumen(filas.findAll { it.cabezaHogar == c }) },
         diagnostico: diagnostico(total, porNivel)]
    }

    private static Map resumen(List<Map> f) {
        double esperada = suma(f, 'esperada'), real = suma(f, 'real')
        double pd = f ? suma(f, 'pd') / f.size() : 0d, mora = f ? suma(f, 'mora') / f.size() : 0d
        [operaciones: f.size(), monto: dec(suma(f, 'monto'), 2), pdEstimada: dec(pd, 6), moraReal: dec(mora, 6), desvioPd: dec(mora - pd, 6),
         perdidaEsperada: dec(esperada, 4), perdidaReal: dec(real, 4), razonAE: esperada > 0 ? dec(real / esperada, 5) : 0.0G,
         margenReal: dec(suma(f, 'margen'), 4)]
    }

    private static double suma(List<Map> f, String campo) { f.inject(0d) { double a, Map x -> a + (x[campo] as double) } as double }

    private static Map diagnostico(Map total, List<Map> porNivel) {
        if (!total.operaciones) return [codigo: 'SIN_DATOS', mensaje: 'Aún no hay operaciones maduras para el backtesting.']
        double ae = total.razonAE as double
        List<Double> mora = porNivel.collect { it.moraReal as double }
        boolean monotono = (1..<mora.size()).every { int i -> mora[i - 1] <= mora[i] }
        if (ae <= AE_CALIBRADO && monotono) return [codigo: 'CALIBRADO', mensaje: String.format('Bien calibrado y monótono (A/E %.2f).', ae)]
        if (ae > AE_ALERTA) return [codigo: 'SUBESTIMA_PERDIDA', mensaje: String.format('Subestima la pérdida (A/E %.2f): revisar el corte del puntaje o la LGD.', ae)]
        [codigo: 'REVISAR_MONOTONIA', mensaje: 'Revisar el orden de la mora entre los niveles Oro, Plata y Bronce.']
    }
}
