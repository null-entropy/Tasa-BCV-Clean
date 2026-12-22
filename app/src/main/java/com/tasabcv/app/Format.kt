package com.tasabcv.app

import java.text.NumberFormat
import java.util.Locale

/**
 * Utilidades de formato compartidas entre la UI y el widget.
 * Sin java.time: compatible con minSdk 24 sin desugaring.
 */
object Format {

    private val veLocale = Locale("es", "VE")

    private val numberFormat: NumberFormat = NumberFormat.getNumberInstance(veLocale).apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 2
    }

    /** Solo el número, agrupado es-VE, 2 decimales (sin prefijo). */
    @Synchronized
    fun number(value: Double): String = numberFormat.format(value)

    /**
     * Entrada del usuario a Double: en Venezuela los puntos son miles y las comas decimales.
     */
    fun parseUserInput(raw: String): Double? {
        if (raw.isBlank()) return null

        val trimmed = raw.trim()
        val sanitized = if (trimmed.endsWith(',') || trimmed.endsWith('.')) {
            trimmed.dropLast(1)
        } else {
            trimmed
        }

        if (sanitized.isEmpty()) return null

        val normalized = sanitized.replace(".", "").replace(",", ".")
        return normalized.toDoubleOrNull()
    }

    /**
     * Formatea una fecha ISO (con o sin hora/offset) a "dd/MM/yyyy".
     * Extrae y valida `yyyy-MM-dd` del prefijo sin usar java.time (API 24+
     * seguro): dígitos, separadores, mes 1..12 y día real del mes (bisiesto
     * incluido). [unavailable] es el texto localizado si falta o no es válida.
     */
    fun fecha(iso: String, unavailable: String): String {
        if (iso.isBlank()) return unavailable
        val (anio, mes, dia) = parseFechaDia(iso) ?: return unavailable
        return String.format(Locale.US, "%02d/%02d/%04d", dia, mes, anio)
    }

    /**
     * Extrae y valida una fecha `yyyy-MM-dd` del prefijo de [iso] (AAAA-MM-DD,
     * mes 1..12 y día válido del mes, años bisiestos incluidos). Devuelve
     * (año, mes, día) o null. Sin `java.time` (minSdk 24).
     */
    internal fun parseFechaDia(iso: String): Triple<Int, Int, Int>? {
        val fecha = iso.take(10)
        if (fecha.length != 10 || fecha[4] != '-' || fecha[7] != '-') return null
        for (i in 0 until 10) {
            if (i == 4 || i == 7) continue
            if (!fecha[i].isDigit()) return null
        }
        val anio = fecha.substring(0, 4).toIntOrNull() ?: return null
        val mes = fecha.substring(5, 7).toIntOrNull() ?: return null
        val dia = fecha.substring(8, 10).toIntOrNull() ?: return null
        if (anio !in 1..9999 || mes !in 1..12) return null
        val daysInMonth = when (mes) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            else -> if ((anio % 4 == 0 && anio % 100 != 0) || anio % 400 == 0) 29 else 28
        }
        if (dia !in 1..daysInMonth) return null
        return Triple(anio, mes, dia)
    }
}
