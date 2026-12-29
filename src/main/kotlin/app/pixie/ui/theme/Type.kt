package app.pixie.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Inter als Variable Font. Die Achse "opsz" (14 bis 32) sorgt wie bei Apple dafür,
 * dass kleine Schrift etwas luftiger und große Schrift enger gezeichnet wird.
 */
@OptIn(ExperimentalTextApi::class)
private fun interFamily(opsz: Float): FontFamily = FontFamily(
    listOf(400, 500, 600, 700).map { w ->
        Font(
            resource = "font/inter_variable.ttf",
            weight = FontWeight(w),
            variationSettings = FontVariation.Settings(
                FontVariation.weight(w),
                FontVariation.Setting("opsz", opsz),
            ),
        )
    },
)

val InterText = interFamily(14f)
val InterDisplay = interFamily(32f)

private const val TNUM = "tnum"

@Immutable
class PixieTypography(
    val largeTitle: TextStyle,
    val title1: TextStyle,
    val title2: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val callout: TextStyle,
    val subhead: TextStyle,
    val footnote: TextStyle,
    val caption: TextStyle,
    val caption2: TextStyle,
    /** Tabellarische Ziffern für Zähler und Zeiten. */
    val numberLarge: TextStyle,
    val numberSmall: TextStyle,
    val mono: TextStyle,
)

private fun style(
    size: Int,
    line: Int,
    weight: Int,
    tracking: Float,
    display: Boolean = false,
    tnum: Boolean = false,
) = TextStyle(
    fontFamily = if (display) InterDisplay else InterText,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
    fontFeatureSettings = if (tnum) TNUM else null,
    lineBreak = LineBreak.Paragraph,
)

val PixieType = PixieTypography(
    largeTitle = style(34, 41, 700, -0.9f, display = true),
    title1 = style(28, 34, 700, -0.6f, display = true),
    title2 = style(22, 28, 600, -0.4f, display = true),
    headline = style(17, 22, 600, -0.25f),
    body = style(16, 24, 400, -0.15f),
    bodyStrong = style(16, 24, 600, -0.15f),
    callout = style(15, 21, 400, -0.1f),
    subhead = style(14, 19, 500, 0f),
    footnote = style(13, 18, 400, 0.05f),
    caption = style(12, 16, 500, 0.15f),
    caption2 = style(11, 14, 500, 0.3f),
    numberLarge = style(28, 34, 700, -0.5f, display = true, tnum = true),
    numberSmall = style(13, 18, 500, 0.05f, tnum = true),
    mono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
    ),
)

@Suppress("unused")
private fun TextUnit.id() = this
