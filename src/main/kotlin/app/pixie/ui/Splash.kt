package app.pixie.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Accents
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Animierter Start: das Pixie-Zeichen blüht auf, der Name blendet ein, dann übernimmt die App. */
@Composable
fun SplashOverlay(onDone: () -> Unit) {
    val c = Pixie.colors
    val motion = Pixie.motion
    val logo = remember { Animatable(0f) }
    val word = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { logo.animateTo(1f, motion.bouncy()) }
            launch { kotlinx.coroutines.delay(if (motion.reduce) 0 else 220); word.animateTo(1f, motion.slow()) }
        }
        kotlinx.coroutines.delay(if (motion.reduce) 150 else 520)
        exit.animateTo(1f, motion.slow(380))
        onDone()
    }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = 1f - exit.value }
            .background(c.bg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.graphicsLayer { val s = 1f + 0.06f * exit.value; scaleX = s; scaleY = s },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.graphicsLayer { val s = 0.7f + 0.3f * logo.value; scaleX = s; scaleY = s; alpha = logo.value.coerceIn(0f, 1f) }) {
                PixieAvatar(128.dp, accent = Accents.all[0])
            }
            Box(Modifier.padding(top = 18.dp).graphicsLayer { alpha = word.value; translationY = (1f - word.value) * 10.dp.toPx() }) {
                PText("Pixie", Pixie.type.title1, color = c.text)
            }
        }
    }
}
