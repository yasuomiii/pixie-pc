package app.pixie.ai

import app.pixie.util.runCatchingC

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

object Http {
    @Volatile
    internal var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Client für Webseiten und Downloads: Bei JEDER Verbindung, auch nach Weiterleitungen, wird die wirklich
     * angesprochene Adresse geprüft. Lokale und private Adressen (Router, Heimnetz) sind gesperrt.
     */
    fun safeClient(): OkHttpClient = client.newBuilder().addNetworkInterceptor { chain ->
        val host = chain.request().url.host
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) throw IOException("Lokale Adresse gesperrt")
        val ip = chain.connection()?.socket()?.inetAddress
        if (ip != null && (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isSiteLocalAddress || ip.isLinkLocalAddress)) throw IOException("Private Adresse gesperrt")
        chain.proceed(chain.request())
    }.build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun post(url: String, headers: Map<String, String>, body: String): Request =
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toRequestBody(jsonType)).build()

    /**
     * Führt die Anfrage aus und liefert jede "data:"-Zeile eines SSE-Streams.
     * Wandelt HTTP- und Netzwerkfehler in [AiException] um.
     */
    suspend fun sse(request: Request, readTimeoutSec: Int = 40, onData: (String) -> Unit) = withContext(Dispatchers.IO) {
        val call: Call = client.newBuilder().readTimeout(readTimeoutSec.toLong(), TimeUnit.SECONDS).build().newCall(request)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val handle = job?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val text = runCatchingC { resp.body.string() }.getOrDefault("")
                    throw httpError(resp.code, text)
                }
                val source = resp.body.source()
                while (currentCoroutineContext().isActive) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) onData(line.removePrefix("data:").trim())
                }
                currentCoroutineContext().ensureActive()
            }
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive) throw kotlinx.coroutines.CancellationException("abgebrochen")
            throw mapIo(e)
        } finally {
            handle?.dispose()
        }
    }

    /** Einfache Anfrage ohne Stream, zum Beispiel für den Modell-Test. */
    suspend fun postText(request: Request): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) throw httpError(resp.code, text)
                text
            }
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            throw mapIo(e)
        }
    }

    /** Übersetzt Verbindungsfehler in verständliche Arten, statt alles "kein Netz" zu nennen. */
    fun mapIo(e: IOException): AiException = when (e) {
        is java.io.InterruptedIOException -> AiException(ErrorKind.Timeout, "Zeitüberschreitung")
        is java.net.UnknownHostException -> AiException(ErrorKind.Dns, e.message ?: "")
        is java.net.ConnectException, is java.net.NoRouteToHostException -> AiException(ErrorKind.Offline, e.message ?: "")
        is javax.net.ssl.SSLException -> AiException(ErrorKind.Secure, e.message ?: "")
        // Zurückgesetzt, vorzeitig beendet: die Verbindung stand, ist aber abgerissen.
        else -> AiException(ErrorKind.Dropped, e.message ?: "")
    }

    /** Einfaches GET, liest höchstens [maxBytes]. */
    suspend fun getText(request: Request, maxBytes: Long = 2_000_000): String = withContext(Dispatchers.IO) {
        try {
            safeClient().newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw httpError(resp.code, "")
                val src = resp.body.source()
                src.request(maxBytes)
                val n = minOf(src.buffer.size, maxBytes)
                src.buffer.readUtf8(n)
            }
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            throw mapIo(e)
        }
    }

    fun httpError(code: Int, body: String): AiException {
        val msg = runCatchingC {
            val el: JsonElement = AppJson.parseToJsonElement(body)
            (el as? JsonObject)?.get("error")?.let { err ->
                (err as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: err.toString()
            }
        }.getOrNull().orEmpty().take(160)
        return when (code) {
            401, 403 -> AiException(ErrorKind.Auth, msg)
            404 -> AiException(ErrorKind.BadRequest, "Modell nicht gefunden")
            408, 429 -> AiException(ErrorKind.RateLimit, msg)
            in 500..599 -> AiException(ErrorKind.Server, "HTTP $code" + if (msg.isNotBlank()) ": ${msg.take(80)}" else "")
            else -> AiException(ErrorKind.BadRequest, msg, fallbackWorthy = true)
        }
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String) = this[key] as? kotlinx.serialization.json.JsonArray
internal fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
@Suppress("unused")
internal fun JsonElement.asObj(): JsonObject = jsonObject
