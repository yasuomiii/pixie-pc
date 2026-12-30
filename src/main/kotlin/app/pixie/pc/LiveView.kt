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
import kotlin.math.roundToInt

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
    val mirror = remember(source, target) { target?.let { Dwm.open(it, source.window) } }
    DisposableEffect(mirror) { if (mirror == null) onFailed(); onDispose { mirror?.let { Dwm.close(it); Corners.clear(it) } } }
    val show = enabled && Covers.count == 0 && area.width >= 1f && area.height >= 1f
    val now = area
    SideEffect {
        if (mirror == null) return@SideEffect
        val h = if (crop && now.width > 0f) minOf(source.height, (source.width * now.height / now.width).roundToInt()) else source.height
        if (show) Corners.round(mirror, source, h, radius * source.width / now.width)
        if (!Dwm.place(mirror, now, source, h, show)) onFailed()
    }
    Box(modifier.onGloballyPositioned { area = Rect(it.positionInWindow(), it.size.toSize()) })
}

/**
 * Runde Ecken. Pixie kann nicht über das Live-Bild malen, deshalb bekommt das versteckte Browserfenster selbst eine runde Form.
 * Beim Übernehmen verschwindet die Form wieder.
 */
internal object Corners {
    private var owner: Pointer? = null
    private var last: List<Any>? = null

    fun round(mirror: Pointer, s: LiveSource, height: Int, radius: Float) {
        val d = (radius * 2).roundToInt(); val key = listOf<Any>(s, height, d)
        owner = mirror
        if (key == last) return
        last = key
        try {
            val shape = NativeLibrary.getInstance("gdi32").getFunction("CreateRoundRectRgn").invokePointer(arrayOf<Any>(s.left, s.top, s.left + s.width + 1, s.top + height + 1, d, d)) ?: return
            set(s.window, shape)
        } catch (e: Throwable) { AppLog.e("Runde Ecken", e) }
    }

    fun clear(mirror: Pointer) { if (owner == mirror) { val s = last?.first() as? LiveSource; owner = null; last = null; s?.let { reset(it.window) } } }

    fun reset(window: Pointer) { try { set(window, null) } catch (e: Throwable) { AppLog.e("Runde Ecken", e) } }

    // Die Form gehört danach Windows und wird dort freigegeben
    private fun set(window: Pointer, shape: Pointer?) { NativeLibrary.getInstance("user32").getFunction("SetWindowRgn").invokeInt(arrayOf<Any?>(window, shape, 1)) }
}

/** Der Teil von Windows, der Fenster live spiegelt. */
private object Dwm {
    private fun f(name: String) = NativeLibrary.getInstance("dwmapi").getFunction(name)

    fun open(target: Pointer, source: Pointer): Pointer? = try {
        val out = PointerByReference()
        val r = f("DwmRegisterThumbnail").invokeInt(arrayOf<Any>(target, source, out))
        if (r == 0) out.value else { AppLog.e("Live-Ansicht", IllegalStateException("Code $r")); null }
    } catch (e: Throwable) { AppLog.e("Live-Ansicht", e); null }

    fun place(mirror: Pointer, to: Rect, s: LiveSource, sourceHeight: Int, visible: Boolean): Boolean = try {
        // DWM_THUMBNAIL_PROPERTIES, ohne Lücken gepackt: Schalter, Ziel, Ausschnitt, Deckkraft, sichtbar, nur Innenbereich
        val m = Memory(45); m.clear()
        m.setInt(0, 0x1 or 0x2 or 0x4 or 0x8)
        intArrayOf(to.left.roundToInt(), to.top.roundToInt(), to.right.roundToInt(), to.bottom.roundToInt(), s.left, s.top, s.left + s.width, s.top + sourceHeight)
            .forEachIndexed { i, v -> m.setInt(4L + i * 4, v) }
        m.setByte(36, 255.toByte())
        m.setInt(37, if (visible) 1 else 0)
        f("DwmUpdateThumbnailProperties").invokeInt(arrayOf<Any>(mirror, m)) == 0
    } catch (e: Throwable) { AppLog.e("Live-Ansicht", e); false }

    fun close(mirror: Pointer) { try { f("DwmUnregisterThumbnail").invokeInt(arrayOf<Any>(mirror)) } catch (_: Throwable) {} }
}
