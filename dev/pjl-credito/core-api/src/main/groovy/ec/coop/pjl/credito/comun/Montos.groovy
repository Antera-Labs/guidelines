package ec.coop.pjl.credito.comun

import groovy.transform.CompileStatic

import java.util.regex.Pattern

/**
 * Único lector de los montos, decimales, enteros e identificadores que envía el cliente, como número o como texto.
 * El formato se comprueba antes de construir u operar el BigDecimal: sin exponentes, con cifras y decimales
 * acotados. Lo que no cumple responde 422 con el nombre del campo. Un valor ausente (null) se devuelve como null:
 * quien llama decide si es obligatorio.
 */
@CompileStatic
final class Montos {

    static final int DECIMALES = 2
    /** Decimales de PAR_VALOR.VALOR, NUMBER(14,6). */
    static final int DECIMALES_PARAMETRO = 6
    private static final int LARGO_MAXIMO = 20
    /** Cifras enteras de la columna más ancha con dinero, NUMBER(14,2). */
    private static final int CIFRAS_MONTO = 12
    private static final int CIFRAS_LONG = 18
    private static final Pattern DECIMAL = ~/-?[0-9]{1,20}(\.[0-9]{1,20})?/

    private Montos() {}

    static BigDecimal leer(Object valor, String campo, int decimales = DECIMALES, boolean admiteNegativo = false, int cifras = CIFRAS_MONTO) {
        decimal(valor, campo, decimales, admiteNegativo, cifras)
    }

    static Integer entero(Object valor, String campo, int maximo = Integer.MAX_VALUE) {
        BigDecimal n = decimal(valor, campo, DECIMALES, false, CIFRAS_MONTO)
        if (n == null) return null
        if (n > BigDecimal.valueOf((long) maximo)) throw fueraDeRango(campo)
        try {
            return n.intValueExact()
        } catch (ArithmeticException ignored) {
            throw ErrorNegocio.regla("El dato «${campo}» debe ser un número entero válido.")
        }
    }

    static Long identificador(Object valor, String campo) {
        decimal(valor, campo, 0, false, CIFRAS_LONG)?.longValueExact()
    }

    private static BigDecimal decimal(Object valor, String campo, int decimales, boolean admiteNegativo, int cifras) {
        if (valor == null) return null
        BigDecimal n = valor instanceof CharSequence ? deTexto(valor.toString().trim(), campo) : deNumero(valor, campo)
        if (n.scale() > decimales) n = n.stripTrailingZeros()   // 112.000 son 112 dólares, sin decimales de más
        // precision y scale no expanden el número
        if (n.scale() > decimales) {
            throw ErrorNegocio.regla(decimales ? "El dato «${campo}» admite hasta ${decimales} decimales." : "El dato «${campo}» debe ser un número entero válido.")
        }
        if (n.precision() - n.scale() > cifras) throw fueraDeRango(campo)
        if (!admiteNegativo && n.signum() < 0) throw ErrorNegocio.regla("El dato «${campo}» no puede ser negativo.")
        n.scale() < 0 ? n.setScale(0) : n
    }

    private static BigDecimal deTexto(String texto, String campo) {
        if (texto.length() > LARGO_MAXIMO) throw fueraDeRango(campo)
        if (!DECIMAL.matcher(texto).matches()) throw noNumerico(campo)
        new BigDecimal(texto)
    }

    private static BigDecimal deNumero(Object valor, String campo) {
        if (valor instanceof Double || valor instanceof Float) {
            double d = ((Number) valor).doubleValue()
            if (Double.isNaN(d) || Double.isInfinite(d)) throw fueraDeRango(campo)
            return BigDecimal.valueOf(d).stripTrailingZeros()   // el lector de JSON entrega 3000.0 y 3000.10 como Double
        }
        if (valor instanceof BigDecimal) return (BigDecimal) valor
        if (valor instanceof BigInteger) {
            if (((BigInteger) valor).bitLength() >= Long.SIZE) throw fueraDeRango(campo)
            return new BigDecimal((BigInteger) valor)
        }
        if (valor instanceof Number) return BigDecimal.valueOf(((Number) valor).longValue())
        throw noNumerico(campo)
    }

    private static ErrorNegocio noNumerico(String campo) { ErrorNegocio.regla("El dato «${campo}» debe ser un número, sin letras ni exponentes.") }

    private static ErrorNegocio fueraDeRango(String campo) { ErrorNegocio.regla("El dato «${campo}» tiene demasiadas cifras.") }
}
