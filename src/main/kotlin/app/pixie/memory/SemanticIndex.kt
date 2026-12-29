package app.pixie.memory

import app.pixie.local.LlamaNative
import app.pixie.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

/** Macht aus Text einen Vektor, der seine Bedeutung beschreibt. */
interface Embedder { fun embed(text: String): FloatArray; fun release() }

/** Kleines Modell für Bedeutungen (EmbeddingGemma), läuft über llama.cpp nur auf dem PC. */
class LlamaEmbedder(private val path: String, private val threads: Int = 4) : Embedder {
    private var handle = 0L
    override fun embed(text: String): FloatArray {
        if (handle == 0L) { LlamaNative.loadError?.let { throw IllegalStateException(it) }; handle = LlamaNative.load(path.toByteArray(), 1024, threads, true) }
        return LlamaNative.embed(handle, text.toByteArray())
    }
    override fun release() { if (handle != 0L) LlamaNative.free(handle); handle = 0L }
}

/**
 * Suche nach Bedeutung. Jeder Text wird einmal in 256 Zahlen übersetzt und als Prüfsumme plus Zahlen gemerkt, nie als Klartext.
 * Verschwindet der Text (gelöscht oder geändert), verschwinden beim nächsten Abgleich auch seine Zahlen.
 */
class SemanticIndex(private val file: File, private val scope: CoroutineScope, private val open: () -> Embedder?) {
    companion object {
        private const val DIM = 256
        private const val MAX_CHARS = 1200
        /** Ab hier hängen Frage und Text erkennbar zusammen. An echten Beispielen mit dem Modell gemessen. */
        const val NEAR = 0.38
        private const val IDLE_MS = 60_000L
        private const val MAGIC = 0x50585631
    }
    private val lock = Mutex()
    private var vectors: HashMap<Long, ByteArray>? = null
    private var embedder: Embedder? = null
    private var idle: Job? = null

    private fun key(t: String): Long = java.nio.ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(t.toByteArray())).long
    private fun pack(v: FloatArray): ByteArray { val n = sqrt((0 until DIM).sumOf { (v[it] * v[it]).toDouble() }).coerceAtLeast(1e-9); return ByteArray(DIM) { (v[it] / n * 508).toInt().coerceIn(-127, 127).toByte() } }
    private fun cos(a: ByteArray, b: ByteArray): Double { var s = 0L; var x = 0L; var y = 0L; for (i in 0 until DIM) { s += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }; return if (x == 0L || y == 0L) 0.0 else s / sqrt(x.toDouble() * y) }

    private fun load(): HashMap<Long, ByteArray> = vectors ?: HashMap<Long, ByteArray>().also { m ->
        try { if (file.exists()) DataInputStream(file.inputStream().buffered()).use { d -> if (d.readInt() == MAGIC) repeat(d.readInt()) { val k = d.readLong(); m[k] = ByteArray(DIM).also(d::readFully) } } }
        catch (e: java.io.IOException) { AppLog.e("Bedeutungssuche: Index neu aufbauen", e); m.clear() }
        vectors = m
    }
    private fun save(m: Map<Long, ByteArray>) {
        file.parentFile?.mkdirs(); val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { d -> d.writeInt(MAGIC); d.writeInt(m.size); m.forEach { (k, v) -> d.writeLong(k); d.write(v) } }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    /** Übersetzt höchstens [budgetMs] lang fehlende Texte, neueste zuerst. Gibt zurück, wie viele noch fehlen, oder null ohne Modell. */
    suspend fun refresh(docs: List<Doc>, budgetMs: Long): Int? = withContext(Dispatchers.Default) { lock.withLock { guarded { fill(docs, budgetMs, it) } } }

    private suspend fun fill(docs: List<Doc>, budgetMs: Long, e: Embedder): Int {
        val m = load(); val until = System.nanoTime() + budgetMs * 1_000_000
        val want = LinkedHashMap<Long, String>(); docs.sortedByDescending { it.at }.forEach { val t = it.text.take(MAX_CHARS); want[key(t)] = t }
        var changed = m.keys.retainAll(want.keys); var missing = 0
        try {
            for ((k, t) in want) if (k !in m) {
                if (System.nanoTime() > until) { missing++; continue }
                currentJobActive()
                m[k] = pack(e.embed("title: none | text: $t")); changed = true
            }
        } finally { if (changed) save(m) }
        return missing
    }
    private suspend fun currentJobActive() = kotlinx.coroutines.currentCoroutineContext().ensureActive()

    /** Ähnlichkeit der Bedeutung je Dokument, nur für die, die nah genug dran sind. Leer ohne Modell. */
    suspend fun match(query: String, docs: List<Doc>, budgetMs: Long = 4000): Map<String, Double> = withContext(Dispatchers.Default) {
        lock.withLock {
            guarded { e ->
                fill(docs, budgetMs, e)
                val q = pack(e.embed("task: search result | query: ${query.take(500)}")); val m = load()
                docs.mapNotNull { d -> m[key(d.text.take(MAX_CHARS))]?.let { cos(q, it) }?.takeIf { it >= NEAR }?.let { d.id to it } }.toMap()
            }
        }.orEmpty()
    }

    private suspend fun <T> guarded(run: suspend (Embedder) -> T): T? {
        idle?.cancel()
        return try {
            val e = embedder ?: open()?.also { embedder = it } ?: return null
            run(e)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { AppLog.e("Bedeutungssuche", e); embedder?.release(); embedder = null; null }
        finally { if (embedder != null) idle = scope.launch { delay(IDLE_MS); release() } }
    }

    /** Gibt den Arbeitsspeicher frei, sobald keine Rechnung mehr läuft. */
    suspend fun release() = lock.withLock { embedder?.release(); embedder = null }

    /** Modell gelöscht: auch die Zahlen dazu entfernen. */
    suspend fun clear() = lock.withLock { embedder?.release(); embedder = null; vectors = null; file.delete(); Unit }
}
