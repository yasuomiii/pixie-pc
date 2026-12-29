package app.pixie.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.util.lerp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pixie.data.Defaults
import app.pixie.ui.theme.Pixie
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Die Figuren von Pixie. Der Hauptchat ist immer die blaue Blume, Nebenchats und Personas
 * bekommen ihre Form und Farbe aus dem [FigurePool].
 */
object Mascot {
    private val internetTools = setOf("web_search", "read_page", "deep_research", "fact_check", "run_subagents", "download_file", "open_link")
    /** Wird beim App-Start durch die gespeicherte Vergabe ersetzt. */
    @Volatile var pool = FigurePool()
    val colors = listOf(0xFF3B9BEA, 0xFF4ADE80, 0xFFFACC15, 0xFFF472B6, 0xFFFB923C, 0xFFA78BFA, 0xFF2DD4BF, 0xFFF87171)

    fun isInternetTool(name: String?): Boolean = name != null && (name in internetTools || name.startsWith("browser_"))

    private val looks = listOf(
        Offset.Zero, Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f),
        Offset(-0.8f, -0.7f), Offset(0.8f, -0.7f), Offset(0.8f, 0.6f), Offset(-0.8f, 0.6f),
    )

    private fun lookAt(slot: Long, seed: Int): Offset {
        var h = slot * 0x5DEECE66DL + seed * 31L + 11L
        h = h xor (h ushr 17); h *= 0x2545F491L; h = h xor (h ushr 13)
        return looks[Math.floorMod(h, looks.size.toLong()).toInt()]
    }

    /** Blickrichtung zur Zeit [t]: Alle 1,5 Sekunden ein neuer Punkt, mit weichem Übergang. Werte von -1 bis 1. */
    fun gaze(t: Long, seed: Int): Offset {
        val slot = t / 1500
        val p = ((t % 1500) / 300f).coerceAtMost(1f)
        val e = p * p * (3 - 2 * p)
        val from = lookAt(slot - 1, seed)
        val to = lookAt(slot, seed)
        return Offset(from.x + (to.x - from.x) * e, from.y + (to.y - from.y) * e)
    }

    fun character(key: String): Character = if (key == Defaults.MAIN_ID) Character(0, 0) else pool.of(key)
}

private val Eye = Color(0xFF14142B)
private val Laptop = Color(0xFFB9C0CC)
private val Screen = Color(0xFF2A2F3D)

/** Bewegung einer Figur zu einem Zeitpunkt: Wippen, Blinzeln, Tippen und Blickrichtung. */
class Life(val wave: Float, val closed: Boolean, val typing: Float, val gaze: Offset) {
    companion object {
        val Still = Life(0f, false, 0f, Offset.Zero)

        fun at(ms: Long, seed: Int): Life {
            if (ms <= 0L) return Still
            // Jede Figur läuft leicht versetzt, damit in der Liste nicht alle gleichzeitig nicken und blinzeln.
            val t = ms + (seed and 0xffff) * 7L
            val typing = (t % 520) / 260f
            return Life(
                wave = sin((t % 2600) / 2600f * 2 * PI.toFloat()),
                closed = t % 3800 > 3640,
                typing = if (typing > 1f) 2f - typing else typing,
                gaze = Mascot.gaze(t, seed),
            )
        }
    }
}

/** Gemeinsame Uhr aller Figuren. Weil jede dieselbe Zeit bekommt, sieht man beim Wechsel in den Browser keinen Sprung. */
@Composable
fun rememberMascotClock(): State<Long> {
    if (Pixie.motion.reduce) return remember { mutableLongStateOf(0L) }
    return produceState(0L) { while (true) withInfiniteAnimationFrameMillis { value = it } }
}

/** Kleine Figur für Listen. */
@Composable
fun CharacterAvatar(key: String, size: Dp, modifier: Modifier = Modifier) {
    val who = remember(key) { Mascot.character(key) }
    val seed = key.hashCode()
    val clock = rememberMascotClock()
    Canvas(modifier.size(size)) {
        val life = Life.at(clock.value, seed)
        val r = this.size.minDimension * 0.42f
        figure(who, Offset(center.x + life.wave * r * 0.08f, center.y), r, life, life.gaze)
    }
}

/**
 * Wo die eine Figur eines Chats gerade ist: oben in der Kopfleiste oder unten in der Arbeitszeile.
 * Es gibt immer nur eine. Solange sie unterwegs oder unten ist, bleibt ihr Platz oben leer.
 */
@Stable
class ChatFigure(val key: String, val trip: State<Float>, val laptop: State<Float>, val helpers: State<Boolean>) {
    var home by mutableStateOf<Offset?>(null)
    var work by mutableStateOf<Offset?>(null)
    val isMain = key == Defaults.MAIN_ID

    /** Mitte der ganzen Szene. Unten bleibt die Figur links stehen, und der Laptop erscheint rechts neben ihr. */
    fun position(laptopShift: Float, lift: Float): Offset? {
        val from = home ?: return null
        val t = trip.value
        val to = work ?: from
        // Im Nebenchat steht die Figur links in der Leiste. Dort ist kein Platz für den Laptop, er erscheint erst auf dem Weg nach unten.
        return Offset(lerp(from.x, to.x + move * laptopShift, t), lerp(from.y, to.y, t) - sin(t * PI.toFloat()) * lift)
    }

    val move: Float get() = if (isMain) laptop.value else laptop.value * trip.value
}

/** [working]: Pixie beantwortet gerade etwas. [browsing]: im eigenen Browser. [handedOver]: Die Person bedient ihn gerade selbst. */
@Composable
fun rememberChatFigure(key: String, working: Boolean, tool: String?, browsing: Boolean, handedOver: Boolean): ChatFigure {
    val active = browsing || Mascot.isInternetTool(tool)
    // Auch eine sehr schnelle Suche soll kurz zu sehen sein.
    var busy by remember { mutableStateOf(active) }
    val helpers = remember { mutableStateOf(false) }
    LaunchedEffect(active, tool, working) {
        if (active) { busy = true; helpers.value = tool == "run_subagents" }
        else { if (working) delay(1800); busy = false } // Ist die Antwort fertig, bleibt der Laptop unten.
    }
    val trip = animateFloatAsState(if (working) 1f else 0f, Pixie.motion.slow(640), label = "figureTrip")
    val laptop = animateFloatAsState(if (busy && !handedOver) 1f else 0f, Pixie.motion.slow(520), label = "figureLaptop")
    return remember(key) { ChatFigure(key, trip, laptop, helpers) }
}

/** Platz der Figur in der Kopfleiste. Gezeichnet wird sie hier nur, wenn sie wirklich zu Hause ist. */
@Composable
fun FigureHome(figure: ChatFigure, modifier: Modifier = Modifier) {
    val who = remember(figure.key) { Mascot.character(figure.key) }
    val clock = rememberMascotClock()
    Canvas(
        modifier.size(if (figure.isMain) SceneWidth else 40.dp, if (figure.isMain) SceneHeight else 40.dp)
            .onGloballyPositioned { figure.home = it.boundsInRoot().center }
            .semantics { contentDescription = "Pixie" },
    ) {
        if (figure.trip.value > 0f || BrowserStage.progress > 0f) return@Canvas
        mascotScene(who, center, figure.move, Life.at(clock.value, figure.key.hashCode()), helpers = figure.helpers.value)
    }
}

/** Die Figur auf dem Weg nach unten und bei der Arbeit. Liegt über dem ganzen Chat und fängt keine Berührungen ab. */
@Composable
fun FigureTraveller(figure: ChatFigure, modifier: Modifier = Modifier) {
    val who = remember(figure.key) { Mascot.character(figure.key) }
    val clock = rememberMascotClock()
    val density = LocalDensity.current
    val at = remember(figure, density) { { figure.position(with(density) { LaptopShift.toPx() }, with(density) { 28.dp.toPx() }) } }
    DisposableEffect(figure, at) {
        BrowserStage.figureAt = at
        BrowserStage.figureMove = { figure.move }
        onDispose { if (BrowserStage.figureAt === at) { BrowserStage.figureAt = { null }; BrowserStage.figureMove = { 0f } } }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Canvas(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        val t = figure.trip.value
        if (t == 0f || BrowserStage.progress > 0f) return@Canvas
        val life = Life.at(clock.value, figure.key.hashCode())
        // Beim Nachdenken schaut sie nach oben und wippt, am Laptop auf den Bildschirm.
        val think = Offset(lerp(life.gaze.x, life.wave * 0.7f, t), lerp(life.gaze.y, -0.8f, t))
        mascotScene(who, (at() ?: return@Canvas) - origin, figure.move, life, gaze = think, helpers = figure.helpers.value)
    }
}

/** So weit steht die Figur in der Laptop-Szene links von der Mitte. */
val LaptopShift = 24.dp
val SceneWidth = 112.dp
val SceneHeight = 52.dp

/** Figur samt Laptop oder Helfern. [move] 0: allein in der Mitte, 1: links am Laptop. */
fun DrawScope.mascotScene(who: Character, mid: Offset, move: Float, life: Life, gaze: Offset = life.gaze, helpers: Boolean = false) {
    val r = 17.dp.toPx()
    val hop = sin(move * PI.toFloat()) * 8.dp.toPx()
    val x = mid.x - move * LaptopShift.toPx() + life.wave * r * 0.08f * (1f - move)
    val y = mid.y - hop + move * life.typing * 1.8.dp.toPx()
    if (move > 0.4f) {
        val alpha = ((move - 0.4f) / 0.6f).coerceIn(0f, 1f)
        if (helpers) {
            val left = Offset(-1f, 0f)
            figure(Character(2, 2), Offset(mid.x + 8.dp.toPx(), mid.y + 4.dp.toPx() - life.typing * 2.dp.toPx()), r * 0.62f * alpha, life, left)
            figure(Character(1, 1), Offset(mid.x + 32.dp.toPx(), mid.y + 4.dp.toPx() + life.typing * 2.dp.toPx()), r * 0.62f * alpha, life, left)
        } else laptop(Offset(mid.x + 2.dp.toPx(), mid.y + 16.dp.toPx()), alpha)
    }
    // Am Laptop schaut sie auf den Bildschirm, sonst frei umher.
    figure(who, Offset(x, y), r, life, Offset(gaze.x * (1f - move) + move, gaze.y * (1f - move) + move * 0.5f))
}

private fun DrawScope.figure(who: Character, c: Offset, r: Float, life: Life, look: Offset) {
    if (r <= 0f) return
    val color = Color(Mascot.colors[who.color])
    val squash = life.wave * life.wave * 0.05f
    scale(1f + squash, 1f - squash, pivot = Offset(c.x, c.y + r)) {
        body(who.shape, c, r, color)
        val eh = r * 0.31f * if (life.closed) 0.35f else 1f
        val ew = r * 0.21f
        listOf(-r * 0.27f, r * 0.27f).forEach { dx ->
            drawOval(Eye, Offset(c.x + dx + look.x * r * 0.27f - ew / 2, c.y + look.y * r * 0.24f - eh / 2), Size(ew, eh))
        }
    }
}

private fun DrawScope.body(shape: Int, c: Offset, r: Float, color: Color) {
    fun petals(n: Int, petal: Float, ring: Float, core: Float) {
        for (i in 0 until n) {
            val a = (-PI / 2 + i * 2 * PI / n).toFloat()
            drawCircle(color, r * petal, Offset(c.x + cos(a) * r * ring, c.y + sin(a) * r * ring))
        }
        drawCircle(color, r * core, c)
    }
    fun rounded(points: List<Offset>, width: Float) {
        val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
        drawPath(path, color)
        drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    fun star(n: Int, outer: Float, inner: Float) = rounded(
        List(n * 2) { i ->
            val a = (-PI / 2 + i * PI / n).toFloat()
            val d = if (i % 2 == 0) outer else inner
            Offset(c.x + cos(a) * r * d, c.y + sin(a) * r * d)
        },
        r * 0.3f,
    )
    when (shape) {
        0 -> petals(5, 0.52f, 0.55f, 0.66f) // Blume
        1 -> petals(4, 0.56f, 0.5f, 0.7f) // Wolke
        2 -> star(5, 0.98f, 0.6f) // Stern
        3 -> drawRoundRect(color, Offset(c.x - r * 0.9f, c.y - r * 0.9f), Size(r * 1.8f, r * 1.8f), CornerRadius(r * 0.65f)) // Kissen
        4 -> star(3, 1.02f, 0.62f) // Dreieck
        else -> drawOval(color, Offset(c.x - r * 1.05f, c.y - r * 0.82f), Size(r * 2.1f, r * 1.64f)) // Bohne
    }
}

private fun DrawScope.laptop(base: Offset, alpha: Float) {
    val w = 24.dp.toPx()
    drawLine(Laptop, base, Offset(base.x + w, base.y), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round, alpha = alpha)
    val screen = Offset(base.x + w - 6.dp.toPx(), base.y - 19.dp.toPx())
    drawRoundRect(Laptop, screen, Size(6.dp.toPx(), 18.dp.toPx()), CornerRadius(2.dp.toPx()), alpha = alpha)
    drawRoundRect(Screen, Offset(screen.x + 1.dp.toPx(), screen.y + 1.5.dp.toPx()), Size(2.5.dp.toPx(), 15.dp.toPx()), CornerRadius(1.dp.toPx()), alpha = alpha)
}
