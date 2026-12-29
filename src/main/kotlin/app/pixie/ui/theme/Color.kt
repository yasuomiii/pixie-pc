package app.pixie.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
class PixieColors(
    val isDark: Boolean,
    val bg: Color,
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val line: Color,
    val lineStrong: Color,
    val text: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val userBubble: Color,
    val danger: Color,
    val success: Color,
    val scrim: Color,
)

val DarkColors = PixieColors(
    isDark = true,
    bg = Color(0xFF000000),
    surface1 = Color(0xFF0D0D10),
    surface2 = Color(0xFF16161A),
    surface3 = Color(0xFF202026),
    line = Color(0x1AFFFFFF),
    lineStrong = Color(0x2EFFFFFF),
    text = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA3A3AB),
    textTertiary = Color(0xFF7C7C85),
    userBubble = Color(0xFF1E1E24),
    danger = Color(0xFFFF6B6B),
    success = Color(0xFF5FD39A),
    scrim = Color(0x99000000),
)

val LightColors = PixieColors(
    isDark = false,
    bg = Color(0xFFFAFAFC),
    surface1 = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF1F1F5),
    surface3 = Color(0xFFE6E6EC),
    line = Color(0x14000000),
    lineStrong = Color(0x26000000),
    text = Color(0xFF111114),
    textSecondary = Color(0xFF5E5E68),
    textTertiary = Color(0xFF767680),
    userBubble = Color(0xFFEDEDF3),
    danger = Color(0xFFD93A3A),
    success = Color(0xFF1E9E64),
    scrim = Color(0x66000000),
)

/** Zwei Farben, die zusammen den ruhigen Pixie-Verlauf bilden. */
@Immutable
class AccentPalette(val id: Int, val name: String, val a: Color, val b: Color) {
    val brush: Brush get() = Brush.linearGradient(listOf(a, b))
    fun vertical(): Brush = Brush.verticalGradient(listOf(a, b))
}

object Accents {
    val all = listOf(
        AccentPalette(0, "Pixie", Color(0xFF9D8CFF), Color(0xFF6FE8F0)),
        AccentPalette(1, "Lagune", Color(0xFF4FD1B5), Color(0xFF7FB2FF)),
        AccentPalette(2, "Glut", Color(0xFFFF9A62), Color(0xFFFFD36B)),
        AccentPalette(3, "Beere", Color(0xFFFF7BB5), Color(0xFFB48CFF)),
        AccentPalette(4, "Wiese", Color(0xFF9BE070), Color(0xFF4FD1B5)),
        AccentPalette(5, "Nacht", Color(0xFF7C8CFF), Color(0xFFE0A8FF)),
    )

    fun byId(id: Int): AccentPalette = all.getOrElse(id) { all[0] }
}
