package app.pixie.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import androidx.compose.foundation.shape.RoundedCornerShape

val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
private fun boundsTransform(): BoundsTransform {
    val reduce = Pixie.motion.reduce
    return BoundsTransform { _, _ ->
        if (reduce) snap() else spring(dampingRatio = 0.86f, stiffness = 380f, visibilityThreshold = Rect.VisibilityThreshold)
    }
}

/** Gemeinsame Fläche, die sich zwischen zwei Bildschirmen weich verwandelt. Ohne Szene passiert nichts. */
@Composable
fun Modifier.sharedBounds(key: Any): Modifier {
    val ss = LocalSharedScope.current ?: return this
    val av = LocalAnimScope.current ?: return this
    val bt = boundsTransform()
    return with(ss) {
        val clip = OverlayClip(RoundedCornerShape(Radii.lg))
        this@sharedBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = av,
            boundsTransform = bt,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
            clipInOverlayDuringTransition = clip,
        )
    }
}

/** Ein einzelnes Element (zum Beispiel der Avatar), das zwischen Bildschirmen wandert. */
@Composable
fun Modifier.sharedElement(key: Any): Modifier {
    val ss = LocalSharedScope.current ?: return this
    val av = LocalAnimScope.current ?: return this
    val bt = boundsTransform()
    return with(ss) {
        this@sharedElement.sharedElement(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = av,
            boundsTransform = bt,
        )
    }
}

@Suppress("unused")
private val unusedSpring = Spring.DampingRatioNoBouncy
