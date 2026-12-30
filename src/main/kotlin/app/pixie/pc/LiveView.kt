package app.pixie.pc

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import app.pixie.util.AppLog
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Das Pixie-Fenster selbst, als Windows-Fensternummer. */
val LocalWindowPointer = staticCompositionLocalOf<Pointer?> { null }

/** Zählt Bögen und Fragen, die gerade über allem liegen. Das Live-Bild zeichnet Windows über Pixies Inhalt, es muss dann weichen. */
object Covers { var count by mutableIntStateOf(0) }

/** Ein fremdes Fenster und der Ausschnitt daraus, der gezeigt wird (in echten Bildpunkten). */
class LiveSource(val window: Pointer, val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Zeigt ein anderes Fenster wirklich live, wie die Vorschauen in der Taskleiste. Windows spiegelt das Bild in der Grafikkarte,
 * es entstehen keine Screenshots. [crop]: füllt die Fläche und schneidet unten ab.
 */
@Composable
fun LiveView(source: LiveSource, enabled: Boolean, crop: Boolean, corner: Dp, modifier: Modifier, onFailed: () -> Unit) {
    val target = LocalWindowPointer.current
    val radius = with(LocalDensity.current) { corner.toPx() }
    var area by remember { mutableStateOf(Rect.Zero) }
    val mirror = remember(source, target) { target?.let { w -> Mirror(w, source).takeIf { it.works } } }
    DisposableEffect(mirror) { if (mirror == null) onFailed(); onDispose { mirror?.close() } }
    val show = enabled && Covers.count == 0 && area.width >= 1f && area.height >= 1f
    val now = area
    SideEffect { if (mirror != null && !mirror.place(now, radius, crop, show)) onFailed() }
    Box(modifier.onGloballyPositioned { area = Rect(it.positionInWindow(), it.size.toSize()) })
}

/**
 * Ein Live-Bild mit runden Ecken. Windows kann nur Rechtecke spiegeln und Pixie kann nicht darüber malen. Deshalb liegen mehrere
 * Ausschnitte desselben Fensters passgenau übereinander: am Rand schmale Streifen, die nach außen kürzer werden. Halb durchsichtige glätten die Kante.
 */
private class Mirror(private val target: Pointer, private val source: LiveSource) {
    private val parts = ArrayList<Pointer>()
    private var last: List<Any>? = null
    val works: Boolean = part(0) != null

    private fun part(i: Int): Pointer? = parts.getOrNull(i) ?: Dwm.open(target, source.window)?.also { parts += it }

    fun place(area: Rect, radius: Float, crop: Boolean, visible: Boolean): Boolean {
        val key = listOf<Any>(area, radius, crop, visible)
        if (key == last) return true
        last = key
        if (!visible) { parts.forEach { Dwm.place(it, IntArray(4), IntArray(4), 0, false) }; return true }
        val x = area.left.roundToInt(); val y = area.top.roundToInt(); val w = area.right.roundToInt() - x; val h = area.bottom.roundToInt() - y
        val sx = source.width.toFloat() / w
        val sourceHeight = if (crop) minOf(source.height.toFloat(), sx * h) else source.height.toFloat()
        val sy = sourceHeight / h
        var used = 0; var ok = true
        fun put(l: Int, t: Int, r: Int, b: Int, opacity: Int): Boolean {
            val m = part(used++) ?: return false
            fun s(v: Int, scale: Float, max: Float, from: Int) = from + (v * scale).coerceIn(0f, max).roundToInt()
            val sw = source.width.toFloat()
            return Dwm.place(m, intArrayOf(x + l, y + t, x + r, y + b), intArrayOf(s(l, sx, sw, source.left), s(t, sy, sourceHeight, source.top), s(r, sx, sw, source.left), s(b, sy, sourceHeight, source.top)), opacity, true)
        }
        val round = minOf(radius, w / 2f, h / 2f); val side = ceil(round).toInt().coerceAtMost((w - 1) / 2)
        // Die Mitte nur einmal, das hält die Ansicht flüssig. Gestapelt wird nur in schmalen Streifen links und rechts.
        ok = put(side, 0, w - side, h, 255)
        for ((inX, inY, opacity) in layers(round)) {
            if (inX >= side) continue
            // Windows hält das Seitenverhältnis ein: eine Breite wählen, die auch in der Quelle fast genau auf ganze Bildpunkte fällt
            val end = (side + 4..minOf(side + 44, w / 2).coerceAtLeast(side + 4)).minBy { val a = inX * sx; val b = it * sx; abs((b.roundToInt() - a.roundToInt()) / (it - inX).toFloat() - sx) }
            ok = put(inX, inY, end, h - inY, opacity) && put(w - end, inY, w - inX, h - inY, opacity) && ok
        }
        for (i in used until parts.size) Dwm.place(parts[i], IntArray(4), IntArray(4), 0, false)
        return ok
    }

    fun close() { parts.forEach(Dwm::close); parts.clear() }
}

/** Abstand von links und rechts, Abstand von oben und unten, Deckkraft. */
internal fun layers(radius: Float): List<Triple<Int, Int, Int>> {
    val out = ArrayList<Triple<Int, Int, Int>>(); val rows = ceil(radius).toInt(); val step = maxOf(1, rows / 12)
    var full = Int.MAX_VALUE; var half = Int.MAX_VALUE
    for (row in 0 until rows step step) {
        val up = radius - row - 0.5f
        val edge = if (up <= 0f) 0f else radius - sqrt(radius * radius - up * up)
        val f = ceil(edge - 0.25f).toInt().coerceAtLeast(0); val s = ceil(edge - 0.75f).toInt().coerceAtLeast(0)
        if (s < f && s < half) { out += Triple(s, row, 128); half = s }
        if (f < full) { out += Triple(f, row, 255); full = f }
    }
    if (full != 0) out += Triple(0, rows, 255)
    return out
}

/** Der Teil von Windows, der Fenster live spiegelt. */
private object Dwm {
    private fun f(name: String) = NativeLibrary.getInstance("dwmapi").getFunction(name)

    fun open(target: Pointer, source: Pointer): Pointer? = try {
        val out = PointerByReference()
        val r = f("DwmRegisterThumbnail").invokeInt(arrayOf<Any>(target, source, out))
        if (r == 0) out.value else { AppLog.e("Live-Ansicht", IllegalStateException("Code $r")); null }
    } catch (e: Throwable) { AppLog.e("Live-Ansicht", e); null }

    fun place(mirror: Pointer, to: IntArray, from: IntArray, opacity: Int, visible: Boolean): Boolean = try {
        // DWM_THUMBNAIL_PROPERTIES, ohne Lücken gepackt: Schalter, Ziel, Ausschnitt, Deckkraft, sichtbar, nur Innenbereich
        val m = Memory(45); m.clear()
        m.setInt(0, if (visible) 0x1 or 0x2 or 0x4 or 0x8 else 0x8)
        (to + from).forEachIndexed { i, v -> m.setInt(4L + i * 4, v) }
        m.setByte(36, opacity.toByte())
        m.setInt(37, if (visible) 1 else 0)
        f("DwmUpdateThumbnailProperties").invokeInt(arrayOf<Any>(mirror, m)) == 0
    } catch (e: Throwable) { AppLog.e("Live-Ansicht", e); false }

    fun close(mirror: Pointer) { try { f("DwmUnregisterThumbnail").invokeInt(arrayOf<Any>(mirror)) } catch (_: Throwable) {} }
}
