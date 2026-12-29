package app.pixie.ai

import app.pixie.util.runCatchingC

import app.pixie.data.ProviderIds
import app.pixie.data.Source
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val SKIP_SIG = "skip_thought_signature_validator"

/** Erkennt den echten Bildtyp an den ersten Bytes (JPEG, PNG, WebP, GIF), statt immer JPEG zu behaupten. */
internal fun imageMime(path: String): String {
    val h = runCatchingC { java.io.File(path).inputStream().use { it.readNBytes(12) } }.getOrNull() ?: return "image/jpeg"
    fun b(i: Int) = if (i < h.size) h[i].toInt() and 0xFF else -1
    return when {
        b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 -> "image/png"
        b(0) == 0x47 && b(1) == 0x49 && b(2) == 0x46 -> "image/gif"
        b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 && b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50 -> "image/webp"
        else -> "image/jpeg"
    }
}

private fun imageB64(path: String): String? = runCatchingC {
    java.util.Base64.getEncoder().encodeToString(java.io.File(path).readBytes())
}.getOrNull()

class GeminiProvider : AiProvider {
    override val id = ProviderIds.GEMINI

    private fun body(req: AiRequest, withThinking: Boolean, withTools: Boolean): String = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") { add(buildJsonObject { put("text", req.system) }) }
        }
        putJsonArray("contents") {
            var i = 0
            while (i < req.msgs.size) {
                when (val m = req.msgs[i]) {
                    is Msg.User -> add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            m.images.forEach { path ->
                                imageB64(path)?.let { b64 ->
                                    add(buildJsonObject { putJsonObject("inline_data") { put("mime_type", imageMime(path)); put("data", b64) } })
                                }
                            }
                            add(buildJsonObject { put("text", m.text) })
                        }
                    })
                    is Msg.Assistant -> add(buildJsonObject {
                        put("role", "model")
                        val raw = if (m.provider == ProviderIds.GEMINI) m.raw else null
                        if (raw != null) {
                            put("parts", AppJson.parseToJsonElement(raw))
                        } else putJsonArray("parts") {
                            if (m.text.isNotBlank()) add(buildJsonObject { put("text", m.text) })
                            m.calls.forEach { c ->
                                add(buildJsonObject {
                                    putJsonObject("functionCall") { put("name", c.name); put("args", c.args) }
                                    put("thoughtSignature", SKIP_SIG)
                                })
                            }
                            if (m.text.isBlank() && m.calls.isEmpty()) add(buildJsonObject { put("text", "…") })
                        }
                    })
                    is Msg.Tool -> {
                        // Alle direkt folgenden Ergebnisse gehören in eine gemeinsame Nachricht.
                        val group = ArrayList<Msg.Tool>()
                        var j = i
                        while (j < req.msgs.size && req.msgs[j] is Msg.Tool) { group += req.msgs[j] as Msg.Tool; j++ }
                        add(buildJsonObject {
                            put("role", "user")
                            putJsonArray("parts") {
                                group.forEach { t ->
                                    add(buildJsonObject {
                                        putJsonObject("functionResponse") {
                                            put("name", t.call.name)
                                            putJsonObject("response") { put("result", t.result) }
                                        }
                                    })
                                }
                            }
                        })
                        i = j - 1
                    }
                }
                i++
            }
        }
        if (withTools && req.tools.isNotEmpty()) {
            putJsonArray("tools") {
                add(buildJsonObject {
                    putJsonArray("functionDeclarations") {
                        req.tools.forEach { t ->
                            add(buildJsonObject { put("name", t.name); put("description", t.description); ToolSchema.clean(t.params)?.let { put("parameters", it) } })
                        }
                    }
                })
            }
        }
        putJsonObject("generationConfig") {
            put("temperature", if (req.thinking) 0.7 else 0.9)
            if (withThinking) {
                putJsonObject("thinkingConfig") { put("thinkingBudget", if (req.thinking) 8192 else 0) }
            }
        }
    }.toString()

    /** Ausweichmodelle, falls das gewählte überlastet, eingestellt oder nicht erreichbar ist. Die Liste kommt live von Google. */

    override suspend fun turn(req: AiRequest, onDelta: (String) -> Unit, onSources: (List<Source>) -> Unit): TurnResult {
        var emitted = false
        var last: AiException? = null
        val models = listOf(req.model) + GeminiModels.backups(req.apiKey).filter { it != req.model }.take(4)
        for (m in models) {
            try {
                val r2 = if (m == req.model) req else AiRequest(req.system, req.msgs, req.thinking, m, req.apiKey, req.tools, req.providerId, req.readTimeoutSec)
                return attempt(r2, { emitted = true; onDelta(it) }, onSources)
            } catch (e: AiException) {
                last = e
                val modelProblem = e.kind == ErrorKind.Server || e.kind == ErrorKind.Timeout || (e.kind == ErrorKind.BadRequest && e.detail.contains("nicht gefunden"))
                if (emitted || !modelProblem) throw e
            }
        }
        throw last ?: AiException(ErrorKind.Other)
    }

    private suspend fun attempt(req: AiRequest, onDelta: (String) -> Unit, onSources: (List<Source>) -> Unit): TurnResult {
        suspend fun run(withThinking: Boolean, withTools: Boolean, dropReason: String? = null): TurnResult {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/${req.model}:streamGenerateContent?alt=sse"
            val sent = if (!withTools && req.tools.isNotEmpty()) req.withSystem(req.system + TOOLS_DOWN_NOTE) else req
            val request = Http.post(url, mapOf("x-goog-api-key" to req.apiKey), body(sent, withThinking, withTools))
            val text = StringBuilder()
            val calls = ArrayList<ToolCall>()
            val rawParts = ArrayList<JsonElement>()
            Http.sse(request, if (req.thinking) 90 else req.readTimeoutSec) { data ->
                val obj = runCatchingC { AppJson.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return@sse
                obj.obj("error")?.let { throw AiException(ErrorKind.Server, it.str("message").orEmpty().take(160)) }
                val cand = obj.arr("candidates")?.firstOrNull() as? JsonObject ?: return@sse
                cand.obj("content")?.arr("parts")?.forEach { p ->
                    val po = p as? JsonObject ?: return@forEach
                    val isThought = (po["thought"] as? JsonPrimitive)?.booleanOrNull == true
                    if (isThought) return@forEach
                    val fc = po.obj("functionCall")
                    if (fc != null) {
                        calls += ToolCall("g${calls.size}_${System.nanoTime()}", fc.str("name").orEmpty(), fc.obj("args") ?: JsonObject(emptyMap()))
                        rawParts += po
                        return@forEach
                    }
                    val t = po.str("text")
                    if (!t.isNullOrEmpty()) { text.append(t); onDelta(t) }
                }
                cand.obj("groundingMetadata")?.arr("groundingChunks")?.let { chunks ->
                    val list = chunks.mapNotNull { c ->
                        val web = (c as? JsonObject)?.obj("web") ?: return@mapNotNull null
                        val uri = web.str("uri") ?: return@mapNotNull null
                        Source(web.str("title") ?: uri, uri)
                    }
                    if (list.isNotEmpty()) onSources(list)
                }
            }
            if (text.isEmpty() && calls.isEmpty()) throw AiException(ErrorKind.Empty)
            // Original-Teile für den nächsten Schritt: Text zuerst, dann die Werkzeugaufrufe mit Signatur.
            val raw = JsonArray(
                buildList {
                    if (text.isNotEmpty()) add(buildJsonObject { put("text", text.toString()) })
                    addAll(rawParts)
                },
            ).toString()
            return TurnResult(text.toString(), calls, raw, dropReason)
        }
        return try {
            run(withThinking = true, withTools = true)
        } catch (e: AiException) {
            // Manche Modelle akzeptieren die Denk-Einstellung oder Werkzeuge nicht. Dann ohne sie nochmal.
            if (e.kind == ErrorKind.BadRequest) {
                try { run(withThinking = false, withTools = true) } catch (e2: AiException) {
                    if (e2.kind == ErrorKind.BadRequest) {
                        app.pixie.util.AppLog.e("Gemini ${req.model}: Anfrage mit Werkzeugen abgelehnt, Wiederholung ohne Werkzeuge", e2)
                        run(withThinking = false, withTools = false, dropReason = e2.detail.ifBlank { "Anfrage abgelehnt" })
                    } else throw e2
                }
            } else throw e
        }
    }
}

/** Groq, OpenRouter und Cerebras sprechen alle das OpenAI-Format. */
class OpenAiCompatProvider(override val id: String, private val url: () -> String) : AiProvider {
    constructor(id: String, url: String) : this(id, { url })

    private fun payload(req: AiRequest, withTools: Boolean): String = buildJsonObject {
        put("model", req.model)
        put("stream", true)
        put("temperature", 0.8)
        put(
            "messages",
            buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", req.system) })
                req.msgs.forEach { m ->
                    when (m) {
                        is Msg.User -> add(buildJsonObject {
                            put("role", "user")
                            if (m.images.isEmpty()) put("content", m.text) else putJsonArray("content") {
                                add(buildJsonObject { put("type", "text"); put("text", m.text) })
                                m.images.forEach { path ->
                                    imageB64(path)?.let { b64 -> add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:${imageMime(path)};base64,$b64") } }) }
                                }
                            }
                        })
                        is Msg.Assistant -> add(buildJsonObject {
                            put("role", "assistant")
                            if (m.text.isNotBlank()) put("content", m.text) else put("content", JsonNull)
                            if (m.calls.isNotEmpty()) putJsonArray("tool_calls") {
                                m.calls.forEach { c ->
                                    add(buildJsonObject {
                                        put("id", c.id); put("type", "function")
                                        putJsonObject("function") { put("name", c.name); put("arguments", c.args.toString()) }
                                    })
                                }
                            }
                        })
                        is Msg.Tool -> add(buildJsonObject { put("role", "tool"); put("tool_call_id", m.call.id); put("content", m.result) })
                    }
                }
            },
        )
        if (withTools && req.tools.isNotEmpty()) {
            putJsonArray("tools") {
                req.tools.forEach { t ->
                    add(buildJsonObject {
                        put("type", "function")
                        putJsonObject("function") { put("name", t.name); put("description", t.description); ToolSchema.clean(t.params)?.let { put("parameters", it) } }
                    })
                }
            }
        }
    }.toString()

    override suspend fun turn(req: AiRequest, onDelta: (String) -> Unit, onSources: (List<Source>) -> Unit): TurnResult {
        suspend fun run(withTools: Boolean, dropReason: String? = null): TurnResult {
            val sent = if (!withTools && req.tools.isNotEmpty()) req.withSystem(req.system + TOOLS_DOWN_NOTE) else req
            val headers = buildMap {
                put("Authorization", "Bearer ${req.apiKey}")
                if (id == ProviderIds.OPENROUTER) put("X-Title", "Pixie")
            }
            val text = StringBuilder()
            class Acc(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())
            val accs = sortedMapOf<Int, Acc>()
            Http.sse(Http.post(url(), headers, payload(sent, withTools)), if (req.thinking) 90 else req.readTimeoutSec) { data ->
                if (data == "[DONE]") return@sse
                val obj = runCatchingC { AppJson.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return@sse
                obj.obj("error")?.let { throw AiException(ErrorKind.Server, it.str("message").orEmpty().take(160)) }
                val delta = (obj.arr("choices")?.firstOrNull() as? JsonObject)?.obj("delta") ?: return@sse
                val t = delta.str("content")
                if (!t.isNullOrEmpty()) { text.append(t); onDelta(t) }
                delta.arr("tool_calls")?.forEach { tc ->
                    val o = tc as? JsonObject ?: return@forEach
                    val idx = (o["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                    val a = accs.getOrPut(idx) { Acc() }
                    o.str("id")?.let { if (it.isNotEmpty()) a.id = it }
                    o.obj("function")?.let { f ->
                        f.str("name")?.let { if (it.isNotEmpty()) a.name = it }
                        f.str("arguments")?.let { a.args.append(it) }
                    }
                }
            }
            val calls = accs.values.filter { it.name.isNotEmpty() }.mapIndexed { i, a ->
                val args = runCatchingC { AppJson.parseToJsonElement(a.args.toString().ifBlank { "{}" }) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                ToolCall(a.id.ifEmpty { "c${i}_${System.nanoTime()}" }, a.name, args)
            }
            if (text.isEmpty() && calls.isEmpty()) throw AiException(ErrorKind.Empty)
            return TurnResult(text.toString(), calls, null, dropReason)
        }
        return try {
            run(withTools = true)
        } catch (e: AiException) {
            // Manche Gratis-Modelle können keine Werkzeuge. Dann antwortet Pixie ohne.
            if (e.kind == ErrorKind.BadRequest && req.tools.isNotEmpty()) {
                app.pixie.util.AppLog.e("$id ${req.model}: Anfrage mit Werkzeugen abgelehnt, Wiederholung ohne Werkzeuge", e)
                run(withTools = false, dropReason = e.detail.ifBlank { "Anfrage abgelehnt" })
            } else throw e
        }
    }
}

/** Fragt bei Google, welche Flash-Modelle es gerade gibt, damit Ersatzmodelle nie veraltete Namen haben. */
object GeminiModels {
    /** Namen, die Google dauerhaft auf das aktuelle Modell zeigen lässt, plus bekannte Namen als letzte Reserve. */
    private val fixed = listOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-2.5-flash", "gemini-2.5-flash-lite")
    @Volatile private var cache: Pair<Long, List<String>>? = null

    /** Wählt aus der Antwort von models.list die stabilen Flash-Modelle, neueste zuerst. */
    fun pick(json: String): List<String> {
        val models = (runCatching { AppJson.parseToJsonElement(json) as? JsonObject }.getOrNull()?.arr("models")) ?: return emptyList()
        val re = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash(-lite)?$")
        return models.mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val methods = o.arr("supportedGenerationMethods")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val name = o.str("name")?.removePrefix("models/") ?: return@mapNotNull null
            val mt = re.matchEntire(name) ?: return@mapNotNull null
            Triple(name, mt.groupValues[1].toDouble(), mt.groupValues[2].isNotEmpty())
        }.sortedWith(compareBy<Triple<String, Double, Boolean>>({ it.third }, { -it.second })).map { it.first }
    }

    suspend fun backups(apiKey: String): List<String> {
        val c = cache
        if (c != null && System.currentTimeMillis() - c.first < 6 * 3_600_000L) return c.second
        val live = try {
            pick(Http.getText(okhttp3.Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").header("x-goog-api-key", apiKey).build()))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        val list = (fixed.take(2) + live + fixed.drop(2)).distinct()
        // Nur dauerhaft merken, wenn die Liste wirklich von Google kam.
        if (live.isNotEmpty()) cache = System.currentTimeMillis() to list
        return list
    }
}

/**
 * Macht Werkzeug-Schemas für die Anbieter verdaulich. Gemini lehnt zum Beispiel ein Objekt mit leeren "properties"
 * oder ein "required" mit Namen, die es nicht gibt, mit einem 400-Fehler ab, und dann wären ALLE Werkzeuge weg.
 * Ohne Parameter wird das Schema ganz weggelassen (null).
 */
object ToolSchema {
    fun clean(params: JsonObject): JsonObject? {
        val props = params["properties"] as? JsonObject
        if (props == null || props.isEmpty()) return null
        val required = (params["required"] as? JsonArray)?.filter { (it as? JsonPrimitive)?.content in props.keys }.orEmpty()
        return buildJsonObject {
            params.forEach { (k, v) -> if (k != "required") put(k, v) }
            if (required.isNotEmpty()) put("required", JsonArray(required))
        }
    }
}
