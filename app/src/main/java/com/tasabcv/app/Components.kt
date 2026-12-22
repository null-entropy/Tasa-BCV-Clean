package com.tasabcv.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Pulso de presión ONE-SHOT: al tocar, el elemento hace una pequeña
 * animación ACOTADA — encoge hasta [pressedScale] y regresa SIEMPRE a 1f exacto
 * (dos animateTo con el muelle compartido). NO existe estado "presionado"
 * persistente que apagar: la familia de bugs b/414319919 y b/186223077 de
 * foundation 1.6.8 (toques rápidos, presionar+arrastrar) ya no tiene superficie
 * sobre la que colgarse — el peor caso posible es que el pulso se reinicie,
 * nunca que quede congelado. Si el nodo se elimina, un nuevo nodo arranca en
 * 1f exacto (auto-reparación).
 *
 * Detección del tap con [Modifier.clickable] estándar (cancelación por scroll
 * y arrastre correcta por diseño, semántica de accesibilidad incluida). Su
 * fuente de interacciones NO se observa (indication = null): aunque sus
 * emisiones internas fallaran, el visual NO depende de ellas.
 *
 * Cero trabajo por frame: [graphicsLayer] con lambda lee el valor solo al
 * dibujar (sin recomposiciones durante el pulso); costo nulo en reposo.
 *
 * @param pressedScale escala mínima del pulso (0.94f por defecto).
 * @param springSpec muelle compartido; siempre [MotionSpring].
 * @param enabled si es false el toque y la acción de accesibilidad no responden.
 * @param role rol semántico opcional (p. ej. [Role.Button]).
 * @param onClickLabel etiqueta opcional de la acción para el lector de pantalla.
 */
fun Modifier.pulseClick(
    pressedScale: Float = 0.94f,
    springSpec: SpringSpec<Float> = MotionSpring,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val currentOnClick by rememberUpdatedState(onClick)
    val pulse = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()

    this
        .graphicsLayer {
            scaleX = pulse.value
            scaleY = pulse.value
        }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            // Animatable serializa las animaciones: un nuevo pulso cancela el
            // anterior y arranca desde el valor actual; toda secuencia termina
            // en exactamente 1f.
            scope.launch {
                pulse.animateTo(pressedScale, springSpec)
                pulse.animateTo(1f, springSpec)
            }
            currentOnClick()
        }
}

/**
 * Variante SELECCIONABLE del pulso one-shot para pestañas y opciones
 * (Role.Tab / Role.RadioButton): usa [Modifier.selectable] para que el lector
 * de pantalla anuncie estado seleccionado y rol, manteniendo exactamente las
 * mismas garantías del pulso de [pulseClick] (sin estado presionado persistente,
 * sin recomposiciones durante la animación).
 */
fun Modifier.pulseSelectable(
    selected: Boolean,
    role: Role,
    pressedScale: Float = 0.94f,
    springSpec: SpringSpec<Float> = MotionSpring,
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val currentOnClick by rememberUpdatedState(onClick)
    val pulse = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()

    this
        .graphicsLayer {
            scaleX = pulse.value
            scaleY = pulse.value
        }
        .selectable(
            selected = selected,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = enabled,
            role = role,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    pulse.animateTo(pressedScale, springSpec)
                    pulse.animateTo(1f, springSpec)
                }
                currentOnClick()
            }
        )
}

// ---------------------------------------------------------------------------
// Lenguaje de movimiento ÚNICO: toda la app comparte estos muelles.
//   MotionSpring  -> TODO movimiento (indicador deslizante, carrusel USD↔EUR,
//                    transición de tabs, odómetro, tamaño del valor, presiones):
//                    fluido, llega rápido y asienta sin sobresalto (damping
//                    0.9 ≈ sin rebote visible; nunca sale de su burbuja).
//   PopSpring     -> entradas "pop" (delta 0.55→1, mensajes de pill 0.85→1):
//                    rebote mínimo y contenido.
//   Los fades acompañan con tweens cortos (140–200 ms). Prohibido añadir
//   springs ad-hoc fuera de este par (mandato de optimización §1).
// ---------------------------------------------------------------------------
val MotionSpring: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 350f)
val MotionSpringIntOffset: SpringSpec<IntOffset> = spring(dampingRatio = 0.9f, stiffness = 350f)
val PopSpring: SpringSpec<Float> = spring(dampingRatio = 0.75f, stiffness = 420f)

/**
 * Control segmentado neumorfista: el contenedor es un HUECO hundido
 * (bisel invertido, sin sombra) y el indicador es una PÍLDORA elevada que se
 * desliza con spring (degradado + bisel + sombra proyectada). Reutilizado por
 * la barra inferior y el selector USD/EUR: un solo lenguaje de forma/movimiento.
 */
@Composable
fun SlidingSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onOptionSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 56.dp,
    cornerRadius: Dp = height / 2,
    optionRole: Role = Role.RadioButton,
    content: @Composable (option: String, isSelected: Boolean, contentColor: Color) -> Unit = { text, _, color ->
        Text(
            text = text,
            color = color,
            fontSize = 14f.boundedSp(maxScale = 1.12f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            style = MaterialTheme.typography.labelLarge
        )
    }
) {
    val colors = appColors
    val containerShape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .glassInset(colors, containerShape)
            // Recorta el indicador a la silueta redondeada (el spring puede
            // empujarlo hacia las esquinas en el overshoot).
            .clip(containerShape)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val count = options.size.coerceAtLeast(1)
            val inset = 4.dp
            val segmentWidth = (maxWidth - inset * 2) / count
            val indicatorShape = RoundedCornerShape((cornerRadius - 4.dp).coerceAtLeast(0.dp))

            // Fracción 0..(count-1) animada; el indicador desliza con el
            // muelle compartido: fluido y SIEMPRE dentro de la burbuja.
            val fraction by animateFloatAsState(
                targetValue = selectedIndex.toFloat(),
                animationSpec = MotionSpring,
                label = "SegmentIndicator"
            )

            // Píldora elevada que se desliza: degradado + bisel + sombra,
            // con inset visual de 4dp arriba/abajo/laterales.
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = inset.roundToPx() + (segmentWidth.toPx() * fraction).roundToInt(),
                            y = inset.roundToPx()
                        )
                    }
                    .width(segmentWidth)
                    .height(height - inset * 2)
                    .glassRaised(colors, indicatorShape, elevation = 6.dp)
            )

            // Etiquetas por encima del indicador. La zona táctil ocupa TODA
            // la altura del control (≥48dp): el inset de 4dp es solo visual.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = inset)
                    .selectableGroup()
            ) {
                options.forEachIndexed { index, text ->
                    val isSelected = index == selectedIndex

                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) colors.accent else colors.muted,
                        animationSpec = MotionSpringColor,
                        label = "SegmentText"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pulseSelectable(selected = isSelected, role = optionRole) {
                                onOptionSelected(index)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        content(text, isSelected, contentColor)
                    }
                }
            }
        }
    }
}

/**
 * Selector USD/EUR de la calculadora: usa el indicador deslizante compartido.
 * Esquinas redondeadas como las fichas de tasas (32dp, lenguaje visual unificado).
 */
@Composable
fun FloatingSegmentedButton(
    options: List<String>,
    selectedIndex: Int,
    onOptionSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 56.dp,
    cornerRadius: Dp = 32.dp
) {
    SlidingSegmentedControl(
        options = options,
        selectedIndex = selectedIndex,
        onOptionSelected = onOptionSelected,
        modifier = modifier,
        height = height,
        cornerRadius = cornerRadius
    )
}

// ---------------------------------------------------------------------------
// Marco y escala responsiva compartidos por las 3 pestañas (Ajustes, Tasas y
// Calculadora): cero scroll en tamaños normales (con desplazamiento vertical
// de seguridad cuando el alto real no alcanza), márgenes exteriores idénticos
// y textos acotados al alto real disponible (nunca se desbordan con letra
// grande).
// ---------------------------------------------------------------------------

/** Ancho máximo del contenido en pantallas anchas para evitar estiramiento. */
val MaxContentWidth: Dp = 560.dp

/** Margen horizontal de las fichas en las 3 pantallas (24.dp). */
val ScreenHorizontalMargin: Dp = 24.dp

/** Margen vertical entre fichas en las 3 pantallas (20.dp). */
val ScreenVerticalGap: Dp = 20.dp

/** Margen horizontal exterior idéntico en las 3 pantallas según el ancho real. */
fun screenOuterPaddingH(maxWidth: Dp): Dp = when {
    maxWidth < 340.dp -> 16.dp
    maxWidth < 370.dp -> 20.dp
    else -> ScreenHorizontalMargin
}

/**
 * Margen vertical exterior idéntico en las 3 pantallas (12.dp en pantallas
 * normales: sumado a los 8.dp superiores de la barra inferior forma
 * exactamente los 20.dp de ScreenVerticalGap entre la última ficha y la barra).
 */
fun screenOuterPaddingV(maxHeight: Dp): Dp = when {
    maxHeight < 480.dp -> 8.dp
    maxHeight < 580.dp -> 10.dp
    else -> 12.dp
}

/** Separación vertical entre fichas idéntica en las 3 pantallas (20.dp). */
fun screenSectionGap(maxHeight: Dp): Dp = when {
    maxHeight < 400.dp -> 8.dp
    maxHeight < 500.dp -> 12.dp
    maxHeight < 580.dp -> 16.dp
    else -> ScreenVerticalGap
}

/**
 * Cota superior conservadora de ancho por carácter (em) de Poppins para
 * textos de una línea (0,62 em; la ficha de actualización usa 0,57 em).
 */
private const val SingleLineCharEm = 0.62f

/**
 * Tamaño base puro para un texto de UNA línea que debe caber en
 * [availableWidthDp]: conserva [base] y solo reduce lo necesario si el texto no
 * cabe. Usa [charEm] como cota conservadora del glifo; si el texto hereda la
 * separación de bodyLarge ([inheritedLetterSpacing] = true), la descuenta del
 * ancho disponible. [minBase] es un suelo de seguridad bajo (los mínimos
 * legibles de 12sp se conservan por ancho desde 320dp; por debajo solo se
 * garantiza no recortar). Devuelve el tamaño base para usar con boundedSp.
 */
internal fun fittedSingleLineBase(
    base: Float,
    maxFontScale: Float,
    fontScale: Float,
    textLength: Int,
    availableWidthDp: Float,
    inheritedLetterSpacing: Boolean = true,
    minBase: Float = 5f,
    charEm: Float = SingleLineCharEm,
    horizontalMarginDp: Float = 4f
): Float {
    val effectiveScale = fontScale
        .coerceAtLeast(0.85f)
        .coerceAtMost(maxFontScale.coerceAtLeast(1f))
    val chars = textLength.coerceAtLeast(1)
    val letterSpacingDp = if (inheritedLetterSpacing) chars * 0.5f * fontScale else 0f
    val glyphWidthDp = (availableWidthDp - horizontalMarginDp - letterSpacingDp).coerceAtLeast(1f)
    val maxRendered = glyphWidthDp / (chars * charEm.coerceAtLeast(0.1f))
    return minOf(base, maxRendered / effectiveScale).coerceAtLeast(minBase)
}

/**
 * Convierte un tamaño base a [TextUnit] permitiendo que crezca con la letra
 * de Accesibilidad del sistema solo hasta [maxScale] (calculado según el alto
 * libre de la pantalla): evita que las pantallas fijas sin scroll se corten.
 */
@Composable
fun Float.boundedSp(maxScale: Float = 1.15f): TextUnit {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(0.85f)
    val effectiveScale = fontScale.coerceAtMost(maxScale.coerceAtLeast(1f))
    return ((this * effectiveScale) / fontScale).sp
}

@Composable
fun Int.boundedSp(maxScale: Float = 1.15f): TextUnit = toFloat().boundedSp(maxScale)
