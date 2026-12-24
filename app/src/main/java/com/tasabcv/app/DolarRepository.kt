package com.tasabcv.app

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

/** Resultado mínimo de un GET: el JSON del cuerpo y el código de respuesta (0 = error de conexión). */
private class RespuestaHttp(val json: JSONObject?, val codigo: Int)

data class DolarRate(
    val promedio: Double,
    val fechaActualizacion: String,
    val fuente: String,
    val previousPromedio: Double? = null
)

sealed class DolarResult {
    data class Success(val rate: DolarRate) : DolarResult()
    data class Error(val errorMessage: String, val cachedRate: DolarRate?) : DolarResult()
}

/**
 * Repositorio: proveedor único dolarapi.com + caché por moneda.
 * Cada actualización pide la tasa VIGENTE y la ANTERIOR (historial diario del
 * proveedor): el delta funciona desde la instalación nueva, sin depender de
 * tener caché del día anterior. Sin cadena de proveedores: una sola fuente.
 */
class DolarRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * "Saludo" de la app ante el proveedor. El número de versión se toma SIEMPRE
     * del instalable (PackageManager) de forma diferida (solo cuando realmente
     * se consulta la red): una sola fuente de verdad y cero trabajo al leer caché.
     */
    private val userAgent: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildUserAgent(appContext)
    }

    /**
     * Obtiene SOLO la tasa vigente de la moneda y la persiste de inmediato.
     * Si la fecha publicada coincide con la guardada y hay un previous válido
     * en caché, se conserva sin red; si la fecha cambió (o no hay previous) se
     * guarda la tasa nueva SIN previous (se elimina la clave vieja) para no
     * heredar otra fecha. El histórico se busca después en segundo plano con
     * [fetchPreviousRate] + [applyPreviousIfCurrent].
     */
    fun fetchCurrentRate(currency: String): DolarResult {
        val endpoint = if (currency == "EUR") ENDPOINT_DOLARAPI_EUR else ENDPOINT_DOLARAPI_USD
        val rate = fetchDolarApi(endpoint)
        if (rate != null) {
            val saved = synchronized(cacheLock) {
                val newDatePrefix = rate.fechaActualizacion.take(10)
                val cachedDatePrefix = prefs.getString(keyFecha(currency), null)?.take(10)
                val cachedPrevious = readDouble(keyPrevious(currency))?.takeIf { isSane(it) }
                // Ambos prefijos deben ser fechas reales (año >= 2000): una fecha
                // guardada inválida nunca cuenta como el mismo día publicado.
                val samePublishedDate = parseFechaDia(newDatePrefix) != null &&
                    cachedDatePrefix != null &&
                    parseFechaDia(cachedDatePrefix) != null &&
                    newDatePrefix == cachedDatePrefix
                val previous = if (samePublishedDate && cachedPrevious != null) {
                    cachedPrevious
                } else {
                    null
                }
                // saveCache devuelve la tasa RESUELTA: cero relecturas de
                // caché tras un fetch exitoso.
                saveCache(currency, rate.copy(previousPromedio = previous))
            }
            return DolarResult.Success(saved)
        }
        return DolarResult.Error(
            appContext.getString(R.string.repository_offline_error),
            getCachedRate(currency)
        )
    }

    /**
     * Tasa del día publicado inmediatamente antes (historial diario), con tope
     * TOTAL de espera [PREV_TOTAL_BUDGET_MS] para todo el retroceso. Devuelve
     * null si no se pudo obtener (el chip queda «—» y se reintentará) o si
     * [shouldContinue] deja de ser true (búsqueda cancelada de forma cooperativa).
     */
    fun fetchPreviousRate(
        currency: String,
        fechaActualizacion: String,
        shouldContinue: () -> Boolean = { true }
    ): Double? {
        if (!shouldContinue()) return null
        // Reloj monótono: un atraso del reloj de pared no alarga la espera.
        val deadline = SystemClock.elapsedRealtime() + PREV_TOTAL_BUDGET_MS
        return fetchPrevious(currency, fechaActualizacion, deadline, shouldContinue)
    }

    /**
     * Persiste el previous SOLO si la tasa/fecha vigente en caché sigue siendo
     * exactamente la que originó la búsqueda (así un resultado viejo nunca
     * pisa una tasa más nueva). Devuelve la tasa actualizada o null si ya no
     * aplica.
     */
    fun applyPreviousIfCurrent(
        currency: String,
        fechaEsperada: String,
        promedioEsperado: Double,
        previous: Double
    ): DolarRate? = synchronized(cacheLock) {
        if (!isSane(previous)) return null
        val currentPromedio = readDouble(keyPromedio(currency)) ?: return null
        val currentFecha = prefs.getString(keyFecha(currency), null) ?: return null
        if (currentFecha != fechaEsperada ||
            !sameRate(currentPromedio, promedioEsperado)
        ) {
            return null
        }
        val fuente = prefs.getString(keyFuente(currency), FUENTE) ?: FUENTE
        prefs.edit().putString(keyPrevious(currency), previous.toString()).apply()
        DolarRate(currentPromedio, currentFecha, fuente, previous)
    }

    fun getCachedRate(currency: String): DolarRate? = synchronized(cacheLock) {
        val promedio = readDouble(keyPromedio(currency))
        if (promedio == null || !isSane(promedio)) {
            null
        } else {
            val fecha = prefs.getString(keyFecha(currency), "") ?: ""
            val fuente = prefs.getString(keyFuente(currency), FUENTE) ?: FUENTE
            val previousPromedio = readDouble(keyPrevious(currency))?.takeIf { isSane(it) }
            DolarRate(promedio, fecha, fuente, previousPromedio)
        }
    }

    /** Marca temporal (ms) del último fetch exitoso de una moneda; 0 si nunca. */
    private fun getCacheTimeMillis(currency: String): Long =
        prefs.getLong(keyCacheTime(currency), 0L)

    /** El menor `cache_time` entre USD y EUR; 0 si alguna moneda aún no tiene caché. */
    fun getLastSuccessfulFetchMillis(): Long = synchronized(cacheLock) {
        minOf(getCacheTimeMillis("USD"), getCacheTimeMillis("EUR"))
    }

    /**
     * Tasa vigente: body mínimo (~200 bytes) leído directo y parseado con
     * [JSONObject], con sanity check y fecha publicada válida obligatoria.
     */
    private fun fetchDolarApi(endpoint: String): DolarRate? {
        val json = descargarJson(endpoint, TIMEOUT_MS).json ?: return null
        return try {
            if (!json.has("promedio")) return null
            val value = json.getDouble("promedio")
            if (!isSane(value)) return null
            val fechaActualizacion = json.optString("fechaActualizacion")
            // Sin `fechaActualizacion` válida (año >= 2000) la respuesta es
            // inválida: se rechaza y no se persiste nada.
            if (parseFechaDia(fechaActualizacion) == null) return null
            DolarRate(
                promedio = value,
                fechaActualizacion = fechaActualizacion,
                fuente = FUENTE
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Tasa del día publicado inmediatamente ANTES del vigente. El BCV no
     * publica fines de semana ni feriados (esos días la fuente responde 404):
     * se retrocede día a día, saltando sábados y domingos, hasta encontrar el
     * valor. Máximo [MAX_PREV_LOOKBACK] días HÁBILES consultados, con un tope
     * TOTAL de [PREV_TOTAL_BUDGET_MS] para todo el retroceso: cada intento
     * reparte el tiempo restante dejando la mitad para conectar y la otra
     * mitad para leer (connectTimeout y readTimeout iguales, hasta ~2,25 s por
     * fase). Cualquier problema distinto de "ese día no hay
     * publicación" corta el retroceso al instante y devuelve null: el llamador
     * deja la variación vacía (nunca hereda la de otra fecha) y el siguiente
     * refresco lo reintenta. La respuesta debe traer `fecha` válida y del día
     * solicitado. [shouldContinue] permite cancelar de forma cooperativa entre
     * intentos y antes de aceptar el resultado. Respuestas diminutas (~100 bytes).
     */
    private fun fetchPrevious(
        currency: String,
        fechaActualizacion: String,
        deadlineMs: Long,
        shouldContinue: () -> Boolean
    ): Double? {
        val (anio, mes, dia) = parseFechaDia(fechaActualizacion) ?: return null
        val calendar = Calendar.getInstance().apply {
            clear()
            set(anio, mes - 1, dia)
        }
        val base = if (currency == "EUR") ENDPOINT_HISTORICO_EUR else ENDPOINT_HISTORICO_USD
        var consultas = 0
        while (consultas < MAX_PREV_LOOKBACK) {
            // Cancelación cooperativa: si el Job dueño ya no está activo, parar.
            if (!shouldContinue()) return null
            calendar.add(Calendar.DAY_OF_MONTH, -1)
            when (calendar.get(Calendar.DAY_OF_WEEK)) {
                Calendar.SATURDAY, Calendar.SUNDAY -> continue // el BCV no publica
            }
            consultas++
            if (!shouldContinue()) return null
            val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) return null
            // Conectar y leer comparten el presupuesto restante: cada intento
            // reserva la mitad del tiempo restante para conectar y la otra
            // mitad para leer (el tope total es 4,5 s, nunca 3 s por fase).
            val attemptTimeoutMs = (remainingMs / 2L).coerceAtLeast(1L).toInt()
            val fechaEsperada = String.format(
                Locale.US, "%04d-%02d-%02d",
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH)
            )
            val rutaFecha = fechaEsperada.replace('-', '/')
            val respuesta = descargarJson("$base/$rutaFecha", attemptTimeoutMs)
            when {
                // Día sin publicación (fin de semana largo / feriado): seguir retrocediendo.
                respuesta.codigo == HttpURLConnection.HTTP_NOT_FOUND -> continue
                // Problema real de la fuente: parar ya y devolver null (el
                // llamador deja la variación vacía; no se hereda otra fecha).
                respuesta.codigo != HttpURLConnection.HTTP_OK -> return null
                else -> {
                    val value = try {
                        respuesta.json?.let { body ->
                            val fechaRespuesta = body.optString("fecha")
                            // La fecha de la respuesta debe ser válida y coincidir
                            // con el día pedido; si no, es una respuesta inválida.
                            val fechaCoincide = parseFechaDia(fechaRespuesta) != null &&
                                fechaRespuesta.take(10) == fechaEsperada
                            val promedio =
                                if (body.has("promedio")) body.getDouble("promedio") else null
                            if (fechaCoincide) promedio else null
                        }
                    } catch (_: Exception) {
                        null
                    }
                    // No aceptar un resultado si la búsqueda fue cancelada mientras
                    // se esperaba la respuesta de la red.
                    if (!shouldContinue()) return null
                    return if (value != null && isSane(value)) value else null
                }
            }
        }
        return null
    }

    /**
     * "AAAA-MM-DD" (prefijo ISO) a sus tres partes numéricas; null si no es una
     * fecha válida del calendario. Comparte la validación con [Format].
     */
    private fun parseFechaDia(iso: String): Triple<Int, Int, Int>? =
        Format.parseFechaDia(iso)?.takeIf { it.first >= 2000 }

    /** GET simple a la fuente: body leído directo y parseado con [JSONObject]. */
    private fun descargarJson(url: String, timeoutMs: Int): RespuestaHttp {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", userAgent)
                instanceFollowRedirects = true
            }
            val codigo = connection.responseCode
            if (codigo != HttpURLConnection.HTTP_OK) return RespuestaHttp(null, codigo)
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            RespuestaHttp(JSONObject(body), codigo)
        } catch (_: Exception) {
            RespuestaHttp(null, 0)
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Persiste la tasa vigente y la comparación del delta (valor anterior) para
     * el uso SIN internet, y devuelve la misma tasa resuelta: cero relecturas
     * de caché tras un fetch exitoso. El anterior se guarda cuando existe; si
     * no existe (historial no disponible para una fecha nueva) se ELIMINA la
     * clave para no dejar un valor de otra fecha y que el chip muestre "—"
     * hasta el siguiente refresco, que reintentará el historial.
     */
    private fun saveCache(currency: String, rate: DolarRate): DolarRate {
        val editor = prefs.edit()
            .putString(keyPromedio(currency), rate.promedio.toString())
            .putString(keyFecha(currency), rate.fechaActualizacion)
            .putString(keyFuente(currency), rate.fuente)
            .putLong(keyCacheTime(currency), System.currentTimeMillis())
        val previous = rate.previousPromedio
        if (previous != null) {
            editor.putString(keyPrevious(currency), previous.toString())
        } else {
            editor.remove(keyPrevious(currency))
        }
        editor.apply()
        return rate
    }

    /** Lee Double guardado como String; fallback a Float legacy (evita ClassCastException). */
    private fun readDouble(key: String): Double? {
        if (!prefs.contains(key)) return null
        try {
            prefs.getString(key, null)?.toDoubleOrNull()?.let { value ->
                if (value > 0.0) return value
            }
        } catch (_: ClassCastException) {
            // Valor legacy guardado como Float.
        }
        return try {
            val legacy = prefs.getFloat(key, -1f)
            if (legacy > 0f) legacy.toDouble() else null
        } catch (_: ClassCastException) {
            null
        }
    }

    companion object {
        const val PREFS_NAME = "dolar_bcv_prefs"
        const val KEY_WIDGET_CURRENCY = "widget_currency"

        private const val ENDPOINT_DOLARAPI_USD = "https://ve.dolarapi.com/v1/dolares/oficial"
        private const val ENDPOINT_DOLARAPI_EUR = "https://ve.dolarapi.com/v1/euros/oficial"

        // Historial diario del proveedor (la fecha se pide con BARRAS: AAAA/MM/DD;
        // el cuerpo de la respuesta la trae con guiones: AAAA-MM-DD).
        private const val ENDPOINT_HISTORICO_USD = "https://ve.dolarapi.com/v1/historicos/dolares/oficial"
        private const val ENDPOINT_HISTORICO_EUR = "https://ve.dolarapi.com/v1/historicos/euros/oficial"

        /** Fuente de datos visible en la ficha de información de Ajustes. */
        const val FUENTE = "dolarapi.com"
        private const val TIMEOUT_MS = 6000

        /**
         * Candado único de proceso para la caché: lo comparten la app y el
         * widget (que crea su propio repositorio), sin tocar la red.
         */
        private val cacheLock = Any()

        /** Tope TOTAL para todo el retroceso del histórico (≈4,5 s). */
        private const val PREV_TOTAL_BUDGET_MS = 4500L

        /** Máximo de días HÁBILES consultados al buscar la tasa anterior. */
        private const val MAX_PREV_LOOKBACK = 5

        /** Marca de identificación de la app ante el proveedor (con versión real). */
        internal fun buildUserAgent(context: Context): String {
            val version = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            } catch (_: Exception) {
                null
            }
            return "TasaBCVClean-App/${version ?: "desconocida"} (Android)"
        }

        private const val KEY_PROMEDIO = "promedio"
        private const val KEY_FECHA = "fecha"
        private const val KEY_FUENTE = "fuente"
        private const val KEY_CACHE_TIME = "cache_time"
        private const val KEY_PREVIOUS = "previous"

        fun keyPromedio(currency: String) = "${KEY_PROMEDIO}_$currency"
        fun keyFecha(currency: String) = "${KEY_FECHA}_$currency"
        fun keyFuente(currency: String) = "${KEY_FUENTE}_$currency"
        fun keyCacheTime(currency: String) = "${KEY_CACHE_TIME}_$currency"
        fun keyPrevious(currency: String) = "${KEY_PREVIOUS}_$currency"

        fun isSane(value: Double): Boolean = value > 0.0 && value <= 1_000_000.0

        /** Comparación robusta ante ruido de punto flotante / serialización. */
        fun sameRate(a: Double, b: Double): Boolean = kotlin.math.abs(a - b) < 0.00005
    }
}