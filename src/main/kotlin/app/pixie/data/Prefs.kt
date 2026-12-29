package app.pixie.data

import app.pixie.util.runCatchingC

import android.content.Context
import app.pixie.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object ProviderIds {
    const val GEMINI = "gemini"
    const val GROQ = "groq"
    const val OPENROUTER = "openrouter"
    const val CEREBRAS = "cerebras"
    /** Frei einstellbarer Anbieter mit OpenAI-kompatibler Schnittstelle (Adresse und Modell stellt die Person selbst ein). */
    const val CUSTOM = "custom"
    val order = listOf(GEMINI, GROQ, OPENROUTER, CEREBRAS, CUSTOM)

    /** Name des Modells, das lokal zuletzt geantwortet hat. */
    @Volatile var localTitle = "PC"

    fun label(id: String) = when (id) {
        GEMINI -> "Gemini"
        GROQ -> "Groq"
        OPENROUTER -> "OpenRouter"
        CEREBRAS -> "Cerebras"
        CUSTOM -> "Eigener Anbieter"
        "local" -> "Lokal ($localTitle)"
        else -> id
    }

    fun defaultModel(id: String) = when (id) {
        GEMINI -> "gemini-flash-latest"
        GROQ -> "llama-3.3-70b-versatile"
        OPENROUTER -> "openai/gpt-oss-120b:free"
        CEREBRAS -> "gpt-oss-120b"
        else -> ""
    }

    /** Kleines, schnelles Modell für Hintergrundläufe (Morgenübersicht, Wach-Runde): wenig Token, schnell, gratis. */
    fun lightModel(id: String) = when (id) {
        GEMINI -> "gemini-flash-lite-latest"
        GROQ -> "llama-3.1-8b-instant"
        else -> defaultModel(id)
    }

    fun keyUrl(id: String) = when (id) {
        GEMINI -> "https://aistudio.google.com/apikey"
        GROQ -> "https://console.groq.com/keys"
        OPENROUTER -> "https://openrouter.ai/settings/keys"
        CEREBRAS -> "https://cloud.cerebras.ai/platform"
        else -> ""
    }
}

/** Prüft und vervollständigt die Adresse eines eigenen OpenAI-kompatiblen Anbieters. */
object CustomEndpoint {
    /** Liefert die vollständige Chat-Adresse oder null, wenn die Eingabe keine sichere (https) Adresse ist. */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        val withScheme = (if (t.contains("://")) t else "https://$t").trimEnd('/')
        if (!withScheme.contains("://")) return null
        val u = runCatchingC { java.net.URI(withScheme) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.host.isNullOrBlank() || u.userInfo != null || u.rawQuery != null || u.rawFragment != null) return null
        return when {
            withScheme.endsWith("/chat/completions") -> withScheme
            u.path.isNullOrEmpty() -> "$withScheme/v1/chat/completions"
            else -> "$withScheme/chat/completions"
        }
    }
}

/** Einstellungen als beobachtbare Werte. Schlüssel liegen NICHT hier, sondern im SecureStore. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pixie_prefs", Context.MODE_PRIVATE)

    private val _agentName = MutableStateFlow(sp.getString("agentName", "Pixie") ?: "Pixie")
    val agentName: StateFlow<String> = _agentName

    private val _themeMode = MutableStateFlow(
        runCatchingC { ThemeMode.valueOf(sp.getString("themeMode", ThemeMode.Dark.name)!!) }.getOrDefault(ThemeMode.Dark),
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode

    private val _haptics = MutableStateFlow(sp.getBoolean("haptics", true))
    val haptics: StateFlow<Boolean> = _haptics

    private val _defaultThinking = MutableStateFlow(sp.getBoolean("defaultThinking", false))
    val defaultThinking: StateFlow<Boolean> = _defaultThinking

    private val _autoFallback = MutableStateFlow(sp.getBoolean("autoFallback", true))
    val autoFallback: StateFlow<Boolean> = _autoFallback

    private val _defaultPersona = MutableStateFlow(sp.getString("defaultPersona", "frech") ?: "frech")
    val defaultPersona: StateFlow<String> = _defaultPersona

    private val _models = MutableStateFlow(ProviderIds.order.associateWith { sp.getString("model_$it", null) ?: ProviderIds.defaultModel(it) })
    val models: StateFlow<Map<String, String>> = _models

    private val _digest = MutableStateFlow(sp.getBoolean("digest", false))
    val digestEnabled: StateFlow<Boolean> = _digest
    private val _digestTime = MutableStateFlow(sp.getInt("digestTime", 8 * 60 + 30))
    /** Minuten seit Mitternacht. */
    val digestTime: StateFlow<Int> = _digestTime
    private val _autoApprove = MutableStateFlow(sp.getStringSet("autoApprove", emptySet()) ?: emptySet())
    /** Aktionstypen, die Pixie ohne Nachfrage ausführen darf. */
    val autoApprove: StateFlow<Set<String>> = _autoApprove

    private val _autoSpeak = MutableStateFlow(sp.getBoolean("autoSpeak", false))
    /** Antworten automatisch vorlesen. */
    val autoSpeak: StateFlow<Boolean> = _autoSpeak
    fun setAutoSpeak(v: Boolean) { sp.edit().putBoolean("autoSpeak", v).apply(); _autoSpeak.value = v }

    private val _mode = MutableStateFlow(sp.getString("mode", "cloud") ?: "cloud")
    /** "cloud" oder "local" */
    val mode: StateFlow<String> = _mode
    private val _localModel = MutableStateFlow(sp.getString("localModel", "qwen3.5-2b") ?: "qwen3.5-2b")
    val localModel: StateFlow<String> = _localModel
    private val _localBackend = MutableStateFlow(sp.getString("localBackend", "auto") ?: "auto")
    val localBackend: StateFlow<String> = _localBackend
    private val _localFallback = MutableStateFlow(sp.getBoolean("localFallback", true))
    /** Ohne Netz oder bei Ausfall der Cloud antwortet das lokale Modell, wenn es geladen ist. */
    val localFallback: StateFlow<Boolean> = _localFallback
    fun setMode(v: String) { sp.edit().putString("mode", v).apply(); _mode.value = v }
    fun setLocalModel(v: String) { sp.edit().putString("localModel", v).apply(); _localModel.value = v }
    fun setLocalBackend(v: String) { sp.edit().putString("localBackend", v).apply(); _localBackend.value = v }
    fun setLocalFallback(v: Boolean) { sp.edit().putBoolean("localFallback", v).apply(); _localFallback.value = v }

    private val _ideas = MutableStateFlow(sp.getString("ideasJson", "") ?: "")
    val ideasJson: StateFlow<String> = _ideas
    fun setIdeas(json: String) { sp.edit().putString("ideasJson", json).putLong("ideasTs", System.currentTimeMillis()).apply(); _ideas.value = json }
    val ideasAge: Long get() = System.currentTimeMillis() - sp.getLong("ideasTs", 0L)

    private val _subAgents = MutableStateFlow(sp.getBoolean("subAgents", false))
    /** Unter-Agenten, die Teilaufgaben parallel erledigen. Verbrauchen das Gratis-Limit schneller. */
    val subAgents: StateFlow<Boolean> = _subAgents
    fun setSubAgents(v: Boolean) { sp.edit().putBoolean("subAgents", v).apply(); _subAgents.value = v }

    private val _welcomed = MutableStateFlow(sp.getBoolean("welcomed", false))
    val welcomed: StateFlow<Boolean> = _welcomed
    // Selbstständigkeit: "ask" (Nachfragen), "balanced" (Ausgewogen, Standard), "auto" (Selbstständig)
    private val _autonomy = MutableStateFlow(sp.getString("autonomy", "balanced") ?: "balanced")
    val autonomy: StateFlow<String> = _autonomy
    fun setAutonomy(v: String) { val k = if (v in listOf("ask", "balanced", "auto")) v else "balanced"; sp.edit().putString("autonomy", k).apply(); _autonomy.value = k }

    /** Welche Figur welchem Nebenchat und welcher Persona gehört. */
    fun figures(): Map<String, Int> = sp.getString("figures", null).orEmpty().lines().mapNotNull { l ->
        l.substringAfterLast('=', "").toIntOrNull()?.let { l.substringBeforeLast('=') to it }
    }.toMap()
    fun setFigures(m: Map<String, Int>) = sp.edit().putString("figures", m.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply()

    // Datenschutz: Dürfen Hintergrundläufe (Morgenübersicht, Wach-Runde, Gedächtnis, automatische Aufgaben) die Cloud nutzen? Standard: nein.
    private val _cloudBg = MutableStateFlow(sp.getBoolean("cloudBackground", false))
    val cloudForBackground: StateFlow<Boolean> = _cloudBg
    fun setCloudForBackground(v: Boolean) { sp.edit().putBoolean("cloudBackground", v).apply(); _cloudBg.value = v }

    // Wach-Runde: Pixie prüft alle paar Stunden selbst, ob es etwas zu melden gibt (nie in der Ruhezeit)
    private val _wake = MutableStateFlow(sp.getBoolean("wake", true))
    val wakeEnabled: StateFlow<Boolean> = _wake
    fun setWake(v: Boolean) { sp.edit().putBoolean("wake", v).apply(); _wake.value = v }
    private val _wakeHours = MutableStateFlow(sp.getInt("wakeHours", 3))
    val wakeHours: StateFlow<Int> = _wakeHours
    fun setWakeHours(v: Int) { val h = v.coerceIn(1, 24); sp.edit().putInt("wakeHours", h).apply(); _wakeHours.value = h }
    private val _quietFrom = MutableStateFlow(sp.getInt("quietFrom", 22 * 60))
    val quietFrom: StateFlow<Int> = _quietFrom
    private val _quietTo = MutableStateFlow(sp.getInt("quietTo", 7 * 60))
    val quietTo: StateFlow<Int> = _quietTo
    fun setQuiet(fromMin: Int, toMin: Int) { sp.edit().putInt("quietFrom", fromMin.coerceIn(0, 1439)).putInt("quietTo", toMin.coerceIn(0, 1439)).apply(); _quietFrom.value = fromMin.coerceIn(0, 1439); _quietTo.value = toMin.coerceIn(0, 1439) }

    /** Kleine Merker für den Autopiloten (gesendete Meldungen, Vorschläge), als JSON-Text. */
    fun autopilotState(key: String): String = sp.getString("ap_$key", "") ?: ""
    fun setAutopilotState(key: String, value: String) { sp.edit().putString("ap_$key", value).apply() }

    val notifAsked: Boolean get() = sp.getBoolean("notifAsked", false)
    fun setNotifAsked() { sp.edit().putBoolean("notifAsked", true).apply() }
    fun setWelcomed() { sp.edit().putBoolean("welcomed", true).apply(); _welcomed.value = true }

    // Stundenzettel
    private val _tsName = MutableStateFlow(sp.getString("tsName", "") ?: "")
    val tsName: StateFlow<String> = _tsName
    private val _tsState = MutableStateFlow(sp.getString("tsState", "") ?: "")
    val tsState: StateFlow<String> = _tsState
    private val _tsLeave = MutableStateFlow(sp.getBoolean("tsLeave", true))
    val tsLeaveCounts: StateFlow<Boolean> = _tsLeave
    private val _tsAuto = MutableStateFlow(sp.getBoolean("tsAuto", false))
    val tsAuto: StateFlow<Boolean> = _tsAuto
    private val _tsTimes = MutableStateFlow(sp.getString("tsTimes", "08:00|12:30|13:00|16:00") ?: "08:00|12:30|13:00|16:00")
    /** Beginn|Pause von|Pause bis|Ende */
    val tsTimes: StateFlow<String> = _tsTimes
    fun setTsName(v: String) { sp.edit().putString("tsName", v.trim().take(60)).apply(); _tsName.value = v.trim().take(60) }
    fun setTsState(v: String) { sp.edit().putString("tsState", v).apply(); _tsState.value = v }
    fun setTsLeaveCounts(v: Boolean) { sp.edit().putBoolean("tsLeave", v).apply(); _tsLeave.value = v }
    fun setTsAuto(v: Boolean) { sp.edit().putBoolean("tsAuto", v).apply(); _tsAuto.value = v }
    fun setTsTimes(v: String) { sp.edit().putString("tsTimes", v).apply(); _tsTimes.value = v }

    fun setDigest(v: Boolean) { sp.edit().putBoolean("digest", v).apply(); _digest.value = v }
    fun setDigestTime(minutes: Int) { sp.edit().putInt("digestTime", minutes).apply(); _digestTime.value = minutes }
    fun setAutoApprove(type: String, on: Boolean) {
        val next = if (on) _autoApprove.value + type else _autoApprove.value - type
        sp.edit().putStringSet("autoApprove", next).apply(); _autoApprove.value = next
    }

    fun setAgentName(v: String) { val n = v.trim().take(24).ifEmpty { "Pixie" }; sp.edit().putString("agentName", n).apply(); _agentName.value = n }
    fun setThemeMode(v: ThemeMode) { sp.edit().putString("themeMode", v.name).apply(); _themeMode.value = v }
    fun setHaptics(v: Boolean) { sp.edit().putBoolean("haptics", v).apply(); _haptics.value = v }
    fun setDefaultThinking(v: Boolean) { sp.edit().putBoolean("defaultThinking", v).apply(); _defaultThinking.value = v }
    fun setAutoFallback(v: Boolean) { sp.edit().putBoolean("autoFallback", v).apply(); _autoFallback.value = v }
    fun setDefaultPersona(v: String) { sp.edit().putString("defaultPersona", v).apply(); _defaultPersona.value = v }
    fun setModel(provider: String, v: String) {
        val clean = v.trim().ifEmpty { ProviderIds.defaultModel(provider) }
        sp.edit().putString("model_$provider", clean).apply()
        _models.value = _models.value + (provider to clean)
    }
    private val _customUrl = MutableStateFlow(sp.getString("customUrl", "").orEmpty())
    /** Adresse des eigenen Anbieters, so wie sie benutzt wird (leer = nicht eingerichtet). Nur in den Einstellungen änderbar, nie über den Chat. */
    val customUrl: StateFlow<String> = _customUrl
    /** Speichert die Adresse. False, wenn sie nicht sicher oder nicht lesbar ist (dann bleibt die alte). */
    fun setCustomUrl(raw: String): Boolean {
        val u = if (raw.isBlank()) "" else CustomEndpoint.normalize(raw) ?: return false
        sp.edit().putString("customUrl", u).apply(); _customUrl.value = u
        return true
    }

    private val _folderUri = MutableStateFlow(sp.getString("folderUri", "").orEmpty())
    /** Der eine Ordner, den die Person über Androids Auswahl freigegeben hat (leer = keiner). */
    val folderUri: StateFlow<String> = _folderUri
    fun setFolderUri(v: String) { sp.edit().putString("folderUri", v).apply(); _folderUri.value = v }

    fun model(provider: String) = _models.value[provider] ?: ProviderIds.defaultModel(provider)
}
