package com.tasabcv.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FieldShape = RoundedCornerShape(16.dp)
private val KeyShape = RoundedCornerShape(18.dp)
private val CardShape = RoundedCornerShape(32.dp)
private val QuickAmountPresets = listOf(5, 10, 20, 50)

/** Zonas táctiles mínimas cómodas (≈48dp) sin agrandar el dibujo interior. */
private val QuickAmountTouchHeight = 48.dp
private val CopyButtonTouchSize = 48.dp
private val KeyMinTouchHeight = 48.dp

/** Campo activo (recibe las teclas): divisa USD/EUR o bolívares. */
private const val ACTIVE_BASE = 0
private const val ACTIVE_BS = 1

/** Relleno horizontal interno del campo (14dp por lado) y margen de autoajuste. */
private const val FieldInternalPaddingDp = 14f
private const val FieldSafetyMarginDp = 2f

/** Mínimo legible renderizado de valores/expresiones (18sp); si no cabe, scroll. */
private const val MinFieldFontSp = 18f

/** Mínimo del mensaje de error de división entre 0 (12sp) para que siga cabiendo. */
private const val MinErrorFieldFontSp = 12f

/** Tamaño base del mensaje de error (se autoajusta al ancho con mínimo de 12sp). */
private const val ErrorFieldFontSize = 15f

/** Etiqueta de tecla proporcional a su lado real (18–30sp base). */
private const val KeyLabelSizeFactor = 0.40f
private const val KeyLabelMinSp = 18f
private const val KeyLabelMaxSp = 30f

/** Icono de borrar proporcional al lado de la tecla (20–28dp). */
private const val BackspaceIconSizeFactor = 0.36f
private const val BackspaceIconMinDp = 20f
private const val BackspaceIconMaxDp = 28f

/**
 * Matiz interior del campo activo: más tenue en tema claro para conservar
 * el contraste ≥4,5 del placeholder sobre el hueco.
 */
private const val ActiveFieldTintLightAlpha = 0.03f
private const val ActiveFieldTintDarkAlpha = 0.06f

/** Acción de una tecla del teclado propio de la calculadora. */
private sealed interface CalcAction {
    data class Digit(val digit: Char) : CalcAction
    data object DoubleZero : CalcAction
    data object Comma : CalcAction
    data class Operator(val op: Char) : CalcAction
    data object Percent : CalcAction
    data object Clear : CalcAction
    data object Backspace : CalcAction
    data object Equals : CalcAction
}

private enum class CalcKeyTone { NEUTRAL, OPERATOR, EQUALS }

private data class CalcKey(
    val label: String?,
    val description: String?,
    val action: CalcAction,
    val tone: CalcKeyTone
)

@Composable
fun CalculadoraScreen(viewModel: DolarViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    var isUsdBase by rememberSaveable { mutableStateOf(true) }
    var baseText by rememberSaveable { mutableStateOf("") }
    var bsText by rememberSaveable { mutableStateOf("") }
    var activeField by rememberSaveable { mutableStateOf(ACTIVE_BASE) }
    var fresh by rememberSaveable { mutableStateOf(false) }
    // Semilla de alternancia de campos: conserva el resultado consolidado
    // anterior (2 decimales) mientras el campo activo no cambie y la tasa
    // siga siendo la misma, evitando desvíos de un céntimo al volver.
    var seedExpr by rememberSaveable { mutableStateOf("") }
    var seedRate by rememberSaveable { mutableStateOf(0.0) }
    var seedDerived by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val colors = appColors

    val activeState = if (isUsdBase) uiState.usdState else uiState.eurState
    val activeRate = (activeState as? SingleRateState.Loaded)?.rate?.promedio?.takeIf { it > 0.0 }

    val activeIsBase = activeField == ACTIVE_BASE
    val activeExpr = if (activeIsBase) baseText else bsText
    val activeEval = remember(activeExpr) { CalculatorEngine.evaluate(activeExpr) }

    // El derivado SIEMPRE se calcula desde la expresión activa y la tasa
    // vigente (al cambiar la tasa, al restaurar o al cambiar de moneda) sin
    // pisar nunca el campo activo.
    val derivedRaw = remember(
        activeExpr, activeRate, activeIsBase, seedExpr, seedRate, seedDerived
    ) {
        val rate = activeRate
        when {
            rate == null || activeExpr.isEmpty() -> ""
            activeEval is CalcEvaluation.Success ->
                if (activeExpr == seedExpr && seedRate == rate) {
                    seedDerived
                } else {
                    CalculatorEngine.rawTwoDecimals(
                        CalculatorEngine.convert(activeEval.value, rate, fromBase = activeIsBase)
                    )
                }
            else -> ""
        }
    }

    // Si la tasa cambia de verdad, la semilla deja de aplicar y se recalcula.
    LaunchedEffect(activeRate) {
        if (seedRate != 0.0 && activeRate != seedRate) {
            seedExpr = ""
            seedRate = 0.0
            seedDerived = ""
        }
    }

    // Mantiene coherente el valor guardado del campo derivado (restauración).
    LaunchedEffect(derivedRaw, activeField) {
        if (activeField == ACTIVE_BASE) {
            if (bsText != derivedRaw) bsText = derivedRaw
        } else if (baseText != derivedRaw) {
            baseText = derivedRaw
        }
    }

    fun clearSeed() {
        seedExpr = ""
        seedRate = 0.0
        seedDerived = ""
    }

    fun setActiveExpr(newExpr: String) {
        if (activeIsBase) baseText = newExpr else bsText = newExpr
    }

    fun commitExpression(newExpr: String, newFresh: Boolean) {
        setActiveExpr(newExpr)
        fresh = newFresh
        clearSeed()
    }

    fun handleCalcAction(action: CalcAction) {
        when (action) {
            is CalcAction.Digit -> {
                val start = if (fresh) "" else activeExpr
                val next = CalculatorEngine.appendDigit(start, action.digit)
                if (next != activeExpr || fresh) commitExpression(next, false)
            }
            CalcAction.DoubleZero -> {
                val start = if (fresh) "" else activeExpr
                val next = CalculatorEngine.appendDoubleZero(start)
                if (next != activeExpr || fresh) commitExpression(next, false)
            }
            CalcAction.Comma -> {
                val start = if (fresh) "" else activeExpr
                val next = CalculatorEngine.appendDecimal(start)
                if (next != activeExpr || fresh) commitExpression(next, false)
            }
            is CalcAction.Operator -> {
                val next = CalculatorEngine.appendOperator(activeExpr, action.op)
                if (next != activeExpr) commitExpression(next, false)
            }
            CalcAction.Percent -> {
                val next = CalculatorEngine.appendPercent(activeExpr)
                if (next != activeExpr) commitExpression(next, false)
            }
            CalcAction.Backspace -> {
                val next = CalculatorEngine.backspace(activeExpr)
                if (next != activeExpr || fresh) commitExpression(next, false)
            }
            CalcAction.Clear -> {
                if (activeExpr.isNotEmpty() || fresh) {
                    setActiveExpr("")
                    fresh = false
                    clearSeed()
                }
            }
            CalcAction.Equals -> {
                val evaluation = CalculatorEngine.evaluate(activeExpr)
                if (evaluation is CalcEvaluation.Success) {
                    val compact = CalculatorEngine.compact(evaluation.value)
                    if (compact != activeExpr) {
                        // Si la semilla corresponde a esta misma expresión y
                        // tasa, el compactado (p. ej. 4,60 -> 4,6) solo
                        // normaliza la expresión activa: se mueve también la
                        // semilla para no perder el derivado consolidado.
                        val rate = activeRate
                        val keepsSeed = rate != null &&
                            activeExpr == seedExpr &&
                            seedRate == rate
                        setActiveExpr(compact)
                        if (keepsSeed) {
                            seedExpr = compact
                        } else {
                            clearSeed()
                        }
                    }
                    fresh = true
                }
            }
        }
    }

    /**
     * Alterna el campo activo: consolida la expresión activa (si es válida),
     * rellena el destino con su valor mostrado (raw con coma, sin miles), lo
     * deja "fresco" y guarda la semilla para que el campo recién derivado
     * muestre el resultado consolidado anterior sin desvío de céntimos.
     */
    fun switchActiveField(target: Int) {
        if (activeField == target) return
        val rate = activeRate ?: return
        // El valor derivado puede superar el máximo de 64 caracteres de una
        // expresión editable (resultados enormes); se compacta cuando no deja
        // margen para un operador y un dígito (>62). Si aun compactado no deja
        // ese margen (astronómico si supera 64), el valor se muestra igualmente
        // y sigue siendo recuperable con un dígito fresco, `=`, `⌫` o `C`.
        val destRaw = if (
            derivedRaw.length <= CalculatorEngine.MAX_EXPRESSION_LENGTH - 2
        ) {
            derivedRaw
        } else {
            (activeEval as? CalcEvaluation.Success)
                ?.let {
                    CalculatorEngine.compact(
                        CalculatorEngine.convert(it.value, rate, fromBase = activeIsBase)
                    )
                }
                .orEmpty()
        }
        val sourceDerivedRaw = (activeEval as? CalcEvaluation.Success)
            ?.let { CalculatorEngine.rawTwoDecimals(it.value) }
            .orEmpty()
        if (target == ACTIVE_BS) {
            bsText = destRaw
            baseText = sourceDerivedRaw
        } else {
            baseText = destRaw
            bsText = sourceDerivedRaw
        }
        activeField = target
        fresh = true
        seedExpr = destRaw
        seedRate = rate
        seedDerived = sourceDerivedRaw
    }

    val errorDivideByZero = stringResource(R.string.calc_error_divide_by_zero)
    val activeDisplay = formatExpressionForDisplay(activeExpr)
    val derivedDisplay = formatDerived(derivedRaw)
    val divideByZero = activeEval is CalcEvaluation.DivisionByZero

    val baseFieldText = when {
        activeIsBase -> activeDisplay
        divideByZero -> errorDivideByZero
        else -> derivedDisplay
    }
    val bsFieldText = when {
        !activeIsBase -> activeDisplay
        divideByZero -> errorDivideByZero
        else -> derivedDisplay
    }
    val baseFieldError = !activeIsBase && divideByZero
    val bsFieldError = activeIsBase && divideByZero

    // Copiar: resultado evaluado del campo activo (compacto, agrupado) o el
    // derivado (2 decimales, agrupado). Nunca copia la expresión cruda.
    val activeCompactCopy = (activeEval as? CalcEvaluation.Success)
        ?.let { formatNumberForDisplay(CalculatorEngine.compact(it.value)) }
    val derivedCopyText = if (activeEval is CalcEvaluation.Success && derivedRaw.isNotEmpty()) {
        formatDerived(derivedRaw)
    } else {
        null
    }
    val baseCopyText = if (activeIsBase) activeCompactCopy else derivedCopyText
    val bsCopyText = if (activeIsBase) derivedCopyText else activeCompactCopy

    val percentLabel = stringResource(R.string.calc_symbol_percent)
    val clearLabel = stringResource(R.string.calc_symbol_clear)
    val divideLabel = stringResource(R.string.calc_symbol_divide)
    val multiplyLabel = stringResource(R.string.calc_symbol_multiply)
    val minusLabel = stringResource(R.string.calc_symbol_minus)
    val plusLabel = stringResource(R.string.calc_symbol_plus)
    val equalsLabel = stringResource(R.string.calc_symbol_equals)
    val commaLabel = stringResource(R.string.calc_symbol_comma)
    val doubleZeroLabel = stringResource(R.string.calc_symbol_double_zero)

    fun digitKey(digit: Char) = CalcKey(
        label = digit.toString(),
        description = null,
        action = CalcAction.Digit(digit),
        tone = CalcKeyTone.NEUTRAL
    )

    val keyRows = listOf(
        listOf(
            CalcKey(
                percentLabel,
                stringResource(R.string.calc_key_percent),
                CalcAction.Percent,
                CalcKeyTone.OPERATOR
            ),
            CalcKey(
                clearLabel,
                stringResource(R.string.calc_key_clear),
                CalcAction.Clear,
                CalcKeyTone.NEUTRAL
            ),
            CalcKey(
                null,
                stringResource(R.string.calc_key_backspace),
                CalcAction.Backspace,
                CalcKeyTone.NEUTRAL
            ),
            CalcKey(
                divideLabel,
                stringResource(R.string.calc_key_divide),
                CalcAction.Operator('/'),
                CalcKeyTone.OPERATOR
            )
        ),
        listOf(
            digitKey('7'),
            digitKey('8'),
            digitKey('9'),
            CalcKey(
                multiplyLabel,
                stringResource(R.string.calc_key_multiply),
                CalcAction.Operator('*'),
                CalcKeyTone.OPERATOR
            )
        ),
        listOf(
            digitKey('4'),
            digitKey('5'),
            digitKey('6'),
            CalcKey(
                minusLabel,
                stringResource(R.string.calc_key_minus),
                CalcAction.Operator('-'),
                CalcKeyTone.OPERATOR
            )
        ),
        listOf(
            digitKey('1'),
            digitKey('2'),
            digitKey('3'),
            CalcKey(
                plusLabel,
                stringResource(R.string.calc_key_plus),
                CalcAction.Operator('+'),
                CalcKeyTone.OPERATOR
            )
        ),
        listOf(
            digitKey('0'),
            CalcKey(
                doubleZeroLabel,
                stringResource(R.string.calc_key_double_zero),
                CalcAction.DoubleZero,
                CalcKeyTone.NEUTRAL
            ),
            CalcKey(
                commaLabel,
                stringResource(R.string.calc_key_comma),
                CalcAction.Comma,
                CalcKeyTone.NEUTRAL
            ),
            CalcKey(
                equalsLabel,
                stringResource(R.string.calc_key_equals),
                CalcAction.Equals,
                CalcKeyTone.EQUALS
            )
        )
    )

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
        // SIN título. Medidas con el ALTO REAL de la ventana: la ficha única
        // (campos + atajos + teclado) ocupa exactamente el espacio entre el
        // selector y el margen inferior (sin hueco extra); el scroll vertical
        // queda solo como seguridad si el alto real no alcanza los mínimos.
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
                availH < 340.dp -> 22.dp
                availH < 440.dp -> 26.dp
                else -> 30.dp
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
            val fieldMaxScale = if (availH >= 520.dp) 1.15f else 1.0f
            val textMaxScale = when {
                availH >= 600.dp -> 1.3f
                availH >= 460.dp -> 1.15f
                else -> 1.0f
            }
            // Teclado propio integrado en la ficha: 5 filas proporcionales,
            // separación 8/6dp y teclas con zona táctil ≥48dp (minCardHeight).
            val keyGap = if (availH >= 620.dp) 8.dp else 6.dp
            val keyMaxScale = if (availH >= 620.dp) 1.15f else 1.0f
            // Separador sutil entre atajos y teclado: margen superior + línea
            // de 1dp con el color divisorio del tema + margen inferior.
            // En alturas muy bajas (<340dp) el botón de atajo se dibuja a 34dp
            // dentro de su zona de 48dp (7dp arriba/abajo): se compensa con
            // 0/8dp para que el trazo quede igual de equilibrado.
            val dividerGapTop = when {
                availH < 340.dp -> 0.dp
                availH < 440.dp -> 4.dp
                else -> 6.dp
            }
            val dividerGapBottom = when {
                availH < 340.dp -> 8.dp
                availH < 440.dp -> 6.dp
                else -> 8.dp
            }
            val minCardHeight = cardPadding * 2 +
                fieldHeight * 2 +
                swapBoxHeight +
                quickGap +
                QuickAmountTouchHeight +
                dividerGapTop +
                1.dp +
                dividerGapBottom +
                KeyMinTouchHeight * 5 +
                keyGap * 4
            val availableCardHeight =
                (availH - outerV * 2 - selectorHeight - gap).coerceAtLeast(0.dp)
            val cardHeight = maxOf(availableCardHeight, minCardHeight)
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
                            activeField = ACTIVE_BASE
                            fresh = false
                            clearSeed()
                        }
                    }
                )

                Spacer(Modifier.height(gap))

                // Transición direccional tipo carrusel al alternar USD↔EUR:
                // envuelve la ficha completa (campos + atajos + teclado) para
                // que todo se deslice junto; el selector queda fijo y ambas
                // fichas miden cardHeight (sin saltos de tamaño).
                AnimatedContent(
                    targetState = isUsdBase,
                    transitionSpec = {
                        val direction = if (targetState) {
                            AnimatedContentTransitionScope.SlideDirection.Right
                        } else {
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
                                // Ficha única de cristal: campos, atajos y
                                // teclado integrados; mide cardHeight (todo el
                                // alto útil normal o el mínimo con scroll).
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(cardHeight)
                                        .glassRaised(colors, CardShape, elevation = 12.dp)
                                        .padding(cardPadding)
                                ) {
                                    // Sin ningún texto encima de la ficha en Loaded.
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CalculatorField(
                                            text = baseFieldText,
                                            placeholder = symbol,
                                            isActive = activeIsBase,
                                            isError = baseFieldError,
                                            fieldDescription = baseFieldDescription,
                                            fontSize = fieldFontSize,
                                            maxFontScale = fieldMaxScale,
                                            fieldHeight = fieldHeight,
                                            modifier = Modifier.weight(1f),
                                            onActivate = { switchActiveField(ACTIVE_BASE) }
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        CopyIconButton(
                                            buttonSize = copyBtnSize,
                                            contentDescription = baseCopyDescription,
                                            enabled = baseCopyText != null
                                        ) {
                                            baseCopyText?.let { copyToClipboard(context, it, symbol) }
                                        }
                                    }

                                    // Icono central decorativo (no táctil): dos
                                    // flechas verticales simétricas (izquierda
                                    // hacia arriba, derecha hacia abajo).
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(swapBoxHeight),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_swap_bidir),
                                            contentDescription = null,
                                            tint = colors.muted,
                                            modifier = Modifier.size(
                                                if (availH < 340.dp) 20.dp else 24.dp
                                            )
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CalculatorField(
                                            text = bsFieldText,
                                            placeholder = bsSymbol,
                                            isActive = !activeIsBase,
                                            isError = bsFieldError,
                                            fieldDescription = bsFieldDescription,
                                            fontSize = fieldFontSize,
                                            maxFontScale = fieldMaxScale,
                                            fieldHeight = fieldHeight,
                                            modifier = Modifier.weight(1f),
                                            onActivate = { switchActiveField(ACTIVE_BS) }
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        CopyIconButton(
                                            buttonSize = copyBtnSize,
                                            contentDescription = bsCopyDescription,
                                            enabled = bsCopyText != null
                                        ) {
                                            bsCopyText?.let { copyToClipboard(context, it, bsSymbol) }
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
                                                    activeField = ACTIVE_BASE
                                                    baseText = amount.toString()
                                                    fresh = true
                                                    clearSeed()
                                                }
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(dividerGapTop))
                                    // Divisor sutil y armonioso entre los
                                    // atajos y el teclado (mismo color divisor
                                    // del tema que usan las fichas de Ajustes).
                                    HorizontalDivider(
                                        modifier = Modifier.fillMaxWidth(),
                                        thickness = 1.dp,
                                        color = colors.divider
                                    )
                                    Spacer(Modifier.height(dividerGapBottom))
                                    // Teclado propio dentro de la misma ficha:
                                    // ocupa todo el alto restante con filas y
                                    // teclas proporcionales (zona ≥48dp).
                                    CalculatorKeypad(
                                        keyRows = keyRows,
                                        keyGap = keyGap,
                                        maxFontScale = keyMaxScale,
                                        onAction = { handleCalcAction(it) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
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

/**
 * Teclado de calculadora 4×5 integrado dentro de la ficha: ocupa el alto
 * restante (weight de la ficha) y reparte las 5 filas por peso, con teclas
 * de cristal (glassRaised, esquinas 18dp, elevación 5dp) y zona táctil
 * ≥48dp garantizada por el alto mínimo de la ficha. La tecla `=` destaca
 * con texto de acento SemiBold y borde de acento de 1.5dp. Cada etiqueta se
 * autoajusta al tamaño real de su tecla con [fittedSingleLineBase].
 */
@Composable
private fun CalculatorKeypad(
    keyRows: List<List<CalcKey>>,
    keyGap: Dp,
    maxFontScale: Float,
    onAction: (CalcAction) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        keyRows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(keyGap)
            ) {
                row.forEach { key ->
                    CalculatorKey(
                        key = key,
                        maxFontScale = maxFontScale,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        onAction(key.action)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalculatorKey(
    key: CalcKey,
    maxFontScale: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = appColors
    val contentColor = if (key.tone == CalcKeyTone.NEUTRAL) colors.onSurface else colors.accent
    val description = key.description
    BoxWithConstraints(
        modifier = modifier
            .pulseClick(pressedScale = 0.94f, role = Role.Button) { onClick() }
            .then(
                if (description != null) {
                    Modifier.semantics { contentDescription = description }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        val keyWidthDp = maxWidth.value
        val keySideDp = minOf(keyWidthDp, maxHeight.value)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    // El borde de acento va ANTES del cristal: el modificador
                    // exterior pinta por encima del contorno de glassRaised (al
                    // revés lo tapa por completo).
                    if (key.tone == CalcKeyTone.EQUALS) {
                        Modifier.border(1.5.dp, colors.accent, KeyShape)
                    } else {
                        Modifier
                    }
                )
                .glassRaised(colors, KeyShape, elevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            val label = key.label
            if (label == null) {
                val iconSize = (keySideDp * BackspaceIconSizeFactor)
                    .coerceIn(BackspaceIconMinDp, BackspaceIconMaxDp)
                Icon(
                    Icons.AutoMirrored.Filled.Backspace,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(iconSize.dp)
                )
            } else {
                val fontScale = LocalDensity.current.fontScale
                val keyLabelBase = (keySideDp * KeyLabelSizeFactor)
                    .coerceIn(KeyLabelMinSp, KeyLabelMaxSp)
                val labelBase = fittedSingleLineBase(
                    base = keyLabelBase,
                    maxFontScale = maxFontScale,
                    fontScale = fontScale,
                    textLength = label.length,
                    availableWidthDp = keyWidthDp,
                    inheritedLetterSpacing = false,
                    minBase = 5f
                )
                Text(
                    text = label,
                    color = contentColor,
                    fontSize = labelBase.boundedSp(maxFontScale),
                    fontWeight = if (key.tone == CalcKeyTone.EQUALS) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Medium
                    },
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
 * Botón de atajo rápido (5, 10, 20, 50 $/€): coloca la cantidad en el campo
 * de divisas (activo y "fresco") y calcula al instante su equivalente en Bs.
 * La zona táctil mide 48dp de alto; el dibujo conserva la altura [buttonHeight]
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
 * Ancho en em (Poppins SemiBold) de un texto de campo/error: avances reales
 * de dígitos y operadores de la calculadora, separadores y aproximación de
 * letras para el mensaje de error.
 */
private fun calcTextEmWidth(text: String): Float {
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
            '.' -> 0.260f
            ',' -> 0.254f
            '+' -> 0.674f
            '÷' -> 0.648f
            '−' -> 0.566f
            '-' -> 0.583f
            '×' -> 0.670f
            '%' -> 0.829f
            ' ' -> 0.27f
            in 'a'..'z' -> 0.57f
            in 'A'..'Z' -> 0.68f
            else -> 0.70f
        }
    }
    return em
}

/**
 * Campo de la calculadora: superficie de VISUALIZACIÓN táctil (hueco
 * hundido, sin teclado del sistema) que muestra la expresión canónica si es
 * el campo activo o el derivado convertido si es el otro. Tocar el campo lo
 * activa (pulseSelectable con rol RadioButton y estado seleccionado); el
 * botón copiar es hermano y no interfiere. El campo activo lleva contorno de
 * acento de 1.5dp y un matiz interior sutil. Los valores/expresiones se
 * autoajustan con los avances reales de Poppins SemiBold desde su tamaño
 * base hasta 18sp renderizados; si aun a 18sp no caben, se quedan en 18sp y
 * permiten arrastre horizontal interno para revisar todo el contenido (nunca
 * se recorta). El mensaje de error de división entre 0 usa color de error y
 * un mínimo menor (12sp). El placeholder (siglas USD/EUR/Bs) se ve con el
 * campo vacío.
 */
@Composable
private fun CalculatorField(
    text: String,
    placeholder: String,
    isActive: Boolean,
    isError: Boolean,
    fieldDescription: String,
    fontSize: Float,
    maxFontScale: Float,
    fieldHeight: Dp,
    modifier: Modifier = Modifier,
    onActivate: () -> Unit
) {
    val colors = appColors
    BoxWithConstraints(
        modifier = modifier
            .height(fieldHeight)
            .pulseSelectable(
                selected = isActive,
                role = Role.RadioButton,
                pressedScale = 0.97f
            ) {
                onActivate()
            }
            .semantics {
                // El lector de pantalla anuncia el campo, su valor visible y
                // (vía selectable) el estado seleccionado.
                contentDescription = if (text.isEmpty()) {
                    fieldDescription
                } else {
                    "$fieldDescription, $text"
                }
            }
            .then(
                // El contorno de acento va ANTES del hueco: el modificador
                // exterior pinta por encima del bisel de glassInset (al revés
                // el bisel lo tapa por completo).
                if (isActive) {
                    Modifier.border(1.5.dp, colors.accent, FieldShape)
                } else {
                    Modifier
                }
            )
            .glassInset(colors, FieldShape)
    ) {
        val fontScale = LocalDensity.current.fontScale
        val effectiveScale = fontScale
            .coerceAtLeast(0.85f)
            .coerceAtMost(maxFontScale.coerceAtLeast(1f))
        val textWidthDp =
            (maxWidth.value - FieldInternalPaddingDp * 2f - FieldSafetyMarginDp)
                .coerceAtLeast(40f)
        val emWidth = if (text.isEmpty()) 0f else calcTextEmWidth(text).coerceAtLeast(1f)
        val baseFont = if (isError) ErrorFieldFontSize else fontSize
        val minRendered = if (isError) MinErrorFieldFontSp else MinFieldFontSp
        val rendered = if (text.isEmpty()) {
            baseFont * effectiveScale
        } else {
            // Margen real de 1dp sobre el ancho seguro del texto para que el
            // ajuste por ancho no quede al ras del recorte.
            val maxByWidth = (textWidthDp - 1f) / emWidth
            if (maxByWidth >= minRendered) {
                minOf(maxOf(baseFont * effectiveScale, minRendered), maxByWidth)
            } else {
                minRendered
            }
        }
        val fittedBase = rendered / effectiveScale
        // Scroll horizontal interno cuando ni el mínimo legible cabe con
        // holgura; si el tamaño se topó por ancho pero aun así desborda,
        // también se activa para no recortar el último carácter.
        val needsScroll = emWidth > 0f && rendered * emWidth > textWidthDp - 0.5f
        val scrollState = rememberScrollState()
        LaunchedEffect(text, needsScroll) {
            if (needsScroll) {
                withFrameNanos { }
                scrollState.scrollTo(scrollState.maxValue)
            }
        }
        if (isActive) {
            // Matiz interior sutil del campo activo (bajo el texto y sobre el
            // relleno del hueco); en tema claro es más tenue para conservar
            // el contraste ≥4,5 del placeholder. El campo inactivo no lo lleva.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        colors.accent.copy(
                            alpha = if (colors.isDark) {
                                ActiveFieldTintDarkAlpha
                            } else {
                                ActiveFieldTintLightAlpha
                            }
                        ),
                        FieldShape
                    )
            )
        }
        // El contenedor con scroll ocupa TODA la superficie interior del campo
        // (incluidos los márgenes laterales y el alto completo) para que
        // cualquier arrastre desplace el contenido y no active el campo; el
        // texto conserva su inset visual de 14dp y el centrado vertical.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .then(if (needsScroll) Modifier.horizontalScroll(scrollState) else Modifier)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = FieldInternalPaddingDp.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 16f.boundedSp(maxFontScale),
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.sp,
                        color = colors.muted,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        softWrap = false
                    )
                } else {
                    Text(
                        text = text,
                        fontSize = fittedBase.boundedSp(maxFontScale),
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.sp,
                        color = if (isError) colors.error else colors.onSurface,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * Botón de copiar (zona táctil 48dp, círculo visual [buttonSize]):
 * pulso one-shot al tocar y descripción accesible según la moneda. Cuando
 * [enabled] es false (campo sin número evaluable) queda atenuado, sin clic
 * ni semántica de botón.
 */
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
