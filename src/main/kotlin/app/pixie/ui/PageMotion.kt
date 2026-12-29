package app.pixie.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigationevent.NavigationEvent
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.PixieMotion

private typealias PageScope = AnimatedContentTransitionScope<NavBackStackEntry>

/**
 * Bewegung beim Zurückgehen. Die obere Seite gleitet zur Seite aus dem Bild, die untere kommt leicht heller und größer nach vorn.
 * Beim Wischen folgt die Seite dem Finger, deshalb gibt es kein Ausblenden mitten in der Bewegung und keinen Sprung am Ende.
 */
object PageMotion {
    private const val MS = 360
    private val ease = CubicBezierEasing(0.3f, 0.35f, 0.4f, 1f)

    /** Ein Nebenchat verwandelt sich beim Schließen zurück in seine Karte. Da würde seitliches Gleiten stören. */
    private fun PageScope.becomesCard() =
        initialState.destination.route.orEmpty().startsWith("chat/") && targetState.destination.route == "conversations"

    fun exit(scope: PageScope, m: PixieMotion, fromRightEdge: Boolean): ExitTransition = when {
        m.reduce -> ExitTransition.None
        scope.becomesCard() -> fadeOut(m.fade(250))
        else -> slideOutHorizontally(tween(MS, easing = ease)) { if (fromRightEdge) -it else it } + scaleOut(tween(MS, easing = ease), targetScale = 0.92f)
    }

    fun enter(scope: PageScope, m: PixieMotion): EnterTransition = when {
        m.reduce -> EnterTransition.None
        scope.becomesCard() -> fadeIn(m.fade(300))
        else -> fadeIn(tween(MS, easing = ease), initialAlpha = 0.35f) + scaleIn(tween(MS, easing = ease), initialScale = 0.95f)
    }

    fun isRightEdge(edge: Int) = edge == NavigationEvent.EDGE_RIGHT
}

/** Eine Seite der App. Solange sie sich bewegt, hat sie runde Ecken wie der Bildschirm und eine feine Kante. */
fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    val moving = transition.currentState != transition.targetState
    val shape = RoundedCornerShape(if (moving && !Pixie.motion.reduce) 14.dp else 0.dp)
    Box(Modifier.fillMaxSize().clip(shape).background(Pixie.colors.bg)) {
        // Auf breiten Fenstern bleibt der Inhalt in einer gut lesbaren Spalte.
        Box(Modifier.align(Alignment.TopCenter).widthIn(max = 860.dp).fillMaxSize()) { content(entry) }
        if (moving) Box(Modifier.fillMaxSize().border(1.dp, Pixie.colors.lineStrong, shape))
    }
}
