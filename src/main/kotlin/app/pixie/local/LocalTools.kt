package app.pixie.local

import app.pixie.util.runCatchingC

import app.pixie.ai.AppJson
import app.pixie.ai.ToolCall
import app.pixie.ai.ToolDef
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Werkzeuge für lokale Modelle. Kleine Modelle haben keinen eingebauten Werkzeug-Aufruf, deshalb gilt ein festes Textformat:
 * eine Zeile  <<TOOL {"name":"...","args":{...}}>>  . Pixie liest sie, führt das Werkzeug aus und gibt das Ergebnis zurück.
 * Um Platz zu sparen, bekommt das Modell nur die wenigen Werkzeuge, die zur Frage passen.
 */
object LocalTools {
    private val groups: List<Pair<Regex, List<String>>> = listOf(
        Regex("such|recherch|aktuell|nachricht|news|wetter|preis|kurs|http|www\\.|wer ist|was ist|wann", RegexOption.IGNORE_CASE) to listOf("web_search", "deep_research", "read_page"),
        Regex("faktencheck|stimmt das|stimmt es|wahr|prüf", RegexOption.IGNORE_CASE) to listOf("fact_check", "web_search"),
        Regex("stundenzettel|arbeitszeit|stunden|verschlaf|später gekommen|früher gegangen|urlaub|krank", RegexOption.IGNORE_CASE) to listOf("timesheet_status", "timesheet_exception", "timesheet_pdf", "timesheet_save_template", "timesheet_settings"),
        Regex("aufgabe|erinner|todo|to-do|fällig|abhaken|erledigt", RegexOption.IGNORE_CASE) to listOf("create_task", "list_tasks", "complete_task"),
        Regex("notiz|aufschreib|notier|idee", RegexOption.IGNORE_CASE) to listOf("create_note", "find_notes", "update_note", "list_notes"),
        Regex("lösch|änder|umbenenn|verschieb", RegexOption.IGNORE_CASE) to listOf("update_task", "delete_task", "delete_note"),
        Regex("projekt|zuordn", RegexOption.IGNORE_CASE) to listOf("create_project", "assign_to_project"),
        Regex("einstellung|dunkel|hell|vorles|denkmodus|nenn dich|dein name|haptik", RegexOption.IGNORE_CASE) to listOf("set_setting"),
        Regex("persona|stimme|charakter", RegexOption.IGNORE_CASE) to listOf("set_persona", "list_personas"),
        Regex("merk|vergiss|erinnerst", RegexOption.IGNORE_CASE) to listOf("remember", "forget"),
        Regex("termin|kalender|treffen|besprechung", RegexOption.IGNORE_CASE) to listOf("calendar_events", "create_event"),
        Regex("mail|e-mail|nachricht an", RegexOption.IGNORE_CASE) to listOf("draft_email"),
        Regex("ziel|plan", RegexOption.IGNORE_CASE) to listOf("create_goal", "list_goals"),
        Regex("beobacht|preis.*fall|überwach", RegexOption.IGNORE_CASE) to listOf("watch_page", "list_watches", "stop_watch"),
        Regex("pdf|formular|ausfüll|stundenzettel|dokument|datei", RegexOption.IGNORE_CASE) to listOf("pdf_info", "pdf_read_text", "pdf_fill_form", "pdf_add_text", "pdf_merge", "pdf_pages"),
        Regex("word|docx|excel|xlsx|tabelle|powerpoint|pptx|präsentation|folien|erstell.*(datei|dokument|bericht|liste|plan|rechnung|lebenslauf|bewerbung)|als pdf|csv", RegexOption.IGNORE_CASE) to listOf("create_document", "read_document"),
        Regex("download|herunterlad|lad.*(runter|herunter)", RegexOption.IGNORE_CASE) to listOf("download_file"),
        Regex("ändere die datei|ersetze|ergänze|umwandel|konvertier|diagramm|chart|html", RegexOption.IGNORE_CASE) to listOf("edit_document", "convert_document", "create_chart"),
        Regex("früher|letztes mal|haben wir|hatten wir|gesprochen|weißt du noch|dateien", RegexOption.IGNORE_CASE) to listOf("search_chats", "list_files"),
        Regex("jeden (tag|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag|werktag|morgen|abend)|täglich|wöchentlich|automatisch|im hintergrund|werktags", RegexOption.IGNORE_CASE) to listOf("schedule_job", "create_task"),
        Regex("was weißt du|gemerkt|gedächtnis|was hast du (gemacht|getan)|protokoll", RegexOption.IGNORE_CASE) to listOf("list_memories", "recent_activity", "forget"),
        Regex("was kannst du|fähigkeit|kannst du auch|möglich", RegexOption.IGNORE_CASE) to listOf("capabilities"),
        Regex("öffne|öffnen|aufrufen|geh auf|gehe auf|starte|\\.(com|de|org|net|io|tv|at|ch|eu)\\b|https?://|www\\.|youtube|spotify|whatsapp|instagram|netflix", RegexOption.IGNORE_CASE) to listOf("browser_open", "browser_read", "browser_click", "browser_type", "open_link", "open_app"),
        Regex("browser|webseite|bestell|kaufen|buchen|warenkorb|flug|hotel|ticket|anmeld|shop", RegexOption.IGNORE_CASE) to listOf("browser_open", "browser_read", "browser_click", "browser_type", "browser_submit"),
        Regex("foto|galerie|musik|spiel|song|lied", RegexOption.IGNORE_CASE) to listOf("find_photos", "play_music"),
        Regex("notion", RegexOption.IGNORE_CASE) to listOf("notion_search", "notion_read_page", "notion_create_page"),
        Regex("slack", RegexOption.IGNORE_CASE) to listOf("slack_channels", "slack_read", "slack_post"),
    )
    private val always = listOf("get_datetime", "calculate")

    private val browserIntent = Regex("öffne|öffnen|aufrufen|geh auf|gehe auf|\\.(com|de|org|net|io|tv|at|ch|eu)\\b|https?://|www\\.|youtube|amazon|ebay|netflix|webseite|im browser|warenkorb|bestell", RegexOption.IGNORE_CASE)
    private val editIntent = Regex("angehängte pdf|datei-id: pdf-|ausfüll|beschrift|formular|bearbeit|eintragen in", RegexOption.IGNORE_CASE)
    private val fileWords = Regex("pdf|datei|export|schick|send|sende|zettel|erstell|als pdf|ausdruck|bereitstell|liefer", RegexOption.IGNORE_CASE)

    private val browserTools = listOf("browser_open", "browser_read", "browser_click", "browser_type", "browser_back", "browser_submit", "browser_show")
    /** Folgewünsche zu einer Seite, die schon offen ist ("klick auf das erste Video", "such dort nach …"). */
    private val pageFollowUp = Regex("klick|drück|tipp|scroll|wähl|gib .{0,40} ein|trag .{0,40} ein|such|weiter|zurück|seite|video|kanal|link|knopf|button|menü|dort|darauf|lies|cookie|akzeptier|ablehn|anmeld|einlogg|(erste|zweite|dritte|letzte|nächste)[nrsm]?\\b", RegexOption.IGNORE_CASE)

    /** Höchstens [max] passende Werkzeuge. [pageOpen]: Im Browser ist gerade eine Seite dieses Gesprächs offen. */
    fun select(text: String, all: List<ToolDef>, max: Int = 7, pageOpen: Boolean = false): List<ToolDef> {
        val wanted = LinkedHashSet<String>(always)
        // Wer ausdrücklich die App oder den Browser will, bekommt zuerst genau das.
        if (browserIntent.containsMatchIn(text) && app.pixie.ai.Unfinished.wantsExternalApp(text)) wanted += listOf("open_link", "open_app")
        else if (browserIntent.containsMatchIn(text) || text.contains("browser_") || pageOpen && pageFollowUp.containsMatchIn(text)) {
            val byName = all.associateBy { it.name }
            return (always + browserTools).mapNotNull { byName[it] }
        }
        // Datei-Wünsche: Wer eine PDF bearbeiten will, bekommt die PDF-Werkzeuge zuerst, wer eine PDF "haben" will, bekommt die Erstell-Werkzeuge zuerst.
        // So fehlt nie das Werkzeug zum Erstellen und Anhängen, auch wenn nur wenige Werkzeuge Platz haben.
        if (fileWords.containsMatchIn(text)) {
            if (editIntent.containsMatchIn(text)) wanted += listOf("pdf_info", "pdf_fill_form", "pdf_add_text", "timesheet_pdf", "create_document")
            else wanted += listOf("timesheet_pdf", "create_document", "pdf_info", "pdf_fill_form", "pdf_add_text")
        }
        for ((re, names) in groups) if (re.containsMatchIn(text)) wanted += names
        val byName = all.associateBy { it.name }
        return wanted.mapNotNull { byName[it] }.take(max)
    }

    private val elementLine = Regex("^\\[\\d+] ")
    private const val ELEMENTS = "\nElemente:\n"

    /**
     * Macht eine gelesene Webseite klein genug für ein lokales Modell, ohne die Nummern der Knöpfe zu verlieren (ohne sie kann es nichts anklicken).
     * Passt nicht alles hinein, bleiben Eingabefelder und das, was zum Wunsch der Person passt. Ältere Seiten ([latest] = false) schrumpfen auf den Anfang.
     */
    fun compactPage(result: String, wish: String, latest: Boolean): String {
        val at = result.indexOf(ELEMENTS)
        if (at < 0) return app.pixie.ai.Untrusted.limit(result, 3000)
        if (!latest) return app.pixie.ai.Untrusted.limit(result, 350)
        val rest = result.substring(at + ELEMENTS.length).lines()
        val els = rest.filter { elementLine.containsMatchIn(it) }.map { it.substringBefore(" → ") + it.substringAfter(" (Wert: ", "").let { v -> if (v.isEmpty()) "" else " (Wert: $v" } }.filterNot { it.endsWith("„“") && !it.contains("] input") && !it.contains("] textarea") }
        val words = Regex("[\\p{L}\\d]{4,}").findAll(wish.lowercase()).map { it.value }.toSet()
        fun score(e: String) = (if (e.contains("] input") || e.contains("] textarea") || e.contains("] select")) 2 else 0) + e.lowercase().let { l -> words.count { it in l } } * 3
        var room = 2000
        val keep = els.indices.sortedWith(compareByDescending<Int> { score(els[it]) }.thenBy { it }).filter { i -> (els[i].length + 1 <= room).also { if (it) room -= els[i].length + 1 } }.sorted()
        return result.take(at).let { if (it.length <= 900) it else it.take(900) + " …" } + ELEMENTS + keep.joinToString("\n") { els[it] } +
            (if (keep.size < els.size) "\n(${els.size - keep.size} weitere weggelassen)" else "") + "\n" + rest.filterNot { elementLine.containsMatchIn(it) }.joinToString("\n").trim()
    }

    private fun param(name: String, spec: JsonObject?, required: Boolean): String {
        val type = (spec?.get("type") as? JsonPrimitive)?.content ?: "string"
        val d = (spec?.get("description") as? JsonPrimitive)?.content?.take(70).orEmpty()
        return "$name${if (required) "" else "?"}: $type${if (d.isNotEmpty()) " ($d)" else ""}"
    }

    fun instructions(tools: List<ToolDef>): String = buildString {
        appendLine("WERKZEUGE: Wenn du etwas nachschlagen, rechnen, speichern oder bearbeiten musst, antworte NUR mit genau einer Zeile in diesem Format und sonst nichts:")
        appendLine("<<TOOL {\"name\":\"NAME\",\"args\":{\"parameter\":\"wert\"}}>>")
        appendLine("Danach bekommst du das Ergebnis und antwortest der Person. Brauchst du kein Werkzeug, antworte ganz normal. Erfinde keine Ergebnisse.")
        if (tools.any { it.name.startsWith("pdf_") }) appendLine("PDF ausfüllen (nie mit create_document): erst <<TOOL {\"name\":\"pdf_info\",\"args\":{\"file\":\"pdf-1234\"}}>>, dann pdf_fill_form oder pdf_add_text mit derselben Datei-ID. Die fertige PDF hängt automatisch an der Antwort.")
        if (tools.any { it.name == "browser_open" }) appendLine("Seite öffnen und bedienen, im eigenen Browser (du KANNST das, sag nie, du seist nur ein Sprachmodell): <<TOOL {\"name\":\"browser_open\",\"args\":{\"url\":\"youtube.com\"}}>> Dann browser_read, danach browser_click oder browser_type mit der Nummer des Elements. open_link nur, wenn die Person ausdrücklich die App oder den normalen Browser will.")
        if (tools.any { it.name == "timesheet_pdf" }) appendLine("Stundenzettel als PDF liefern: <<TOOL {\"name\":\"timesheet_pdf\",\"args\":{}}>> (die Datei hängt automatisch an deiner Antwort, es gibt kein extra Exportieren).")
        if (tools.any { it.name == "create_document" }) appendLine("Neue Datei liefern: <<TOOL {\"name\":\"create_document\",\"args\":{\"format\":\"pdf\",\"title\":\"Packliste\",\"content\":\"# Packliste\\n- Jacke\"}}>>")
        appendLine("Verfügbar:")
        tools.forEach { t ->
            val props = t.params["properties"] as? JsonObject
            val req = (t.params["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()
            val args = props?.entries?.joinToString("; ") { (k, v) -> param(k, v as? JsonObject, k in req) }.orEmpty()
            appendLine("- ${t.name}(${args}): ${t.description.take(110)}")
        }
    }

    fun render(c: ToolCall): String = "<<TOOL " + JsonObject(mapOf("name" to JsonPrimitive(c.name), "args" to c.args)).toString() + ">>"

    /** Ergebnis des Lesens einer Modell-Ausgabe: Text, ein Aufruf oder ein Formatfehler, den das Modell korrigieren soll. */
    class Parsed(val text: String, val call: ToolCall?, val error: String? = null)

    const val FORMAT_HELP = "Dein Werkzeugaufruf war nicht lesbar. Schreibe ihn genau in diesem Format als einzige Zeile: <<TOOL {\"name\":\"NAME\",\"args\":{\"parameter\":\"wert\"}}>>"

    /** Trennt Text und Werkzeug-Aufruf (ohne Reparatur-Meldungen). */
    fun parse(output: String): Pair<String, ToolCall?> = parseDetailed(output).let { it.text to it.call }

    /**
     * Liest einen Aufruf auch aus leicht kaputtem JSON (fehlende Kommas oder Doppelpunkte, krumme Anführungszeichen,
     * fehlende schließende Klammern). Gelingt das nicht, kommt [Parsed.error] zurück, damit das Modell es korrigieren kann.
     */
    /** Die Markierung eines Aufrufs: "<<TOOL", aber auch "<TOOL", "< TOOL" oder "<<tool" (kleine Modelle halten sich nicht immer ans Format). */
    private val markerRe = Regex("<{1,3}\\s*TOOL\\b", RegexOption.IGNORE_CASE)

    fun parseDetailed(output: String): Parsed {
        val m = markerRe.find(output)
        if (m == null) {
            // Manchmal schreibt das Modell nur das nackte JSON {"name":...,"args":...}.
            val t = output.trim()
            if (t.startsWith("{") && t.contains("\"name\"") && t.contains("\"args\"")) {
                val obj = repairToObject(balanced(t) ?: t)
                val name = (obj?.get("name") as? JsonPrimitive)?.content?.trim()
                if (obj != null && !name.isNullOrBlank()) return Parsed("", ToolCall("l${System.nanoTime()}", name, (obj["args"] as? JsonObject) ?: JsonObject(emptyMap())))
            }
            return Parsed(output, null)
        }
        val start = m.range.first
        val text = output.substring(0, start)
        val after = output.substring(m.range.last + 1)
        val jsonStart = after.indexOf('{')
        if (jsonStart < 0) return Parsed(text, null, FORMAT_HELP)
        val tail = after.substring(jsonStart)
        val raw = balanced(tail) ?: tail.substringBefore(">>").trimEnd()
        val obj = repairToObject(raw) ?: return Parsed(text, null, FORMAT_HELP)
        val name = (obj["name"] as? JsonPrimitive)?.content?.trim()
        if (name.isNullOrBlank()) return Parsed(text, null, FORMAT_HELP)
        val args = (obj["args"] ?: obj["arguments"] ?: obj["parameters"]) as? JsonObject ?: JsonObject(emptyMap())
        return Parsed(text, ToolCall("l${System.nanoTime()}", name, args))
    }

    /** Der Teil bis zur passenden schließenden Klammer, oder null, wenn sie fehlt. */
    private fun balanced(s: String): String? {
        var depth = 0; var inStr = false; var esc = false
        for (i in s.indices) {
            val ch = s[i]
            if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false }
            else if (ch == '"') inStr = true
            else if (ch == '{') depth++
            else if (ch == '}') { depth--; if (depth == 0) return s.substring(0, i + 1) }
        }
        return null
    }

    private fun tryParse(s: String): JsonObject? = runCatchingC { AppJson.parseToJsonElement(s) as? JsonObject }.getOrNull()

    /** Repariert gängige Fehler Schritt für Schritt und gibt auf, wenn es danach immer noch kein Objekt ist. */
    fun repairToObject(input: String): JsonObject? {
        // Nur einfache Anführungszeichen: erst umwandeln, der Parser macht sonst falsche Schlüssel wie 'name' daraus.
        val raw = if (!input.contains('"') && input.contains('\'')) input.replace('\'', '"') else input
        tryParse(raw)?.let { return it }
        var s = raw.replace('\u201c', '"').replace('\u201d', '"').replace('\u201e', '"').replace('\u2019', '\'')
        tryParse(s)?.let { return it }
        s = s.replace(Regex(",\\s*([}\\]])"), "$1")                                   // Komma vor der Klammer
        tryParse(s)?.let { return it }
        s = s.replace(Regex("([\"0-9el}\\]])\\s*\\n\\s*(\")"), "$1,\n$2")                  // fehlendes Komma zwischen Zeilen
        s = s.replace(Regex("(\"|\\}|\\])\\s+(\"[A-Za-z_]+\"\\s*:)"), "$1, $2")           // fehlendes Komma vor einem Schlüssel
        tryParse(s)?.let { return it }
        s = s.replace(Regex("([{,]\\s*)\"([A-Za-z_]+)\"\\s+(?=[\"{\\[0-9-]|true|false|null)"), "$1\"$2\": ")  // fehlender Doppelpunkt
        tryParse(s)?.let { return it }
        // Fehlende schließende Klammern ergänzen.
        val open = s.count { it == '{' } - s.count { it == '}' }
        if (open > 0) tryParse(s.trimEnd() + "}".repeat(open))?.let { return it }
        if (!s.contains('"') && s.contains('\'')) tryParse(s.replace('\'', '"'))?.let { return it }
        return null
    }

    /** Übliche andere Feldnamen, die kleine Modelle erfinden, werden den echten Namen des Werkzeugs zugeordnet. */
    private val aliases: Map<String, List<String>> = mapOf(
        "filename" to listOf("file_name", "dateiname", "datei", "name"),
        "format" to listOf("file_type", "filetype", "type", "extension", "dateityp", "dateiformat", "ext"),
        "content" to listOf("text", "body", "inhalt", "markdown", "data"),
        "body" to listOf("text", "content", "inhalt"),
        "title" to listOf("titel", "name", "überschrift"),
        "query" to listOf("q", "search", "suche", "suchbegriff", "frage"),
        "url" to listOf("link", "adresse", "website", "seite"),
        "file" to listOf("file_id", "datei_id", "pdf", "pdf_id", "id"),
    )

    fun normalizeArgs(tool: ToolDef?, args: JsonObject): JsonObject {
        val props = (tool?.params?.get("properties") as? JsonObject)?.keys ?: return args
        val out = LinkedHashMap(args)
        for (p in props) {
            if (p in out) continue
            val alias = aliases[p]?.firstOrNull { it in out && it !in props } ?: continue
            out[p] = out.remove(alias)!!
        }
        return JsonObject(out)
    }

    /**
     * Hält jeden Werkzeug-Aufruf zurück, egal wo er im Text steht und egal ob mit "<<TOOL", "<TOOL" oder kleinen Abweichungen:
     * Sobald die Markierung erkannt ist, wird alles bis zum Ende des JSON (und der folgenden ">") verschluckt. Nur sicherer Text geht an die Anzeige.
     */
    class StreamFilter(private val out: (String) -> Unit) {
        private val buf = StringBuilder()
        private var inCall = false
        private var started = false   // JSON hat begonnen
        private var depth = 0
        private var inStr = false
        private var esc = false
        private var afterJson = false
        private val markers = listOf("<<TOOL", "<TOOL")

        private fun isMarkerStart(s: String) = markers.any { s.startsWith(it, ignoreCase = true) }
        private fun isPartialMarker(s: String) = s.length < 6 && markers.any { it.startsWith(s, ignoreCase = true) }

        fun push(piece: String) {
            buf.append(piece)
            while (buf.isNotEmpty()) {
                if (inCall) {
                    var i = 0; var ended = false
                    while (i < buf.length && !ended) {
                        val ch = buf[i]
                        when {
                            afterJson -> if (ch == '>' || ch.isWhitespace()) i++ else ended = true
                            !started -> { if (ch == '{') { started = true; depth = 1 }; i++ }
                            else -> {
                                if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false }
                                else if (ch == '"') inStr = true
                                else if (ch == '{') depth++
                                else if (ch == '}') { depth--; if (depth == 0) afterJson = true }
                                i++
                            }
                        }
                    }
                    buf.delete(0, i)
                    if (ended) { inCall = false; started = false; afterJson = false; depth = 0; inStr = false; esc = false; continue }
                    return
                }
                val i = buf.indexOf("<")
                if (i < 0) { out(buf.toString()); buf.setLength(0); return }
                if (i > 0) { out(buf.substring(0, i)); buf.delete(0, i) }
                val s = buf.toString()
                when {
                    isMarkerStart(s) -> { val len = if (s.startsWith("<<")) 6 else 5; buf.delete(0, len); inCall = true; started = false; afterJson = false; depth = 0; inStr = false; esc = false }
                    isPartialMarker(s) -> return          // noch unklar, auf mehr Text warten
                    else -> { out("<"); buf.delete(0, 1) }
                }
            }
        }

        fun finish() {
            // Ein einzelnes "<" am Ende ist normaler Text. Ein angefangener Aufruf wird verworfen.
            if (!inCall && buf.isNotEmpty()) {
                val s = buf.toString()
                if (!(s.length >= 2 && isPartialMarker(s))) out(s)
            }
            buf.setLength(0); inCall = false
        }
    }
}
