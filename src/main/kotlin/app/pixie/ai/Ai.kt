package app.pixie.ai

import app.pixie.data.Source
import kotlinx.serialization.json.JsonObject

/** Ein Werkzeug, das Pixie benutzen darf. [params] ist ein JSON-Schema. */
class ToolDef(val name: String, val description: String, val params: JsonObject)

class ToolCall(val id: String, val name: String, val args: JsonObject)

/** Neutrale Nachrichten, die jeder Anbieter in sein eigenes Format übersetzt. */
sealed interface Msg {
    /** [images] sind Pfade zu Bilddateien, die mitgeschickt werden. */
    class User(val text: String, val images: List<String> = emptyList()) : Msg
    /** [raw] sind die Originalteile des Anbieters (Gemini braucht sie unverändert zurück). */
    class Assistant(val text: String, val calls: List<ToolCall> = emptyList(), val raw: String? = null, val provider: String? = null) : Msg
    class Tool(val call: ToolCall, val result: String) : Msg
}

class AiRequest(
    val system: String,
    val msgs: List<Msg>,
    val thinking: Boolean,
    val model: String,
    val apiKey: String,
    val tools: List<ToolDef> = emptyList(),
    val providerId: String = "",
    /** Wie lange auf eine Antwort gewartet wird, bevor aufgegeben wird. */
    val readTimeoutSec: Int = 40,
) {
    fun withSystem(s: String) = AiRequest(s, msgs, thinking, model, apiKey, tools, providerId, readTimeoutSec)
}

/** Steht im Systemtext, wenn die Anfrage ohne Werkzeuge wiederholt wurde, damit das Modell nichts als erledigt ausgibt. */
const val TOOLS_DOWN_NOTE = "\n\nACHTUNG: Deine Werkzeuge sind gerade ausgefallen. Du kannst nichts speichern, suchen, erstellen oder eintragen. Behaupte NIE, etwas erledigt zu haben. Sag der Person offen, dass es gerade nicht geht, und biete an, es später nochmal zu versuchen."

/** [toolsDropped]: Grund, falls die Anfrage ohne Werkzeuge wiederholt werden musste. */
class TurnResult(val text: String, val calls: List<ToolCall>, val raw: String?, val toolsDropped: String? = null)

/** Verlauf als einfache Turns (für Hilfsaufrufe ohne Werkzeuge). */
data class Turn(val role: String, val text: String)

enum class ErrorKind { Privacy, Dns, Dropped, Timeout, Secure, LocalMissing, NoKey, Offline, RateLimit, Auth, Server, BadRequest, Empty, Other }

class AiException(
    val kind: ErrorKind,
    val detail: String = "",
    /** Dann lohnt sich der Wechsel zum nächsten Anbieter. */
    val fallbackWorthy: Boolean = true,
) : Exception(detail) {
    /** Kurze, lockere Meldung in Pixies Ton. */
    fun friendly(provider: String? = null): String {
        val who = provider?.let { " ($it)" } ?: ""
        return when (kind) {
            ErrorKind.Timeout -> "Die Antwort$who kam nicht rechtzeitig. Ich versuche es mit einem anderen Modell oder Anbieter. Klappt das nicht, prüf deine Verbindung (VPN, Werbeblocker, privates DNS)."
            ErrorKind.Privacy -> "Hintergrundaufgaben nutzen nur die lokale KI, damit deine Termine, Aufgaben und dein Gedächtnis nicht ohne dein Okay in die Cloud gehen. Lade ein lokales Modell oder erlaube die Cloud in den Einstellungen."
            ErrorKind.Dns -> "Die Adresse$who lässt sich nicht auflösen (DNS). Prüf dein WLAN oder Mobilfunknetz und ein privates DNS."
            ErrorKind.Dropped -> "Die Verbindung$who ist abgebrochen. Gleich nochmal probieren."
            ErrorKind.Secure -> "Die sichere Verbindung$who klappt nicht. Prüf Datum und Uhrzeit, ein VPN oder einen Werbeblocker."
            ErrorKind.LocalMissing -> "Der Lokal-Modus ist an, aber das Modell ist noch nicht geladen. Öffne Einstellungen → Lokal auf dem PC und lade es herunter."
            ErrorKind.NoKey -> "Ich habe noch keinen Schlüssel. Hol dir in einer Minute einen kostenlosen bei Google AI Studio und trag ihn in den Einstellungen ein."
            ErrorKind.Offline -> "Kein Netz, kein Plausch. Sobald du wieder online bist, geht es weiter."
            ErrorKind.RateLimit -> "Puh, das Gratis-Limit$who ist gerade aufgebraucht. Gleich nochmal probieren oder einen zweiten Anbieter eintragen."
            ErrorKind.Auth -> "Der Schlüssel$who wird nicht akzeptiert. Prüf ihn bitte in den Einstellungen."
            ErrorKind.Server -> "Der Anbieter$who spinnt gerade" + (if (detail.isNotBlank()) " ($detail)" else "") + ". Versuch es gleich nochmal."
            ErrorKind.BadRequest -> "Das hat der Anbieter$who nicht verstanden." + if (detail.isNotBlank()) " ($detail)" else ""
            ErrorKind.Empty -> "Da kam nichts zurück. Frag mich gern nochmal."
            ErrorKind.Other -> "Irgendwas ist schiefgelaufen" + if (detail.isNotBlank()) ": $detail" else "."
        }
    }
}

interface AiProvider {
    val id: String

    /** Streamt eine Runde. Wirft [AiException]. Bricht sauber ab, wenn die Coroutine abgebrochen wird. */
    suspend fun turn(
        req: AiRequest,
        onDelta: (String) -> Unit,
        onSources: (List<Source>) -> Unit,
    ): TurnResult
}
