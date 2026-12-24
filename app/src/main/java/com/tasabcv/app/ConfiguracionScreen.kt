package com.tasabcv.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Medidas del tab Ajustes calculadas de forma CONTINUA según el alto libre
 * real de la pestaña. Los textos informativos nunca bajan de ~12–12,5sp y la
 * letra del sistema puede crecer hasta 1,2–1,4× según el espacio: si aun así
 * el contenido no cabe (ventana dividida, pantalla muy baja o letra grande),
 * la pantalla habilita un desplazamiento vertical de seguridad en lugar de
 * encoger la letra o colapsar la cuadrícula de temas.
 */
private data class AjustesSizing(
    val titleFontSize: Float,
    val bodyFontSize: Float,
    val smallFontSize: Float,
    val labelFontSize: Float,
    val bannerTitleSize: Float,
    val bannerPaddingV: Dp,
    val bannerIconBox: Dp,
    val cardPaddingV: Dp,
    val sectionGap: Dp,
    val infoRowV: Dp,
    val infoPaddingV: Dp,
    val maxFontScale: Float
)

private fun ajustesSizing(availableHeightDp: Int): AjustesSizing {
    // t: 0 hasta 660dp de alto útil (mínimos legibles que ya caben en un
    // teléfono típico de 360×800dp sin scroll), 1 desde 820dp (tamaños
    // cómodos). Nunca se baja de los mínimos: si no cabe, la pantalla se
    // vuelve desplazable.
    val t = ((availableHeightDp - 660f) / 160f).coerceIn(0f, 1f)
    return AjustesSizing(
        titleFontSize = 15.5f + 2.5f * t,        // 15,5..18,0
        bodyFontSize = 12.5f + 2.0f * t,          // 12,5..14,5
        smallFontSize = 12.0f + 1.0f * t,         // 12,0..13,0 (lema)
        labelFontSize = 12.0f + 1.5f * t,         // 12,0..13,5 (etiquetas de tema)
        bannerTitleSize = 13.5f + 2.0f * t,       // 13,5..15,5
        bannerPaddingV = (6f + 4f * t).dp,
        bannerIconBox = (28f + 8f * t).dp,
        cardPaddingV = (12f + 4f * t).dp,
        sectionGap = (6f + 4f * t).dp,
        infoRowV = (3f + 2.5f * t).dp,
        infoPaddingV = (8f + 4f * t).dp,
        maxFontScale = 1.2f + 0.2f * t            // 1,20..1,40
    )
}

// ---------------------------------------------------------------------------
// Mediciones del plan de Ajustes para decidir si hace falta desplazamiento
// de seguridad. Se usa el medidor real de Compose (TextMeasurer) una sola vez
// por cambio de tamaño/letra: costo cero en reposo y sin estimaciones frágiles.
// La vista previa de cada tema es cuadrada (1:1): su alto mínimo depende del
// ancho real de la celda, no de una altura fija que se deforme al estirarse.
// ---------------------------------------------------------------------------

/** Zonas táctiles mínimas cómodas (≈48dp) de controles de Ajustes. */
private val UpdateCardMinTouchHeight = 48.dp
private val InfoRowMinTouchHeight = 48.dp

/** Altura (dp) de un texto envuelto al ancho dado, con la tipografía real. */
private fun measureTextHeightDp(
    measurer: TextMeasurer,
    density: Density,
    text: String,
    fontSizeSp: Float,
    fontWeight: FontWeight,
    letterSpacingSp: Float,
    maxWidthDp: Float,
    maxLines: Int = Int.MAX_VALUE
): Float {
    val style = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontSize = fontSizeSp.sp,
        fontWeight = fontWeight,
        letterSpacing = letterSpacingSp.sp
    )
    val maxWidthPx = with(density) {
        maxWidthDp.coerceAtLeast(1f).dp.roundToPx()
    }.coerceAtLeast(1)
    val layout = measurer.measure(
        text = AnnotatedString(text),
        style = style,
        maxLines = maxLines,
        constraints = Constraints(maxWidth = maxWidthPx),
        density = Density(density.density, fontScale = 1f)
    )
    return layout.size.height / density.density
}

/** Tamaño renderizado que produce [boundedSp] para una escala del sistema. */
private fun renderedFontSize(base: Float, fontScale: Float, maxFontScale: Float): Float =
    base * fontScale.coerceAtLeast(0.85f).coerceAtMost(maxFontScale.coerceAtLeast(1f))

/** Textos de Ajustes resueltos (se miden para planear el alto necesario). */
private data class AjustesTexts(
    val widgetTitle: String,
    val widgetDescription: String,
    val personalTitle: String,
    val bannerSubtitle: String,
    val temasTitle: String,
    val updateWorst: String,
    val infoVersionLabel: String,
    val versionValue: String,
    val infoCreadorLabel: String,
    val infoCreadorValue: String,
    val lema: String,
    val themeLongestLabel: String
)

private data class AjustesPlan(
    val personalizacionMinHeight: Dp,
    val needsScroll: Boolean
)

private fun computeAjustesPlan(
    measurer: TextMeasurer,
    density: Density,
    fontScale: Float,
    sizing: AjustesSizing,
    cardInnerWidthDp: Float,
    infoInnerWidthDp: Float,
    maxHeightDp: Float,
    outerV: Dp,
    gap: Dp,
    cardPaddingV: Dp,
    lemaBase: Float,
    lemaMaxScale: Float,
    texts: AjustesTexts
): AjustesPlan {
    // Texto hereda LocalTextStyle.bodyLarge (0.5sp de separación de letras).
    val ls = 0.5f * fontScale
    val titleR = renderedFontSize(sizing.titleFontSize, fontScale, sizing.maxFontScale)
    val bodyR = renderedFontSize(sizing.bodyFontSize, fontScale, sizing.maxFontScale)
    val bannerTitleR = renderedFontSize(sizing.bannerTitleSize, fontScale, sizing.maxFontScale)
    val labelR = renderedFontSize(sizing.labelFontSize, fontScale, sizing.maxFontScale)

    val titleLine = measureTextHeightDp(
        measurer, density, texts.widgetTitle, titleR, FontWeight.SemiBold, ls, 10_000f, 1
    )
    val bodyLine = measureTextHeightDp(
        measurer, density, texts.infoVersionLabel, bodyR, FontWeight.Medium, ls, 10_000f, 1
    )
    val bodySemiLine = measureTextHeightDp(
        measurer, density, texts.infoCreadorValue, bodyR, FontWeight.SemiBold, ls, 10_000f, 1
    )
    val infoRowLine = maxOf(bodyLine, bodySemiLine)
    val bannerTitleLine = measureTextHeightDp(
        measurer, density, texts.temasTitle, bannerTitleR, FontWeight.SemiBold, ls, 10_000f, 1
    )
    val labelLine = measureTextHeightDp(
        measurer, density, texts.themeLongestLabel, labelR, FontWeight.Medium, ls, 10_000f, 1
    )

    // Ficha 1: Añadir Widget (título + descripción envuelta).
    val descHeight = measureTextHeightDp(
        measurer, density, texts.widgetDescription, bodyR, FontWeight.Normal, ls, cardInnerWidthDp
    )
    val card1Height = 2f * cardPaddingV.value + maxOf(22f, titleLine) +
        sizing.sectionGap.value + descHeight

    // Ficha 3: Buscar actualización (texto de una línea autoajustado al ancho
    // con el helper compartido; cota 0,57em/carácter y sin separación extra).
    val updateBase = fittedSingleLineBase(
        base = sizing.titleFontSize,
        maxFontScale = sizing.maxFontScale,
        fontScale = fontScale,
        textLength = texts.updateWorst.length,
        availableWidthDp = cardInnerWidthDp,
        inheritedLetterSpacing = false,
        minBase = 5f,
        charEm = 0.57f,
        horizontalMarginDp = 0f
    )
    val updateRendered = renderedFontSize(updateBase, fontScale, sizing.maxFontScale)
    val updateLine = measureTextHeightDp(
        measurer, density, texts.updateWorst, updateRendered, FontWeight.SemiBold, 0f,
        cardInnerWidthDp, 1
    )
    // El texto inactivo («Buscar actualización») se pinta a titleFontSize
    // completo y es más alto que el texto largo autoajustado: la ficha debe
    // presupuestarse con la línea MÁS ALTA posible para que el plan nunca
    // subestime su alto (ni active scroll tarde en letra grande), y con la
    // zona táctil mínima de 48dp.
    val updateCardHeight = maxOf(
        2f * cardPaddingV.value + maxOf(updateLine, titleLine),
        UpdateCardMinTouchHeight.value
    )

    // Ficha 4: información (3 filas + divisores + lema en una línea). La fila
    // «Fuente» es presionable y reserva una zona táctil de ≥48dp.
    val infoRowHeight = 2f * sizing.infoRowV.value + infoRowLine
    val infoTouchRowHeight = maxOf(infoRowHeight, InfoRowMinTouchHeight.value)
    val lemaRendered = renderedFontSize(lemaBase, fontScale, lemaMaxScale)
    val lemaLine = measureTextHeightDp(
        measurer, density, texts.lema, lemaRendered, FontWeight.Normal, ls,
        infoInnerWidthDp, 1
    )
    val infoCardHeight = 2f * sizing.infoPaddingV.value +
        2f * infoRowHeight + infoTouchRowHeight + 3f +
        sizing.sectionGap.value + lemaLine

    // Ficha 2: Personalización (alto mínimo con la cuadrícula útil garantizada).
    val bannerTextWidth =
        (cardInnerWidthDp - 24f - sizing.bannerIconBox.value - 10f).coerceAtLeast(40f)
    val bannerTextHeight = measureTextHeightDp(
        measurer, density, texts.bannerSubtitle, bodyR, FontWeight.SemiBold, ls, bannerTextWidth
    )
    val bannerHeight = maxOf(sizing.bannerIconBox.value, bannerTextHeight) +
        2f * sizing.bannerPaddingV.value
    val temasRowHeight = maxOf(bannerTitleLine, bodyLine, 13f)
    val personalFixed = 2f * cardPaddingV.value + maxOf(22f, titleLine) +
        sizing.sectionGap.value + bannerHeight +
        (sizing.sectionGap.value + 2f) + temasRowHeight + sizing.sectionGap.value
    // La vista previa de cada tema es CUADRADA (1:1): su alto mínimo es el
    // ancho real de una celda (4 columnas con 8dp de separación) más los 4dp
    // del hueco y la caja de línea de la etiqueta. La caja de línea se toma
    // como la mayor entre la calculada por lineHeight (1,4em) y la medida real,
    // con 1dp de holgura para redondeos de layout/fuente.
    val previewCellWidth = ((cardInnerWidthDp - 3f * 8f) / 4f).coerceAtLeast(1f)
    val labelLineHeight = renderedFontSize(
        sizing.labelFontSize, fontScale, sizing.maxFontScale
    ) * 1.4f
    val labelBoxHeight = maxOf(labelLineHeight, labelLine)
    val gridMinHeight = previewCellWidth + 4f + labelBoxHeight + 1f
    val personalMin = personalFixed + gridMinHeight

    val totalMin = 2f * outerV.value + card1Height + gap.value + personalMin +
        gap.value + updateCardHeight + gap.value + infoCardHeight
    return AjustesPlan(
        personalizacionMinHeight = personalMin.dp,
        needsScroll = totalMin > maxHeightDp + 1f
    )
}

/**
 * Tab Ajustes (a la izquierda de Tasas), SIN título: el contenido arranca
 * directo. Cuatro fichas del mismo lenguaje visual (glassRaised 32dp):
 *   1. "Añadir widget": acción principal, arriba; ancla el widget (API 26+)
 *      con texto explicativo en alineación normal.
 *   2. "Personalización": banner informativo del modo + selección de tema
 *      (Sistema/Azul/Verde/Rosado) con doble tono claro/oscuro por opción.
 *   3. "Buscar actualización": ficha-botón compacta (solo texto centrado con
 *      la misma transición del pie de Tasas) que busca, descarga e instala.
 *   4. Información fija al pie: versión, fuente, creador y lema.
 * Las 3 separaciones entre fichas y el marco exterior usan el mismo margen
 * universal de toda la app. Las vistas previas de tema son cuadradas (1:1) y
 * nunca se estiran ni aplastan con la letra o la densidad. En tamaños normales
 * no hay desplazamiento; si el alto real no alcanza para letra legible y una
 * cuadrícula de miniaturas cuadradas útil, se habilita un desplazamiento
 * vertical de seguridad.
 */
@Composable
fun ConfiguracionScreen() {
    val colors = appColors
    val context = LocalContext.current

    // ¿El launcher permite anclar widgets? (API 26+). Se consulta UNA vez:
    // cero trabajo repetido por recomposición.
    val pinSupported = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                context.getSystemService(Context.APPWIDGET_SERVICE) as AppWidgetManager
            manager.isRequestPinAppWidgetSupported
        } else {
            false
        }
    }

    val dash = stringResource(R.string.symbol_dash)
    val versionName = remember(dash) {
        try {
            context.packageManager
                .getPackageInfo(context.packageName, 0).versionName ?: dash
        } catch (_: Exception) {
            dash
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
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize()
        ) {
            val availH = maxHeight
            val isNarrow = maxWidth < 360.dp
            val sizing = remember(availH.value) { ajustesSizing(availH.value.toInt()) }
            val outerH = screenOuterPaddingH(maxWidth)
            val outerV = screenOuterPaddingV(maxHeight)
            val gap = screenSectionGap(maxHeight)
            val cardPaddingH = if (isNarrow) 16.dp else 20.dp
            val cardInnerWidthDp =
                (maxWidth - outerH * 2 - cardPaddingH * 2).value.coerceAtLeast(1f)
            // Ancho interior real (sin suelo artificial de 200dp): en pantallas
            // muy estrechas (<300dp) el lema y las filas se autoajustan.
            val infoInnerWidthDp = (maxWidth - outerH * 2 - 32.dp).value.coerceAtLeast(1f)

            val density = LocalDensity.current
            val fontScale = density.fontScale
            val measurer = rememberTextMeasurer()

            // El lema cierra SIEMPRE en una línea: crece con la letra del
            // sistema solo si cabe en el ancho interior. En anchos <~311dp
            // (interior <247,25dp) baja excepcionalmente de 11,5sp para nunca
            // recortarse; en 320dp+ se mantiene en ≥11,5–12sp (320dp → 11,9sp).
            val lemaMaxRendered = infoInnerWidthDp / 21.5f
            val lemaBase = minOf(sizing.smallFontSize, lemaMaxRendered)
            val lemaMaxScale = (lemaMaxRendered / lemaBase).coerceIn(1f, sizing.maxFontScale)

            val texts = AjustesTexts(
                widgetTitle = stringResource(R.string.ajustes_widget_title),
                widgetDescription = stringResource(
                    if (pinSupported) R.string.ajustes_widget_description
                    else R.string.ajustes_widget_description_manual
                ),
                personalTitle = stringResource(R.string.ajustes_personalizacion_title),
                bannerSubtitle = stringResource(R.string.ajustes_modo_subtitulo),
                temasTitle = stringResource(R.string.ajustes_temas_titulo),
                updateWorst = stringResource(R.string.update_card_downloading, 100),
                infoVersionLabel = stringResource(R.string.ajustes_info_version),
                versionValue = versionName,
                infoCreadorLabel = stringResource(R.string.ajustes_info_creador),
                infoCreadorValue = stringResource(R.string.ajustes_info_creador_nombre),
                lema = stringResource(R.string.ajustes_info_lema),
                themeLongestLabel = stringResource(R.string.tema_sistema)
            )

            val plan = remember(
                texts, sizing, density, fontScale, cardInnerWidthDp, infoInnerWidthDp,
                maxHeight, outerV, gap, sizing.cardPaddingV, lemaBase, lemaMaxScale
            ) {
                computeAjustesPlan(
                    measurer = measurer,
                    density = density,
                    fontScale = fontScale,
                    sizing = sizing,
                    cardInnerWidthDp = cardInnerWidthDp,
                    infoInnerWidthDp = infoInnerWidthDp,
                    maxHeightDp = maxHeight.value,
                    outerV = outerV,
                    gap = gap,
                    cardPaddingV = sizing.cardPaddingV,
                    lemaBase = lemaBase,
                    lemaMaxScale = lemaMaxScale,
                    texts = texts
                )
            }

            val scrollState = rememberScrollState()
            val columnModifier = if (plan.needsScroll) {
                Modifier.fillMaxSize().verticalScroll(scrollState)
            } else {
                Modifier.fillMaxSize()
            }
            val widgetTitleBase = fittedSingleLineBase(
                base = sizing.titleFontSize,
                maxFontScale = sizing.maxFontScale,
                fontScale = fontScale,
                textLength = texts.widgetTitle.length,
                availableWidthDp = (cardInnerWidthDp - 56f).coerceAtLeast(40f)
            )
            val widgetActionLabel = stringResource(R.string.ajustes_widget_action_a11y)
            val card1Modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (pinSupported) {
                        Modifier.pulseClick(
                            pressedScale = 0.97f,
                            role = Role.Button,
                            onClickLabel = widgetActionLabel
                        ) {
                            tryPinWidget(context)
                        }
                    } else {
                        Modifier
                    }
                )
                .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 12.dp)
                .padding(horizontal = cardPaddingH, vertical = sizing.cardPaddingV)

            Column(
                modifier = columnModifier.padding(horizontal = outerH, vertical = outerV)
            ) {
                // FICHA 1 — Añadir widget: superficie SIEMPRE elevada; si el
                // launcher soporta requestPinAppWidget, el toque hace el pulso
                // one-shot compartido. Si no, muestra instrucciones manuales y
                // queda estática (sin semántica de botón).
                Box(modifier = card1Modifier) {
                    Column {
                        // Ícono a la IZQUIERDA (no centrado); título "Añadir Widget"
                        // centrado con margen lateral para nunca pisar el ícono.
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Icon(
                                Icons.Filled.Widgets,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier
                                    .size(22.dp)
                                    .align(Alignment.CenterStart)
                            )
                            Text(
                                text = texts.widgetTitle,
                                fontSize = widgetTitleBase.boundedSp(sizing.maxFontScale),
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 28.dp)
                            )
                        }
                        Spacer(Modifier.height(sizing.sectionGap))
                        // Alineación natural a la izquierda (sin justificar): con
                        // letra grande el justificado estira las líneas y deja
                        // huecos enormes entre palabras.
                        // Altura de línea natural de Poppins (sin lineHeight fijo).
                        Text(
                            text = texts.widgetDescription,
                            fontSize = sizing.bodyFontSize.boundedSp(sizing.maxFontScale),
                            color = colors.muted,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Los 3 huecos entre las 4 fichas usan el MISMO margen
                // universal pegadito que separa las fichas de Tasas, Calculadora
                // y la barra inferior de pestañas.
                Spacer(Modifier.height(gap))

                PersonalizacionCard(
                    sizing = sizing,
                    cardPaddingH = cardPaddingH,
                    title = texts.personalTitle,
                    modifier = if (plan.needsScroll) {
                        Modifier
                            .fillMaxWidth()
                            .height(plan.personalizacionMinHeight)
                    } else {
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    }
                )

                Spacer(Modifier.height(gap))

                UpdateCheckCard(sizing, cardPaddingH, cardInnerWidthDp)

                Spacer(Modifier.height(gap))

                // FICHA 4 — Información fija: no es un botón (sin pulseClick).
                // Filas etiqueta↔valor + lema centrado en 1 sola línea como cierre.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 10.dp)
                        .padding(horizontal = 16.dp, vertical = sizing.infoPaddingV)
                ) {
                    Column {
                        InfoRow(
                            label = texts.infoVersionLabel,
                            value = texts.versionValue,
                            fontSize = sizing.bodyFontSize,
                            maxFontScale = sizing.maxFontScale,
                            rowV = sizing.infoRowV,
                            availableWidthDp = infoInnerWidthDp
                        )
                        HorizontalDivider(color = colors.divider)
                        InfoRow(
                            label = stringResource(R.string.ajustes_info_fuente),
                            value = DolarRepository.FUENTE,
                            fontSize = sizing.bodyFontSize,
                            maxFontScale = sizing.maxFontScale,
                            rowV = sizing.infoRowV,
                            availableWidthDp = infoInnerWidthDp,
                            // Fuente clicable: abre el sitio del proveedor en el
                            // navegador. El valor en color de acento y subrayado
                            // es la pista visual discreta de enlace (sin flechita);
                            // la fila tiene zona táctil de ≥48dp y acción descrita.
                            onClickLabel = stringResource(R.string.ajustes_fuente_a11y),
                            onClick = { openFuente(context) }
                        )
                        HorizontalDivider(color = colors.divider)
                        InfoRow(
                            label = texts.infoCreadorLabel,
                            value = texts.infoCreadorValue,
                            fontSize = sizing.bodyFontSize,
                            maxFontScale = sizing.maxFontScale,
                            rowV = sizing.infoRowV,
                            availableWidthDp = infoInnerWidthDp
                        )
                        HorizontalDivider(color = colors.divider)
                        // El lema cierra la ficha siempre en 1 sola línea centrada.
                        // Sin separación extra entre letras: a 11,9sp ya cabe en
                        // el ancho interior de 320dp sin recortarse (con los
                        // 0,5sp heredados de bodyLarge se saldría).
                        Text(
                            text = texts.lema,
                            fontSize = lemaBase.boundedSp(lemaMaxScale),
                            letterSpacing = 0.sp,
                            color = colors.muted,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = sizing.sectionGap)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Ficha 3 — "Buscar actualización": ficha compacta que actúa únicamente como
 * botón, sin ícono y solo con el texto centrado coherente con las demás fichas.
 * La transición entre textos ("Buscar actualización" -> "Buscando…" ->
 * "Ya tienes la última versión" / "Descargando…" / "Sin conexión" / errores)
 * usa estrictamente la MISMA animación que el texto del pie de Tasas (StatusPill).
 */
@Composable
private fun UpdateCheckCard(sizing: AjustesSizing, cardPaddingH: Dp, textWidthDp: Float) {
    val colors = appColors
    val context = LocalContext.current
    val state = AppUpdater.manualState
    val updateActionLabel = stringResource(R.string.update_card_idle)
    // Solo en Idle la ficha ejecuta una acción; en el resto de estados la
    // acción no está disponible y el lector debe reflejarlo (sin cambiar el
    // aspecto visual ni la animación del texto).
    val canStartUpdate = state is ManualUpdateState.Idle
    val fontScale = LocalDensity.current.fontScale

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // El pulso envuelve todo el cristal (fondo, borde y sombra).
            .pulseClick(
                pressedScale = 0.97f,
                enabled = canStartUpdate,
                role = Role.Button,
                onClickLabel = if (canStartUpdate) updateActionLabel else null
            ) {
                AppUpdater.onManualCardClick(context)
            }
            .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 12.dp)
            // Zona táctil mínima cómoda (48dp): el contenido queda centrado.
            .heightIn(min = UpdateCardMinTouchHeight)
            .padding(horizontal = cardPaddingH, vertical = sizing.cardPaddingV),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = {
                (fadeIn(tween(180)) +
                    slideInVertically(MotionSpringIntOffset) { it / 3 } +
                    scaleIn(PopSpring, initialScale = 0.85f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(140)))
            },
            contentKey = { it.animationKey },
            label = "UpdateCheckCardText"
        ) { current ->
            val (text, textColor) = when (current) {
                ManualUpdateState.Idle ->
                    stringResource(R.string.update_card_idle) to colors.onSurface
                ManualUpdateState.Checking ->
                    stringResource(R.string.update_card_checking) to colors.muted
                ManualUpdateState.UpToDate ->
                    stringResource(R.string.update_card_up_to_date) to colors.deltaDown
                ManualUpdateState.Offline ->
                    stringResource(R.string.update_card_offline) to colors.error
                ManualUpdateState.CheckFailed ->
                    stringResource(R.string.update_card_check_failed) to colors.error
                ManualUpdateState.DownloadFailed ->
                    stringResource(R.string.update_card_download_failed) to colors.error
                ManualUpdateState.VerificationFailed ->
                    stringResource(R.string.update_card_verify_failed) to colors.error
                ManualUpdateState.InstallFailed ->
                    stringResource(R.string.update_card_install_failed) to colors.error
                ManualUpdateState.PendingPermissionDenied ->
                    stringResource(R.string.update_card_permission_denied) to colors.error
                ManualUpdateState.PendingMissing ->
                    stringResource(R.string.update_card_pending_missing) to colors.error
                is ManualUpdateState.Downloading ->
                    stringResource(R.string.update_card_downloading, current.progress) to colors.accent
            }
            // Los mensajes largos se ajustan en una línea en vez de recortarse.
            // 0,57 em por carácter es cota superior conservadora de Poppins
            // SemiBold (el mayor ancho real es 0.553 em/char y 20,15 em totales
            // en "Actualización pendiente no encontrada"): a 320dp el mensaje
            // más largo queda en ~12,6sp; en anchos extremos (<305dp) el suelo
            // baja para no recortar (los mínimos de 12sp rigen desde 320dp).
            val effectiveFontSize = fittedSingleLineBase(
                base = sizing.titleFontSize,
                maxFontScale = sizing.maxFontScale,
                fontScale = fontScale,
                textLength = text.length,
                availableWidthDp = textWidthDp,
                inheritedLetterSpacing = false,
                minBase = 5f,
                charEm = 0.57f,
                horizontalMarginDp = 0f
            )
            Text(
                text = text,
                fontSize = effectiveFontSize.boundedSp(sizing.maxFontScale),
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.sp,
                color = textColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Ficha "Personalización": encabezado con pincel, banner informativo del modo
 * (estático, sin flecha: solo comunica) y cuadrícula de 4 temas. La selección
 * persiste y repinta el widget al momento. Sin línea divisoria entre el banner
 * y la fila "Temas" (separación limpia y más compacta); la cuadrícula usa
 * vistas previas cuadradas (1:1) centradas en el espacio sobrante y el plan
 * de desplazamiento de seguridad garantiza que nunca se aplasten.
 */
@Composable
private fun PersonalizacionCard(
    sizing: AjustesSizing,
    cardPaddingH: Dp,
    title: String,
    modifier: Modifier = Modifier
) {
    val colors = appColors
    val context = LocalContext.current
    val variant = ThemeStore.variant
    val isDark = colors.isDark
    val temasTitle = stringResource(R.string.ajustes_temas_titulo)
    val claroLabel = stringResource(R.string.modo_claro)
    val oscuroLabel = stringResource(R.string.modo_oscuro)
    val modeDescription = stringResource(
        R.string.modo_activo_a11y,
        if (isDark) oscuroLabel else claroLabel
    )

    BoxWithConstraints(modifier = modifier) {
        val innerWidthDp = (maxWidth - cardPaddingH * 2).value
        val titleBase = fittedSingleLineBase(
            base = sizing.titleFontSize,
            maxFontScale = sizing.maxFontScale,
            fontScale = LocalDensity.current.fontScale,
            textLength = title.length,
            availableWidthDp = (innerWidthDp - 56f).coerceAtLeast(40f)
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 12.dp)
                .padding(horizontal = cardPaddingH, vertical = sizing.cardPaddingV)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Encabezado: pincel a la izquierda + título centrado con margen.
                Box(modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        Icons.Filled.Brush,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier
                            .size(22.dp)
                            .align(Alignment.CenterStart)
                    )
                    Text(
                        text = title,
                        fontSize = titleBase.boundedSp(sizing.maxFontScale),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 28.dp)
                    )
                }

                Spacer(Modifier.height(sizing.sectionGap))

                // Banner informativo (NO tocable, sin chevron): ícono + explicación
                // con alineación natural al inicio para nunca dejar huecos grandes
                // entre palabras. Altura natural del texto (sin lineHeight fijo).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassInset(colors, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = sizing.bannerPaddingV),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(sizing.bannerIconBox)
                            .glassInset(colors, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Brightness6,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.ajustes_modo_subtitulo),
                        fontSize = sizing.bodyFontSize.boundedSp(sizing.maxFontScale),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.muted,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Sin línea divisoria: un solo respiro vertical limpio (un poco
                // mayor que el hueco estándar para no pegar banner y fila).
                Spacer(Modifier.height(sizing.sectionGap + 2.dp))

                // Fila "Temas" + indicador del modo del sistema (informativo):
                // el modo activo se resalta; el otro queda apagado. En anchos
                // muy estrechos (<305dp) los tres textos se autoajustan juntos
                // para no recortarse; desde 320dp conservan sus tamaños.
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val rowFontScale = LocalDensity.current.fontScale
                    val fixedRowWidthDp = 2f * (13f + 4f) + 12f
                    val weightedUnits =
                        temasTitle.length * (sizing.bannerTitleSize / sizing.bodyFontSize) +
                            (claroLabel.length + oscuroLabel.length + 1)
                    val modeBase = fittedSingleLineBase(
                        base = sizing.bodyFontSize,
                        maxFontScale = sizing.maxFontScale,
                        fontScale = rowFontScale,
                        textLength = kotlin.math.ceil(weightedUnits.toDouble())
                            .toInt()
                            .coerceAtLeast(1),
                        availableWidthDp = (maxWidth.value - fixedRowWidthDp).coerceAtLeast(1f),
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    val fitRatio = (modeBase / sizing.bodyFontSize).coerceIn(0f, 1f)
                    val temasBase = sizing.bannerTitleSize * fitRatio
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = temasTitle,
                            fontSize = temasBase.boundedSp(sizing.maxFontScale),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            letterSpacing = 0.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        Row(
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = modeDescription
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ModeIndicator(
                                icon = Icons.Filled.LightMode,
                                label = claroLabel,
                                active = !isDark,
                                fontSize = modeBase,
                                maxFontScale = sizing.maxFontScale
                            )
                            Text(
                                text = stringResource(R.string.modo_separador),
                                fontSize = modeBase.boundedSp(sizing.maxFontScale),
                                letterSpacing = 0.sp,
                                color = colors.muted,
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )
                            ModeIndicator(
                                icon = Icons.Filled.DarkMode,
                                label = oscuroLabel,
                                active = isDark,
                                fontSize = modeBase,
                                maxFontScale = sizing.maxFontScale
                            )
                        }
                    }
                }

                Spacer(Modifier.height(sizing.sectionGap))

                // Cuadrícula: 4 vistas previas cuadradas (1:1) de alto propio.
                // La fila se centra en el espacio vertical sobrante de la ficha
                // para absorber pantallas altas sin estirar las miniaturas.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeVariant.values().forEach { candidate ->
                            ThemePreviewCell(
                                variant = candidate,
                                selected = candidate == variant,
                                sizing = sizing,
                                modifier = Modifier.weight(1f),
                                onSelect = {
                                    if (ThemeStore.variant != candidate) {
                                        ThemeStore.select(candidate)
                                        DolarWidgetProvider.refreshAll(context)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Indicador ☀/☾ del modo del sistema: activo resaltado, inactivo apagado. */
@Composable
private fun ModeIndicator(
    icon: ImageVector,
    label: String,
    active: Boolean,
    fontSize: Float,
    maxFontScale: Float
) {
    val colors = appColors
    val color = if (active) colors.onSurface else colors.muted
    Icon(
        icon,
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(13.dp)
    )
    Spacer(Modifier.width(4.dp))
    Text(
        text = label,
        fontSize = fontSize.boundedSp(maxFontScale),
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = color,
        letterSpacing = 0.sp,
        maxLines = 1,
        softWrap = false
    )
}

/**
 * Celda de tema: previsualización CUADRADA (1:1) de DOBLE tono — banda clara
 * arriba, banda oscura abajo, hairline divisor — con la paleta REAL de esa
 * variante; bajo las bandas, la etiqueta. La proporción es fija por ancho de
 * celda (nunca se estira con el alto disponible). Seleccionada = borde de
 * acento + insignia de check. Todo el dibujo es estático (una sola pasada,
 * cero animación continua).
 */
@Composable
private fun ThemePreviewCell(
    variant: ThemeVariant,
    selected: Boolean,
    sizing: AjustesSizing,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit
) {
    val colors = appColors
    val light = ThemeStore.paletteFor(variant, isDark = false)
    val dark = ThemeStore.paletteFor(variant, isDark = true)
    val shape = RoundedCornerShape(18.dp)
    val labelText = stringResource(themeLabelRes(variant))
    val themeDescription = stringResource(
        if (selected) R.string.tema_a11y_seleccionado else R.string.tema_a11y_no_seleccionado,
        labelText
    )
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(
        modifier = modifier
            .pulseClick(pressedScale = 0.97f) { onSelect() }
            // Un solo foco accesible por tema: la miniatura, la insignia y la
            // etiqueta visible quedan ocultos como nodos separados y el lector
            // anuncia una única descripción con el estado de selección.
            .clearAndSetSemantics {
                contentDescription = themeDescription
                role = Role.Button
                onClick {
                    onSelect()
                    true
                }
            }
    ) {
        val labelBase = fittedSingleLineBase(
            base = sizing.labelFontSize,
            maxFontScale = sizing.maxFontScale,
            fontScale = fontScale,
            textLength = labelText.length,
            availableWidthDp = maxWidth.value,
            inheritedLetterSpacing = false
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // Proporción cuadrada estable (1:1): el alto sale del ancho
                    // real de la celda y nunca se deforma con la pantalla.
                    .aspectRatio(1f)
                    .clip(shape)
                    .border(
                        if (selected) 1.5.dp else 1.dp,
                        if (selected) colors.accent else colors.muted.copy(alpha = 0.25f),
                        shape
                    )
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    PreviewBand(
                        palette = light,
                        showEndPill = false,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.muted.copy(alpha = 0.32f))
                    )
                    PreviewBand(
                        palette = dark,
                        showEndPill = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(16.dp)
                            .background(colors.accent, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = colors.backgroundTop,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = labelText,
                fontSize = labelBase.boundedSp(sizing.maxFontScale),
                // Caja de línea IDÉNTICA en las 4 celdas (proporcional a la
                // etiqueta base): aunque «Sistema» reduzca su fontSize por
                // ancho, todas las vistas previas conservan el mismo alto. El
                // plan de Ajustes calcula el mínimo con esta misma fórmula.
                lineHeight = (sizing.labelFontSize * 1.4f).boundedSp(sizing.maxFontScale),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                letterSpacing = 0.sp,
                color = if (selected) colors.onSurface else colors.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Banda de la previsualización: cristal de esa paleta + mini esqueleto. */
@Composable
private fun PreviewBand(
    palette: AppColors,
    showEndPill: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.surfaceTop.copy(alpha = 1f),
                        palette.surfaceBottom.copy(alpha = 1f)
                    )
                )
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(palette.accent, CircleShape)
        )
        Spacer(Modifier.width(5.dp))
        Column(modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (showEndPill) 0.8f else 0.62f)
                    .height(3.5.dp)
                    .background(palette.muted.copy(alpha = 0.55f), RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.height(2.5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (showEndPill) 0.55f else 0.42f)
                    .height(3.5.dp)
                    .background(palette.muted.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
            )
        }
        if (showEndPill) {
            Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(width = 12.dp, height = 7.dp)
                    .background(palette.accent, RoundedCornerShape(4.dp))
            )
        }
    }
}

private fun themeLabelRes(variant: ThemeVariant): Int = when (variant) {
    ThemeVariant.SISTEMA -> R.string.tema_sistema
    ThemeVariant.AZUL -> R.string.tema_azul
    ThemeVariant.VERDE -> R.string.tema_verde
    ThemeVariant.ROSADO -> R.string.tema_rosado
}

/** Fila de la ficha de información: etiqueta a la izquierda, valor a la derecha.
 *  Con [onClick] la fila es presionable (pulso one-shot) y actúa como enlace.
 *  El tamaño se limita al ancho interior para que etiqueta y valor nunca se
 *  corten ni se pisen en pantallas de 320dp con letra grande. */
@Composable
private fun InfoRow(
    label: String,
    value: String,
    fontSize: Float,
    maxFontScale: Float,
    rowV: Dp,
    availableWidthDp: Float,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = appColors
    val fittedBase = fittedSingleLineBase(
        base = fontSize,
        maxFontScale = maxFontScale,
        fontScale = LocalDensity.current.fontScale,
        textLength = label.length + value.length,
        availableWidthDp = availableWidthDp
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.pulseClick(
                        pressedScale = 0.97f,
                        role = Role.Button,
                        onClickLabel = onClickLabel
                    ) { onClick() }
                } else {
                    Modifier
                }
            )
            // La fila presionable reserva una zona táctil de ≥48dp; las filas
            // informativas conservan su altura compacta.
            .then(
                if (onClick != null) Modifier.heightIn(min = InfoRowMinTouchHeight)
                else Modifier
            )
            .padding(vertical = rowV),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = fittedBase.boundedSp(maxFontScale),
            fontWeight = FontWeight.Medium,
            color = colors.muted,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = fittedBase.boundedSp(maxFontScale),
            fontWeight = FontWeight.SemiBold,
            // Pista visual discreta de enlace cuando la fila es presionable.
            color = if (onClick != null) colors.accent else colors.onSurface,
            textDecoration = if (onClick != null) TextDecoration.Underline else null,
            maxLines = 1
        )
    }
}

/** Abre el sitio de la fuente de datos en el navegador (silencioso si no hay). */
private fun openFuente(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dolarapi.com")))
    } catch (_: Exception) {
    }
}

/**
 * Ancla el widget al escritorio (sistema de Android 8+ muestra el diálogo de
 * confirmación). Devuelve false si el launcher no soporta el anclado: la
 * ficha ya muestra en ese caso los pasos manuales, así que no hay más UI.
 */
private fun tryPinWidget(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    return try {
        val manager = context.getSystemService(Context.APPWIDGET_SERVICE) as AppWidgetManager
        if (!manager.isRequestPinAppWidgetSupported) return false
        val provider = ComponentName(context, DolarWidgetProvider::class.java)
        manager.requestPinAppWidget(provider, null, null)
    } catch (_: Exception) {
        false
    }
}
