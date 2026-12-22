package com.tasabcv.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb

/**
 * Widget de pantalla de inicio: lee caché (offline), toggle USD/EUR, abre la app.
 * No hace red: un valor oficial por día hábil; la app principal refresca el caché.
 * Se tiñe con la variante elegida en Ajustes (ThemeStore) según el modo del
 * sistema: cristal translúcido sobre el fondo de pantalla.
 *
 * Cada widget guarda su PROPIA moneda en `widget_currency_<id>` (con la clave
 * antigua global `widget_currency` como respaldo/migración para widgets ya
 * existentes); los PendingIntent llevan el id en datos y requestCode para que
 * dos widgets no se pisen.
 *
 * Tamaños de texto controlados aquí en dp (no sp): la escala de letra del
 * sistema no infla la cifra ni la fecha y caben siempre desde el mínimo de
 * 250×110dp en API 24–34. La cifra se adapta al ancho/alto reales del widget
 * (AppWidgetManager.getAppWidgetOptions) y al largo del monto formateado; al
 * redimensionar se recalcula de inmediato en [onAppWidgetOptionsChanged].
 */
class DolarWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_TOGGLE_CURRENCY) return
        val prefs = context.getSharedPreferences(DolarRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            // Toggle del widget concreto: solo cambia y repinta ese id.
            val current = readCurrency(prefs, widgetId)
            val newCurr = if (current == CURRENCY_USD) CURRENCY_EUR else CURRENCY_USD
            prefs.edit().putString(currencyKeyFor(widgetId), newCurr).apply()
            val mgr = AppWidgetManager.getInstance(context)
            mgr.updateAppWidget(
                widgetId,
                buildViews(context, widgetId, mgr.getAppWidgetOptions(widgetId))
            )
        } else {
            // Compatibilidad con toggles antiguos sin id: alterna la clave
            // global legacy y refresca todos (los widgets con clave propia la
            // conservan; los que usaban el respaldo global cambian).
            val current = readLegacyCurrency(prefs)
            val newCurr = if (current == CURRENCY_USD) CURRENCY_EUR else CURRENCY_USD
            prefs.edit().putString(DolarRepository.KEY_WIDGET_CURRENCY, newCurr).apply()
            refreshAll(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        appWidgetIds.forEach { id ->
            val options = appWidgetManager.getAppWidgetOptions(id)
            appWidgetManager.updateAppWidget(id, buildViews(context, id, options))
        }
    }

    /**
     * Al redimensionar el widget el launcher entrega las opciones nuevas: se
     * reconstruye ESE widget de inmediato para recalcular la cifra (sin
     * esperar al aviso de 30 min).
     */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        appWidgetManager.updateAppWidget(
            appWidgetId,
            buildViews(context, appWidgetId, newOptions)
        )
    }

    /** Limpia la moneda propia de los widgets eliminados. */
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        if (appWidgetIds.isEmpty()) return
        val prefs = context.getSharedPreferences(DolarRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        appWidgetIds.forEach { editor.remove(currencyKeyFor(it)) }
        editor.apply()
    }

    private fun buildViews(context: Context, widgetId: Int, options: Bundle?): RemoteViews {
        val repo = DolarRepository(context)
        val prefs = context.getSharedPreferences(DolarRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val currency = readCurrency(prefs, widgetId)
        val rate = repo.getCachedRate(currency)

        // Tema activo: variante persistida en Ajustes + modo del sistema.
        // La variante se CARGA aquí (no solo en MainActivity): el widget se
        // dibuja también sin abrir la app (reinicio del teléfono, proceso
        // muerto, aviso de los 30 min) y debe pintarse con el tema elegido.
        ThemeStore.load(context)
        val isDark = isNightMode(context)
        val palette = ThemeStore.paletteFor(ThemeStore.variant, isDark)
        // Recordar el modo aplicado: MainActivity.onResume lo compara con el
        // modo actual del sistema para repintar el widget si cambió.
        prefs.edit().putBoolean(KEY_WIDGET_LAST_DARK_MODE, isDark).apply()

        val views = RemoteViews(context.packageName, R.layout.widget_dolar)
        // Cristal del widget: fondo translúcido según tema + chip del modo.
        views.setInt(
            R.id.widget_root,
            "setBackgroundResource",
            widgetBackgroundRes(ThemeStore.variant, isDark)
        )
        views.setInt(
            R.id.widget_currency_chip,
            "setBackgroundResource",
            if (isDark) R.drawable.widget_currency_chip else R.drawable.widget_chip_light
        )
        // Textos: color de la paleta activa (acento / superficie / apagado).
        views.setTextColor(R.id.widget_title, palette.accent.toArgb())
        views.setTextColor(R.id.widget_value, palette.onSurface.toArgb())
        views.setTextColor(R.id.widget_date, palette.muted.toArgb())

        // Tamaños fijos en dp (la escala de letra del sistema no los altera).
        views.setTextViewTextSize(
            R.id.widget_title,
            TypedValue.COMPLEX_UNIT_DIP,
            WIDGET_TITLE_SIZE_DP
        )
        views.setTextViewTextSize(
            R.id.widget_date,
            TypedValue.COMPLEX_UNIT_DIP,
            WIDGET_DATE_SIZE_DP
        )

        if (rate != null) {
            val formatted = Format.number(rate.promedio)
            // "Bs" más pequeño en el MISMO texto (RelativeSizeSpan es parcelable,
            // compatible con RemoteViews): el grupo dígitos+Bs queda centrado
            // como un solo bloque, al estilo de la app.
            val valueText = context.getString(
                R.string.widget_value_with_bs,
                formatted,
                context.getString(R.string.currency_bs_suffix)
            )
            val text = SpannableString(valueText)
            // El espacio entre dígitos y "Bs" queda DENTRO del span: la
            // separación se reduce a la mitad del tamaño y el "Bs" queda
            // visualmente pegado a los dígitos.
            text.setSpan(
                RelativeSizeSpan(0.5f),
                formatted.length,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            views.setTextViewText(R.id.widget_value, text)
            views.setTextViewTextSize(
                R.id.widget_value,
                TypedValue.COMPLEX_UNIT_DIP,
                widgetValueFontSizeDp(formatted, options)
            )
            views.setContentDescription(
                R.id.widget_value,
                context.getString(R.string.widget_value_a11y, formatted)
            )
        } else {
            views.setTextViewText(R.id.widget_value, context.getString(R.string.symbol_dash))
            views.setTextViewTextSize(
                R.id.widget_value,
                TypedValue.COMPLEX_UNIT_DIP,
                WIDGET_VALUE_NO_DATA_SIZE_DP
            )
            views.setContentDescription(
                R.id.widget_value,
                context.getString(R.string.widget_no_data)
            )
        }

        val dateText = if (rate != null) {
            context.getString(
                R.string.widget_date_updated,
                Format.fecha(rate.fechaActualizacion, context.getString(R.string.date_unavailable))
            )
        } else {
            context.getString(R.string.widget_no_data)
        }
        views.setTextViewText(R.id.widget_date, dateText)
        views.setContentDescription(R.id.widget_date, dateText)

        views.setTextViewText(
            R.id.widget_title,
            context.getString(
                if (currency == CURRENCY_EUR) R.string.currency_eur_code
                else R.string.currency_usd_code
            )
        )
        val currencyDescription = context.getString(
            if (currency == CURRENCY_EUR) R.string.widget_currency_eur_a11y
            else R.string.widget_currency_usd_a11y
        )
        // Un solo nodo táctil/anunciado para el chip de moneda; el título
        // interior es decorativo (importantForAccessibility=no en el layout).
        views.setContentDescription(R.id.widget_currency_chip, currencyDescription)
        views.setContentDescription(
            R.id.widget_root,
            context.getString(R.string.widget_open_app_a11y)
        )

        val toggleIntent = Intent(context, DolarWidgetProvider::class.java).apply {
            action = ACTION_TOGGLE_CURRENCY
            data = Uri.parse("tasabcv://widget/$widgetId/toggle")
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        }
        val togglePi = PendingIntent.getBroadcast(
            context,
            widgetId,
            toggleIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_currency_chip, togglePi)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            data = Uri.parse("tasabcv://widget/$widgetId/open")
        }
        val pi = PendingIntent.getActivity(
            context,
            widgetId,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_root, pi)
        return views
    }

    companion object {
        const val ACTION_TOGGLE_CURRENCY = "com.tasabcv.app.TOGGLE_CURRENCY"

        private const val KEY_WIDGET_LAST_DARK_MODE = "widget_last_dark_mode"
        private const val KEY_WIDGET_CURRENCY_PREFIX = "widget_currency_"
        private const val CURRENCY_USD = "USD"
        private const val CURRENCY_EUR = "EUR"

        private fun currencyKeyFor(widgetId: Int): String =
            "$KEY_WIDGET_CURRENCY_PREFIX$widgetId"

        private fun normalizedCurrency(value: String?): String? = when (value) {
            CURRENCY_USD -> CURRENCY_USD
            CURRENCY_EUR -> CURRENCY_EUR
            else -> null
        }

        /** Moneda propia del widget; si no existe, la clave global legacy; si no, USD. */
        private fun readCurrency(prefs: SharedPreferences, widgetId: Int): String =
            normalizedCurrency(prefs.getString(currencyKeyFor(widgetId), null))
                ?: readLegacyCurrency(prefs)

        private fun readLegacyCurrency(prefs: SharedPreferences): String =
            normalizedCurrency(prefs.getString(DolarRepository.KEY_WIDGET_CURRENCY, null))
                ?: CURRENCY_USD

        /**
         * Repinta el widget solo si cambió el modo claro/oscuro del sistema
         * respecto al último aplicado. Se llama en MainActivity.onResume y no
         * hace red: el provider solo lee caché.
         */
        fun syncSystemModeIfNeeded(context: Context) {
            // Sin widgets en el escritorio no hay nada que sincronizar: se
            // evita incluso leer las preferencias.
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DolarWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val prefs = context.getSharedPreferences(DolarRepository.PREFS_NAME, Context.MODE_PRIVATE)
            val currentDark = isNightMode(context)
            val saved = if (prefs.contains(KEY_WIDGET_LAST_DARK_MODE)) {
                prefs.getBoolean(KEY_WIDGET_LAST_DARK_MODE, false)
            } else {
                null
            }
            if (saved != currentDark) refreshAll(context)
        }

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, DolarWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val intent = Intent(context, DolarWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }

        private fun isNightMode(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }
}

/** Fondo de cristal del widget según variante de tema y modo del sistema. */
private fun widgetBackgroundRes(variant: ThemeVariant, isDark: Boolean): Int = when (variant) {
    ThemeVariant.SISTEMA ->
        if (isDark) R.drawable.widget_background else R.drawable.widget_bg_grafito_light
    ThemeVariant.AZUL ->
        if (isDark) R.drawable.widget_bg_azul_dark else R.drawable.widget_bg_azul_light
    ThemeVariant.VERDE ->
        if (isDark) R.drawable.widget_bg_verde_dark else R.drawable.widget_bg_verde_light
    ThemeVariant.ROSADO ->
        if (isDark) R.drawable.widget_bg_rosado_dark else R.drawable.widget_bg_rosado_light
}

// ---------------------------------------------------------------------------
// Medidas del widget (dp). El layout reserva padding raíz 14×12dp, chip
// (~32dp de alto con el título a 14dp) y fecha (~19dp con margen 2dp):
// 24 + 32 + 19 = 75dp ocupados fuera de la cifra.
// ---------------------------------------------------------------------------
private const val WIDGET_MIN_WIDTH_DP = 250f
private const val WIDGET_MIN_HEIGHT_DP = 110f
private const val WIDGET_HORIZONTAL_PADDING_DP = 28f
private const val WIDGET_CHROME_HEIGHT_DP = 75f
private const val WIDGET_VALUE_LINE_FACTOR = 1.5f
private const val WIDGET_VALUE_MAX_DP = 44f
private const val WIDGET_VALUE_MIN_DP = 12f
private const val WIDGET_VALUE_NO_DATA_SIZE_DP = 30f
private const val WIDGET_TITLE_SIZE_DP = 14f
private const val WIDGET_DATE_SIZE_DP = 12f

/** Ancho en em (Poppins Bold) de " Bs" al 50% de tamaño (RelativeSizeSpan). */
private const val WIDGET_BS_HALF_EM = 0.715f

/**
 * Tamaño de la cifra en dp: cabe a lo ancho (avances reales de Poppins Bold
 * del monto formateado + "Bs" al 50%) y a lo alto (alto real del widget menos
 * chip/fecha/rellenos, con factor de línea conservador 1,5). Nunca baja de
 * 12dp legibles ni supera 44dp para no quedar diminuta en widgets grandes.
 */
private fun widgetValueFontSizeDp(formatted: String, options: Bundle?): Float {
    val optionWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
    val optionHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
    val widthDp = if (optionWidth > 0) optionWidth.toFloat() else WIDGET_MIN_WIDTH_DP
    val heightDp = if (optionHeight > 0) optionHeight.toFloat() else WIDGET_MIN_HEIGHT_DP
    val availableWidth = (widthDp - WIDGET_HORIZONTAL_PADDING_DP).coerceAtLeast(40f)
    val availableHeight = (heightDp - WIDGET_CHROME_HEIGHT_DP).coerceAtLeast(16f)
    val emWidth = (boldTextEm(formatted) + WIDGET_BS_HALF_EM).coerceAtLeast(1f)
    val maxByWidth = availableWidth / emWidth
    val maxByHeight = availableHeight / WIDGET_VALUE_LINE_FACTOR
    return minOf(WIDGET_VALUE_MAX_DP, maxByWidth, maxByHeight)
        .coerceAtLeast(WIDGET_VALUE_MIN_DP)
}

/** Avance en em (Poppins Bold) de dígitos y separadores del monto. */
private fun boldTextEm(text: String): Float {
    var em = 0f
    for (c in text) {
        em += when (c) {
            '0' -> 0.652f
            '1' -> 0.376f
            '2' -> 0.571f
            '3' -> 0.605f
            '4' -> 0.677f
            '5' -> 0.650f
            '6' -> 0.637f
            '7' -> 0.535f
            '8' -> 0.648f
            '9' -> 0.615f
            ',' -> 0.287f
            '.' -> 0.282f
            else -> 0.70f
        }
    }
    return em
}
