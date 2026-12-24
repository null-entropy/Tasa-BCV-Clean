package com.tasabcv.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Máximo de caracteres del número formateado (sanity check ≤ 1.000.000 → "1.000.000,00"). */
private const val MAX_RATE_CHARS = 12

/**
 * Alto mínimo útil de una ficha de tasa (título + zona central mínima + divisor
 * + pie con la píldora ampliada). Por debajo de esto la pantalla habilita el
 * desplazamiento vertical de seguridad en lugar de recortar contenido.
 */
private val TasasMinCardHeight = 172.dp

// Píldora de estado del pie: medidas compartidas. La cota de ancho por
// carácter (0.61 em) es conservadora para Poppins SemiBold (glifo ≤0.58 em
// medio + separación heredada): si el texto no cabe, se reduce solo lo
// necesario para nunca cortarse.
private val PillBaseFontSize = 13.5f
private const val PillIconSizeDp = 16f
private const val PillIconGapDp = 6f
private const val PillPaddingHDp = 14f
private const val PillPaddingVDp = 6f
private val PillIconSize = PillIconSizeDp.dp
private val PillIconGap = PillIconGapDp.dp
private val PillPaddingH = PillPaddingHDp.dp
private val PillPaddingV = PillPaddingVDp.dp
private val PillShape = RoundedCornerShape(18.dp)

@Composable
fun TasasScreen(viewModel: DolarViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val context = LocalContext.current
    val colors = appColors
    val dash = stringResource(R.string.symbol_dash)
    val dateUnavailable = stringResource(R.string.date_unavailable)
    val usdCode = stringResource(R.string.currency_usd_code)
    val eurCode = stringResource(R.string.currency_eur_code)
    val updated = remember(uiState.usdState, uiState.eurState, dash, dateUnavailable) {
        updatedLabel(uiState, dash, dateUnavailable)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(colors.backgroundTop, colors.backgroundBottom)
                )
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize()
        ) {
            val outerH = screenOuterPaddingH(maxWidth)
            val outerV = screenOuterPaddingV(maxHeight)
            val gap = screenSectionGap(maxHeight)
            val isCompactScreen = maxHeight < 540.dp
            // La barra superior incluye la zona táctil de 48dp del botón de
            // refrescar (el círculo visible mide 38/44dp).
            val topBarH = if (isCompactScreen) 60.dp else 64.dp
            val naturalCardH = (maxHeight - outerV * 2 - topBarH - gap * 2) / 2
            // En alturas insuficientes (ventana dividida o pantalla muy
            // pequeña) cada ficha conserva un alto mínimo útil y la pantalla
            // se vuelve desplazable. En tamaños normales no hay desplazamiento.
            val needsScroll = naturalCardH < TasasMinCardHeight
            val scrollState = rememberScrollState()
            val columnModifier = if (needsScroll) {
                Modifier.fillMaxSize().verticalScroll(scrollState)
            } else {
                Modifier.fillMaxSize()
            }

            Column(
                modifier = columnModifier.padding(horizontal = outerH, vertical = outerV),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TasasTopBar(
                    label = updated,
                    isRefreshing = isRefreshing,
                    compact = isCompactScreen,
                    onRefresh = { viewModel.refresh() }
                )

                // Los 2 huecos entre los 3 bloques (barra superior, tarjeta USD
                // y tarjeta EUR) miden exactamente lo mismo.
                Spacer(Modifier.height(gap))

                val cardModifier = if (needsScroll) {
                    Modifier.fillMaxWidth().height(TasasMinCardHeight)
                } else {
                    Modifier.weight(1f).fillMaxWidth()
                }

                CurrencyCard(
                    title = stringResource(R.string.currency_usd_title),
                    state = uiState.usdState,
                    isRefreshing = isRefreshing,
                    copyActionLabel = stringResource(R.string.tasas_copy_usd_a11y),
                    onCopy = { copyRate(context, it, usdCode) },
                    modifier = cardModifier
                )

                Spacer(Modifier.height(gap))

                CurrencyCard(
                    title = stringResource(R.string.currency_eur_title),
                    state = uiState.eurState,
                    isRefreshing = isRefreshing,
                    copyActionLabel = stringResource(R.string.tasas_copy_eur_a11y),
                    onCopy = { copyRate(context, it, eurCode) },
                    modifier = cardModifier
                )
            }
        }
    }
}

/** Etiqueta de fecha de la barra superior de Tasas. */
private sealed interface UpdatedLabel {
    /** Una sola fecha (ambas monedas coinciden o solo hay una cargada). */
    data class Single(val date: String) : UpdatedLabel

    /** Fechas distintas por moneda: se muestran una por línea, sin ambigüedad. */
    data class PerCurrency(val usdDate: String, val eurDate: String) : UpdatedLabel
}

private fun formatDateOrDash(raw: String, dash: String, unavailable: String): String =
    if (raw.isBlank()) dash else Format.fecha(raw, unavailable)

/**
 * Fecha de la barra superior: si ambas monedas están cargadas con la misma
 * fecha (o solo una está cargada) se muestra una única fecha; si difieren se
 * muestran las dos, identificadas por moneda, para que no haya duda de a qué
 * tasa corresponde cada una.
 */
private fun updatedLabel(
    uiState: DolarUiState,
    dash: String,
    unavailable: String
): UpdatedLabel {
    val usdRate = (uiState.usdState as? SingleRateState.Loaded)?.rate
    val eurRate = (uiState.eurState as? SingleRateState.Loaded)?.rate
    return when {
        usdRate != null && eurRate != null -> {
            if (usdRate.fechaActualizacion.take(10) == eurRate.fechaActualizacion.take(10)) {
                UpdatedLabel.Single(
                    formatDateOrDash(usdRate.fechaActualizacion, dash, unavailable)
                )
            } else {
                UpdatedLabel.PerCurrency(
                    formatDateOrDash(usdRate.fechaActualizacion, dash, unavailable),
                    formatDateOrDash(eurRate.fechaActualizacion, dash, unavailable)
                )
            }
        }
        usdRate != null -> UpdatedLabel.Single(
            formatDateOrDash(usdRate.fechaActualizacion, dash, unavailable)
        )
        eurRate != null -> UpdatedLabel.Single(
            formatDateOrDash(eurRate.fechaActualizacion, dash, unavailable)
        )
        else -> UpdatedLabel.Single(dash)
    }
}

/**
 * Barra superior del apartado Tasas: superficie elevada (degradado + bisel +
 * sombra) con esquinas 32dp. Fecha a la izquierda, botón de refrescar a la
 * derecha: círculo elevado que se HUNDE al presionar ([MotionSpring]).
 */
@Composable
private fun TasasTopBar(
    label: UpdatedLabel,
    isRefreshing: Boolean,
    compact: Boolean,
    onRefresh: () -> Unit
) {
    val colors = appColors
    val buttonSize = if (compact) 38.dp else 44.dp
    val touchSize = 48.dp
    val padV = if (compact) 6.dp else 8.dp
    val padH = if (compact) 16.dp else 20.dp
    val maxTextScale = if (compact) 1.0f else 1.15f
    val refreshDescription = stringResource(
        if (isRefreshing) R.string.tasas_refresh_updating_a11y
        else R.string.tasas_refresh_a11y
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 10.dp)
            .padding(horizontal = padH, vertical = padV),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val dateFontScale = LocalDensity.current.fontScale
            when (label) {
                is UpdatedLabel.Single -> {
                    val text = stringResource(R.string.screen_tasas_updated, label.date)
                    val base = fittedSingleLineBase(
                        base = 14f,
                        maxFontScale = maxTextScale,
                        fontScale = dateFontScale,
                        textLength = text.length,
                        availableWidthDp = maxWidth.value,
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    Text(
                        text = text,
                        fontSize = base.boundedSp(maxTextScale),
                        fontWeight = FontWeight.Medium,
                        color = colors.muted,
                        letterSpacing = 0.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is UpdatedLabel.PerCurrency -> {
                    // Dos líneas (13sp base, autoajustadas al ancho): caben
                    // dentro de la zona de 48dp y la barra conserva su alto.
                    val usdText =
                        stringResource(R.string.screen_tasas_updated_usd, label.usdDate)
                    val eurText =
                        stringResource(R.string.screen_tasas_updated_eur, label.eurDate)
                    val usdBase = fittedSingleLineBase(
                        base = 13f,
                        maxFontScale = maxTextScale,
                        fontScale = dateFontScale,
                        textLength = usdText.length,
                        availableWidthDp = maxWidth.value,
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    val eurBase = fittedSingleLineBase(
                        base = 13f,
                        maxFontScale = maxTextScale,
                        fontScale = dateFontScale,
                        textLength = eurText.length,
                        availableWidthDp = maxWidth.value,
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = usdText,
                            fontSize = usdBase.boundedSp(maxTextScale),
                            fontWeight = FontWeight.Medium,
                            color = colors.muted,
                            letterSpacing = 0.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = eurText,
                            fontSize = eurBase.boundedSp(maxTextScale),
                            fontWeight = FontWeight.Medium,
                            color = colors.muted,
                            letterSpacing = 0.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // Zona táctil de 48dp con el círculo visual de 38/44dp centrado dentro.
        Box(
            modifier = Modifier
                .size(touchSize)
                .pulseClick(
                    pressedScale = 0.85f,
                    enabled = !isRefreshing,
                    role = Role.Button
                ) {
                    onRefresh()
                }
                .semantics { contentDescription = refreshDescription },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(buttonSize)
                    .glassRaised(colors, CircleShape, elevation = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(20.dp)
                            .clearAndSetSemantics {},
                        strokeWidth = 2.dp,
                        color = colors.accent
                    )
                } else {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(if (compact) 20.dp else 22.dp)
                    )
                }
            }
        }
    }
}

/**
 * Ficha de divisa INTERACTIVA: la ficha entera actúa como botón que copia la
 * tasa. Al tocar hace un pulso one-shot ([pulseClick]: sin estado presionado
 * persistente) y al soltar se copia el monto; la píldora del pie destella
 * «Tasa copiada» como único aviso. Solo es presionable con tasa cargada
 * (Loaded); en Loading/Empty queda elevada estática.
 *
 * Esqueleto unificado y 100% responsivo para TODOS los estados: título arriba,
 * zona de tasa expandida (weight 1f), divisor fijo y pie de estado abajo.
 * Adapta sus alturas y tipografía según el espacio real de la tarjeta para que
 * nada se corte ni encime en ningún tamaño de teléfono.
 */
@Composable
fun CurrencyCard(
    title: String,
    state: SingleRateState,
    isRefreshing: Boolean,
    copyActionLabel: String,
    onCopy: (DolarRate) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = appColors

    // Destello "Tasa copiada" en la pill del pie: dura ~1.2 s y regresa sola
    // al estado de conexión correspondiente.
    var flashKey by remember { mutableStateOf(0) }
    var showFlash by remember { mutableStateOf(false) }
    LaunchedEffect(flashKey) {
        if (flashKey > 0) {
            showFlash = true
            delay(1_200)
            showFlash = false
        }
    }

    // El ancho y el alto REALES asignados a la ficha (por weight o por el
    // mínimo de seguridad) gobiernan todas las medidas: nunca se asume un
    // tamaño distinto del disponible (evita desbordes en ventanas bajas).
    BoxWithConstraints(modifier = modifier) {
        val cardW = maxWidth
        val cardH = maxHeight

        val cardPadV = when {
            cardH >= 250.dp -> 20.dp
            cardH >= 210.dp -> 14.dp
            else -> 10.dp
        }
        val cardPadH = if (cardW < 290.dp) 12.dp else 16.dp
        val titleSize = when {
            cardH >= 250.dp -> 18f
            cardH >= 210.dp -> 16f
            else -> 15f
        }
        val titleGap = when {
            cardH >= 250.dp -> 12.dp
            cardH >= 210.dp -> 8.dp
            else -> 4.dp
        }
        val deltaGap = when {
            cardH >= 250.dp -> 10.dp
            cardH >= 210.dp -> 6.dp
            else -> 4.dp
        }
        val deltaSlotHeight = if (cardH >= 220.dp) 36.dp else 30.dp
        val deltaFontSize = if (cardH >= 220.dp) 17f else 14.5f
        val dividerGap = when {
            cardH >= 250.dp -> 12.dp
            cardH >= 210.dp -> 8.dp
            else -> 6.dp
        }
        // El pie aloja la píldora ampliada (13,5sp + 12dp de relleno vertical
        // ≈ 31dp; con escala 1,3 ≈ 37dp) holgada, sin tocar el divisor.
        val footerHeight = when {
            cardH >= 250.dp -> 50.dp
            cardH >= 210.dp -> 40.dp
            else -> 36.dp
        }
        // La letra del sistema crece más solo donde el alto lo permite.
        val maxTextScale = when {
            cardH >= 300.dp -> 1.3f
            cardH >= 260.dp -> 1.15f
            else -> 1.0f
        }
        // Altura real de la línea del título: Poppins mide 1.4 em (ascenso 1.05 +
        // descenso 0.35) y boundedSp la escala hasta maxTextScale. Sustituye al
        // margen fijo de 22.dp para que el cálculo por alto cuadre en todo tamaño.
        val titleScale = LocalDensity.current.fontScale
            .coerceIn(0.85f, maxTextScale.coerceAtLeast(1f))
        val titleLineHeight = (titleSize * titleScale * 1.4f).dp
        val innerWidthDp = (cardW - cardPadH * 2).value
        // Título en una línea con autoajuste (AGENTS §6): conserva titleSize
        // cuando cabe y solo reduce lo justo en anchos muy estrechos o con
        // letra de sistema grande.
        val titleBase = fittedSingleLineBase(
            base = titleSize,
            maxFontScale = maxTextScale,
            fontScale = LocalDensity.current.fontScale,
            textLength = title.length,
            availableWidthDp = innerWidthDp,
            inheritedLetterSpacing = true,
            minBase = 5f
        )
        val pillTextMaxWidthDp =
            (innerWidthDp - PillPaddingHDp * 2 - PillIconSizeDp - PillIconGapDp).coerceAtLeast(40f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (state is SingleRateState.Loaded) {
                        // Pulso one-shot al tocar: sin estado presionado
                        // persistente, nada que pueda quedar colgado. Va antes
                        // del cristal para escalar todo el conjunto visual.
                        Modifier.pulseClick(
                            pressedScale = 0.97f,
                            role = Role.Button,
                            onClickLabel = copyActionLabel
                        ) {
                            onCopy(state.rate)
                            flashKey++
                        }
                    } else {
                        Modifier
                    }
                )
                .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 12.dp)
                .padding(horizontal = cardPadH, vertical = cardPadV),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                fontSize = titleBase.boundedSp(maxTextScale),
                fontWeight = FontWeight.SemiBold,
                color = colors.muted,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.height(titleGap))

            // Zona de tasa: la MISMA zona visual en los 3 estados (sin saltos al
            // terminar de cargar). El divisor y el pie quedan fijos abajo.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                when (state) {
                    is SingleRateState.Loading -> {
                        val spinnerSize = when {
                            cardH >= 250.dp -> 36.dp
                            cardH >= 210.dp -> 30.dp
                            else -> 26.dp
                        }
                        val spinnerGap = when {
                            cardH >= 250.dp -> 14.dp
                            cardH >= 210.dp -> 8.dp
                            else -> 6.dp
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(spinnerSize),
                                strokeWidth = 3.dp,
                                color = colors.accent
                            )
                            Spacer(Modifier.height(spinnerGap))
                            Text(
                                text = stringResource(R.string.tasas_loading),
                                fontSize = 14f.boundedSp(maxTextScale),
                                fontWeight = FontWeight.Medium,
                                color = colors.muted,
                                maxLines = 1
                            )
                        }
                    }
                    is SingleRateState.Empty -> {
                        val iconSize = when {
                            cardH >= 250.dp -> 48.dp
                            cardH >= 210.dp -> 38.dp
                            else -> 30.dp
                        }
                        val iconGap = when {
                            cardH >= 250.dp -> 14.dp
                            cardH >= 210.dp -> 8.dp
                            else -> 6.dp
                        }
                        // El mensaje cabe en 2 líneas: el autoajuste usa el
                        // ancho interior real × 2 (sin separación extra). En
                        // 320dp+ conserva 14sp; en 240-300dp reduce lo justo
                        // para no necesitar una tercera línea.
                        val emptyFontScale = LocalDensity.current.fontScale
                        val errorBase = fittedSingleLineBase(
                            base = 14f,
                            maxFontScale = maxTextScale,
                            fontScale = emptyFontScale,
                            textLength = state.errorMessage.length,
                            availableWidthDp = innerWidthDp * 2f,
                            inheritedLetterSpacing = false,
                            minBase = 5f
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Filled.CloudOff,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize),
                                tint = colors.muted
                            )
                            Spacer(Modifier.height(iconGap))
                            Text(
                                text = state.errorMessage,
                                fontSize = errorBase.boundedSp(maxTextScale),
                                letterSpacing = 0.sp,
                                color = colors.error,
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }
                    is SingleRateState.Loaded -> {
                        val rate = state.rate
                        val formatted = remember(rate.promedio) { Format.number(rate.promedio) }

                        val baseSize = when {
                            formatted.length <= 6 -> 52f
                            formatted.length <= 8 -> 44f
                            formatted.length <= 9 -> 40f
                            else -> 34f
                        }
                        // Tope por ancho interior de la tarjeta: dígitos (0.68em:
                        // avance máximo real de Poppins 0.677em), separadores
                        // (0.31em: avance máximo 0.287em) + espacio + "Bs" (~0.61em
                        // a medio tamaño + separación ≈ 0.73em en total).
                        val seps = formatted.count { it == '.' || it == ',' }
                        val digits = formatted.length - seps
                        val totalEmUnits = digits * 0.68f + seps * 0.31f + 0.73f
                        val maxByWidth = ((innerWidthDp - 8f) / totalEmUnits).coerceAtLeast(20f)

                        // Tope por alto disponible en la zona central de la tarjeta.
                        // La fila del valor mide 1.4 em (altura natural de Poppins),
                        // así que el tope es 1/1.4 ≈ 0.71 del alto útil restante.
                        val centerHeightDp = (
                            cardH - cardPadV * 2 - titleLineHeight - titleGap - dividerGap -
                                footerHeight - 1.dp
                            ).value
                        val maxByHeight =
                            ((centerHeightDp - deltaSlotHeight.value - deltaGap.value) * 0.71f)
                                .coerceAtLeast(22f)

                        val targetFontSize = minOf(baseSize, maxByWidth, maxByHeight)

                        val valueFontSize by animateFloatAsState(
                            targetValue = targetFontSize,
                            animationSpec = MotionSpring,
                            label = "ValueFontSize"
                        )
                        // Tamaño renderizado real de boundedSp(1f): fontSize ×
                        // min(fontScale,1). Con letra reducida (<1) el glifo es
                        // menor que el base y el «Bs» debe alinear contra el
                        // tamaño real, no contra el base.
                        val renderedValueEm = valueFontSize * LocalDensity.current.fontScale
                            .coerceAtMost(1f)

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            // Odómetro por dígitos: cada carácter rueda de forma
                            // independiente (hacia arriba si sube, hacia abajo si
                            // baja) con desvanecimiento, sin cortes ni superposiciones.
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.Bottom,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                RollingNumber(
                                    value = rate.promedio,
                                    text = formatted,
                                    fontSize = valueFontSize,
                                    color = colors.onSurface
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.currency_bs_suffix),
                                    fontSize = (valueFontSize * 0.5f).boundedSp(1f),
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(bottom = (renderedValueEm * 0.135f).dp)
                                )
                            }

                            // Slot del delta SIEMPRE reservado y ocupado: el valor
                            // queda a la misma altura en USD y EUR en cualquier caso.
                            Spacer(Modifier.height(deltaGap))
                            DeltaSlot(
                                current = rate.promedio,
                                previous = rate.previousPromedio,
                                slotHeight = deltaSlotHeight,
                                fontSize = deltaFontSize
                            )
                        }
                    }
                }
            }

            // Divisor fijo: separa la zona de tasa del pie de estado.
            HorizontalDivider(color = colors.divider)
            Spacer(Modifier.height(dividerGap))

            // Pie SIEMPRE presente con la pill de estado de conexión
            // PERFECTAMENTE centrada en TODOS los estados.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(footerHeight),
                contentAlignment = Alignment.Center
            ) {
                StatusPill(
                    status = connectionStatus(state, isRefreshing),
                    flash = showFlash,
                    maxFontScale = maxTextScale,
                    maxTextWidthDp = pillTextMaxWidthDp
                )
            }
        }
    }
}

/** Estados de conexión con el proveedor que pinta la pill del pie. */
private enum class ConnectionStatus {
    /** Dato fresco descargado del proveedor (o caché reciente y sana): todo OK. */
    Online,

    /** Caché visible mientras la descarga en curso aún no termina. */
    Updating,

    /** Sin caché que mostrar; la primera descarga está en curso. */
    Connecting,

    /** Fetch falló y se muestra el último dato guardado. */
    OfflineCached,

    /** Sin conexión y sin caché que mostrar. */
    Offline
}

/** Estado de conexión con el proveedor, derivado del estado de la moneda. */
private fun connectionStatus(state: SingleRateState, isRefreshing: Boolean): ConnectionStatus =
    when (state) {
        is SingleRateState.Loading -> ConnectionStatus.Connecting
        is SingleRateState.Empty -> ConnectionStatus.Offline
        is SingleRateState.Loaded -> when {
            state.isFromCache && state.isStale -> ConnectionStatus.OfflineCached
            state.isFromCache && isRefreshing -> ConnectionStatus.Updating
            else -> ConnectionStatus.Online
        }
    }

/**
 * Pill del pie (donde vivían los botones copiar/compartir): HERMANA VISUAL del
 * chip del delta — fondo translúcido 10% + borde 28% + esquinas 18dp — con el
 * color según estado (verde actualizado, rojo sin conexión, neutro conectando,
 * acento al destellar "Tasa copiada"). El color ES el estado: sin punto
 * separado. Al copiar destella y regresa sola al estado correspondiente.
 *
 * Tipografía ampliada (13,5sp base, ícono 16dp, relleno 14×6dp) y
 * autoajustada al ancho real disponible: en mensajes largos o pantallas de
 * 320dp el texto reduce solo lo necesario para NUNCA cortarse en una línea.
 *
 * UN solo AnimatedContent maneja todos los cambios (estado ↔ estado y estado ↔
 * destello): cuando el mensaje no cambia no anima nada (targetState igual);
 * las transiciones usan los muelles compartidos, sin capas ni loops.
 */
@Composable
private fun StatusPill(
    status: ConnectionStatus,
    flash: Boolean,
    maxFontScale: Float,
    maxTextWidthDp: Float
) {
    val colors = appColors
    val content = pillContent(status, flash)
    val pillColor = when (content) {
        PillContent.CopyFlash -> colors.accent
        is PillContent.Status -> when (content.status) {
            ConnectionStatus.Online -> colors.deltaDown
            ConnectionStatus.Updating, ConnectionStatus.Connecting -> colors.muted
            ConnectionStatus.OfflineCached, ConnectionStatus.Offline -> colors.error
        }
    }
    val fontScale = LocalDensity.current.fontScale

    Box(
        modifier = Modifier
            .background(pillColor.copy(alpha = 0.10f), PillShape)
            .border(1.dp, pillColor.copy(alpha = 0.28f), PillShape)
            .padding(horizontal = PillPaddingH, vertical = PillPaddingV),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = content,
            transitionSpec = {
                (fadeIn(tween(180)) +
                    slideInVertically(MotionSpringIntOffset) { it / 3 } +
                    scaleIn(PopSpring, initialScale = 0.85f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(140)))
            },
            label = "StatusPill"
        ) { pill ->
            val label = when (pill) {
                PillContent.CopyFlash -> stringResource(R.string.tasas_status_copied)
                is PillContent.Status -> stringResource(statusLabelRes(pill.status))
            }
            val fontSize = pillFontSize(label, maxTextWidthDp, maxFontScale, fontScale)
            when (pill) {
                PillContent.CopyFlash -> CopyFlashRow(label, fontSize, maxFontScale)
                is PillContent.Status -> StatusRow(pill.status, label, fontSize, maxFontScale)
            }
        }
    }
}

/** Contenido lógico de la pill: destello de copia o estado de conexión. */
private sealed interface PillContent {
    data object CopyFlash : PillContent
    data class Status(val status: ConnectionStatus) : PillContent
}

private fun pillContent(status: ConnectionStatus, flash: Boolean): PillContent =
    if (flash) PillContent.CopyFlash else PillContent.Status(status)

private fun statusLabelRes(status: ConnectionStatus): Int = when (status) {
    ConnectionStatus.Online -> R.string.tasas_status_online
    ConnectionStatus.Updating -> R.string.tasas_status_updating
    ConnectionStatus.Connecting -> R.string.tasas_status_connecting
    ConnectionStatus.OfflineCached -> R.string.tasas_status_offline_cached
    ConnectionStatus.Offline -> R.string.tasas_status_offline
}

/**
 * Tamaño base de la letra de la píldora: 13,5sp, reducido solo si la etiqueta
 * no cabe en el ancho real restante (pantallas de 320dp o escalas grandes).
 * Conserva la misma semántica de escala que [boundedSp] para que el resultado
 * renderizado nunca supere el ancho disponible.
 */
private fun pillFontSize(
    label: String,
    maxTextWidthDp: Float,
    maxFontScale: Float,
    fontScale: Float
): Float = fittedSingleLineBase(
    base = PillBaseFontSize,
    maxFontScale = maxFontScale,
    fontScale = fontScale,
    textLength = label.length,
    availableWidthDp = maxTextWidthDp,
    inheritedLetterSpacing = false,
    minBase = 8f,
    charEm = 0.61f,
    horizontalMarginDp = 0f
)

/** Mensaje del destello: "Tasa copiada" con check, en color de acento. */
@Composable
private fun CopyFlashRow(label: String, fontSize: Float, maxFontScale: Float) {
    val colors = appColors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            modifier = Modifier.size(PillIconSize),
            tint = colors.accent
        )
        Spacer(Modifier.width(PillIconGap))
        StatusText(
            label = label,
            color = colors.accent,
            fontSize = fontSize,
            maxFontScale = maxFontScale,
            liveRegion = true
        )
    }
}

/** Mensajes de estado de conexión: el color del texto replica el del chip. */
@Composable
private fun StatusRow(
    status: ConnectionStatus,
    label: String,
    fontSize: Float,
    maxFontScale: Float
) {
    val colors = appColors
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (status) {
            ConnectionStatus.Online ->
                StatusText(label, colors.deltaDown, fontSize, maxFontScale)
            ConnectionStatus.Updating, ConnectionStatus.Connecting ->
                StatusText(label, colors.muted, fontSize, maxFontScale)
            ConnectionStatus.OfflineCached, ConnectionStatus.Offline -> {
                StatusIcon(icon = Icons.Filled.WifiOff, tint = colors.error)
                Spacer(Modifier.width(PillIconGap))
                StatusText(label, colors.error, fontSize, maxFontScale)
            }
        }
    }
}

@Composable
private fun StatusText(
    label: String,
    color: Color,
    fontSize: Float,
    maxFontScale: Float,
    liveRegion: Boolean = false
) {
    Text(
        text = label,
        fontSize = fontSize.boundedSp(maxFontScale),
        fontWeight = FontWeight.SemiBold,
        // Sin separación extra de letras (como el odómetro): el ancho real
        // depende solo del glifo y la cota de 0,61em/carácter de [pillFontSize]
        // garantiza que quepa incluso con fontScale 2,0 en 320dp.
        letterSpacing = 0.sp,
        color = color,
        maxLines = 1,
        softWrap = false,
        // Solo el destello «Tasa copiada» es región viva: TalkBack lo anuncia
        // al copiar sin anunciar de más en los estados normales.
        modifier = if (liveRegion) {
            Modifier.semantics { this.liveRegion = LiveRegionMode.Polite }
        } else {
            Modifier
        }
    )
}

/** Ícono de estado de la píldora (16dp): WifiOff siempre en rojo de error. */
@Composable
private fun StatusIcon(icon: ImageVector, tint: Color) {
    Icon(
        icon,
        contentDescription = null,
        modifier = Modifier.size(PillIconSize),
        tint = tint
    )
}

/** Datos de un delta real que viajan como estado destino para conservarse al salir. */
private data class Delta(val current: Double, val previous: Double)

/**
 * Slot del delta con altura adaptada SIEMPRE ocupado: chip de flecha de tendencia
 * (subida/bajada) con la diferencia cuando hay valor previo distinto, o ficha fantasma ("—") neutra con las
 * MISMAS medidas cuando no hay dato con qué comparar. Nunca queda un hueco.
 * La animación solo corre durante la transición: en reposo el chip es
 * estático (cero costo continuo). El saliente conserva sus propios valores
 * ([Delta]) para no pintar un delta falso mientras se desvanece.
 */
@Composable
private fun DeltaSlot(
    current: Double,
    previous: Double?,
    slotHeight: Dp,
    fontSize: Float
) {
    val targetDelta = previous
        ?.takeIf { !DolarRepository.sameRate(it, current) }
        ?.let { Delta(current, it) }
    Box(
        modifier = Modifier.height(slotHeight),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = targetDelta,
            transitionSpec = {
                if (targetState != null) {
                    // Neutro → valor: POP de entrada (0.55 → 1 con rebote
                    // contenido de PopSpring), el mismo peso del resto de la app.
                    (fadeIn(tween(180)) + scaleIn(
                        initialScale = 0.55f,
                        animationSpec = PopSpring
                    )) togetherWith
                        (fadeOut(tween(150)) + scaleOut(targetScale = 0.9f, animationSpec = tween(150)))
                } else {
                    // Valor → neutro: retirada suave con la misma lengua.
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.9f, animationSpec = MotionSpring)) togetherWith
                        (fadeOut(tween(150)) + scaleOut(targetScale = 0.9f, animationSpec = tween(150)))
                }
            },
            contentKey = { it != null },
            label = "DeltaSlot"
        ) { delta ->
            if (delta != null) {
                DeltaChip(
                    current = delta.current,
                    previous = delta.previous,
                    fontSize = fontSize
                )
            } else {
                GhostDeltaChip(fontSize = fontSize)
            }
        }
    }
}

/**
 * Chip real de variación: flecha de tendencia (gráfica) + diferencia.
 * Rojo para subida, verde para bajada, colores adaptados por tema
 * (claritos en claro, oscuros en oscuro).
 */
@Composable
private fun DeltaChip(current: Double, previous: Double, fontSize: Float) {
    val colors = appColors
    val delta = current - previous
    val isPositive = delta > 0
    val color = if (isPositive) colors.deltaUp else colors.deltaDown
    val trendIcon = if (isPositive) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown
    val sign = if (isPositive) "+" else "-"
    val padV = if (fontSize < 16f) 3.dp else 5.dp
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .border(1.dp, color.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = padV)
        ) {
            Icon(
                trendIcon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = color
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(
                    R.string.delta_value_format,
                    sign,
                    Format.number(abs(delta)),
                    stringResource(R.string.currency_bs_suffix)
                ),
                color = color,
                fontSize = fontSize.boundedSp(1f),
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

/**
 * Ficha fantasma: idéntica al chip real en forma y tamaño (padding, esquinas
 * y peso de texto) pero neutra y SIN datos — indica "sin valor previo con
 * qué comparar" ocupando exactamente su lugar.
 */
@Composable
private fun GhostDeltaChip(fontSize: Float) {
    val colors = appColors
    val padV = if (fontSize < 16f) 3.dp else 5.dp
    Box(
        modifier = Modifier
            .background(colors.muted.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
            .border(1.dp, colors.muted.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
    ) {
        Text(
            text = stringResource(R.string.symbol_dash),
            color = colors.muted,
            fontSize = fontSize.boundedSp(1f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = padV)
        )
    }
}

/**
 * Odómetro: número formateado con slots fijos anclados a la derecha (12, máximo
 * posible por sanity check). Cada carácter se desliza de forma independiente
 * (arriba si el valor sube, abajo si baja) con desvanecimiento dominante y
 * recorte al slot ([Modifier.clipToBounds]): nunca pinta sobre vecinos, el
 * "Bs" ni el delta. Los slots vacíos no ocupan ancho: el número queda centrado
 * aunque cambie la cantidad de dígitos.
 */
@Composable
private fun RollingNumber(
    value: Double,
    text: String,
    fontSize: Float,
    color: Color
) {
    val previousHolder = remember { doubleArrayOf(value) }
    val previousValue = previousHolder[0]
    val direction = when {
        value > previousValue -> 1f
        value < previousValue -> -1f
        else -> 0f
    }
    SideEffect { previousHolder[0] = value }

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(MAX_RATE_CHARS) { indexFromLeft ->
            val indexFromRight = MAX_RATE_CHARS - 1 - indexFromLeft
            val char = text.getOrNull(text.length - 1 - indexFromRight)
            RollingCharSlot(
                char = char,
                direction = direction,
                fontSize = fontSize,
                color = color
            )
        }
    }
}

@Composable
private fun RollingCharSlot(char: Char?, direction: Float, fontSize: Float, color: Color) {
    // Tamaño renderizado real de boundedSp(1f): fontSize × min(fontScale,1).
    // Con letra reducida el hueco debe encogerse igual que el glifo para no
    // dejar aire de más.
    val renderedEm = (fontSize * LocalDensity.current.fontScale
        .coerceAtMost(1f)).dp
    // Ancho fijo por slot con los avances REALES de Poppins Bold: dígitos
    // 0.68em (avance máximo 0.677em del "4"; tinta máxima 0.638em) y
    // separadores 0.31em (avance máximo 0.287em de la coma). El clipToBounds
    // horizontal nunca recorta el glifo; los dígitos no se desplazan al cambiar
    // y el número queda centrado aunque cambie la cantidad de caracteres.
    val slotWidth = when (char) {
        null -> 0.dp
        '.', ',' -> renderedEm * 0.31f
        else -> renderedEm * 0.68f
    }

    Box(
        modifier = Modifier
            .width(slotWidth)
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = char,
            transitionSpec = {
                val upward = direction >= 0f
                val enterOffset: (Int) -> Int = { height -> if (upward) height else -height }
                val exitOffset: (Int) -> Int = { height -> if (upward) -height else height }
                (slideInVertically(
                    animationSpec = MotionSpringIntOffset,
                    initialOffsetY = enterOffset
                ) + fadeIn(tween(200))) togetherWith
                    (slideOutVertically(
                        animationSpec = MotionSpringIntOffset,
                        targetOffsetY = exitOffset
                    ) + fadeOut(tween(200)))
            },
            contentKey = { it },
            label = "RollingChar"
        ) { ch ->
            // El espacio transparente mantiene la altura de línea idéntica en
            // slots vacíos: sin cortes verticales ni saltos de layout.
            Text(
                text = (ch ?: ' ').toString(),
                fontSize = fontSize.boundedSp(1f),
                fontWeight = FontWeight.Bold,
                // Sin separación extra: el avance del glifo (≤0.677em) cabe
                // exacto en el hueco de 0.68em y el recorte horizontal es nulo.
                letterSpacing = 0.sp,
                color = if (ch != null) color else Color.Transparent,
                maxLines = 1
            )
        }
    }
}
