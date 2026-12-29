package app.pixie.local

import app.pixie.util.runCatchingC

import android.content.Context
import app.pixie.ai.AiException
import app.pixie.ai.AiProvider
import app.pixie.ai.AiRequest
import app.pixie.ai.ErrorKind
import app.pixie.ai.Msg
import app.pixie.ai.Prompt
import app.pixie.ai.ToolCall
import app.pixie.ai.Turn
import app.pixie.ai.Tools
import app.pixie.ai.TurnResult
import app.pixie.ai.Untrusted
import app.pixie.data.ProviderIds
import app.pixie.data.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Lokale Modelle auf dem PC. Drei Wege, je nach Dateiendung:
 *  .gguf      → llama.cpp (Qwen, Llama, Mistral, Gemma und viele andere)
 *  .task      → MediaPipe LLM Inference (zum Beispiel Gemma 3 1B)
 *  .litertlm  → LiteRT-LM (zum Beispiel Gemma E2B, versteht auch Bilder)
 * Es liegt immer nur ein Modell im Speicher. Nach ein paar Minuten ohne Frage oder bei Speichernot wird es entladen.
 */
class LocalLlm(private val ctx: Context) {
    private val lock = Mutex()
    private val llama = LlamaBackend()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idle: Job? = null

    private val _loaded = MutableStateFlow<String?>(null)
    /** Pfad des Modells, das gerade im Arbeitsspeicher liegt. */
    val loaded: StateFlow<String?> = _loaded

    /** Kann dieses Modell Bilder ansehen? */
    fun supportsImages(@Suppress("UNUSED_PARAMETER") path: String) = false

    /** Gibt den Speicher frei, sobald keine Antwort mehr läuft. Mitten in einer Rechnung wäre es ein Absturz. */
    fun release() { scope.launch { lock.withLock { freeAll() } } }

    private fun freeAll() { llama.release(); _loaded.value = null }

    suspend fun generate(path: String, backendPref: String, system: String, turns: List<Turn>, images: List<String>, thinking: Boolean = false, grammar: String? = null, onDelta: (String) -> Unit): String =
        lock.withLock {
            idle?.cancel()
            if (_loaded.value != null && _loaded.value != path) freeAll()
            val size = File(path).length()
            if (_loaded.value == null) {
                val mem = ModelFit.memory()
                if (ModelFit.check(size, mem.totalMem) == ModelFit.Fit.TOO_BIG) throw AiException(ErrorKind.Other, "Dieses Modell ist zu groß für den Arbeitsspeicher deines PCs. Nimm unter „Lokal auf dem PC“ ein kleineres", fallbackWorthy = false)
                contextTokens = ModelFit.context(size, mem.availMem)
            }
            _loaded.value = path
            try {
                if (!path.endsWith(".gguf")) throw AiException(ErrorKind.Other, "Am PC laufen nur Modelle im Format .gguf", fallbackWorthy = false)
                llama.generate(path, contextTokens, system, turns, thinking, grammar, onDelta = onDelta)
            } finally {
                idle = scope.launch { delay(IDLE_MS); release() }
            }
        }

    private var contextTokens = 4096

    private companion object { const val IDLE_MS = 5 * 60_000L }
}

/** Bindet das lokale Modell wie einen weiteren Anbieter ein, jetzt auch mit Werkzeugen (über ein festes Textformat). */
class LocalProvider(private val app: app.pixie.PixieApp) : AiProvider {
    override val id = "local"

    override suspend fun turn(req: AiRequest, onDelta: (String) -> Unit, onSources: (List<Source>) -> Unit): TurnResult {
        val model = app.localModels.readyModel() ?: throw AiException(ErrorKind.LocalMissing)
        val path = app.localModels.file(model).absolutePath
        ProviderIds.localTitle = model.title.replace(" · ", " ")
        val grammarPossible = path.endsWith(".gguf")
        val canSee = app.localLlm.supportsImages(path)
        val lastUser = req.msgs.lastOrNull { it is Msg.User } as? Msg.User
        val wish = lastUser?.text.orEmpty()
        val pageOpen = app.browser.active.value
        val tools = if (req.tools.isEmpty()) emptyList() else LocalTools.select(wish + " " + req.msgs.filterIsInstance<Msg.Tool>().joinToString(" ") { it.call.name }, req.tools, pageOpen = pageOpen)
        val lastTool = req.msgs.indexOfLast { it is Msg.Tool }
        val turns = req.msgs.mapIndexedNotNull { at, m ->
            when (m) {
                is Msg.User -> Turn("user", m.text + if (m.images.isNotEmpty() && !canSee) "\n(Hinweis: Bilder kann dieses Modell nicht ansehen.)" else "")
                is Msg.Assistant -> {
                    val calls = m.calls.joinToString("\n") { LocalTools.render(it) }
                    val t = (m.text + (if (calls.isNotEmpty()) "\n$calls" else "")).trim()
                    if (t.isNotBlank()) Turn("assistant", t) else null
                }
                is Msg.Tool -> if (m.call.name.startsWith("browser_")) Turn("user", "Ergebnis von ${m.call.name}:\n${LocalTools.compactPage(m.result, wish, at == lastTool)}\n(Ist der Wunsch der Person noch nicht erfüllt, rufe das nächste Werkzeug auf, zum Beispiel browser_click mit der Nummer in den eckigen Klammern. Sonst antworte der Person.)")
                else Turn("user", "Ergebnis von ${m.call.name}:\n${Untrusted.limit(m.result, 3000)}\n(Antworte jetzt der Person, oder rufe ein weiteres Werkzeug auf.)")
            }
        }.dropWhile { it.role != "user" }
        if (turns.isEmpty()) throw AiException(ErrorKind.Empty)
        val system = Prompt.compactForLocal(req.system, tools.isNotEmpty()) + if (tools.isNotEmpty()) Gemma.TOOLS_MARK + LocalTools.instructions(tools) + (if (pageOpen && tools.any { it.name == "browser_read" } && req.msgs.none { it is Msg.Tool }) "\nIm Browser ist gerade ${Untrusted.defuse(app.browser.url.value).take(120)} offen. Beziehe dich darauf und lies die Seite zuerst mit browser_read, dann kennst du die Nummern." else "") else ""
        val images = if (canSee) (lastUser?.images.orEmpty()) else emptyList()
        // Gesamtangebot: auch Werkzeuge, die für diese Frage nicht ausgewählt wurden, werden ausgeführt, wenn das Modell sie ruft.
        val offered = (req.tools + Tools.chat).distinctBy { it.name }

        suspend fun generate(history: List<Turn>): String {
            val filter = LocalTools.StreamFilter(onDelta)
            val out = try {
                app.localLlm.generate(path, app.prefs.localBackend.value, system, history, images, req.thinking, if (grammarPossible) ToolGrammar.build(tools) else null) { filter.push(it) }
            } catch (e: AiException) { throw e
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Throwable) { throw AiException(ErrorKind.Other, e.message.orEmpty().take(100), fallbackWorthy = false) }
            filter.finish()
            return out
        }

        var text = generate(turns)
        if (text.isBlank()) throw AiException(ErrorKind.Empty)
        var retried = false
        while (true) {
            val parsed = LocalTools.parseDetailed(text)
            val call = parsed.call
            val problem: String? = when {
                call != null && offered.none { it.name == call.name } -> "Das Werkzeug \"${call.name}\" gibt es nicht. Verfügbar sind: ${tools.joinToString { it.name }}."
                call != null -> null
                else -> parsed.error
            }
            if (problem == null) {
                // Normaler Text (kein Aufruf) oder ein gültiger Aufruf mit zurechtgerückten Feldnamen.
                val fixed = call?.let { ToolCall(it.id, it.name, LocalTools.normalizeArgs(offered.firstOrNull { d -> d.name == it.name }, it.args)) }
                return TurnResult(parsed.text.trim(), listOfNotNull(fixed), null)
            }
            // Fehlerhafter Aufruf: dem Modell einmal die Chance geben, ihn zu korrigieren. Nie den Rohtext anzeigen.
            if (retried) return TurnResult("Das konnte ich gerade nicht ausführen, mein Werkzeugaufruf war fehlerhaft. Sag es bitte nochmal.", emptyList(), null)
            retried = true
            text = generate(turns + Turn("assistant", text.trim().take(1500)) + Turn("user", problem + " Antworte jetzt mit einem korrekten Aufruf oder ohne Werkzeug."))
            if (text.isBlank()) return TurnResult("Das konnte ich gerade nicht ausführen. Sag es bitte nochmal.", emptyList(), null)
        }
    }
}
