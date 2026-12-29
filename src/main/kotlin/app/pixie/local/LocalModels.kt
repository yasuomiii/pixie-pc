package app.pixie.local

import app.pixie.util.runCatchingC

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.pixie.PixieApp
import app.pixie.ai.Http
import app.pixie.pc.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

class LocalModel(
    val id: String,
    val title: String,
    val blurb: String,
    val repo: String,
    val file: String,
    val bytes: Long,
    val sha256: String,
    /** Nur bei Modellen mit Zugangsbeschränkung (Lizenz auf Hugging Face) braucht es Lizenz und Schlüssel. */
    val gated: Boolean = true,
) {
    val url get() = "https://huggingface.co/$repo/resolve/main/$file"
    val page get() = "https://huggingface.co/$repo"
    val isCustom get() = id.startsWith("custom:")
    val sizeLabel get() = if (bytes >= 1_000_000_000L) String.format(java.util.Locale.GERMANY, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"
}

object LocalCatalog {
    val gemma1b = LocalModel(
        "gemma3-1b", "Gemma 3 · 1B", "Der Standard: spürbar klüger, antwortet auf dem Pixel 10 flott.",
        "litert-community/Gemma3-1B-IT", "gemma3-1b-it-int4.task", 554_661_243L,
        "e3d981c01aeaaac69a84ffa0d4be13281b3176731063f1bea1c9fe6887bd9dee",
    )
    val gemma4E2b = LocalModel(
        "gemma4-e2b", "Gemma 4 · E2B", "Neues, schnelles Modell, kein Konto und kein Schlüssel nötig.",
        "litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", 2_481_831_936L,
        "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", gated = false,
    )
    val gemma4E4b = LocalModel(
        "gemma4-e4b", "Gemma 4 · E4B", "Größer und klüger, braucht mehr Platz und ist langsamer. Kein Konto nötig.",
        "litert-community/gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm", 3_486_040_064L,
        "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d", gated = false,
    )
    val qwen2b = LocalModel(
        "qwen3.5-2b", "Qwen 3.5 · 2B", "GGUF. Klein und flott, ruft Werkzeuge im festen Format auf. Kein Konto nötig.",
        "unsloth/Qwen3.5-2B-GGUF", "Qwen3.5-2B-Q4_K_M.gguf", 1_280_835_840L,
        "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223", gated = false,
    )
    val qwen4b = LocalModel(
        "qwen3.5-4b", "Qwen 3.5 · 4B", "GGUF. Klüger bei mehreren Schritten, dafür langsamer. Kein Konto nötig.",
        "unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_K_M.gguf", 2_740_937_888L,
        "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", gated = false,
    )
    val llama3b = LocalModel(
        "llama3.2-3b", "Llama 3.2 · 3B", "GGUF. Modell von Meta für Gespräche und Texte. Kein Konto nötig.",
        "bartowski/Llama-3.2-3B-Instruct-GGUF", "Llama-3.2-3B-Instruct-Q4_0.gguf", 1_921_909_280L,
        "4d491003bf6b470e4d04233824c5c939b76d6c81974ba17a3ff207343e1d8e85", gated = false,
    )
    /** Kein Gesprächsmodell: übersetzt Texte in Bedeutungen, damit Pixie Gemerktes auch bei anderen Worten wiederfindet. */
    val meaning = LocalModel(
        "embeddinggemma", "Suche nach Bedeutung", "Findet Gemerktes, Notizen und alte Gespräche auch, wenn du andere Worte benutzt. Kein Konto nötig.",
        "ggml-org/embeddinggemma-300M-GGUF", "embeddinggemma-300M-Q8_0.gguf", 333_590_944L,
        "b5ce9d77a3fc4b3b39ccb5643c36777911cc4eb46a66962eadfa3f5f60490d63", gated = false,
    )
    val all = listOf(gemma1b, gemma4E2b, gemma4E4b, qwen2b, qwen4b, llama3b)
    fun byId(id: String?) = (all + meaning).firstOrNull { it.id == id } ?: gemma1b
}

enum class Phase { Idle, Waiting, Running, Verifying, Failed }

data class DownloadState(
    val modelId: String? = null,
    val done: Long = 0,
    val total: Long = 0,
    val phase: Phase = Phase.Idle,
    val message: String? = null,
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

sealed interface AccessCheck {
    data object Ok : AccessCheck
    data object BadToken : AccessCheck
    data object NoLicense : AccessCheck
    data object Offline : AccessCheck
    class Other(val text: String) : AccessCheck
}

/** Verwaltet die Gemma-Modelle auf dem PC: Zugang prüfen, laden (fortsetzbar), prüfen, löschen. */
class LocalModels(private val app: PixieApp) {
    companion object {
        const val WORK_NAME = "pixie-model-download"
        const val SECRET = "huggingface"
        val formats = listOf(".gguf", ".litertlm", ".task")
    }

    private val dir get() = File(app.filesDir, "models").also { it.mkdirs() }
    fun file(m: LocalModel) = File(dir, m.file)
    private fun part(m: LocalModel) = File(dir, m.file + ".part")

    private val customDir get() = File(dir, "custom").also { it.mkdirs() }

    /** Eigene Modelldateien, die du ausgewählt hast. */
    fun customModels(): List<LocalModel> = customDir.listFiles().orEmpty()
        .filter { it.isFile && formats.any { f -> it.name.endsWith(f, true) } }
        .sortedBy { it.name }
        .map { LocalModel("custom:${it.name}", it.name.substringBeforeLast('.'), "Deine eigene Datei", "", "custom/${it.name}", it.length(), "") }

    fun allModels(): List<LocalModel> = LocalCatalog.all + customModels()
    fun find(id: String?): LocalModel? = allModels().firstOrNull { it.id == id }

    fun isReady(m: LocalModel) = file(m).let { it.exists() && (m.isCustom && it.length() > 0 || it.length() == m.bytes) }
    fun readyModel(): LocalModel? = find(app.prefs.localModel.value)?.takeIf { isReady(it) } ?: allModels().firstOrNull { isReady(it) }

    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state

    private val _meaning = MutableStateFlow(DownloadState())
    /** Eigener Fortschritt für das Zusatzmodell der Suche, damit sich beide Downloads nicht stören. */
    val meaningState: StateFlow<DownloadState> = _meaning
    private fun flow(m: LocalModel) = if (m.id == LocalCatalog.meaning.id) _meaning else _state
    private fun work(m: LocalModel) = if (m.id == LocalCatalog.meaning.id) "$WORK_NAME-meaning" else WORK_NAME

    fun setState(m: LocalModel, s: DownloadState) { flow(m).value = s }

    fun isUnmetered(): Boolean {
        return Net.online()
    }

    /** Prüft den Zugangsschlüssel und ob die Gemma-Lizenz auf Hugging Face angenommen wurde. */
    suspend fun checkAccess(token: String, m: LocalModel): AccessCheck = withContext(Dispatchers.IO) {
        if (!m.gated) return@withContext AccessCheck.Ok
        try {
            val who = Http.client.newCall(Request.Builder().url("https://huggingface.co/api/whoami-v2").header("Authorization", "Bearer $token").build()).execute().use { it.code }
            if (who == 401 || who == 403) return@withContext AccessCheck.BadToken
            val r = Http.client.newCall(Request.Builder().url(m.url).header("Authorization", "Bearer $token").header("Range", "bytes=0-0").build()).execute()
            r.use {
                when (it.code) {
                    200, 206 -> AccessCheck.Ok
                    401 -> AccessCheck.BadToken
                    403 -> AccessCheck.NoLicense
                    else -> AccessCheck.Other("Hugging Face antwortet mit Code ${it.code}.")
                }
            }
        } catch (e: IOException) {
            AccessCheck.Offline
        }
    }

    fun enqueue(m: LocalModel, allowMetered: Boolean) {
        if (m.id != LocalCatalog.meaning.id) app.prefs.setLocalModel(m.id)
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf("model" to m.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
            .build()
        flow(m).value = DownloadState(m.id, part(m).takeIf { it.exists() }?.length() ?: 0, m.bytes, Phase.Waiting, if (allowMetered) null else "Wartet auf WLAN …")
        WorkManager.getInstance(app).enqueueUniqueWork(work(m), ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(m: LocalModel) {
        WorkManager.getInstance(app).cancelUniqueWork(work(m))
        flow(m).value = DownloadState()
    }

    fun delete(m: LocalModel) {
        file(m).delete(); if (!m.isCustom) part(m).delete()
        app.localLlm.release()
        if (_state.value.modelId == m.id) _state.value = DownloadState()
    }

    /** Lädt das Modell, macht nach einem Abbruch an der alten Stelle weiter und prüft am Ende die Datei. */
    suspend fun download(m: LocalModel, token: String, onProgress: (Long, Long) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        val part = part(m)
        try {
            if (isReady(m)) return@withContext Result.success(Unit)
            var have = if (part.exists()) part.length() else 0L
            if (have > m.bytes) { part.delete(); have = 0 }
            val req = Request.Builder().url(m.url).apply { if (m.gated && token.isNotEmpty()) header("Authorization", "Bearer $token") }.apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            Http.client.newCall(req).execute().use { resp ->
                when {
                    resp.code == 401 -> return@withContext Result.failure(IllegalStateException("AUTH"))
                    resp.code == 403 -> return@withContext Result.failure(IllegalStateException("LICENSE"))
                    resp.code == 416 && have == m.bytes -> {}
                    !resp.isSuccessful -> return@withContext Result.failure(IOException("Server antwortet mit Code ${resp.code}"))
                    else -> {
                        if (resp.code == 200 && have > 0) { part.delete(); have = 0 } // Server ignoriert Fortsetzen
                        RandomAccessFile(part, "rw").use { raf ->
                            raf.seek(have)
                            val src = resp.body.source()
                            val buf = ByteArray(64 * 1024)
                            var done = have
                            var lastReport = 0L
                            while (currentCoroutineContext().isActive) {
                                val n = src.read(buf)
                                if (n < 0) break
                                raf.write(buf, 0, n)
                                done += n
                                val now = System.nanoTime()
                                if (now - lastReport > 250_000_000L) { lastReport = now; onProgress(done, m.bytes) }
                            }
                            if (!currentCoroutineContext().isActive) return@withContext Result.failure(kotlinx.coroutines.CancellationException("pausiert"))
                            onProgress(done, m.bytes)
                        }
                    }
                }
            }
            if (part.length() != m.bytes) return@withContext Result.failure(IOException("Der Download ist unvollständig."))
            flow(m).value = DownloadState(m.id, m.bytes, m.bytes, Phase.Verifying)
            if (!sha256(part).equals(m.sha256, ignoreCase = true)) { part.delete(); return@withContext Result.failure(IOException("Die Datei ist beschädigt. Bitte noch einmal laden.")) }
            if (!part.renameTo(file(m))) return@withContext Result.failure(IOException("Die Datei konnte nicht gespeichert werden."))
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: IOException) {
            Result.failure(e)
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private val _import = MutableStateFlow(DownloadState())
    /** Fortschritt beim Übernehmen einer eigenen Modelldatei. */
    val importState: StateFlow<DownloadState> = _import

    sealed interface ImportResult {
        class Ok(val model: LocalModel, val canDeleteOriginal: Boolean) : ImportResult
        class Failed(val text: String) : ImportResult
    }

    /** Kopiert eine vom Nutzer gewählte .gguf-, .litertlm- oder .task-Datei in den App-Speicher. */
    suspend fun importModel(uri: android.net.Uri, onProgress: (Long, Long) -> Unit = { _, _ -> }): ImportResult = withContext(Dispatchers.IO) {
        val cr = app.contentResolver
        var name = "modell.litertlm"; var size = -1L
        runCatchingC {
            uri.toFile()?.let { name = it.name; size = it.length() }
        }
        name = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val ext = formats.firstOrNull { name.endsWith(it, true) } ?: return@withContext ImportResult.Failed("Das ist keine Modelldatei. Ich brauche eine Datei, die auf „.gguf“, „.litertlm“ oder „.task“ endet.")
        if (Regex("-0000[2-9]-of-|mmproj", RegexOption.IGNORE_CASE).containsMatchIn(name)) return@withContext ImportResult.Failed("Das ist nur ein Teil eines Modells. Ich brauche die Datei, in der das ganze Modell steckt.")
        name = name.dropLast(ext.length) + ext
        if (size in 0..50_000_000L) return@withContext ImportResult.Failed("Die Datei ist zu klein für ein Sprachmodell.")
        val free = customDir.usableSpace
        if (size > 0 && free < size + 300_000_000L) return@withContext ImportResult.Failed("Zu wenig freier Speicher. Ich brauche etwa ${(size + 300_000_000L) / 1_000_000_000L + 1} GB frei, es sind ${free / 1_000_000_000L} GB.")
        val target = File(customDir, name)
        val tmp = File(customDir, "$name.part")
        try {
            cr.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024); var done = 0L; var last = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val now = System.nanoTime()
                        if (now - last > 250_000_000L) { last = now; onProgress(done, size) }
                    }
                    onProgress(done, size)
                }
            } ?: return@withContext ImportResult.Failed("Die Datei lässt sich nicht öffnen.")
            if (tmp.length() < 50_000_000L) { tmp.delete(); return@withContext ImportResult.Failed("Die Datei ist zu klein oder unvollständig.") }
            if (ext == ".gguf" && tmp.inputStream().use { i -> ByteArray(4).also { i.read(it) } }.decodeToString() != "GGUF") { tmp.delete(); return@withContext ImportResult.Failed("Die Datei heißt zwar .gguf, ist aber kein GGUF-Modell.") }
            if (size > 0 && tmp.length() != size) { tmp.delete(); return@withContext ImportResult.Failed("Das Kopieren war unvollständig. Bitte noch einmal versuchen.") }
            target.delete()
            if (!tmp.renameTo(target)) return@withContext ImportResult.Failed("Die Datei konnte nicht gespeichert werden.")
        } catch (e: IOException) {
            tmp.delete()
            return@withContext ImportResult.Failed("Das Kopieren hat nicht geklappt: ${e.message.orEmpty().take(80)}")
        }
        val model = customModels().first { it.file == "custom/${target.name}" }
        app.prefs.setLocalModel(model.id)
        val canDelete = false
        ImportResult.Ok(model, canDelete)
    }

    suspend fun deleteOriginal(@Suppress("UNUSED_PARAMETER") uri: android.net.Uri): Boolean = false

    fun setImportState(s: DownloadState) { _import.value = s }
}
