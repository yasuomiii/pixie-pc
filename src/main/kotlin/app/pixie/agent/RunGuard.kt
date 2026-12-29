package app.pixie.agent

import app.pixie.ai.ToolCall
import app.pixie.ai.Untrusted
import app.pixie.memory.TextSearch
import app.pixie.memory.Words
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/**
 * Merkt sich für einen Lauf, was die Person wirklich verlangt hat und ob schon fremde Inhalte (Webseiten, Dateien) gelesen wurden.
 * Danach gelten strengere Regeln: Eine Webseite kann Pixie dann nicht dazu bringen, etwas zu löschen, Einstellungen zu ändern
 * oder Gemerktes über eine Adresse nach draußen zu schicken.
 */
class RunGuard(val userText: String = "", @Volatile var sawForeign: Boolean = false) {
    private val private = StringBuilder()

    fun observe(result: String, tool: String = "") {
        if (Untrusted.contains(result)) sawForeign = true
        if (tool in reads) synchronized(private) { if (private.length < 60_000) private.append(result.take(12_000)).append('\n') }
    }

    /** Grund für ein Nein oder null. [known] sind die gemerkten Dinge über die Person. */
    fun check(call: ToolCall, risk: Risk, known: List<String>): String? {
        if (!sawForeign) return null
        if (risk == Risk.DESTRUCTIVE && !removes.containsMatchIn(userText))
            return "Aus Sicherheit nicht ausgeführt: In diesem Auftrag wurden fremde Inhalte gelesen, und die Person hat selbst nichts vom Löschen gesagt. Frag sie kurz, ob ${call.name} wirklich gewünscht ist."
        if (call.name == "set_setting" && !settings.containsMatchIn(userText))
            return "Aus Sicherheit nicht ausgeführt: In diesem Auftrag wurden fremde Inhalte gelesen, und die Person hat selbst keine Einstellung verlangt. Frag sie kurz."
        if (call.name == "remember" || call.name == "update_memory") {
            // Eine Webseite darf sich nicht dauerhaft ins Gedächtnis schreiben. Gemerkt wird nur, was die Person selbst gesagt hat.
            val mine = Words.of(userText).toHashSet(); val new = Words.of(arg(call, "text")).toSet()
            if (!notes.containsMatchIn(userText) && TextSearch.overlap(new, mine.toList()) < 0.34) return "Aus Sicherheit nicht gemerkt: Das stammt nicht von der Person, sondern aus fremden Inhalten."
        }
        if (call.name in lasting && !plans.containsMatchIn(userText))
            return "Aus Sicherheit nicht ausgeführt: In diesem Auftrag wurden fremde Inhalte gelesen, und die Person hat selbst nichts Dauerhaftes verlangt. Frag sie kurz, ob ${call.name} gewünscht ist."
        if (call.name in outgoing || call.name == "browser_type" && arg(call, "enter") == "true") {
            val target = arg(call, "url").ifEmpty { arg(call, "text") }
            leak(target, known, userText)?.let { return "Aus Sicherheit nicht geöffnet: Diese Adresse enthält private Angaben über die Person („${it.take(24)}…“). Öffne sie ohne diese Angaben." }
            val secret = synchronized(private) { private.toString() }
            if (carries(target, secret, userText)) return "Aus Sicherheit nicht geöffnet: Diese Adresse enthält ein ganzes Stück aus privaten Dateien, Terminen oder Gesprächen. Öffne sie ohne diesen Inhalt."
        }
        return null
    }

    private fun arg(call: ToolCall, key: String) = (call.args[key] as? JsonPrimitive)?.content.orEmpty()

    companion object {
        private val notes = Regex("\\bmerk|gedächtnis|notier|speicher|behalt|vergiss nicht|korrigier", RegexOption.IGNORE_CASE)
        private val plans = Regex("jede[nrs]?\\b|täglich|wöchentlich|monatlich|regelmäßig|automatisch|später|morgen|heute|erinner|plan|beobacht|\\bum \\d|\\bab \\d|immer|persona|charakter|sobald|wenn ", RegexOption.IGNORE_CASE)
        private val lasting = setOf("schedule_job", "watch_page", "save_persona", "set_persona")
        /** Werkzeuge, die Privates lesen. Ihr Inhalt darf nicht in einer Internetadresse landen. */
        private val reads = setOf("read_document", "pdf_read_text", "pdf_tables", "calendar_events", "search_chats", "find_notes", "list_memories", "folder_list", "slack_read", "notion_read_page", "notion_search")

        /** Stecken mindestens acht aufeinanderfolgende Wörter aus Privatem in der Adresse? Kürzere Stücke wie Produktnamen sind erlaubt. */
        fun carries(url: String, secret: String, userText: String): Boolean {
            if (url.length < 40 || secret.isEmpty()) return false
            var plain = url
            repeat(2) { plain = try { URLDecoder.decode(plain, "UTF-8") } catch (_: Exception) { plain } }
            val u = words(plain); if (u.size < 8) return false
            val hay = words(secret).joinToString(" ", " ", " "); val own = words(userText).joinToString(" ", " ", " ")
            return u.windowed(8).any { val piece = it.joinToString(" ", " ", " "); piece in hay && piece !in own }
        }
        private val removes = Regex("lösch|entfern|vergiss|vergess|weg damit|leer|stopp|beende|hör auf|aufräum|\\bweg\\b|raus", RegexOption.IGNORE_CASE)
        private val settings = Regex("einstell|stell |änder|schalt|aktivier|deaktivier|\\ban\\b|\\baus\\b|nenn|heiß|dunkel|hell|modell|modus|uhr", RegexOption.IGNORE_CASE)
        val outgoing = setOf("browser_open", "read_page", "open_link", "download_file", "watch_page")

        private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        /** Steckt etwas Gemerktes in dieser Adresse, das die Person nicht selbst genannt hat? Liefert das gefundene Stück. */
        fun leak(url: String, known: List<String>, userText: String): String? {
            if (url.isBlank()) return null
            var plain = url
            repeat(2) { plain = try { URLDecoder.decode(plain, "UTF-8") } catch (_: Exception) { plain } }
            val hay = words(plain).joinToString("")
            val own = words(userText).joinToString("")
            for (k in known) {
                Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+").findAll(k).map { words(it.value).joinToString("") }.firstOrNull { it in hay && it !in own }?.let { return it }
                val w = words(k)
                for (i in w.indices) {
                    if (w[i].length >= 6 && w[i].all(Char::isDigit) && w[i] in hay && w[i] !in own) return w[i]
                    if (i + 2 < w.size) {
                        val three = w[i] + w[i + 1] + w[i + 2]
                        if (three.length >= 12 && three in hay && three !in own) return three
                    }
                }
            }
            return null
        }
    }
}
