package app.pixie.ui.theme


import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

val LocalPixieColors = staticCompositionLocalOf { DarkColors }
val LocalPixieType = staticCompositionLocalOf { PixieType }
val LocalMotion = staticCompositionLocalOf { PixieMotion(false) }
val LocalHaptics = staticCompositionLocalOf<PixieHaptics> { error("Haptik fehlt") }

/** Rundungssystem: überall dieselben Radien. */
object Radii {
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 22.dp
    val xl = 28.dp
    val pill = 100.dp
    val bubble = 20.dp
}

/** Abstandssystem auf einem 4-dp-Raster. */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val huge = 32.dp
    val screen = 20.dp
}

object Pixie {
    val colors: PixieColors @Composable @ReadOnlyComposable get() = LocalPixieColors.current
    val type: PixieTypography @Composable @ReadOnlyComposable get() = LocalPixieType.current
    val motion: PixieMotion get() = MotionHolder.current
    val haptics: PixieHaptics @Composable @ReadOnlyComposable get() = LocalHaptics.current
}

enum class ThemeMode { System, Dark, Light }

@Composable
fun PixieTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val colors = if (dark) DarkColors else LightColors
    val motion = remember { PixieMotion(false) }
    MotionHolder.current = motion
    val haptics = remember { PixieHaptics() }

    val scheme = if (dark) {
        darkColorScheme(
            primary = Accents.all[0].a, background = colors.bg, surface = colors.surface1,
            onSurface = colors.text, onBackground = colors.text, surfaceVariant = colors.surface2,
            onSurfaceVariant = colors.textSecondary, outline = colors.line,
        )
    } else {
        lightColorScheme(
            primary = Accents.all[0].a, background = colors.bg, surface = colors.surface1,
            onSurface = colors.text, onBackground = colors.text, surfaceVariant = colors.surface2,
            onSurfaceVariant = colors.textSecondary, outline = colors.line,
        )
    }

    CompositionLocalProvider(
        LocalPixieColors provides colors,
        LocalPixieType provides PixieType,
        LocalMotion provides motion,
        LocalHaptics provides haptics,
    ) {
        MaterialTheme(colorScheme = scheme, motionScheme = remember(motion) { CalmScheme(motion) }, content = content)
    }
}

val SheetShape = RoundedCornerShape(topStart = Radii.xl, topEnd = Radii.xl)

/** Material bewegt Blätter sonst sehr hastig, besonders beim Schließen. Hier bekommen sie Pixies ruhige Federn. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
private class CalmScheme(private val m: PixieMotion) : androidx.compose.material3.MotionScheme {
    override fun <T> defaultSpatialSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetIn()
    override fun <T> fastSpatialSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetOut()
    override fun <T> slowSpatialSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetIn()
    override fun <T> defaultEffectsSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetIn()
    override fun <T> fastEffectsSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetOut()
    override fun <T> slowEffectsSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> = m.sheetIn()
}
