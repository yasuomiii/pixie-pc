package app.pixie.files

import android.content.Context
import app.pixie.PixieApp
import app.pixie.agent.AgentTool
import app.pixie.agent.Risk
import app.pixie.agent.list
import app.pixie.agent.text
import app.pixie.agent.toolDef
import app.pixie.ai.AppJson
import app.pixie.ai.Attachments
import app.pixie.ai.ChatPipeline
import app.pixie.ai.DocTools
import app.pixie.ai.PdfTools
import app.pixie.ai.ToolCall
import app.pixie.ai.ToolContext
import app.pixie.ai.ToolDef
import app.pixie.ai.ToolOutcome
import app.pixie.ai.Untrusted
import app.pixie.util.runCatchingC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.UUID

/** Tabellen aus einer PDF holen und auf Wunsch gleich als Excel anhängen. */
object PdfTables : AgentTool {
    override val def = toolDef("pdf_tables", "Holt Tabellen aus einer PDF (Zeilen und Spalten). Mit as_xlsx=true entsteht daraus eine Excel-Datei als Anhang.",
        "file" to "Datei-ID", "from_page" to "Erste Seite, optional", "to_page" to "Letzte Seite, optional", "as_xlsx" to "true = als Excel anhängen", required = listOf("file"))
    override val risk = Risk.WRITE
    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome {
        val c = ctx.appContext ?: return ToolOutcome("Nicht verfügbar.", null)
        val id = call.text("file").orEmpty()
        val t = PdfTools.tables(c, id, call.text("from_page")?.toDoubleOrNull()?.toInt(), call.text("to_page")?.toDoubleOrNull()?.toInt()) ?: return ToolOutcome("Diese PDF-Datei kenne ich nicht.", null)
        if (t.isEmpty()) return ToolOutcome("Keine Tabelle erkannt. Lies den Text mit pdf_read_text. Bei einem Scan sieh dir die Seitenbilder an.", null)
        val body = t.mapIndexed { i, rows -> "Tabelle ${i + 1}:\n" + rows.joinToString("\n") { it.joinToString(" ; ") } }.joinToString("\n\n")
        var extra = ""
        if (call.text("as_xlsx") == "true") {
            val grid = t.joinToString("\n\n") { rows -> rows.joinToString("\n") { r -> r.joinToString(";") { it.replace(';', ',') } } }
            val e = DocTools.create(c, "xlsx", Attachments.attachmentLabel(c, id).substringBeforeLast('.') + " Tabellen", grid, null)
            ctx.onFile(e); extra = "\nAls Excel angehängt: „${Attachments.label(e)}“ (Datei-ID ${e.substringBefore('|')})."
        }
        return ToolOutcome(Untrusted.file(Attachments.attachmentLabel(c, id), body) + extra, "${t.size} Tabelle${if (t.size == 1) "" else "n"} aus PDF gelesen")
    }
}

/** Pixies eigene Dateien (aus Gesprächen) umbenennen, kopieren oder löschen. */
object ManageFile : AgentTool {
    override val def = toolDef("manage_file", "Benennt eine Datei aus der Bibliothek um, kopiert oder löscht sie. Löschen nur, wenn die Person es ausdrücklich will.",
        "file" to "Datei-ID aus list_files", "action" to "rename, copy oder delete", "name" to "Neuer Name (bei rename und copy)", "confirm" to "true = die Person hat das Löschen bestätigt",
        required = listOf("file", "action"), enum = mapOf("action" to listOf("rename", "copy", "delete")))
    override val risk = Risk.WRITE

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val c = ctx.appContext ?: return@withContext ToolOutcome("Nicht verfügbar.", null)
        val id = call.text("file").orEmpty().substringBefore('|').trim()
        val f = DocTools.resolve(c, id) ?: return@withContext ToolOutcome("Fehler: Diese Datei gibt es nicht. Hol die Datei-ID mit list_files.", null)
        val old = Attachments.attachmentLabel(c, id).let { if (it == "Dokument") f.name else it }
        val ext = DocTools.extOf(c, id)
        fun named(raw: String): String { val n = raw.trim().replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_").take(80); return if (ext.isEmpty() || n.endsWith(".$ext", true)) n else "$n.$ext" }
        when (call.text("action")) {
            "rename" -> {
                val n = named(call.text("name") ?: return@withContext ToolOutcome("Fehler: Der neue Name fehlt.", null))
                File(f.parentFile, "${f.name}.name").writeText(n)
                relabel(ctx, id) { "$id|$n" }
                ToolOutcome("Umbenannt: „$old“ heißt jetzt „$n“.", "Datei umbenannt: $n")
            }
            "copy" -> {
                val n = named(call.text("name") ?: (old.substringBeforeLast('.') + " Kopie"))
                val new = "out-${UUID.randomUUID()}" + if (ext.isEmpty()) "" else ".$ext"
                f.copyTo(File(f.parentFile, new)); File(f.parentFile, "$new.name").writeText(n)
                ctx.onFile("$new|$n")
                ToolOutcome("Kopie „$n“ angelegt (Datei-ID $new).", "Datei kopiert: $n")
            }
            else -> {
                // Löschen verlangt beides: das Wort der Person in diesem Auftrag und die Bestätigung.
                if (call.text("confirm") != "true" || !Regex("lösch|entfern|\\bweg\\b", RegexOption.IGNORE_CASE).containsMatchIn(ctx.guard.userText) && !Regex("^(ja|jo|ok|genau|mach|bitte)\\b", RegexOption.IGNORE_CASE).containsMatchIn(ctx.guard.userText))
                    return@withContext ToolOutcome("Noch nicht gelöscht. Frag die Person: Soll ich „$old“ wirklich endgültig löschen? Nach ihrem Ja mit confirm=true erneut aufrufen.", null)
                if (ctx.guard.sawForeign && !Regex("lösch|entfern|\\bweg\\b", RegexOption.IGNORE_CASE).containsMatchIn(ctx.guard.userText)) return@withContext ToolOutcome("Aus Sicherheit nicht ausgeführt: Die Person soll das Löschen selbst schreiben.", null)
                f.delete(); File(f.parentFile, "${f.name}.name").delete()
                relabel(ctx, id) { null }
                ToolOutcome("„$old“ ist gelöscht.", "Datei gelöscht: $old")
            }
        }
    }

    private suspend fun relabel(ctx: ToolContext, id: String, to: (String) -> String?) {
        for (m in ctx.repo.messages.getAll()) {
            val a = ChatPipeline.attachmentsOf(m)
            if (a.none { it.substringBefore('|') == id }) continue
            val n = a.mapNotNull { if (it.substringBefore('|') == id) to(it) else it }
            ctx.repo.messages.upsert(m.copy(attachmentsJson = if (n.isEmpty()) null else AppJson.encodeToString(ListSerializer(String.serializer()), n)))
        }
    }
}

/** Der freigegebene Ordner auf dem PC. */
object Folders {
    /** Der freigegebene Ordner oder null. In den Einstellungen steht nur sein Pfad. */
    fun current(app: PixieApp): Folder? = app.prefs.folderUri.value.ifEmpty { null }?.let(::File)?.takeIf { it.isDirectory && PcFolder.refuse(it) == null }?.let { PcFolder(it) }
    fun label(@Suppress("UNUSED_PARAMETER") ctx: Context, path: String): String = File(path).name.ifEmpty { "Ordner" }

    /** Merkt sich den Ordner. Gibt den Grund zurück, wenn er zu groß oder zu heikel ist. */
    fun choose(app: PixieApp, dir: File?): String? {
        if (dir == null) { app.prefs.setFolderUri(""); return null }
        PcFolder.refuse(dir)?.let { return it }
        app.prefs.setFolderUri(dir.toPath().toRealPath().toString())
        return null
    }

    internal fun missing(app: PixieApp): ToolOutcome {
        if (!app.inForeground) return ToolOutcome("Es ist noch kein Ordner freigegeben. Die Person muss Pixie öffnen, dann kann sie einen auswählen.", null)
        app.folderRequest.value = true
        return ToolOutcome("Es ist noch kein Ordner freigegeben. Ich habe die Ordnerauswahl geöffnet. Sag der Person, sie soll den gewünschten Ordner auswählen und danach nochmal fragen.", null)
    }

    fun parse(json: JsonArray): List<FolderOp> = json.mapNotNull { it as? JsonObject }.map { o ->
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
        val op = s("op").trim().lowercase()
        FolderOp(op, if (op == "save") s("from").substringBefore('|').trim() else FolderOps.clean(s("from")), FolderOps.clean(s("to")))
    }
    fun toJson(ops: List<FolderOp>) = buildJsonArray { ops.forEach { o -> add(buildJsonObject { put("op", o.op); put("from", o.from); put("to", o.to) }) } }

    val tools: List<AgentTool> = listOf(FolderList, FolderRead, FolderChange)
}

object FolderList : AgentTool {
    override val def = toolDef("folder_list", "Zeigt oder durchsucht den Ordner auf dem PC, den die Person freigegeben hat (zum Beispiel Downloads). Gibt es noch keinen, öffnet es die Ordnerauswahl.",
        "path" to "Unterordner, optional", "query" to "Teil des Namens, sucht auch in Unterordnern, optional", "sort" to "name, date oder size", "change_folder" to "true = die Person will einen anderen Ordner auswählen",
        enum = mapOf("sort" to listOf("name", "date", "size")))

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val app = ctx.appContext as? PixieApp ?: return@withContext ToolOutcome("Nicht verfügbar.", null)
        if (call.text("change_folder") == "true" && app.inForeground) { app.folderRequest.value = true; return@withContext ToolOutcome("Die Ordnerauswahl ist offen. Die Person wählt jetzt.", null) }
        val f = Folders.current(app) ?: return@withContext Folders.missing(app)
        render(f, FolderOps.clean(call.text("path").orEmpty()), call.text("query"), call.text("sort"))
    }

    fun render(f: Folder, path: String, query: String?, sort: String?): ToolOutcome {
        val all = if (query == null) f.list(path) else f.walk(path).filter { it.name.contains(query, true) }
        val sorted = when (sort) { "date" -> all.sortedByDescending { it.modified }; "size" -> all.sortedByDescending { it.size }; else -> all.sortedWith(compareBy({ !it.isDir }, { it.path.lowercase() })) }
        if (sorted.isEmpty()) return ToolOutcome(if (query == null) "Der Ordner ist leer." else "Nichts mit „$query“ im Ordner.", "Ordner durchsucht")
        val day = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val rows = sorted.take(80).joinToString("\n") { e -> if (e.isDir) "- ${e.path}/ (Ordner)" else "- ${e.path} (${FolderOps.size(e.size)}, ${java.time.Instant.ofEpochMilli(e.modified).atZone(java.time.ZoneId.systemDefault()).format(day)})" }
        return ToolOutcome(Untrusted.file(null, rows + if (sorted.size > 80) "\n… und ${sorted.size - 80} weitere. Grenze mit query oder path ein." else ""), "Ordner angesehen")
    }
}

object FolderRead : AgentTool {
    override val def = toolDef("folder_read", "Holt eine Datei aus dem freigegebenen Ordner, damit du sie lesen und bearbeiten kannst. Du bekommst eine Datei-ID für die anderen Datei-Werkzeuge. Das Original bleibt unverändert.",
        "path" to "Pfad aus folder_list", required = listOf("path"))

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val app = ctx.appContext as? PixieApp ?: return@withContext ToolOutcome("Nicht verfügbar.", null)
        val f = Folders.current(app) ?: return@withContext Folders.missing(app)
        val e = f.find(FolderOps.clean(call.text("path").orEmpty()))?.takeIf { !it.isDir } ?: return@withContext ToolOutcome("Fehler: Diese Datei gibt es nicht im Ordner. Sieh mit folder_list nach.", null)
        if (e.size > 25_000_000) return@withContext ToolOutcome("Fehler: Die Datei ist größer als 25 MB.", null)
        // PDF ohne Endung im Namen der ID, so wie bei angehängten PDFs. Alles andere behält seine Endung.
        val id = if (e.ext == "pdf") "pdf-${UUID.randomUUID()}" else "src-${UUID.randomUUID()}" + if (e.ext.isEmpty()) ".txt" else ".${e.ext.filter { it.isLetterOrDigit() }}"
        val to = File(ChatPipeline.attachmentDir(app), id)
        f.open(e.path).use { i -> to.outputStream().use { i.copyTo(it) } }
        File(to.parentFile, "$id.name").writeText(e.name)
        val how = when (e.ext) { "pdf" -> "pdf_read_text oder pdf_tables"; "jpg", "jpeg", "png", "webp" -> "keinem Werkzeug (Bilder aus dem Ordner kann ich nicht ansehen, die Person kann sie anhängen)"; else -> "read_document" }
        ToolOutcome("„${e.name}“ ist geladen, Datei-ID $id. Lies sie mit $how.", "Datei geholt: ${e.name}")
    }
}

object FolderChange : AgentTool {
    override val def = ToolDef("folder_change", "Ändert den freigegebenen Ordner: Ordner anlegen, Dateien kopieren, verschieben, umbenennen, löschen oder eine Datei von dir dort speichern. Die Person sieht vorher eine Liste und gibt sie frei. Zum Aufräumen genügt organize, dann baut die App die Liste selbst.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("operations") {
                    put("type", "array"); put("description", "Die Änderungen in Reihenfolge")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("op") { put("type", "string"); put("description", "Art der Änderung"); putJsonArray("enum") { FolderOps.kinds.forEach { add(JsonPrimitive(it)) } } }
                            putJsonObject("from") { put("type", "string"); put("description", "Pfad der Datei, bei save die Datei-ID, bei mkdir leer") }
                            putJsonObject("to") { put("type", "string"); put("description", "copy und move: Zielordner. rename: neuer Name. mkdir und save: neuer Pfad") }
                        }
                        putJsonArray("required") { add(JsonPrimitive("op")) }
                    }
                }
                putJsonObject("organize") { put("type", "string"); put("description", "Aufräumen in Unterordner nach Art, Jahr oder Monat"); putJsonArray("enum") { listOf("type", "year", "month").forEach { add(JsonPrimitive(it)) } } }
                putJsonObject("path") { put("type", "string"); put("description", "Bei organize: welcher Unterordner, optional") }
            }
            putJsonArray("required") {}
        })
    override val risk = Risk.EXTERNAL

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val app = ctx.appContext as? PixieApp ?: return@withContext ToolOutcome("Nicht verfügbar.", null)
        val center = ctx.actions ?: return@withContext ToolOutcome("Freigaben nicht verfügbar.", null)
        val f = Folders.current(app) ?: return@withContext Folders.missing(app)
        val ops = try {
            call.text("organize")?.let { FolderOps.organize(f, FolderOps.clean(call.text("path").orEmpty()), it) } ?: Folders.parse(call.args["operations"] as? JsonArray ?: JsonArray(emptyList()))
        } catch (e: IllegalArgumentException) { return@withContext ToolOutcome("Fehler: ${e.message}", null) }
        FolderOps.problem(f, ops) { DocTools.resolve(app, it) != null }?.let { return@withContext ToolOutcome("Fehler: $it", null) }
        val preview = "Im Ordner „${Folders.label(app, app.prefs.folderUri.value)}“:\n" + FolderOps.describe(ops) { Attachments.attachmentLabel(app, it) }
        val r = center.proposeFolder(ops.size, preview, Folders.toJson(ops), app.prefs.folderUri.value, ctx.conversationId)
        ToolOutcome(r.message, "Ordner: ${ops.size} Änderung${if (ops.size == 1) "" else "en"} zur Freigabe")
    }
}
