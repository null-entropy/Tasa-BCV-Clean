package com.tasabcv.app

/**
 * Formateo visual puro de la calculadora (sin Compose): agrupa la parte
 * entera de cada número con puntos de miles y muestra los operadores con
 * los signos tipográficos `−`, `×`, `÷` y `%`.
 */

/** Agrupa una parte entera de solo dígitos con puntos de miles (1.234.567). */
private fun groupThousands(digits: String): String {
    if (digits.length <= 3) return digits
    val firstGroup = digits.length % 3
    val result = StringBuilder(digits.length + digits.length / 3)
    var index = 0
    if (firstGroup > 0) {
        result.append(digits.substring(0, firstGroup))
        index = firstGroup
    }
    while (index < digits.length) {
        if (result.isNotEmpty()) result.append('.')
        result.append(digits.substring(index, index + 3))
        index += 3
    }
    return result.toString()
}

/**
 * Muestra una expresión canónica para el campo activo: agrupa los miles de
 * CADA número y cambia los operadores ASCII por `+`, `−`, `×`, `÷`, `%`.
 * La coma decimal y una coma final colgante se conservan tal cual.
 */
fun formatExpressionForDisplay(expression: String): String {
    if (expression.isEmpty()) return ""
    val out = StringBuilder(expression.length + 4)
    var index = 0
    while (index < expression.length) {
        val char = expression[index]
        when {
            char.isDigit() -> {
                val start = index
                while (index < expression.length && expression[index].isDigit()) index++
                out.append(groupThousands(expression.substring(start, index)))
                if (index < expression.length && expression[index] == ',') {
                    out.append(',')
                    index++
                    while (index < expression.length && expression[index].isDigit()) {
                        out.append(expression[index])
                        index++
                    }
                }
            }
            char == '-' -> {
                out.append('−')
                index++
            }
            char == '*' -> {
                out.append('×')
                index++
            }
            char == '/' -> {
                out.append('÷')
                index++
            }
            else -> {
                out.append(char)
                index++
            }
        }
    }
    return out.toString()
}

/**
 * Formatea un número canónico (coma decimal, sin puntos de miles) con
 * agrupación de miles para mostrar o copiar: el derivado llega siempre con
 * 2 decimales (`3.650,00`); un resultado compacto conserva sus decimales
 * (`12,5`, `20`). El signo negativo se muestra con `−`.
 */
fun formatDerived(raw: String): String = formatNumberForDisplay(raw)

/**
 * Formatea un número canónico con agrupación de miles para mostrar o copiar
 * (nombre genérico para resultados compactos); [formatDerived] delega en esta
 * función.
 */
fun formatNumberForDisplay(raw: String): String {
    if (raw.isEmpty()) return ""
    val negative = raw.startsWith("-")
    val body = if (negative) raw.substring(1) else raw
    val commaIndex = body.indexOf(',')
    val intPart = if (commaIndex >= 0) body.substring(0, commaIndex) else body
    val decPart = if (commaIndex >= 0) body.substring(commaIndex + 1) else null
    val grouped = groupThousands(intPart.ifEmpty { "0" })
    return buildString {
        if (negative) append('−')
        append(grouped)
        if (decPart != null) {
            append(',')
            append(decPart)
        }
    }
}
