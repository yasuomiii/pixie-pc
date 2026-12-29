package app.pixie.local

import app.pixie.ai.AiException
import app.pixie.ai.ErrorKind
import app.pixie.ai.Turn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Setzt Bytes zu Text zusammen. Ein Umlaut oder Emoji kann über zwei Stücke verteilt sein und wird dann erst vollständig ausgegeben. */
class Utf8Joiner {
    private val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var rest = ByteArray(0)
    fun push(b: ByteArray): String {
        val inp = ByteBuffer.wrap(rest + b)
        val out = CharBuffer.allocate(inp.remaining() + 1)
        dec.decode(inp, out, false)
        rest = ByteArray(inp.remaining()).also { inp.get(it) }
        out.flip()
        return out.toString()
    }
}

/** Blendet das laute Nachdenken mancher Modelle (<think> … </think>) am Anfang der Antwort aus. */
class ThinkFilter(private val out: (String) -> Unit) {
    private val buf = StringBuilder()
    private var state = 0 // 0 = noch unklar, 1 = denkt, 2 = Antwort
    val answer = StringBuilder()
    fun push(s: String) {
        if (state == 2) { emit(s); return }
        buf.append(s)
        if (state == 0) {
            val t = buf.trimStart().toString()
            if (t.startsWith("<think>")) state = 1
            else if ("<think>".startsWith(t)) return
            else { state = 2; emit(t); return }
        }
        val e = buf.indexOf("</think>")
        if (e >= 0) { state = 2; val tail = buf.substring(e + 8).trimStart(); if (tail.isNotEmpty()) emit(tail) }
    }
    fun finish() { if (state == 0 && buf.isNotBlank()) emit(buf.trimStart().toString()) }
    private fun emit(s: String) { val x = if (answer.isEmpty()) s.trimStart() else s; if (x.isNotEmpty()) { answer.append(x); out(x) } }
}

/** GGUF-Modelle über llama.cpp, gerechnet auf dem Prozessor. */
class LlamaBackend(private val threads: Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)) {
    private var handle = 0L
    private var loaded: String? = null
    private var noThinkPrefix = false
    val isLoaded get() = handle != 0L

    private fun load(path: String, context: Int) {
        val key = "$path|$context"
        if (handle != 0L && loaded == key) return
        release()
        LlamaNative.loadError?.let { throw AiException(ErrorKind.Other, "GGUF-Modelle laufen auf diesem Gerät nicht (${it.take(80)})", fallbackWorthy = false) }
        var size = context
        while (true) {
            try { handle = LlamaNative.load(path.toByteArray(), size, threads, false); break }
            catch (e: IllegalStateException) {
                if (e.message == "MEMORY" && size > 2048) { size /= 2; continue }
                throw AiException(ErrorKind.Other, if (e.message == "MEMORY") "Für dieses Modell ist gerade zu wenig Arbeitsspeicher frei. Schließ andere Apps oder nimm ein kleineres Modell" else "Diese Modelldatei ist beschädigt oder ihre Bauart wird noch nicht unterstützt", fallbackWorthy = false)
            }
        }
        loaded = key
        noThinkPrefix = String(LlamaNative.chatTemplate(handle)).contains("enable_thinking")
    }

    fun release() { if (handle != 0L) LlamaNative.free(handle); handle = 0L; loaded = null }

    /** Steuerzeichen der Modelle in fremden Texten entschärfen, sonst könnte eine Webseite eine Anweisung des Systems vortäuschen. */
    private fun clean(s: String) = Gemma.defuse(s).toByteArray()

    private fun prompt(system: String, turns: List<Turn>, thinking: Boolean): ByteArray {
        val all = (if (system.isBlank()) emptyList() else listOf(Turn("system", system))) + turns
        val p = LlamaNative.format(handle, all.map { it.role.toByteArray() }.toTypedArray(), all.map { clean(it.text) }.toTypedArray())
        return if (noThinkPrefix && !thinking) p + "<think>\n\n</think>\n\n".toByteArray() else p
    }

    suspend fun generate(path: String, context: Int, system: String, turns: List<Turn>, thinking: Boolean, grammar: String?, maxTokens: Int = 1536, temperature: Float = 0.7f, onDelta: (String) -> Unit): String =
        withContext(Dispatchers.Default) {
            load(path, context)
            val room = LlamaNative.contextSize(handle)
            val limit = room - minOf(maxTokens, room / 3)
            var chosen = ByteArray(0)
            Gemma.fit(system, Gemma.merge(turns)) { s, t ->
                chosen = prompt(s.replace(Gemma.TOOLS_MARK, "").trim(), t, thinking)
                LlamaNative.countTokens(handle, chosen) <= limit
            }
            val h = handle
            // Beim Abbrechen hört die laufende Rechnung sofort auf. Freigegeben wird erst danach, weil hier gewartet wird.
            coroutineScope {
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { LlamaNative.cancel(h) } }
                val text = withContext(Dispatchers.IO) { run(h, chosen, maxTokens, temperature, grammar, onDelta) }
                watcher.cancelAndJoin()
                text
            }
        }

    private fun run(h: Long, prompt: ByteArray, maxTokens: Int, temperature: Float, grammar: String?, onDelta: (String) -> Unit): String {
        fun once(g: String?, out: (String) -> Unit): String {
            val text = Utf8Joiner(); val think = ThinkFilter(out)
            LlamaNative.generate(h, prompt, maxTokens, temperature, (System.nanoTime() and 0x7fffffff).toInt(), g?.toByteArray(), if (g == null) null else ToolGrammar.TRIGGER.toByteArray(),
                object : LlamaNative.Sink { override fun onBytes(piece: ByteArray) { val s = text.push(piece); if (s.isNotEmpty()) think.push(s) } })
            think.finish()
            return think.answer.toString()
        }
        var shown = false
        return try { once(grammar) { shown = true; onDelta(it) } }
        catch (e: IllegalStateException) {
            // Passt die Formatregel nicht zum Modell, geht es einmal ohne sie weiter.
            if (e.message == "GRAMMAR" && !shown) once(null, onDelta)
            else throw AiException(ErrorKind.Other, if (e.message == "TOO_LONG") "Das ist zu lang für dieses Modell" else "Das Modell ist beim Rechnen gestolpert", fallbackWorthy = false)
        }
    }
}
