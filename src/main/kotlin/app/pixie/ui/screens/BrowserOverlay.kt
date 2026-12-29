package app.pixie.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pixie.PixieApp
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieProgressRing
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Space
import kotlin.math.PI
import kotlin.math.sin

private val Blue = Color(0xFF3B9BEA)
private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').removePrefix("www.")

/** Karte über dem Eingabefeld: kleines Bild der Seite und was Pixie dort gerade tut. Ein Klick öffnet die große Ansicht. */
@Composable
fun BrowserCard(app: PixieApp) {
    val b = app.browser
    val active by b.active.collectAsState()
    val working by b.working.collectAsState()
    val request by b.request.collectAsState()
    val status by b.status.collectAsState()
    val url by b.url.collectAsState()
    val frame by b.frame.collectAsState()
    val c = Pixie.colors
    AnimatedVisibility(active, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = 8.dp).pressable(pressedScale = 0.99f, onClick = { b.setVisible(true) })
                .background(c.surface1, shape).hairBorder(c.line, shape).padding(8.dp).semantics { contentDescription = "Pixie im Browser zusehen" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(128.dp, 84.dp).clip(RoundedCornerShape(8.dp)).background(c.surface2), contentAlignment = Alignment.Center) {
                frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) } ?: PixieProgressRing(null, 22.dp, 2.dp, Blue)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PText(if (request != null) "Pixie braucht dich" else if (working) status.ifBlank { "Arbeitet im Browser" } else "Browser", Pixie.type.callout, maxLines = 2)
                PText(hostOf(url), Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                PText(if (request != null) "Anklicken und übernehmen" else if (working) "Anklicken zum Zusehen" else "Anklicken zum Ansehen", Pixie.type.footnote, color = c.textTertiary, maxLines = 1)
            }
            if (!working) PixieIconButton(PIcon.Close, { b.close() }, "Browser schließen")
        }
    }
}

/** Große Ansicht zum Zusehen. Zum Übernehmen kommt das echte Browserfenster nach vorn. */
@Composable
fun BrowserOverlay(app: PixieApp) {
    val b = app.browser
    val active by b.active.collectAsState()
    val open by b.visible.collectAsState()
    AnimatedVisibility(open && active, enter = fadeIn(Pixie.motion.fade(260)), exit = fadeOut(Pixie.motion.fade(180))) {
        BackHandler { b.minimize() }
        val c = Pixie.colors
        val status by b.status.collectAsState()
        val url by b.url.collectAsState()
        val control by b.control.collectAsState()
        val working by b.working.collectAsState()
        val request by b.request.collectAsState()
        val frame by b.frame.collectAsState()
        Column(Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = Space.screen), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PText(if (control) "Du bedienst den Browser" else if (working) status.ifBlank { "Denkt nach" } else "Fertig", Pixie.type.callout, maxLines = 1)
                    PText(hostOf(url), Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                }
                PixieIconButton(PIcon.ChevronDown, { b.minimize() }, "Browser verkleinern")
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.screen), contentAlignment = Alignment.Center) {
                val img = frame
                if (control) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PText("Der Browser ist jetzt in einem eigenen Fenster offen.", Pixie.type.title2)
                    PText("Melde dich dort an oder erledige, was nötig ist. Komm danach hierher zurück und klicke auf „Zurückgeben“. Pixie sieht so lange nicht zu.", Pixie.type.callout, color = c.textSecondary, maxLines = 4)
                } else if (img == null) PixieProgressRing(null, 30.dp, 3.dp, Blue)
                else Box(Modifier.aspectRatio(img.width.toFloat() / img.height).clip(RoundedCornerShape(12.dp)).hairBorder(c.lineStrong, RoundedCornerShape(12.dp))) {
                    Image(img, "Die Seite, auf der Pixie arbeitet", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    PixieCursor(app)
                }
            }
            Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = Space.screen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PText(when { control -> "Pixie wartet auf dich"; request != null -> request.orEmpty(); working -> "Du siehst zu"; else -> "Pixie ist hier fertig" }, Pixie.type.footnote, Modifier.weight(1f), color = c.textSecondary, maxLines = 3)
                if (request != null && !control) PixieButton("Überspringen", { b.skipRequest(); b.minimize() }, kind = ButtonKind.Ghost, compact = true)
                if (control) PixieButton("Zurückgeben", { b.handBack() }, compact = true)
                else PixieButton("Übernehmen", { b.takeOver() }, kind = if (request != null) ButtonKind.Primary else ButtonKind.Secondary, compact = true)
            }
        }
    }
}

/** Pixies Mauszeiger. Er gleitet zu dem Element, das gerade angeklickt oder ausgefüllt wird, und zeigt beim Klick einen Ring. */
@Composable
private fun PixieCursor(app: PixieApp) {
    val target by app.browser.pointer.collectAsState()
    val working by app.browser.working.collectAsState()
    val shown by animateFloatAsState(if (target != null && working) 1f else 0f, Pixie.motion.fade(), label = "cursor")
    val at = remember { Animatable(Offset(0.8f, 0.9f), Offset.VectorConverter) }
    val ring = remember { Animatable(1f) }
    val motion = Pixie.motion
    val clicks = target?.clicks ?: 0
    LaunchedEffect(target?.x, target?.y) { target?.let { at.animateTo(Offset(it.x, it.y), motion.slow(480)) } }
    LaunchedEffect(clicks) { if (clicks > 0) { ring.snapTo(0f); ring.animateTo(1f, motion.slow(520)) } }
    if (shown == 0f) return
    val arrow = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val tip = Offset(at.value.x * size.width, at.value.y * size.height)
        val u = 22.dp.toPx() / 20f; val r = ring.value
        if (r < 1f) drawCircle(Blue, u * (5f + 17f * r), tip, alpha = (1f - r) * shown, style = Stroke(u * 2.4f))
        val k = u * (1f - 0.14f * sin(r * PI.toFloat()))
        arrow.reset()
        listOf(0f to 0f, 0f to 16.5f, 4.2f to 12.8f, 7f to 19f, 9.8f to 17.8f, 7.1f to 11.7f, 12.4f to 11.4f).forEachIndexed { i, (x, y) -> if (i == 0) arrow.moveTo(tip.x, tip.y) else arrow.lineTo(tip.x + x * k, tip.y + y * k) }
        arrow.close()
        drawPath(arrow, Color.White, alpha = shown)
        drawPath(arrow, Color(0xFF16161C), alpha = shown, style = Stroke(u * 1.5f, join = StrokeJoin.Round))
    }
}
