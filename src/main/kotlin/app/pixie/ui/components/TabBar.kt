package app.pixie.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Pixie

class TabItem(val icon: PIcon, val label: String, val badge: Boolean = false)

/**
 * Untere Leiste im Glas-Stil: schwebende, leicht durchscheinende Fläche mit feiner Linie.
 * Der Auswahl-Schimmer gleitet per Feder zum neuen Tab. Echte Unschärfe wird bewusst nicht
 * benutzt, damit es auch auf schwachen Geräten flüssig bleibt.
 */
@Composable
fun PixieTabBar(
    items: List<TabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    accent: AccentPalette,
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
) {
    val c = Pixie.colors
    val haptics = Pixie.haptics
    val pos by animateFloatAsState(selected.toFloat(), Pixie.motion.spatial(), label = "tabPos")
    val shape = RoundedCornerShape(34.dp)
    // Mit echter Unschärfe (Haze) wird die Fläche dünner. Ohne (schwache Geräte, Android < 12) bleibt sie fast deckend.
    val glass = c.surface1.copy(alpha = if (haze != null) (if (c.isDark) 0.55f else 0.6f) else if (c.isDark) 0.9f else 0.92f)
    Box(
        modifier
            .then(if (c.isDark) Modifier else Modifier.shadow(18.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x22000000)))
            .clip(shape)
            .then(if (haze != null) Modifier.hazeEffect(haze) { blurRadius = 26.dp; backgroundColor = c.bg; noiseFactor = 0.02f } else Modifier)
            .background(glass, shape)
            .hairBorder(c.line, shape)
            .height(66.dp),
    ) {
        Box(
            Modifier.fillMaxSize().padding(6.dp).drawBehind {
                val w = size.width / items.size
                drawRoundRect(
                    accent.a.copy(alpha = if (c.isDark) 0.16f else 0.2f),
                    topLeft = Offset(w * pos, 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(28.dp.toPx()),
                )
            },
        )
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val tint by animateColorAsState(if (on) c.text else c.textTertiary, Pixie.motion.effects(), label = "tabTint")
                val lift by animateFloatAsState(if (on) 1f else 0f, Pixie.motion.bouncy(), label = "tabLift")
                Column(
                    Modifier.weight(1f).fillMaxSize()
                        .pointerInput(i) { detectTapGestures { if (i != selected) haptics.tick(); onSelect(i) } }
                        .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = on; onClick { onSelect(i); true } },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.graphicsLayer { val s = 1f + 0.08f * lift; scaleX = s; scaleY = s; translationY = -1.5.dp.toPx() * lift }) {
                        Box {
                            PIconView(item.icon, tint, size = 24.dp)
                            if (item.badge) Box(Modifier.align(Alignment.TopEnd).padding(start = 18.dp).size(9.dp).background(accent.a, androidx.compose.foundation.shape.CircleShape))
                        }
                    }
                    PText(item.label, Pixie.type.caption2, color = tint, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

@Suppress("unused")
private val unusedFill = Modifier.fillMaxWidth()
