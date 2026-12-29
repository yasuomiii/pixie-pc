package app.pixie.ai

import android.content.Context
import app.pixie.data.Prefs
import app.pixie.data.ProviderIds
import app.pixie.data.SecureStore
import app.pixie.data.Source
import app.pixie.agent.ModelRouter
import kotlinx.coroutines.CancellationException

class TurnOut(val provider: String, val result: TurnResult, val sources: List<Source>)

/** Fehler nach teilweiser Antwort. Der bereits angekommene Text bleibt erhalten. */
class PartialReplyException(val provider: String, val partial: String, val cause2: AiException) : Exception(cause2.detail)

class AiExceptionWithProvider(val provider: String, val error: AiException) : Exception(error.detail)

class ChatEngine(
    private val context: Context,
    private val secure: SecureStore,
    private val prefs: Prefs,
) : TurnEngine {
    /** Wird von der App gesetzt: das lokale Gemma-Modell. */
    var local: AiProvider? = null
    var localReady: () -> Boolean = { false }

    private val cloudProviders: Map<String, AiProvider> = mapOf(
        ProviderIds.GEMINI to GeminiProvider(),
        ProviderIds.GROQ to OpenAiCompatProvider(ProviderIds.GROQ, "https://api.groq.com/openai/v1/chat/completions"),
        ProviderIds.OPENROUTER to OpenAiCompatProvider(ProviderIds.OPENROUTER, "https://openrouter.ai/api/v1/chat/completions"),
        ProviderIds.CEREBRAS to OpenAiCompatProvider(ProviderIds.CEREBRAS, "https://api.cerebras.ai/v1/chat/completions"),
        ProviderIds.CUSTOM to OpenAiCompatProvider(ProviderIds.CUSTOM) { prefs.customUrl.value },
    )

    private val providers: Map<String, AiProvider> get() = local?.let { cloudProviders + ("local" to it) } ?: cloudProviders

    fun configuredProviders(): List<String> = ProviderIds.order.filter { id ->
        secure.get(id).isNotEmpty() && (id != ProviderIds.CUSTOM || (prefs.customUrl.value.isNotEmpty() && prefs.model(id).isNotEmpty()))
    }

    fun geminiKey(): String? = secure.get(ProviderIds.GEMINI).ifEmpty { null }
    fun geminiModel(): String = prefs.model(ProviderIds.GEMINI)

    private fun isOnline(): Boolean = app.pixie.pc.Net.online()

    /**
     * Eine Runde mit dem ersten Anbieter, der klappt. Bei Limit oder Ausfall (und noch ohne Text)
     * wechselt Pixie automatisch zum nächsten Gratis-Anbieter und meldet das über [onProvider].
     */
    override suspend fun turn(
        system: String,
        msgs: List<Msg>,
        thinking: Boolean,
        tools: List<ToolDef>,
        onProvider: (String) -> Unit,
        onDelta: (String) -> Unit,
        onSources: (List<Source>) -> Unit,
        light: Boolean,
        background: Boolean,
    ): TurnOut {
        val route = ModelRouter.route(
            ModelRouter.Input(
                mode = prefs.mode.value, online = isOnline(), cloud = configuredProviders(), localReady = localReady(),
                localFallback = prefs.localFallback.value, autoFallback = prefs.autoFallback.value,
                background = background, cloudForBackground = prefs.cloudForBackground.value,
            ),
        )
        route.error?.let { throw AiException(it) }
        val list = route.order

        var lastError: AiException? = null
        var lastProvider = list.first()
        for (pid in list) {
            lastProvider = pid
            onProvider(pid)
            val sb = StringBuilder()
            var sources: List<Source> = emptyList()
            try {
                val req = AiRequest(system, msgs, thinking, if (light) ProviderIds.lightModel(pid).ifEmpty { prefs.model(pid) } else prefs.model(pid), secure.get(pid), tools, pid, readTimeoutSec = if (light) 25 else 40)
                val r = try {
                    providers.getValue(pid).turn(req, onDelta = { sb.append(it); onDelta(it) }, onSources = { sources = it; onSources(it) })
                } catch (e: AiException) {
                    // Kurzes Minutenlimit (429): einmal kurz warten und wiederholen, erst dann den Anbieter wechseln.
                    if (e.kind == ErrorKind.RateLimit && sb.isEmpty() && pid != "local") {
                        kotlinx.coroutines.delay(3500)
                        providers.getValue(pid).turn(req, onDelta = { sb.append(it); onDelta(it) }, onSources = { sources = it; onSources(it) })
                    } else throw e
                }
                return TurnOut(pid, r, sources)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                if (sb.isNotEmpty()) throw PartialReplyException(pid, sb.toString(), e)
                lastError = e
                if (!e.fallbackWorthy) break
            }
        }
        throw AiExceptionWithProvider(lastProvider, lastError ?: AiException(ErrorKind.Other))
    }

    /** Einfacher Hilfsaufruf ohne Werkzeuge: Frage rein, Text raus. */
    suspend fun complete(system: String, prompt: String, thinking: Boolean = false, light: Boolean = false, background: Boolean = false, onDelta: (String) -> Unit = {}): String {
        val out = turn(system, listOf(Msg.User(prompt)), thinking, emptyList(), {}, onDelta, light = light, background = background)
        return out.result.text.trim()
    }

    /** Kleiner Verbindungstest für die Einstellungen. Liefert eine Erfolgs- oder Fehlermeldung. */
    suspend fun test(providerId: String): Result<String> {
        val isLocal = providerId == "local"
        if (!isLocal && secure.get(providerId).isEmpty()) return Result.failure(AiException(ErrorKind.NoKey))
        if (providerId == ProviderIds.CUSTOM && providerId !in configuredProviders()) return Result.failure(AiException(ErrorKind.Other, "Adresse oder Modell fehlt."))
        if (!isLocal && !isOnline()) return Result.failure(AiException(ErrorKind.Offline))
        if (isLocal && !localReady()) return Result.failure(AiException(ErrorKind.LocalMissing))
        val sb = StringBuilder()
        return try {
            providers.getValue(providerId).turn(
                AiRequest("Antworte mit genau einem kurzen deutschen Satz.", listOf(Msg.User("Sag kurz Hallo.")), false, prefs.model(providerId), secure.get(providerId), emptyList(), providerId),
                onDelta = { sb.append(it) },
                onSources = {},
            )
            Result.success(sb.toString().trim().take(80))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            Result.failure(e)
        }
    }
}
