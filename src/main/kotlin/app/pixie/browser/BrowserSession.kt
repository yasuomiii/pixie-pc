package app.pixie.browser

import app.pixie.PixieApp
import app.pixie.ai.AppJson
import app.pixie.ai.Web
import app.pixie.pc.LiveSource
import app.pixie.pc.PcPaths
import app.pixie.util.runCatchingC
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Der eingebaute Browser. Pixie kann damit Seiten öffnen, lesen, bedienen und Formulare ausfüllen.
 * Regeln: Passwörter und Zahlungsdaten tippt Pixie nie selbst (die Person meldet sich in der Ansicht selbst an, die Sitzung bleibt),
 * und Absenden, Kaufen und Buchen gehen nur über eine Freigabe mit Produkt und Summe.
 */
class BrowserSession(private val app: PixieApp) {
    class Element(val i: Int, val tag: String, val type: String, val label: String, val name: String, val href: String, val value: String)
    class Page(val title: String, val url: String, val text: String, val elements: List<Element>, val part: Int = 1, val parts: Int = 1, val handoff: String? = null)

    @Volatile private var loading = false
    /** Adresse der Seite, deren Fenster geschlossen wurde. Sie wird beim nächsten Schritt neu geladen. */
    private var lost: String? = null

    private val _active = MutableStateFlow(false)
    /** Es gibt eine offene Seite, die im Chat als Karte erscheint. */
    val active: StateFlow<Boolean> = _active
    private val _working = MutableStateFlow(false)
    /** Ein laufender Auftrag benutzt den Browser (auch in den Denkpausen zwischen zwei Schritten). */
    val working: StateFlow<Boolean> = _working
    private val _owner = MutableStateFlow<String?>(null)
    /** Gespräch, in dem der Browser benutzt wird. */
    val owner: StateFlow<String?> = _owner
    private val _control = MutableStateFlow(false)
    /** Die Person hat übernommen. Solange das so ist, wartet Pixie. */
    val control: StateFlow<Boolean> = _control
    private val _request = MutableStateFlow<String?>(null)
    /** Pixie braucht die Person, zum Beispiel zum Anmelden. */
    val request: StateFlow<String?> = _request
    private var answer: CompletableDeferred<Boolean>? = null
    /** Die Person hat seit dem letzten Lesen selbst bedient: Die Element-Nummern stimmen vielleicht nicht mehr. */
    @Volatile var stale = false
        private set

    fun begin(conversationId: String?) { _owner.value = conversationId; _working.value = true }
    fun idle(conversationId: String) { if (_owner.value == conversationId) _working.value = false }

    fun takeOver() { stale = true; _control.value = true; app.appScope.launch { runCatchingC { view?.show(true) } } }
    fun handBack() { _control.value = false; answer?.complete(true); app.appScope.launch { runCatchingC { view?.show(false) } } }
    fun skipRequest() { answer?.complete(false) }

    /** Ansicht verkleinern. Wer gerade bediente, gibt damit auch zurück, sonst würde Pixie unbemerkt ewig warten. */
    fun minimize() { _visible.value = false; if (_control.value) handBack() }

    /** Wartet, bis die Person den Browser zurückgibt. */
    suspend fun awaitReturn() { if (_control.value) _control.first { !it } }

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible
    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url

    fun setVisible(v: Boolean) { _visible.value = v }
    fun say(text: String) { _status.value = text }

    /** Die Seite selbst, siehe [EdgeView]. */
    interface PageView {
        val alive: Boolean
        suspend fun loadUrl(url: String)
        suspend fun eval(script: String): String
        suspend fun goBack(): Boolean
        /** Das echte Fenster zum Zusehen, null solange es noch nicht so weit ist. */
        val live: StateFlow<LiveSource?>
        /** Einzelbild, nur als Notlösung. */
        suspend fun capture(): ImageBitmap?
        suspend fun show(on: Boolean)
        fun quit()
    }

    private var view: PageView? = null
    private val starting = Mutex()
    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    private val _live = MutableStateFlow<LiveSource?>(null)
    /** Das echte Browserfenster, das Windows live in Pixie spiegelt. */
    val live: StateFlow<LiveSource?> = _live
    private val _liveFailed = MutableStateFlow(!PcPaths.isWindows)
    /** Windows kann nicht spiegeln: Nur dann gibt es Einzelbilder. */
    val liveFailed: StateFlow<Boolean> = _liveFailed
    fun liveBroken() { _liveFailed.value = true }
    /** Einzelbild der Seite, nur wenn die Live-Ansicht nicht geht. */
    val frame: StateFlow<ImageBitmap?> = _frame

    private suspend fun ensure(): PageView = starting.withLock {
        view?.let { if (it.alive) return@withLock it }
        say("Startet den Browser")
        val v = EdgeView(object : EdgeView.Events {
            override fun started() { loading = true }
            override fun stopped() { loading = false }
            override fun moved(url: String) { if (url != "about:blank") _url.value = url }
            /** Fenster geschlossen oder Edge beendet: Beim nächsten Schritt geht es auf derselben Seite weiter. */
            override fun closed() { view = null; loading = false; _frame.value = null; _live.value = null; lost = _url.value.ifBlank { null }; if (_control.value) handBack() }
        })
        v.start()
        view = v
        app.appScope.launch { v.live.collect { if (view === v) _live.value = it } }
        app.appScope.launch {
            while (v.alive) {
                if (_liveFailed.value && app.inForeground && _active.value && !_control.value && (_visible.value || _working.value || _frame.value == null)) v.capture()?.let { _frame.value = it }
                delay(if (_visible.value) 500 else 1200)
            }
        }
        v
    }

    /** Beim Beenden von Pixie. */
    fun quit() { view?.quit() }

    private suspend fun waitLoaded(timeoutMs: Long = 25_000) {
        delay(400)
        withTimeoutOrNull(timeoutMs) { while (loading) delay(200) }
        delay(500)
    }

    internal suspend fun js(script: String): String {
        val w = ensure()
        return w.eval(script)
    }

    suspend fun open(url: String): Page {
        val u = if (url.startsWith("http")) url.trim() else "https://${url.trim()}"
        require(BrowserRules.isAllowedUrl(u) && Web.isSafeUrl(u)) { "Diese Adresse öffne ich nicht." }
        say("Öffnet ${u.removePrefix("https://").removeSuffix("/").take(60)}")
        val w = ensure()
        _active.value = true
        lost = null
        loading = true; w.loadUrl(u)
        waitLoaded()
        return read()
    }

    suspend fun read(part: Int = 1): Page {
        val nr = part.coerceIn(1, 20)
        lost?.let { u -> lost = null; val w = ensure(); loading = true; w.loadUrl(u); waitLoaded() }
        say("Liest die Seite")
        val raw = js(PageScripts.read(nr))
        if (!_control.value) stale = false
        val o = runCatchingC { AppJson.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return Page("", _url.value, "Die Seite ist noch leer oder lädt noch. Warte kurz und lies nochmal.", emptyList())
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
        val els = (o["els"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { e ->
            fun es(k: String) = (e[k] as? JsonPrimitive)?.content.orEmpty()
            Element(es("i").toIntOrNull() ?: 0, es("t"), es("ty"), es("l"), es("n"), es("h"), es("v"))
        }
        return Page(s("title"), s("url"), s("text"), els, nr, s("parts").toIntOrNull() ?: 1, BrowserRules.handoff(s("cap") == "true", s("pw") == "true", s("text")))
    }

    /** Eine Seite zurück, null wenn es keine gibt. */
    suspend fun back(): Page? {
        val w = ensure()
        if (!w.goBack()) return null
        // Seiten aus dem Zwischenspeicher melden manchmal kein Ladeende, deshalb nur kurz warten.
        waitLoaded(8_000); loading = false
        return read()
    }

    private suspend fun describe(index: Int): Element? {
        val raw = js("""(function(){var e=document.querySelector('[data-pixie-id="$index"]');if(!e)return '';var tag=e.tagName.toLowerCase();var type=(e.getAttribute('type')||'').toLowerCase();
var label=(e.getAttribute('aria-label')||e.innerText||e.value||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('name')||'').trim().replace(/\s+/g,' ').slice(0,80);
var inForm=!!e.closest('form');return JSON.stringify({t:tag,ty:type,l:label,n:(e.getAttribute('name')||'')+' '+(e.getAttribute('autocomplete')||'')+' '+(e.id||''),h:inForm?'form':''});})()""")
        val o = runCatchingC { AppJson.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
        return Element(index, s("t"), s("ty"), s("l"), s("n"), s("h"), "")
    }

    /** Ergebnis eines Bedienschritts: Text für das Modell. */
    suspend fun click(index: Int): String {
        val d = describe(index) ?: return "Das Element $index gibt es nicht mehr. Lies die Seite mit browser_read neu."
        if (BrowserRules.isCommitting(d.label, d.type, d.tag)) return "Das ist ein verbindlicher Schritt („${d.label}“). Den gehe ich nur mit Freigabe: nutze browser_submit mit einer summary (Produkt, Summe, Anbieter)."
        return doClick(index, d.label)
    }

    /** Wohin Pixies Mauszeiger zeigt, als Anteil der sichtbaren Seite. */
    private data class Pointer(val x: Float, val y: Float)
    private var pointer: Pointer? = null

    /** Zeigt mit dem Mauszeiger, was Pixie gleich anfasst. Reine Anzeige: Klappt sie nicht, geht der Schritt trotzdem weiter. */
    private suspend fun mark(index: Int) {
        if (!app.inForeground) return
        val at = js(PageScripts.point(index)).split(' ').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 && it.all { v -> v.isFinite() } } ?: return
        val from = pointer ?: Pointer(0.8f, 0.9f)
        val next = Pointer(at[0].coerceIn(0f, 1f), at[1].coerceIn(0f, 1f))
        pointer = next
        js(PageScripts.cursor(from.x, from.y, next.x, next.y))
        delay(730)
    }

    private suspend fun doClick(index: Int, label: String): String {
        say("Klickt auf „${label.take(40)}“")
        mark(index)
        val r = js("""(function(){var e=document.querySelector('[data-pixie-id="$index"]');if(!e)return 'missing';e.scrollIntoView({block:'center'});e.click();return 'ok';})()""")
        if (r == "missing") return "Das Element $index gibt es nicht mehr. Lies die Seite mit browser_read neu."
        waitLoaded(15_000)
        return "Geklickt. Lies die Seite mit browser_read, um das Ergebnis zu sehen."
    }

    suspend fun type(index: Int, text: String, enter: Boolean = false): String {
        val d = describe(index) ?: return "Das Element $index gibt es nicht mehr. Lies die Seite mit browser_read neu."
        if (BrowserRules.isSensitiveField(d.type, d.name, d.label)) return "Hier tippe ich nie selbst: Passwörter, PINs und Zahlungsdaten gibst du selbst ein. Nutze browser_show, damit die Person sich oder die Daten selbst in der Ansicht einträgt."
        if (d.tag != "input" && d.tag != "textarea" && d.tag != "select") return "In dieses Element kann ich nicht tippen (es ist ein ${d.tag})."
        say("Tippt in „${d.label.take(30)}“")
        mark(index)
        if (enter && !BrowserRules.isSearchField(d.type, d.name, d.label)) return "Enter drücke ich nur in Suchfeldern. Hier wäre es ein Absenden: Tippe ohne enter und nutze danach browser_submit."
        val done = js(PageScripts.type(index, text))
        if (done == "missing") return "Das Element $index gibt es nicht mehr. Lies die Seite mit browser_read neu."
        if (done.startsWith("Möglich")) return "Diesen Eintrag gibt es in der Liste nicht. $done"
        if (enter) {
            js(PageScripts.enter(index))
            waitLoaded(15_000)
            return "Eingetippt und gesucht. Lies die Seite mit browser_read."
        }
        return "Eingetippt."
    }

    /** Nach Freigabe: den verbindlichen Klick wirklich ausführen, aber nur, wenn es noch dasselbe Element auf derselben Seite ist. */
    suspend fun clickApproved(index: Int, expectedLabel: String, expectedHost: String): String {
        val d = describe(index) ?: return "Das Element gibt es nicht mehr, die Seite hat sich geändert. Nichts wurde abgeschickt."
        val host = runCatchingC { java.net.URI(_url.value).host.orEmpty() }.getOrDefault("")
        if (host != expectedHost || !d.label.trim().equals(expectedLabel.trim(), true)) return "Die Seite hat sich seit deiner Freigabe geändert. Aus Sicherheit wurde nichts abgeschickt."
        return doClick(index, d.label)
    }

    suspend fun labelOf(index: Int): Pair<String, String>? = describe(index)?.let { it.label to runCatchingC { java.net.URI(_url.value).host.orEmpty() }.getOrDefault("") }

    /**
     * Öffnet die Ansicht und bittet die Person, zu übernehmen (zum Beispiel zum Anmelden). Fertig ist sie mit "Zurückgeben".
     * Gibt false zurück, wenn sie überspringt oder nicht reagiert. Hat sie übernommen, gibt es kein Zeitlimit mehr.
     */
    suspend fun waitForPerson(reason: String, timeoutMs: Long = 10 * 60_000L): Boolean {
        ensure()
        val a = CompletableDeferred<Boolean>()
        answer = a
        say(reason)
        _request.value = reason
        _active.value = true
        _visible.value = true
        try {
            val started = withTimeoutOrNull(timeoutMs) { merge(_control.filter { it }, flow { emit(a.await()) }).first(); true } ?: false
            return started && a.await()
        } finally {
            _request.value = null
            answer = null
        }
    }

    fun close() { _visible.value = false; pointer = null; _active.value = false; _status.value = ""; if (_control.value) handBack() }
}
