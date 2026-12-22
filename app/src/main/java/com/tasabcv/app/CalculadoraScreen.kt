package com.tasabcv.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FieldShape = RoundedCornerShape(16.dp)
private val QuickAmountPresets = listOf(5, 10, 20, 50)

/** Zonas táctiles mínimas cómodas (≈48dp) sin agrandar el dibujo interior. */
private val QuickAmountTouchHeight = 48.dp
private val CopyButtonTouchSize = 48.dp

/** Último campo editado por el usuario: campo de divisa (USD/EUR) o campo Bs. */
private const val LAST_EDITED_BASE = 0
private const val LAST_EDITED_BS = 1

/** Relleno horizontal interno de Material3 TextField (16dp por lado). */
private const val FieldInternalPaddingDp = 16f

/** Margen de seguridad para el autoajuste de letra del campo (dp). */
private const val FieldSafetyMarginDp = 2f

/** Mínimo legible del monto en el campo; si el ancho no alcanza, scroll nativo. */
private const val MinFieldFontSp = 12f

@Composable
fun CalculadoraScreen(viewModel: DolarViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    var isUsdBase by rememberSaveable { mutableStateOf(true) }
    var baseText by rememberSaveable { mutableStateOf("") }
    var bsText by rememberSaveable { mutableStateOf("") }
    // Permite recalcular el campo derivado cuando cambia la tasa vigente sin
    // pisar el campo que la persona está escribiendo.
    var lastEdited by rememberSaveable { mutableStateOf(LAST_EDITED_BASE) }
    val context = LocalContext.current
    val colors = appColors

    val activeState = if (isUsdBase) uiState.usdState else uiState.eurState
    val activeRate = (activeState as? SingleRateState.Loaded)?.rate?.promedio?.takeIf { it > 0.0 }

    // Resultado SIEMPRE al día: si la tasa activa cambia (refresco, cambio de
    // día) o al restaurar la pantalla (rotación/proceso), se recalcula solo el
    // campo derivado a partir del último campo editado. El campo editado nunca
    // se sobrescribe; si está vacío o no se puede interpretar, el derivado
    // queda vacío.
    LaunchedEffect(activeRate) {
        val rate = activeRate
        if (lastEdited == LAST_EDITED_BS) {
            baseText = if (rate != null) {
                Format.parseUserInput(bsText)?.let { formatDoubleToRaw(it / rate) } ?: ""
            } else {
                ""
            }
        } else {
            bsText = if (rate != null) {
                Format.parseUserInput(baseText)?.let { formatDoubleToRaw(it * rate) } ?: ""
            } else {
                ""
            }
        }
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
        // SIN título. Las medidas se calculan con el ALTO REAL de la ventana,
        // SIN descontar el teclado: abrir el teclado nunca compacta ni mueve la
        // ficha. El teclado se atiende solo como desplazamiento de seguridad
        // (imePadding POR FUERA del verticalScroll para que el viewport termine
        // sobre el teclado, más el scroll) y así el foco alcanza campos y
        // atajos en pantallas pequeñas; en un teléfono alto el contenido cabe
        // y no se desplaza nada.
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize()
        ) {
            val availH = maxHeight
            val outerH = screenOuterPaddingH(maxWidth)
            val outerV = screenOuterPaddingV(availH)
            val gap = screenSectionGap(availH)

            val selectorHeight = if (availH < 460.dp) 48.dp else 56.dp
            val cardPadding = if (availH < 340.dp) 12.dp else 16.dp
            val fieldHeight = when {
                availH < 340.dp -> 57.5.dp
                availH < 440.dp -> 58.dp
                else -> 62.dp
            }
            val swapBoxHeight = when {
                availH < 340.dp -> 26.dp
                availH < 440.dp -> 36.dp
                else -> 48.dp
            }
            val quickGap = when {
                availH < 340.dp -> 10.dp
                availH < 440.dp -> 14.dp
                else -> 20.dp
            }
            val quickBtnHeight = if (availH < 340.dp) 34.dp else 42.dp
            val fieldFontSize = when {
                availH < 340.dp -> 18f
                availH < 440.dp -> 21f
                else -> 24f
            }
            val copyBtnSize = if (availH < 340.dp) 34.dp else 40.dp
            // El texto de los campos respeta la escala del sistema con tope
            // moderado (el campo es de una línea y ya hace scroll horizontal).
            val fieldMaxScale = if (availH >= 520.dp) 1.15f else 1.0f
            // Mensajes de Loading/Empty fuera de la ficha y textos de la
            // calculadora: legibles (14,5sp+) y con crecimiento de letra del
            // sistema donde el alto lo permite.
            val textMaxScale = when {
                availH >= 600.dp -> 1.3f
                availH >= 460.dp -> 1.15f
                else -> 1.0f
            }
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .verticalScroll(scrollState)
                    .padding(horizontal = outerH, vertical = outerV),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FloatingSegmentedButton(
                    options = listOf(
                        stringResource(R.string.currency_usd_title),
                        stringResource(R.string.currency_eur_title)
                    ),
                    selectedIndex = if (isUsdBase) 0 else 1,
                    height = selectorHeight,
                    onOptionSelected = { idx ->
                        val newIsUsd = idx == 0
                        if (isUsdBase != newIsUsd) {
                            isUsdBase = newIsUsd
                            baseText = ""
                            bsText = ""
                            lastEdited = LAST_EDITED_BASE
                        }
                    }
                )

                Spacer(Modifier.height(gap))

                // Transición direccional tipo carrusel al alternar USD↔EUR:
                // USD→EUR desliza a la izquierda; EUR→USD a la derecha.
                // El selector de arriba NO se mueve (solo su indicador interior).
                AnimatedContent(
                    targetState = isUsdBase,
                    transitionSpec = {
                        val direction = if (targetState) {
                            // EUR → USD: desplazar a la derecha.
                            AnimatedContentTransitionScope.SlideDirection.Right
                        } else {
                            // USD → EUR: desplazar a la izquierda.
                            AnimatedContentTransitionScope.SlideDirection.Left
                        }
                        (fadeIn(tween(200)) +
                            slideIntoContainer(direction, animationSpec = MotionSpringIntOffset)) togetherWith
                            (fadeOut(tween(160)) +
                                slideOutOfContainer(direction, animationSpec = MotionSpringIntOffset))
                    },
                    label = "CalcCurrencySwitch"
                ) { usdBase ->
                    val state = if (usdBase) uiState.usdState else uiState.eurState
                    val symbol = stringResource(
                        if (usdBase) R.string.currency_usd_code else R.string.currency_eur_code
                    )
                    val bsSymbol = stringResource(R.string.currency_bs_suffix)
                    val baseFieldDescription = stringResource(
                        if (usdBase) R.string.calc_field_usd else R.string.calc_field_eur
                    )
                    val baseCopyDescription = stringResource(
                        if (usdBase) R.string.calc_copy_usd else R.string.calc_copy_eur
                    )
                    val bsFieldDescription = stringResource(R.string.calc_field_bs)
                    val bsCopyDescription = stringResource(R.string.calc_copy_bs)

                    when (state) {
                        is SingleRateState.Loading -> {
                            Text(
                                text = stringResource(R.string.calc_loading_rate, symbol),
                                fontSize = 14.5f.boundedSp(textMaxScale),
                                color = colors.muted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                        is SingleRateState.Empty -> {
                            Text(
                                text = stringResource(R.string.calc_no_rate, symbol),
                                fontSize = 14.5f.boundedSp(textMaxScale),
                                color = colors.error,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                        is SingleRateState.Loaded -> {
                            val activeTasa = state.rate.promedio
                            if (activeTasa <= 0.0) {
                                Text(
                                    text = stringResource(R.string.calc_no_rate, symbol),
                                    fontSize = 14.5f.boundedSp(textMaxScale),
                                    color = colors.error,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 12.dp)
                                        .padding(cardPadding)
                                ) {
                                    // Sin ningún texto encima de la ficha (ni tasa/fecha
                                    // ni aviso de caché): en Loaded la ficha empieza
                                    // siempre directamente por el campo de divisa.
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        InsetCalcField(
                                            value = baseText,
                                            onValueChange = { newValue ->
                                                lastEdited = LAST_EDITED_BASE
                                                baseText = newValue
                                                val parsed = Format.parseUserInput(newValue)
                                                bsText = if (parsed != null) {
                                                    formatDoubleToRaw(parsed * activeTasa)
                                                } else {
                                                    ""
                                                }
                                            },
                                            placeholder = symbol,
                                            fieldDescription = baseFieldDescription,
                                            fontSize = fieldFontSize,
                                            maxFontScale = fieldMaxScale,
                                            fieldHeight = fieldHeight,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        CopyIconButton(
                                            buttonSize = copyBtnSize,
                                            contentDescription = baseCopyDescription,
                                            enabled = Format.parseUserInput(baseText) != null
                                        ) {
                                            copyToClipboard(
                                                context,
                                                formatCurrencyDisplay(baseText.removeSuffix(",")),
                                                symbol
                                            )
                                        }
                                    }

                                    // Separador decorativo entre campos (sin
                                    // relieve ni sombra de botón): icono discreto.
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(swapBoxHeight),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.SwapVert,
                                            contentDescription = null,
                                            tint = colors.muted,
                                            modifier = Modifier.size(if (availH < 340.dp) 15.dp else 18.dp)
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        InsetCalcField(
                                            value = bsText,
                                            onValueChange = { newValue ->
                                                lastEdited = LAST_EDITED_BS
                                                bsText = newValue
                                                val parsed = Format.parseUserInput(newValue)
                                                baseText = if (parsed != null) {
                                                    formatDoubleToRaw(parsed / activeTasa)
                                                } else {
                                                    ""
                                                }
                                            },
                                            placeholder = bsSymbol,
                                            fieldDescription = bsFieldDescription,
                                            fontSize = fieldFontSize,
                                            maxFontScale = fieldMaxScale,
                                            fieldHeight = fieldHeight,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        CopyIconButton(
                                            buttonSize = copyBtnSize,
                                            contentDescription = bsCopyDescription,
                                            enabled = Format.parseUserInput(bsText) != null
                                        ) {
                                            copyToClipboard(
                                                context,
                                                formatCurrencyDisplay(bsText.removeSuffix(",")),
                                                bsSymbol
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(quickGap))
                                    val currencySign = stringResource(
                                        if (usdBase) R.string.currency_symbol_usd
                                        else R.string.currency_symbol_eur
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        QuickAmountPresets.forEach { amount ->
                                            QuickAmountButton(
                                                label = stringResource(
                                                    R.string.calc_quick_amount,
                                                    amount,
                                                    currencySign
                                                ),
                                                buttonHeight = quickBtnHeight,
                                                maxFontScale = textMaxScale,
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    lastEdited = LAST_EDITED_BASE
                                                    baseText = amount.toString()
                                                    bsText = formatDoubleToRaw(amount * activeTasa)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Botón de atajo rápido (5, 10, 20, 50 $/€): coloca la cantidad en el campo
 * de divisas y calcula al instante su equivalente en bolívares. La zona
 * táctil mide 48dp de alto; el dibujo del botón conserva su altura [buttonHeight]
 * centrado dentro de ella.
 */
@Composable
private fun QuickAmountButton(
    label: String,
    buttonHeight: Dp,
    maxFontScale: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = appColors
    Box(
        modifier = modifier
            .height(QuickAmountTouchHeight)
            .pulseClick(pressedScale = 0.94f, role = Role.Button) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(buttonHeight)
                .glassRaised(colors, FieldShape, elevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                val fontScale = LocalDensity.current.fontScale
                val labelBase = fittedSingleLineBase(
                    base = 15f,
                    maxFontScale = maxFontScale,
                    fontScale = fontScale,
                    textLength = label.length,
                    availableWidthDp = maxWidth.value,
                    inheritedLetterSpacing = false,
                    minBase = 5f
                )
                Text(
                    text = label,
                    fontSize = labelBase.boundedSp(maxFontScale),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                    letterSpacing = 0.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Ancho en em (Poppins SemiBold) del texto formateado de un campo: avances
 * reales de cada dígito (0.362–0.661 em) y de separadores '.'/',' (0.26 em).
 */
private fun currencyEmWidth(text: String): Float {
    var em = 0f
    for (c in text) {
        em += when (c) {
            '0' -> 0.646f
            '1' -> 0.362f
            '2' -> 0.574f
            '3' -> 0.599f
            '4' -> 0.661f
            '5' -> 0.644f
            '6' -> 0.640f
            '7' -> 0.548f
            '8' -> 0.643f
            '9' -> 0.626f
            '.', ',' -> 0.260f
            else -> 0.70f
        }
    }
    return em
}

/**
 * Campo de la calculadora dentro de un hueco hundido (bisel invertido):
 * el TextField pinta transparente y el relieve lo pone el contenedor.
 * El tamaño de letra se adapta al ancho REAL del campo y a la longitud del
 * texto formateado (puntos de miles y coma decimal incluidos) usando los
 * avances reales de Poppins SemiBold, con mínimo legible de 12sp: los montos
 * de hasta 12 enteros y sus resultados en Bs se leen completos en 320–360dp
 * sin recortes ni desplazamiento oculto. En el caso extremo teórico en que ni
 * 12sp quepa, se conserva 12sp y actúa el scroll horizontal nativo del campo.
 * La altura es fija por tramo para que el layout no salte al cambiar el monto
 * y la apertura del teclado no mueva ni compacte la ficha.
 * Las siglas de la moneda ([placeholder]) viven DENTRO de la píldora al lado
 * izquierdo, como pista DISCRETA (16sp): aparecen SOLO con el campo vacío.
 */
@Composable
private fun InsetCalcField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    fieldDescription: String,
    fontSize: Float,
    maxFontScale: Float,
    fieldHeight: Dp,
    modifier: Modifier = Modifier
) {
    val colors = appColors
    BoxWithConstraints(
        modifier = modifier.glassInset(colors, FieldShape)
    ) {
        val fontScale = LocalDensity.current.fontScale
        val effectiveScale = fontScale
            .coerceAtLeast(0.85f)
            .coerceAtMost(maxFontScale.coerceAtLeast(1f))
        val formatted = formatCurrencyDisplay(value)
        val fittedBase = if (formatted.isEmpty()) {
            fontSize
        } else {
            val textWidthDp =
                (maxWidth.value - FieldInternalPaddingDp * 2f - FieldSafetyMarginDp)
                    .coerceAtLeast(40f)
            val maxByWidth = textWidthDp / currencyEmWidth(formatted).coerceAtLeast(1f)
            val defaultRendered = fontSize * effectiveScale
            val rendered = if (maxByWidth >= MinFieldFontSp) {
                minOf(defaultRendered, maxByWidth)
            } else {
                MinFieldFontSp
            }
            rendered / effectiveScale
        }
        // TextFieldValue controla el cursor: sanitizeInput puede añadir un «0»
        // inicial ("," → "0,"); al cambiar el texto se coloca el cursor al
        // final para que el siguiente dígito sea decimal ("0,5") y borrar no
        // deje el cursor atrapado antes de la coma. Los cambios externos
        // (derivado, atajos, limpieza) también llevan el cursor al final.
        var fieldValue by remember {
            mutableStateOf(TextFieldValue(value, TextRange(value.length)))
        }
        val displayedValue = if (fieldValue.text == value) {
            fieldValue
        } else {
            TextFieldValue(value, TextRange(value.length))
        }
        SideEffect {
            if (fieldValue.text != value) {
                fieldValue = TextFieldValue(value, TextRange(value.length))
            }
        }
        TextField(
            value = displayedValue,
            onValueChange = { newFieldValue ->
                val raw = newFieldValue.text
                val sanitized = sanitizeInput(raw)
                val selection = if (sanitized == raw) {
                    newFieldValue.selection
                } else {
                    TextRange(sanitized.length)
                }
                val clampedSelection = TextRange(
                    selection.start.coerceIn(0, sanitized.length),
                    selection.end.coerceIn(0, sanitized.length)
                )
                fieldValue = TextFieldValue(sanitized, clampedSelection)
                onValueChange(sanitized)
            },
            visualTransformation = CurrencyVisualTransformation,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .fillMaxWidth()
                .height(fieldHeight)
                .semantics { contentDescription = fieldDescription },
            shape = FieldShape,
            colors = calcFieldColors(),
            textStyle = TextStyle(
                fontFamily = PoppinsFontFamily,
                fontSize = fittedBase.boundedSp(maxFontScale),
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.sp,
                textAlign = TextAlign.Start
            ),
            placeholder = {
                Text(
                    text = placeholder,
                    fontSize = 16f.boundedSp(maxFontScale),
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.sp,
                    color = colors.muted,
                    textAlign = TextAlign.Start,
                    maxLines = 1
                )
            }
        )
    }
}

@Composable
private fun calcFieldColors() = TextFieldDefaults.colors(
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedTextColor = appColors.onSurface,
    unfocusedTextColor = appColors.onSurface,
    cursorColor = appColors.accent,
    focusedPlaceholderColor = appColors.muted,
    unfocusedPlaceholderColor = appColors.muted
)

/** Botón de copiar (zona táctil 48dp, círculo visual [buttonSize]):
 *  pulso one-shot al tocar y descripción accesible según la moneda. Cuando
 *  [enabled] es false (campo vacío) queda atenuado, sin clic ni semántica. */
@Composable
private fun CopyIconButton(
    buttonSize: Dp,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = appColors
    val clickModifier = if (enabled) {
        Modifier.pulseClick(role = Role.Button) { onClick() }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .size(CopyButtonTouchSize)
            .then(clickModifier),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .glassRaised(colors, CircleShape, elevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.ContentCopy,
                contentDescription = if (enabled) contentDescription else null,
                tint = if (enabled) colors.accent else colors.muted.copy(alpha = 0.45f),
                modifier = Modifier.size(if (buttonSize < 38.dp) 16.dp else 18.dp)
            )
        }
    }
}
