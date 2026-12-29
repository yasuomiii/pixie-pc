package app.pixie.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment

const val UNFOLD_MS = 440
const val FOLD_MS = 340

object MotionHolder {
    @Volatile var current: PixieMotion = PixieMotion(false)
}

/**
 * Zentrale Bewegungswerte. Alles in der App benutzt nur diese Werte.
 * Ist "Animationen entfernen" im System aktiv, springt alles direkt zum Ziel.
 */
@Immutable
class PixieMotion(val reduce: Boolean) {
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    val short = 200
    val medium = 320
    val long = 450

    /** Standard-Feder für Größe, Position und Bewegung. */
    fun <T> spatial(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.82f, stiffness = 420f)

    /** Weiche, leicht federnde Feder, zum Beispiel für Wischen und Einrasten. */
    fun <T> bouncy(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.68f, stiffness = 300f)

    /** Ruhige Feder ohne Überschwingen für Farben, Transparenz und kleine Dinge. */
    fun <T> effects(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f)

    fun <T> fade(ms: Int = short): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = emphasized)

    fun <T> enter(ms: Int = medium, delay: Int = 0): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, delayMillis = delay, easing = emphasized)

    fun <T> exit(ms: Int = short): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = emphasizedAccelerate)

    fun <T> slow(ms: Int = long): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = emphasized)

    /** Ruhiges Auf- und Zuklappen: sanft anlaufen, sanft ankommen. Zu geht etwas schneller als auf. */
    private val calm = CubicBezierEasing(0.35f, 0f, 0.15f, 1f)
    private fun <T> fold(ms: Int, delay: Int = 0): FiniteAnimationSpec<T> = if (reduce) snap() else tween(ms, delayMillis = delay, easing = calm)

    /** Der Inhalt wird von oben nach unten aufgedeckt, statt von oben hereinzuschießen. */
    val unfold: EnterTransition = expandVertically(fold(UNFOLD_MS), expandFrom = Alignment.Top) + fadeIn(fold(300, 80))
    val foldUp: ExitTransition = shrinkVertically(fold(FOLD_MS), shrinkTowards = Alignment.Top) + fadeOut(fold(220))
    fun <T> unfoldSpec(): FiniteAnimationSpec<T> = fold(UNFOLD_MS)

    /** Federn für Blätter von unten (Menü, Freigabe). Ohne Überschwingen, damit Wischen mit dem Finger natürlich bleibt. */
    fun <T> sheetIn(): FiniteAnimationSpec<T> = if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 230f)
    fun <T> sheetOut(): FiniteAnimationSpec<T> = if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f)

    /** Verzögerung pro Eintrag beim gestaffelten Einblenden (max. 8 Einträge). */
    fun stagger(index: Int): Int = if (reduce) 0 else (index.coerceIn(0, 7)) * 40
}
