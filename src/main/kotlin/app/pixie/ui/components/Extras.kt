package app.pixie.ui.components

import app.pixie.util.runCatchingC

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.pixie.data.Source
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Kopfzeile für Unterseiten: Zurück, Titel, optional Knopf rechts. */
@Composable
fun SubHeader(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück") else androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        PText(title, Pixie.type.headline, Modifier.weight(1f), maxLines = 1)
        trailing?.invoke()
    }
}

@Composable
fun PixieCheck(checked: Boolean, onToggle: () -> Unit, accent: AccentPalette = Accents.all[0], size: androidx.compose.ui.unit.Dp = 26.dp) {
    val haptics = Pixie.haptics
    val p by animateFloatAsState(if (checked) 1f else 0f, Pixie.motion.bouncy(), label = "check")
    val line = Pixie.colors.lineStrong
    Box(
        Modifier.size(size + 18.dp).pressable(pressedScale = 0.88f, onClick = { if (!checked) haptics.confirm() else haptics.tick(); onToggle() }),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size).clip(CircleShape).drawBehind {
                drawCircle(line, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                drawCircle(accent.brush, alpha = p.coerceIn(0f, 1f))
            },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.graphicsLayer { val s = p.coerceIn(0f, 1.1f); scaleX = s; scaleY = s; alpha = p.coerceIn(0f, 1f) }) {
                PIconView(PIcon.Check, Color(0xFF0A0A10), size = size * 0.62f, strokeWidth = 2.6f)
            }
        }
    }
}

@Composable
fun PixieChip(label: String, selected: Boolean, onClick: () -> Unit, accent: AccentPalette = Accents.all[0], icon: PIcon? = null) {
    val c = Pixie.colors
    val sel by animateFloatAsState(if (selected) 1f else 0f, Pixie.motion.effects(), label = "chip")
    val fg by animateColorAsState(if (selected) Color(0xFF0A0A10) else c.text, Pixie.motion.effects(), label = "chipFg")
    Row(
        Modifier.pressable(haptic = true, onClick = onClick).clip(CircleShape)
            .drawBehind { drawRect(c.surface2); drawRect(accent.brush, alpha = sel) }
            .hairBorder(c.line, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) PIconView(icon, fg, size = 16.dp)
        PText(label, Pixie.type.subhead, color = fg, maxLines = 1)
    }
}

@Composable
fun ChipScroller(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
fun UndoBar(visible: Boolean, text: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val c = Pixie.colors
    androidx.compose.animation.AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(Pixie.motion.fade()) + slideInVertically(Pixie.motion.spatial()) { it / 2 },
        exit = fadeOut(Pixie.motion.fade()) + slideOutVertically(Pixie.motion.fade()) { it / 2 },
    ) {
        val shape = RoundedCornerShape(Radii.lg)
        Row(
            Modifier.fillMaxWidth().background(c.surface3, shape).hairBorder(c.lineStrong, shape).padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PText(text, Pixie.type.callout, Modifier.weight(1f))
            PixieButton("Rückgängig", onUndo, kind = ButtonKind.Ghost, compact = true)
        }
    }
}

/**
 * Wischzeile mit federnder Bewegung. Nach links: löschen. Nach rechts (optional): erledigen,
 * die Zeile federt danach zurück.
 */
@Composable
fun SwipeRow(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onComplete: (() -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(Radii.lg),
    content: @Composable () -> Unit,
) {
    val c = Pixie.colors
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = Pixie.haptics
    var width by remember { mutableStateOf(1) }
    var armed by remember { mutableStateOf(0) }
    val maxRight = if (onComplete != null) width * 0.4f else 0f
    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width.coerceAtLeast(1) }) {
        val left = (-offset.value / (width * 0.4f)).coerceIn(0f, 1f)
        val right = (offset.value / (width * 0.4f)).coerceIn(0f, 1f)
        Box(
            Modifier.matchParentSize().clip(shape).background(if (offset.value >= 0f) c.success.copy(alpha = 0.15f + 0.55f * right) else c.danger.copy(alpha = 0.18f + 0.5f * left)),
        ) {
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).graphicsLayer { val s = 0.7f + 0.4f * left; scaleX = s; scaleY = s; alpha = left }) {
                PIconView(PIcon.Trash, Color.White, size = 24.dp)
            }
            Box(Modifier.align(Alignment.CenterStart).padding(start = 24.dp).graphicsLayer { val s = 0.7f + 0.4f * right; scaleX = s; scaleY = s; alpha = right }) {
                PIconView(PIcon.Check, Color.White, size = 24.dp, strokeWidth = 2.4f)
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d ->
                        scope.launch {
                            val over = if (offset.value < 0) offset.value < -width * 0.55f else offset.value > maxRight * 1.3f
                            val resist = if (over) 0.35f else 1f
                            offset.snapTo((offset.value + d * resist).coerceIn(-width.toFloat(), maxRight * 1.6f))
                            val a = when { offset.value < -width * 0.4f -> -1; offset.value > maxRight && onComplete != null -> 1; else -> 0 }
                            if (a != armed) { armed = a; if (a != 0) haptics.tick() }
                        }
                    },
                    onDragStopped = { v ->
                        scope.launch {
                            when {
                                offset.value < -width * 0.4f || v < -2200f -> {
                                    haptics.confirm()
                                    offset.animateTo(-width.toFloat(), Pixie.motion.slow(220))
                                    onDelete()
                                }
                                onComplete != null && (offset.value > maxRight || v > 2200f) -> {
                                    haptics.confirm()
                                    onComplete()
                                    offset.animateTo(0f, Pixie.motion.bouncy())
                                }
                                else -> offset.animateTo(0f, Pixie.motion.bouncy())
                            }
                            armed = 0
                        }
                    },
                ),
        ) { content() }
    }
}

@Composable
fun SourceChips(sources: List<Source>, accent: AccentPalette) {
    val c = Pixie.colors
    var open by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.take(6).forEach { s ->
            val host = remember(s.url) { runCatchingC { android.net.Uri.parse(s.url).host.orEmpty().removePrefix("www.") }.getOrDefault("") }
            Row(
                Modifier.pressable(haptic = true, onClick = { open = true }).background(c.surface2, CircleShape).hairBorder(c.line, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PIconView(PIcon.Link, accent.a, size = 14.dp)
                PText(host.ifBlank { s.title }, Pixie.type.caption, color = c.textSecondary, maxLines = 1)
            }
        }
        if (sources.size > 6) PText("+${sources.size - 6}", Pixie.type.caption, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = c.textTertiary)
    }
    if (open) {
        val uri = LocalUriHandler.current
        PixieSheet(onDismiss = { open = false }) {
            androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = Space.screen)) {
                PText("Quellen", Pixie.type.title2, Modifier.padding(bottom = 12.dp))
                GroupCard {
                    sources.forEachIndexed { i, s ->
                        if (i > 0) Hairline(Modifier.padding(start = Space.lg))
                        SettingRow(s.title, subtitle = s.url, onClick = { uri.openUri(s.url) }, trailing = { PIconView(PIcon.ChevronRight, c.textTertiary, size = 18.dp) })
                    }
                }
            }
        }
    }
}
