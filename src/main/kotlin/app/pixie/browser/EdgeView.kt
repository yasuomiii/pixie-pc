package app.pixie.browser

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.pixie.ai.AppJson
import app.pixie.pc.Corners
import app.pixie.pc.LiveSource
import app.pixie.pc.PcPaths
import app.pixie.util.AppLog
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.jetbrains.skia.Image
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content

/** Verbindung zu einem Browser-Reiter über das Entwickler-Protokoll von Edge und Chrome (nur auf diesem PC erreichbar). */
private class Cdp(url: String, private val onEvent: (String, JsonObject) -> Unit, private val onClosed: () -> Unit) {
    private val ids = AtomicInteger()
    private val open = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val ready = CompletableDeferred<Unit>()
    @Volatile var alive = true
        private set

    private val ws: WebSocket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { ready.complete(Unit) }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val m = try { AppJson.parseToJsonElement(text) as JsonObject } catch (_: Exception) { return }
            val id = m.s("id")?.toIntOrNull()
            if (id != null) {
                val err = m.o("error")
                open.remove(id)?.let { d -> if (err != null) d.completeExceptionally(IllegalStateException(err.s("message") ?: "Fehler")) else d.complete(m.o("result") ?: JsonObject(emptyMap())) }
            } else m.s("method")?.let { onEvent(it, m.o("params") ?: JsonObject(emptyMap())) }
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = gone()
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone()
    })

    private fun gone() {
        if (!alive) return
        alive = false
        val e = IllegalStateException("Das Browserfenster ist zu.")
        ready.completeExceptionally(e); open.values.forEach { it.completeExceptionally(e) }; open.clear()
        onClosed()
    }

    fun send(method: String, params: JsonObjectBuilder.() -> Unit = {}): CompletableDeferred<JsonObject> {
        val id = ids.incrementAndGet(); val d = CompletableDeferred<JsonObject>()
        open[id] = d
        if (!alive || !ws.send(buildJsonObject { put("id", id); put("method", method); putJsonObject("params", params) }.toString())) { open.remove(id); d.completeExceptionally(IllegalStateException("Das Browserfenster ist zu.")) }
        return d
    }

    suspend fun call(method: String, timeoutMs: Long = 15_000, params: JsonObjectBuilder.() -> Unit = {}): JsonObject = withTimeout(timeoutMs) { ready.await(); send(method, params).await() }
    fun close() { ws.close(1000, null) }

    companion object { val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }
}

/**
 * Pixies Browser: Microsoft Edge (bei Windows dabei) oder Chrome mit eigenem Profil. Es hat nichts mit den Lesezeichen,
 * Anmeldungen und Verläufen im normalen Browser der Person zu tun. Das Fenster bleibt unsichtbar, bis die Person übernimmt.
 */
class EdgeView(private val events: Events) : BrowserSession.PageView {
    interface Events { fun started(); fun stopped(); fun moved(url: String); fun closed() }

    private lateinit var page: Cdp
    private lateinit var browser: Cdp
    private var mainFrame = ""
    private var windowId = 0
    private var hwnd: HWND? = null
    @Volatile private var shown = false

    override val alive: Boolean get() = ::page.isInitialized && page.alive

    private fun handle(method: String, p: JsonObject) {
        when (method) {
            "Page.frameStartedLoading" -> if (p.s("frameId") == mainFrame) events.started()
            "Page.frameStoppedLoading" -> if (p.s("frameId") == mainFrame) events.stopped()
            "Page.loadEventFired" -> events.stopped()
            "Page.frameNavigated" -> p.o("frame")?.let { f -> if (f.s("parentId") == null) { mainFrame = f.s("id") ?: mainFrame; f.s("url")?.let(events::moved) } }
            "Page.navigatedWithinDocument" -> if (p.s("frameId") == mainFrame) p.s("url")?.let(events::moved)
            // Jede neue Seite wird geprüft, auch nach Weiterleitungen: keine lokalen oder privaten Adressen.
            "Fetch.requestPaused" -> {
                val id = p.s("requestId") ?: return
                if (BrowserRules.isAllowedUrl(p.o("request")?.s("url").orEmpty())) page.send("Fetch.continueRequest") { put("requestId", id) }
                else page.send("Fetch.failRequest") { put("requestId", id); put("errorReason", "BlockedByClient") }
            }
            // Meldungsfenster der Seite: Fragen beantwortet Pixie nie mit Ja. Bedient die Person selbst, entscheidet sie.
            "Page.javascriptDialogOpening" -> if (!shown) page.send("Page.handleJavaScriptDialog") { put("accept", p.s("type") == "alert" || p.s("type") == "beforeunload") }
        }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        val profile = File(PcPaths.root, "browser").also { it.mkdirs() }
        val portFile = File(profile, "DevToolsActivePort")
        // Läuft noch einer von vorhin (zum Beispiel nach einem Absturz)? Dann weiterbenutzen.
        var port = portOf(portFile)?.takeIf { pageUrl(it.first) != null }
        if (port == null) {
            portFile.delete()
            val exe = program() ?: throw IllegalStateException("Auf diesem PC finde ich weder Microsoft Edge noch Chrome.")
            ProcessBuilder(
                exe.path, "--user-data-dir=${profile.path}", "--remote-debugging-port=0", "--no-first-run", "--no-default-browser-check", "--disable-sync",
                "--disable-background-timer-throttling", "--disable-backgrounding-occluded-windows", "--disable-renderer-backgrounding",
                "--disable-features=CalculateNativeWinOcclusion", "--hide-crash-restore-bubble", "--lang=de",
                "--window-size=$WIDTH,$HEIGHT", "--window-position=$AWAY,$AWAY", "about:blank",
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            port = withTimeoutOrNull(25_000) { while (true) { portOf(portFile)?.let { if (pageUrl(it.first) != null) return@withTimeoutOrNull it }; delay(200) }; @Suppress("UNREACHABLE_CODE") null }
                ?: throw IllegalStateException("Der Browser ist nicht gestartet.")
        }
        browser = Cdp("ws://127.0.0.1:${port.first}${port.second}", { _, _ -> }, {})
        page = Cdp(pageUrl(port.first)!!, ::handle, events::closed)
        mainFrame = page.call("Page.getFrameTree").o("frameTree")?.o("frame")?.s("id").orEmpty()
        page.call("Page.enable")
        page.call("Fetch.enable") { putJsonArray("patterns") { addJsonObject { put("urlPattern", "*"); put("resourceType", "Document"); put("requestStage", "Request") } } }
        // Neue Reiter öffnen sich in derselben Seite, sonst verliert Pixie den Überblick.
        page.call("Page.addScriptToEvaluateOnNewDocument") { put("source", "window.open=function(u){if(u)location.href=u;return window};document.addEventListener('click',function(e){var a=e.target&&e.target.closest&&e.target.closest('a[target],area[target]');if(a)a.target='_self'},true);") }
        windowId = page.call("Browser.getWindowForTarget").s("windowId")?.toIntOrNull() ?: 0
        hwnd = findWindow()
        show(false)
    }

    override suspend fun loadUrl(url: String) { page.call("Page.navigate", 30_000) { put("url", url) } }

    override suspend fun eval(script: String): String {
        val r = page.call("Runtime.evaluate", 20_000) { put("expression", script); put("returnByValue", true) }
        return r.o("result")?.s("value").orEmpty()
    }

    override suspend fun goBack(): Boolean {
        val h = page.call("Page.getNavigationHistory"); val at = h.s("currentIndex")?.toIntOrNull() ?: 0
        val before = (h["entries"] as? JsonArray)?.getOrNull(at - 1) as? JsonObject ?: return false
        if (before.s("url") == "about:blank") return false
        page.call("Page.navigateToHistoryEntry") { put("entryId", before.s("id")!!.toInt()) }
        return true
    }

    override suspend fun capture(): ImageBitmap? = try {
        page.call("Page.captureScreenshot", 6_000) { put("format", "jpeg"); put("quality", 70) }.s("data")?.let { Image.makeFromEncoded(Base64.getDecoder().decode(it)).toComposeImageBitmap() }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    /** true: Fenster nach vorn holen, damit die Person es bedienen kann. false: aus dem Weg räumen, die Seite läuft weiter. */
    override suspend fun show(on: Boolean) {
        shown = on
        _live.value = null
        if (on) { delay(60); hwnd?.let { Corners.reset(it.pointer) } }
        // Dateien laden darf nur die Person selbst.
        runCatching { page.call("Page.setDownloadBehavior") { put("behavior", if (on) "default" else "deny") } }
        val free = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val w = minOf(WIDTH, free.width - 40); val h = minOf(HEIGHT, free.height - 40)
        runCatching { page.call("Emulation.clearDeviceMetricsOverride") }
        try {
            page.call("Browser.setWindowBounds") { put("windowId", windowId); putJsonObject("bounds") { put("windowState", "normal") } }
            page.call("Browser.setWindowBounds") { put("windowId", windowId); putJsonObject("bounds") { put("left", if (on) free.x + (free.width - w) / 2 else AWAY); put("top", if (on) free.y + 20 else AWAY); put("width", w); put("height", h) } }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { AppLog.e("Browserfenster", e) }
        taskbar(on)
        if (on) { runCatching { page.call("Page.bringToFront"); eval(PageScripts.HIDE_CURSOR) }; return }
        delay(300)
        // Vor dem Umrechnen messen, danach meldet Edge die gerechnete statt der sichtbaren Größe
        val area = pageArea()
        // Auf kleinen Bildschirmen passt kein breites Fenster. Dann rechnet die Seite trotzdem mit voller Breite und wird verkleinert
        // gezeigt, sonst verstecken viele Seiten Suchfeld und Menü.
        runCatching {
            val (iw, ih) = eval("innerWidth+' '+innerHeight").split(' ').map { it.toInt() }
            if (iw in 200 until WIDTH - 20) page.call("Emulation.setDeviceMetricsOverride") {
                put("width", WIDTH); put("height", ih * WIDTH / iw); put("deviceScaleFactor", 0); put("mobile", false); put("scale", iw.toDouble() / WIDTH)
            }
        }
        if (!shown) _live.value = area
    }

    private val _live = MutableStateFlow<LiveSource?>(null)
    /** Das Edge-Fenster zum Zusehen, solange Pixie allein arbeitet. */
    override val live: StateFlow<LiveSource?> = _live

    /** Nur die Webseite, ohne Reiter und Adresszeile. */
    private fun pageArea(): LiveSource? {
        val h = hwnd ?: return null
        return try {
            val u = User32.INSTANCE; val all = RECT(); u.GetWindowRect(h, all)
            var best: RECT? = null
            u.EnumChildWindows(h, { c, _ ->
                val name = CharArray(64); val n = u.GetClassName(c, name, 64)
                if (String(name, 0, n) == "Chrome_RenderWidgetHostHWND" && u.IsWindowVisible(c)) {
                    val x = RECT(); u.GetWindowRect(c, x)
                    if (best == null || (x.right - x.left) * (x.bottom - x.top) > (best!!.right - best!!.left) * (best!!.bottom - best!!.top)) best = x
                }
                true
            }, null)
            val b = best ?: all
            LiveSource(h.pointer, b.left - all.left, b.top - all.top, b.right - b.left, b.bottom - b.top).takeIf { it.width > 50 && it.height > 50 }
        } catch (e: Throwable) { AppLog.e("Live-Ansicht", e); null }
    }

    /** Solange Pixie allein arbeitet, taucht das Fenster nicht in der Taskleiste auf. */
    private fun taskbar(on: Boolean) {
        val h = hwnd ?: return
        try {
            val u = User32.INSTANCE; val tool = 0x80; val appWin = 0x40000
            val old = u.GetWindowLong(h, WinUser.GWL_EXSTYLE)
            u.ShowWindow(h, WinUser.SW_HIDE)
            u.SetWindowLong(h, WinUser.GWL_EXSTYLE, if (on) (old and tool.inv()) or appWin else (old and appWin.inv()) or tool)
            u.ShowWindow(h, if (on) WinUser.SW_SHOW else WinUser.SW_SHOWNA)
            if (!on) u.SetWindowPos(h, null, AWAY, AWAY, 0, 0, WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE)
            else u.SetForegroundWindow(h)
        } catch (e: Throwable) { AppLog.e("Browserfenster", e) }
    }

    private suspend fun findWindow(): HWND? {
        if (!PcPaths.isWindows) return null
        return try {
            val pid = (browser.call("SystemInfo.getProcessInfo")["processInfo"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.firstOrNull { it.s("type") == "browser" }?.s("id")?.toDoubleOrNull()?.toInt() ?: return null
            var found: HWND? = null
            User32.INSTANCE.EnumWindows({ h, _ ->
                val p = IntByReference(); User32.INSTANCE.GetWindowThreadProcessId(h, p)
                if (p.value == pid && User32.INSTANCE.IsWindowVisible(h)) {
                    val name = CharArray(64); val n = User32.INSTANCE.GetClassName(h, name, 64)
                    if (String(name, 0, n).startsWith("Chrome_WidgetWin")) found = h
                }
                found == null
            }, null)
            found
        } catch (e: Exception) { AppLog.e("Browserfenster suchen", e); null }
    }

    override fun quit() { try { browser.send("Browser.close"); Thread.sleep(300) } catch (_: Exception) {}; try { page.close(); browser.close() } catch (_: Exception) {} }

    companion object {
        private const val WIDTH = 1280
        private const val HEIGHT = 900
        /** Weit außerhalb jedes Bildschirms. */
        private const val AWAY = -20_000

        private fun portOf(f: File): Pair<Int, String>? = try { f.readLines().let { l -> l[0].trim().toInt() to l[1].trim() } } catch (_: Exception) { null }
        private fun pageUrl(port: Int): String? = try {
            Cdp.http.newCall(Request.Builder().url("http://127.0.0.1:$port/json/list").build()).execute().use { r ->
                (AppJson.parseToJsonElement(r.body.string()) as JsonArray).mapNotNull { it as? JsonObject }.firstOrNull { it.s("type") == "page" }?.s("webSocketDebuggerUrl")
            }
        } catch (_: Exception) { null }

        private fun program(): File? {
            if (!PcPaths.isWindows) return listOf("/usr/bin/microsoft-edge", "/usr/bin/google-chrome").map(::File).firstOrNull { it.exists() }
            val bases = listOf("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA").mapNotNull { System.getenv(it) }
            return listOf("Microsoft\\Edge\\Application\\msedge.exe", "Google\\Chrome\\Application\\chrome.exe").flatMap { p -> bases.map { File(it, p) } }.firstOrNull { it.exists() }
        }
    }
}
