package com.tasabcv.app

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Resultado tipado de evaluar una expresión de la calculadora. */
sealed interface CalcEvaluation {
    data class Success(val value: BigDecimal) : CalcEvaluation
    data object DivisionByZero : CalcEvaluation
    data object Invalid : CalcEvaluation
}

/**
 * Motor puro de la calculadora (sin Compose ni estado de interfaz).
 *
 * Expresión canónica: números con dígitos y coma decimal (`,`), operadores
 * ASCII `+`, `-`, `*`, `/` y sufijo `%`. Límites por número: 12 dígitos
 * enteros y 2 decimales; longitud máxima de la expresión: 64 caracteres.
 *
 * Evaluación con precedencia estándar (× ÷ antes que + −, asociativa por la
 * izquierda) y BigDecimal de alta precisión para multiplicación/división;
 * suma y resta exactas. El redondeo final a 2 decimales HALF_UP se aplica solo
 * al mostrar, convertir o consolidar. La división entre 0 devuelve un error
 * tipado ([CalcEvaluation.DivisionByZero]), nunca lanza excepción.
 *
 * Semántica de porcentaje (calculadora estándar):
 *  - Como factor de × o ÷, o suelto: número / 100 (50% = 0,5; 200×10% = 20;
 *    200÷10% = 2000).
 *  - Como primer término justo después de + o −: porcentaje del valor
 *    acumulado a la izquierda (200+10% = 220; 200−10% = 180;
 *    200+10%+10% = 242).
 *  - Si ese término tras +/− empieza con porcentaje y sigue con × o ÷, se
 *    aplica primero el porcentaje relativo y luego el resto
 *    (200+10%×2 = 240; 200−10%÷2 = 190).
 */
object CalculatorEngine {

    const val MAX_INT_DIGITS = 12
    const val MAX_DECIMALS = 2
    // 64 caracteres: holgura suficiente para operar sobre resultados derivados
    // enormes (p. ej. 12 dígitos × 12 dígitos convertidos a Bs) sin bloquear
    // operadores; el campo activo los muestra con autoajuste mínimo 18sp y
    // arrastre horizontal.
    const val MAX_EXPRESSION_LENGTH = 64

    /** Precisión de trabajo alta para × y ÷; el redondeo visible siempre es a 2 decimales. */
    private const val WORK_PRECISION = 24
    private val WORK_MC = MathContext(WORK_PRECISION, RoundingMode.HALF_UP)
    private val ZERO = BigDecimal.ZERO

    private data class Factor(val value: BigDecimal, val isPercent: Boolean)

    // -----------------------------------------------------------------------
    // Edición de la expresión canónica (teclas de la calculadora)
    // -----------------------------------------------------------------------

    /**
     * Añade un dígito al número final. Tras `0` reemplaza el cero inicial
     * (salvo `0,` ya con coma); respeta 12 enteros / 2 decimales y el largo
     * máximo. Tras `%` o si no cabe, ignora la tecla.
     */
    fun appendDigit(expression: String, digit: Char): String {
        if (digit !in '0'..'9') return expression
        if (expression.endsWith("%")) return expression

        val last = expression.lastOrNull()
        if (last != null && isOperator(last)) {
            val candidate = expression + digit
            return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
        }
        if (expression.isEmpty()) return digit.toString()

        val start = lastNumberStart(expression)
        val segment = expression.substring(start)
        val candidate = when {
            segment.contains(',') -> {
                val decimals = segment.substringAfter(',').length
                if (decimals >= MAX_DECIMALS) return expression
                expression + digit
            }
            segment == "0" -> expression.dropLast(1) + digit
            segment.length >= MAX_INT_DIGITS -> return expression
            else -> expression + digit
        }
        return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
    }

    /** Tecla `00`: añade dos ceros respetando los límites (equivale a pulsar 0 dos veces). */
    fun appendDoubleZero(expression: String): String {
        val once = appendDigit(expression, '0')
        return appendDigit(once, '0')
    }

    /**
     * Añade la coma decimal al número actual: solo si ese número no tiene
     * coma ya. Si el número aún no existe (expresión vacía o justo tras un
     * operador) inserta `0,`.
     */
    fun appendDecimal(expression: String): String {
        if (expression.endsWith("%")) return expression
        val last = expression.lastOrNull()
        if (last != null && isOperator(last)) {
            val candidate = expression + "0,"
            return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
        }
        if (expression.isEmpty()) return "0,"

        val start = lastNumberStart(expression)
        val segment = expression.substring(start)
        if (segment.contains(',')) return expression
        val candidate = expression + ","
        return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
    }

    /**
     * Añade o reemplaza el operador final. Si la expresión termina en coma
     * colgante la limpia antes (`12,` + `+` → `12+`). No se permite operador
     * al inicio ni tras un signo negativo suelto.
     */
    fun appendOperator(expression: String, op: Char): String {
        if (op !in "+-*/") return expression
        if (expression.isEmpty() || expression == "-") return expression

        var base = expression
        if (base.endsWith(",")) base = base.dropLast(1)
        if (base.isEmpty() || base == "-") return expression

        val candidate = if (isOperator(base.last())) {
            if (base.length == 1) return expression
            base.dropLast(1) + op
        } else {
            base + op
        }
        return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
    }

    /**
     * Añade `%` solo tras un número o una coma decimal colgante (que limpia:
     * `12,` + `%` → `12%`). No se permite tras otro `%` ni tras un operador.
     */
    fun appendPercent(expression: String): String {
        if (expression.isEmpty()) return expression
        val last = expression.last()
        if (last == '%' || isOperator(last)) return expression
        val candidate = when {
            last == ',' -> {
                val base = expression.dropLast(1)
                if (base.isEmpty() || base == "-") return expression
                base + "%"
            }
            last.isDigit() -> expression + "%"
            else -> return expression
        }
        return if (candidate.length <= MAX_EXPRESSION_LENGTH) candidate else expression
    }

    /** Borra el último carácter; un signo negativo suelto queda como expresión vacía. */
    fun backspace(expression: String): String {
        if (expression.isEmpty()) return ""
        val result = expression.dropLast(1)
        return if (result == "-") "" else result
    }

    // -----------------------------------------------------------------------
    // Evaluación y conversión BCV
    // -----------------------------------------------------------------------

    /**
     * Evalúa la expresión. Los operadores finales colgantes y las comas
     * finales se ignoran (`12+` vale 12; `12,` vale 12). Expresión vacía o
     * inválida devuelve [CalcEvaluation.Invalid].
     */
    fun evaluate(expression: String): CalcEvaluation {
        val normalized = stripTrailingIncomplete(expression) ?: return CalcEvaluation.Invalid

        val factors = ArrayList<Factor>()
        val operators = ArrayList<Char>()
        var index = 0

        fun parseFactor(): Factor? {
            var negative = false
            if (index < normalized.length && normalized[index] == '-') {
                negative = true
                index++
            }
            val intStart = index
            while (index < normalized.length && normalized[index].isDigit()) index++
            if (index == intStart) return null

            val token = StringBuilder()
            if (negative) token.append('-')
            token.append(normalized, intStart, index)
            if (index < normalized.length && normalized[index] == ',') {
                index++
                val decStart = index
                while (index < normalized.length && normalized[index].isDigit()) index++
                if (index == decStart) return null
                token.append('.')
                token.append(normalized, decStart, index)
            }
            var isPercent = false
            if (index < normalized.length && normalized[index] == '%') {
                isPercent = true
                index++
            }
            val value = try {
                BigDecimal(token.toString())
            } catch (_: NumberFormatException) {
                return null
            }
            return Factor(value, isPercent)
        }

        val first = parseFactor() ?: return CalcEvaluation.Invalid
        factors.add(first)
        while (index < normalized.length) {
            val op = normalized[index]
            if (!isOperator(op)) return CalcEvaluation.Invalid
            index++
            val factor = parseFactor() ?: return CalcEvaluation.Invalid
            operators.add(op)
            factors.add(factor)
        }

        var accumulator: BigDecimal? = null
        var factorIndex = 0
        while (factorIndex < factors.size) {
            var groupEnd = factorIndex
            while (groupEnd < operators.size &&
                (operators[groupEnd] == '*' || operators[groupEnd] == '/')
            ) {
                groupEnd++
            }

            val leadingOp = if (factorIndex == 0) null else operators[factorIndex - 1]
            val relativePercent = leadingOp != null &&
                (leadingOp == '+' || leadingOp == '-') &&
                factors[factorIndex].isPercent

            var value: BigDecimal = if (relativePercent) {
                val base = accumulator ?: return CalcEvaluation.Invalid
                // Porcentaje relativo al acumulado: base × número / 100.
                base.multiply(factors[factorIndex].value, WORK_MC).movePointLeft(2)
            } else {
                factorValue(factors[factorIndex])
            }

            var k = factorIndex + 1
            while (k <= groupEnd) {
                val right = factorValue(factors[k])
                when (operators[k - 1]) {
                    '*' -> value = value.multiply(right, WORK_MC)
                    '/' -> {
                        if (right.compareTo(ZERO) == 0) return CalcEvaluation.DivisionByZero
                        value = value.divide(right, WORK_MC)
                    }
                    else -> return CalcEvaluation.Invalid
                }
                k++
            }

            accumulator = if (factorIndex == 0) {
                value
            } else {
                when (leadingOp) {
                    '-' -> accumulator!!.subtract(value)
                    else -> accumulator!!.add(value)
                }
            }
            factorIndex = groupEnd + 1
        }

        return CalcEvaluation.Success(accumulator ?: return CalcEvaluation.Invalid)
    }

    /**
     * Convierte un valor en divisa a bolívares (multiplicar) o de bolívares a
     * divisa (dividir) usando BigDecimal.valueOf(rate) y alta precisión;
     * redondea a 2 decimales HALF_UP solo al final.
     */
    fun convert(value: BigDecimal, rate: Double, fromBase: Boolean): BigDecimal {
        if (!rate.isFinite() || rate <= 0.0) return round2(ZERO)
        val rateDecimal = BigDecimal.valueOf(rate)
        val converted = if (fromBase) {
            value.multiply(rateDecimal, WORK_MC)
        } else {
            value.divide(rateDecimal, WORK_MC)
        }
        return round2(converted)
    }

    /** Redondeo visible a 2 decimales HALF_UP (sin los errores binarios de Double). */
    fun round2(value: BigDecimal): BigDecimal =
        value.setScale(2, RoundingMode.HALF_UP)

    /**
     * Resultado compacto para consolidar con `=`: hasta 2 decimales,
     * sin ceros finales sobrantes (`20`, `12,5`, `12,55`), coma decimal.
     */
    fun compact(value: BigDecimal): String {
        val rounded = round2(value)
        if (rounded.compareTo(ZERO) == 0) return "0"
        return rounded.stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /** Número canónico con exactamente 2 decimales y coma (`3650,00`), sin miles. */
    fun rawTwoDecimals(value: BigDecimal): String =
        round2(value).toPlainString().replace('.', ',')

    // -----------------------------------------------------------------------
    // Utilidades internas de edición
    // -----------------------------------------------------------------------

    private fun isOperator(char: Char): Boolean =
        char == '+' || char == '-' || char == '*' || char == '/'

    /**
     * Índice donde empieza el último número de la expresión (sin incluir un
     * signo negativo inicial, que se conserva como prefijo).
     */
    private fun lastNumberStart(expression: String): Int {
        var idx = expression.length - 1
        while (idx >= 1) {
            if (isOperator(expression[idx])) return idx + 1
            idx--
        }
        return if (expression.startsWith("-")) 1 else 0
    }

    /**
     * Limpia operadores y comas finales colgantes para la vista previa y `=`.
     * Devuelve null si no queda una expresión evaluable o hay caracteres
     * fuera del alfabeto canónico.
     */
    private fun stripTrailingIncomplete(expression: String): String? {
        if (expression.isEmpty()) return null
        for (char in expression) {
            val allowed = char.isDigit() || char == ',' || char == '%' || isOperator(char)
            if (!allowed) return null
        }
        var s = expression
        while (s.isNotEmpty()) {
            when (s.last()) {
                '+', '*', '/', ',' -> s = s.dropLast(1)
                '-' -> if (s.length > 1) s = s.dropLast(1) else return null
                else -> break
            }
        }
        if (s.isEmpty() || s == "-") return null
        return s
    }

    private fun factorValue(factor: Factor): BigDecimal =
        if (factor.isPercent) factor.value.movePointLeft(2) else factor.value
}
