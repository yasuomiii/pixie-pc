package app.pixie.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie

private const val STAR = "M50,12 C52.2,36 64,47.8 88,50 C64,52.2 52.2,64 50,88 C47.8,64 36,52.2 12,50 C36,47.8 47.8,36 50,12 Z"
private const val SPARK = "M78,14 C78.5,19 81,21.5 86,22 C81,22.5 78.5,25 78,30 C77.5,25 75,22.5 70,22 C75,21.5 77.5,19 78,14 Z"

/**
 * Pixies Gesicht: ein schlichtes Leuchtsymbol mit weichem Schimmer.
 * Beim Nachdenken atmet es (Größe und Glühen), sonst steht es ruhig.
 */
@Composable
fun PixieAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    accent: AccentPalette = Accents.all[0],
    thinking: Boolean = false,
    glow: Boolean = true,
    /** Zusätzliche Lebendigkeit von 0 bis 1, zum Beispiel beim Sprechen oder Zuhören. */
    energy: Float = 0f,
) {
    val c = Pixie.colors
    val reduce = Pixie.motion.reduce
    val star = remember { PathParser().parsePathString(STAR).toPath() }
    val spark = remember { PathParser().parsePathString(SPARK).toPath() }
    val breath = if (thinking && !reduce) {
        rememberInfiniteTransition(label = "breath").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b",
        )
    } else null

    Box(modifier.size(size)) {
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val b = breath?.value ?: 0f
                val sc = 1f + 0.10f * b + 0.14f * energy
                scaleX = sc; scaleY = sc
            },
        ) {
            val s = this.size.width / 100f
            val b = breath?.value ?: 0f
            if (glow) {
                drawCircle(
                    Brush.radialGradient(
                        listOf(accent.a.copy(alpha = (if (c.isDark) 0.30f else 0.22f) + 0.25f * b + 0.3f * energy), Color.Transparent),
                        center = center, radius = this.size.width * 0.55f,
                    ),
                    radius = this.size.width * 0.55f,
                )
            }
            val m = Matrix().apply { scale(s * 0.84f, s * 0.84f); translate(9f, 9f) }
            fun place(p: Path) = Path().apply { addPath(p); transform(m) }
            drawPath(
                place(star),
                Brush.linearGradient(listOf(accent.a, accent.b), start = Offset(20f * s, 10f * s), end = Offset(85f * s, 90f * s)),
            )
            drawPath(place(spark), Color.White.copy(alpha = 0.9f))
        }
    }
}
