package app.pixie.ai

import app.pixie.PixieApp
import app.pixie.data.ConversationEntity
import app.pixie.data.MemoryEntity
import app.pixie.data.MemoryKind
import app.pixie.data.NoteEntity
import app.pixie.data.PersonaEntity
import app.pixie.data.ProjectEntity
import app.pixie.data.ProviderIds
import app.pixie.data.Repeat
import app.pixie.ui.theme.ThemeMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Alles, was die Oberfläche kann, kann der Chat auch: Notizen, Aufgaben, Ziele, Projekte, Gedächtnis, Termine (nur über Freigabe),
 * Gespräche, Personas, Ideen und Einstellungen. GRENZE: Schlüssel, Tokens, automatische Freigaben und Signierung gehören nie dazu.
 */
object ManageTools {
    private fun schema(vararg props: Pair<String, String>, required: List<String> = emptyList(), enum: Map<String, List<String>> = emptyMap()): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            props.forEach { (name, desc) ->
                putJsonObject(name) {
                    put("type", "string"); put("description", desc)
                    enum[name]?.let { e -> put("enum", buildJsonArray { e.forEach { add(JsonPrimitive(it)) } }) }
                }
            }
        }
        put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    private fun d(name: String, desc: String, vararg props: Pair<String, String>, required: List<String> = emptyList(), enum: Map<String, List<String>> = emptyMap()) = ToolDef(name, desc, schema(*props, required = required, enum = enum))

    const val CONFIRM = "true nur, wenn die Person es ausdrücklich bestätigt hat"
    private val settingKeys = listOf("agent_name", "model", "thinking", "digest", "digest_time", "sub_agents", "auto_speak", "theme", "haptics", "auto_fallback", "local_mode", "local_fallback", "local_backend", "autonomy", "wake", "wake_hours", "quiet_from", "quiet_to")

    val defs: List<ToolDef> = listOf(
        d("list_notes", "Listet Notizen mit ID auf.", "query" to "Suchbegriff, optional"),
        d("update_note", "Ändert Titel und/oder Text einer Notiz.", "note_id" to "ID oder genauer Titel", "title" to "Neuer Titel", "body" to "Neuer Text", required = listOf("note_id")),
        d("delete_note", "Löscht Notizen. Mehrere auf einmal (ids mit Komma) nur nach Bestätigung.", "note_id" to "ID oder genauer Titel; mehrere mit Komma", "confirm" to CONFIRM, required = listOf("note_id")),
        d("update_task", "Ändert eine Aufgabe (Titel, Fälligkeit, Wiederholung, Notizen).", "task_id" to "ID aus list_tasks", "title" to "Neuer Titel", "due" to "YYYY-MM-DD oder YYYY-MM-DDTHH:mm, leer lassen = unverändert, \"none\" = ohne Datum", "repeat" to "none, daily, weekdays, weekly oder monthly", "notes" to "Neue Notizen", required = listOf("task_id"), enum = mapOf("repeat" to Repeat.all)),
        d("delete_task", "Löscht Aufgaben. Mehrere auf einmal nur nach Bestätigung.", "task_id" to "ID aus list_tasks; mehrere mit Komma", "confirm" to CONFIRM, required = listOf("task_id")),
        d("update_goal", "Ändert ein Ziel (Titel, Begründung, Datum) oder hakt es ab.", "goal_id" to "ID oder Titel", "title" to "Neuer Titel", "why" to "Neue Begründung", "target_date" to "YYYY-MM-DD oder \"none\"", "done" to "true = erreicht, false = wieder offen", required = listOf("goal_id")),
        d("delete_goal", "Löscht ein Ziel samt Verlauf (die Schritte bleiben als Aufgaben).", "goal_id" to "ID oder Titel", "confirm" to CONFIRM, required = listOf("goal_id")),
        d("create_project", "Legt ein Projekt (Bereich mit eigenem Kontext) an.", "name" to "Name", "context" to "Worum es geht, gilt in allen Gesprächen des Projekts", required = listOf("name")),
        d("update_project", "Ändert Name oder Kontext eines Projekts.", "project_id" to "ID oder Name", "name" to "Neuer Name", "context" to "Neuer Kontext", required = listOf("project_id")),
        d("delete_project", "Löscht ein Projekt. Inhalte bleiben erhalten, verlieren nur die Zuordnung.", "project_id" to "ID oder Name", "confirm" to CONFIRM, required = listOf("project_id")),
        d("assign_to_project", "Ordnet eine Notiz, Aufgabe, ein Gedächtnis, Ziel oder Gespräch einem Projekt zu (project_id leer = Zuordnung entfernen).", "kind" to "note, task, memory, goal oder conversation", "item_id" to "ID des Eintrags", "project_id" to "ID oder Name des Projekts", required = listOf("kind", "item_id"), enum = mapOf("kind" to listOf("note", "task", "memory", "goal", "conversation"))),
        d("update_memory", "Korrigiert einen Gedächtnis-Eintrag.", "memory_id" to "ID", "text" to "Neuer Text", "kind" to "fact, preference oder project", required = listOf("memory_id", "text"), enum = mapOf("kind" to MemoryKind.all)),
        d("forget_all", "Löscht das GANZE Gedächtnis. Nur nach ausdrücklicher Bestätigung.", "confirm" to CONFIRM, required = listOf("confirm")),
        d("update_event", "Schlägt vor, einen Kalendertermin zu ändern. Wird erst nach Freigabe ausgeführt.", "event_id" to "ID aus calendar_events", "title" to "Neuer Titel", "start" to "Neuer Beginn YYYY-MM-DDTHH:mm", "end" to "Neues Ende YYYY-MM-DDTHH:mm", "location" to "Neuer Ort", required = listOf("event_id")),
        d("delete_event", "Schlägt vor, einen Kalendertermin zu löschen. Wird erst nach Freigabe ausgeführt.", "event_id" to "ID aus calendar_events", required = listOf("event_id")),
        d("list_conversations", "Listet die Nebenchats mit ID auf.", "query" to "Suchbegriff, optional"),
        d("create_conversation", "Legt einen neuen Nebenchat zu einem Thema an.", "title" to "Titel", "first_message" to "Erste Nachricht, optional"),
        d("rename_conversation", "Benennt einen Nebenchat um.", "conversation_id" to "ID oder Titel", "title" to "Neuer Titel", required = listOf("conversation_id", "title")),
        d("delete_conversation", "Löscht einen Nebenchat samt Verlauf.", "conversation_id" to "ID oder Titel", "confirm" to CONFIRM, required = listOf("conversation_id")),
        d("clear_conversation", "Leert den Verlauf eines Gesprächs (leer = dieses Gespräch). Nach Bestätigung.", "conversation_id" to "ID oder Titel, optional", "confirm" to CONFIRM),
        d("suggest_ideas", "Erzeugt neue persönliche Vorschläge, wobei du der Person helfen kannst, und gibt sie zurück.", "force" to "true = neu mischen"),
        d("list_personas", "Listet die Personas (Stimmen) mit ID auf."),
        d("save_persona", "Legt eine eigene Persona an oder ändert eine (eingebaute lassen sich nicht ändern).", "persona_id" to "ID, leer = neue Persona", "name" to "Name", "tagline" to "Kurzbeschreibung", "prompt" to "Charakter und Ton der Persona", "accent" to "Farbe 0 bis 5", required = listOf("name", "prompt")),
        d("delete_persona", "Löscht eine eigene Persona.", "persona_id" to "ID oder Name", "confirm" to CONFIRM, required = listOf("persona_id")),
        d("set_persona", "Wechselt die Persona dieses Gesprächs, optional auch die Standard-Persona.", "persona" to "ID oder Name", "make_default" to "true = auch für neue Gespräche", required = listOf("persona")),
        d("set_setting", "Ändert eine Einstellung. Schlüssel: ${"agent_name, model (Gemini-Modell oder anbieter=modell), thinking (Denkmodus Standard), digest (Tagesübersicht), digest_time (HH:mm), sub_agents, auto_speak (Vorlesen), theme (hell, dunkel, system), haptics, auto_fallback, local_mode (an/aus), local_fallback, local_backend (auto, cpu, gpu)"}. Nie Schlüssel, Tokens, automatische Freigaben oder Signierung.", "key" to "Name der Einstellung", "value" to "Neuer Wert", required = listOf("key", "value"), enum = mapOf("key" to settingKeys)),
    )

    val names = defs.map { it.name }.toSet()

    private fun arg(c: ToolCall, k: String) = (c.args[k] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    private fun yes(c: ToolCall, k: String) = arg(c, k).equals("true", true)
    private fun short(id: String) = id.take(8)
    private fun ids(raw: String) = raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    private fun <T> find(items: List<T>, idOf: (T) -> String, nameOf: (T) -> String, q: String): T? {
        val k = q.trim()
        return items.firstOrNull { idOf(it) == k }
            ?: items.firstOrNull { k.length >= 4 && idOf(it).startsWith(k) }
            ?: items.firstOrNull { nameOf(it).trim().equals(k, true) }
    }

    private val fmt = DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMAN)
    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
    private const val NEED_CONFIRM = "Das betrifft mehrere Einträge oder das ganze Gedächtnis. Frag die Person kurz, ob du das wirklich tun sollst, und rufe das Werkzeug danach mit confirm=true erneut auf."

    suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome? {
        if (call.name !in names) return null
        val repo = ctx.repo
        val app = ctx.appContext as? PixieApp
        val prefs = app?.prefs
        return when (call.name) {
            "list_notes" -> {
                val q = arg(call, "query")?.lowercase()
                val l = repo.notes.getAll().filter { q == null || it.title.lowercase().contains(q) || it.body.lowercase().contains(q) }.take(40)
                ToolOutcome(if (l.isEmpty()) "Keine Notizen." else l.joinToString("\n") { "- [${short(it.id)}] ${it.title}: ${it.body.replace('\n', ' ').take(80)}" }, "Notizen aufgelistet")
            }
            "update_note" -> {
                val n = find(repo.notes.getAll(), { it.id }, { it.title }, arg(call, "note_id").orEmpty()) ?: return ToolOutcome("Keine passende Notiz.", null)
                repo.notes.upsert(n.copy(title = arg(call, "title") ?: n.title, body = arg(call, "body") ?: n.body, updatedAt = System.currentTimeMillis()))
                ToolOutcome("Notiz geändert.", "Notiz geändert: ${n.title}")
            }
            "delete_note" -> {
                val want = ids(arg(call, "note_id").orEmpty())
                if (want.size > 1 && !yes(call, "confirm")) return ToolOutcome(NEED_CONFIRM, null)
                val all = repo.notes.getAll()
                val hit = want.mapNotNull { find(all, { n -> n.id }, { n -> n.title }, it) }.distinctBy { it.id }
                hit.forEach { repo.notes.delete(it.id) }
                ToolOutcome(if (hit.isEmpty()) "Keine passende Notiz." else "${hit.size} Notiz(en) gelöscht.", "Notizen gelöscht: ${hit.size}")
            }
            "update_task" -> {
                val t = find(repo.tasks.getAll(), { it.id }, { it.title }, arg(call, "task_id").orEmpty()) ?: return ToolOutcome("Keine passende Aufgabe.", null)
                val dueArg = arg(call, "due")
                val (due, hasTime) = if (dueArg == null) t.dueAt to t.hasTime else if (dueArg.equals("none", true)) null to false else Tools.parseDue(dueArg)
                val rep = arg(call, "repeat")?.takeIf { it in Repeat.all } ?: t.repeat
                repo.saveTask(t.copy(title = arg(call, "title")?.take(160) ?: t.title, notes = arg(call, "notes") ?: t.notes, dueAt = due, hasTime = hasTime, repeat = if (due == null) Repeat.NONE else rep))
                ToolOutcome("Aufgabe geändert.", "Aufgabe geändert: ${t.title}")
            }
            "delete_task" -> {
                val want = ids(arg(call, "task_id").orEmpty())
                if (want.size > 1 && !yes(call, "confirm")) return ToolOutcome(NEED_CONFIRM, null)
                val all = repo.tasks.getAll()
                val hit = want.mapNotNull { find(all, { t -> t.id }, { t -> t.title }, it) }.distinctBy { it.id }
                hit.forEach { repo.removeTask(it.id) }
                ToolOutcome(if (hit.isEmpty()) "Keine passende Aufgabe." else "${hit.size} Aufgabe(n) gelöscht.", "Aufgaben gelöscht: ${hit.size}")
            }
            "update_goal" -> {
                val g = find(repo.goals.getAll(), { it.id }, { it.title }, arg(call, "goal_id").orEmpty()) ?: return ToolOutcome("Kein passendes Ziel.", null)
                val td = arg(call, "target_date")
                val target = if (td == null) g.targetDate else if (td.equals("none", true)) null else Tools.parseDue(td).first
                val done = arg(call, "done")?.let { it.equals("true", true) } ?: g.done
                repo.goals.upsert(g.copy(title = arg(call, "title")?.take(120) ?: g.title, why = arg(call, "why") ?: g.why, targetDate = target, done = done, doneAt = if (done && !g.done) System.currentTimeMillis() else if (!done) null else g.doneAt))
                ToolOutcome("Ziel geändert.", "Ziel geändert: ${g.title}")
            }
            "delete_goal" -> {
                val g = find(repo.goals.getAll(), { it.id }, { it.title }, arg(call, "goal_id").orEmpty()) ?: return ToolOutcome("Kein passendes Ziel.", null)
                repo.deleteGoal(g.id)
                ToolOutcome("Ziel gelöscht.", "Ziel gelöscht: ${g.title}")
            }
            "create_project" -> {
                val name = arg(call, "name") ?: return ToolOutcome("Kein Name.", null)
                val p = ProjectEntity(repo.newId(), name.take(60), arg(call, "context").orEmpty().take(2000), (0..5).random(), System.currentTimeMillis())
                repo.projects.upsert(p)
                ToolOutcome("Projekt angelegt (ID ${short(p.id)}). Mit assign_to_project kannst du Einträge zuordnen.", "Projekt angelegt: ${p.name}")
            }
            "update_project" -> {
                val p = find(repo.projects.getAll(), { it.id }, { it.name }, arg(call, "project_id").orEmpty()) ?: return ToolOutcome("Kein passendes Projekt.", null)
                repo.projects.upsert(p.copy(name = arg(call, "name")?.take(60) ?: p.name, context = arg(call, "context")?.take(2000) ?: p.context))
                ToolOutcome("Projekt geändert.", "Projekt geändert: ${p.name}")
            }
            "delete_project" -> {
                val p = find(repo.projects.getAll(), { it.id }, { it.name }, arg(call, "project_id").orEmpty()) ?: return ToolOutcome("Kein passendes Projekt.", null)
                repo.deleteProject(p.id)
                ToolOutcome("Projekt gelöscht, die Inhalte bleiben erhalten.", "Projekt gelöscht: ${p.name}")
            }
            "assign_to_project" -> {
                val pidRaw = arg(call, "project_id")
                val proj = pidRaw?.let { q -> find(repo.projects.getAll(), { it.id }, { it.name }, q) ?: return ToolOutcome("Kein passendes Projekt.", null) }
                val pid = proj?.id
                val id = arg(call, "item_id") ?: return ToolOutcome("Keine ID.", null)
                val ok = when (arg(call, "kind")) {
                    "note" -> find(repo.notes.getAll(), { it.id }, { it.title }, id)?.let { repo.notes.upsert(it.copy(projectId = pid)); true }
                    "task" -> find(repo.tasks.getAll(), { it.id }, { it.title }, id)?.let { repo.saveTask(it.copy(projectId = pid)); true }
                    "memory" -> find(repo.memories.getAll(), { it.id }, { it.text }, id)?.let { repo.memories.upsert(it.copy(projectId = pid)); true }
                    "goal" -> find(repo.goals.getAll(), { it.id }, { it.title }, id)?.let { repo.goals.upsert(it.copy(projectId = pid)); true }
                    "conversation" -> find(repo.conversations.getAll(), { it.id }, { it.title }, id)?.let { repo.conversations.upsert(it.copy(projectId = pid)); true }
                    else -> return ToolOutcome("Unbekannte Art.", null)
                } ?: false
                ToolOutcome(if (ok) "Zugeordnet${proj?.let { " zu ${it.name}" } ?: " (Zuordnung entfernt)"}." else "Eintrag nicht gefunden.", if (ok) "Projekt zugeordnet" else null)
            }
            "update_memory" -> {
                if (ctx.isPrivate) return ToolOutcome("Privatmodus ist an.", null)
                val m = find(repo.memories.getAll(), { it.id }, { it.text }, arg(call, "memory_id").orEmpty()) ?: return ToolOutcome("Kein passender Eintrag.", null)
                val kind = arg(call, "kind")?.takeIf { it in MemoryKind.all } ?: m.kind
                repo.memories.upsert(m.copy(text = (arg(call, "text") ?: m.text).take(400), kind = kind, updatedAt = System.currentTimeMillis()))
                ToolOutcome("Gedächtnis aktualisiert.", "Gedächtnis geändert")
            }
            "forget_all" -> {
                if (!yes(call, "confirm")) return ToolOutcome(NEED_CONFIRM, null)
                val n = repo.memories.getAll().size
                repo.memories.deleteAll()
                ToolOutcome("$n Einträge vergessen.", "Gedächtnis geleert: $n")
            }
            "update_event" -> {
                val actions = ctx.actions ?: return ToolOutcome("Nicht verfügbar.", null)
                val id = arg(call, "event_id")?.toLongOrNull() ?: return ToolOutcome("Keine Termin-ID (aus calendar_events).", null)
                val r = actions.proposeEventUpdate(id, arg(call, "title"), arg(call, "start")?.let { Tools.parseDue(it).first }, arg(call, "end")?.let { Tools.parseDue(it).first }, arg(call, "location"), ctx.conversationId)
                ToolOutcome(r.message, "Terminänderung vorgeschlagen")
            }
            "delete_event" -> {
                val actions = ctx.actions ?: return ToolOutcome("Nicht verfügbar.", null)
                val id = arg(call, "event_id")?.toLongOrNull() ?: return ToolOutcome("Keine Termin-ID (aus calendar_events).", null)
                ToolOutcome(actions.proposeEventDelete(id, ctx.conversationId).message, "Termin-Löschung vorgeschlagen")
            }
            "list_conversations" -> {
                val q = arg(call, "query")?.lowercase()
                val l = repo.conversations.getAll().filter { !it.isMain && !it.isPrivate && (q == null || it.title.lowercase().contains(q)) }.take(40)
                ToolOutcome(if (l.isEmpty()) "Keine Nebenchats." else l.joinToString("\n") { "- [${short(it.id)}] ${it.title}" }, "Gespräche aufgelistet")
            }
            "create_conversation" -> {
                val p = prefs ?: return ToolOutcome("Nicht verfügbar.", null)
                val c = repo.createConversation(p.defaultPersona.value, p.defaultThinking.value, ctx.projectId)
                val title = arg(call, "title")?.take(48)
                if (title != null) repo.conversations.upsert(c.copy(title = title))
                ToolOutcome("Nebenchat „${title ?: c.title}“ angelegt (ID ${short(c.id)}). Er liegt unter Menü → Gespräche.", "Nebenchat angelegt")
            }
            "rename_conversation" -> {
                val c = find(repo.conversations.getAll(), { it.id }, { it.title }, arg(call, "conversation_id").orEmpty()) ?: return ToolOutcome("Kein passendes Gespräch.", null)
                repo.conversations.upsert(c.copy(title = (arg(call, "title") ?: c.title).take(48)))
                ToolOutcome("Umbenannt.", "Gespräch umbenannt")
            }
            "delete_conversation" -> {
                val c = find(repo.conversations.getAll().filter { !it.isMain }, { it.id }, { it.title }, arg(call, "conversation_id").orEmpty()) ?: return ToolOutcome("Kein passender Nebenchat (der Hauptchat lässt sich nicht löschen).", null)
                if (c.id == ctx.conversationId) return ToolOutcome("Das aktuelle Gespräch kann ich nicht mitten im Gespräch löschen.", null)
                repo.deleteConversation(c.id)
                ToolOutcome("Gelöscht.", "Gespräch gelöscht: ${c.title}")
            }
            "clear_conversation" -> {
                if (!yes(call, "confirm")) return ToolOutcome("Frag die Person kurz, ob der Verlauf wirklich geleert werden soll, und rufe das Werkzeug danach mit confirm=true erneut auf.", null)
                val q = arg(call, "conversation_id")
                val id = if (q == null) ctx.conversationId else find(repo.conversations.getAll(), { it.id }, { it.title }, q)?.id
                if (id == null) return ToolOutcome("Kein passendes Gespräch.", null)
                repo.clearConversation(id)
                ToolOutcome("Verlauf geleert.", "Verlauf geleert")
            }
            "suggest_ideas" -> {
                val a = app ?: return ToolOutcome("Nicht verfügbar.", null)
                val list = IdeasEngine.suggest(a, force = yes(call, "force"))
                ToolOutcome(if (list.isEmpty()) "Mir fällt gerade nichts ein." else list.joinToString("\n") { "- ${it.title}: ${it.prompt}" }, "Ideen vorgeschlagen")
            }
            "list_personas" -> ToolOutcome(repo.personas.getAll().joinToString("\n") { "- [${short(it.id)}] ${it.name}: ${it.tagline}" + if (it.builtIn) " (eingebaut)" else "" }, null)
            "save_persona" -> {
                val name = arg(call, "name") ?: return ToolOutcome("Kein Name.", null)
                val all = repo.personas.getAll()
                val ex = arg(call, "persona_id")?.let { q -> find(all, { it.id }, { it.name }, q) }
                if (ex?.builtIn == true) return ToolOutcome("Eingebaute Personas lassen sich nicht ändern. Leg eine eigene an.", null)
                val p = PersonaEntity(ex?.id ?: repo.newId(), name.take(24), (arg(call, "tagline") ?: ex?.tagline.orEmpty()).take(60), (arg(call, "prompt") ?: ex?.prompt.orEmpty()).take(1500), arg(call, "accent")?.toIntOrNull()?.coerceIn(0, 5) ?: ex?.accent ?: (0..5).random(), false, ex?.sortOrder ?: ((all.maxOfOrNull { it.sortOrder } ?: 0) + 1))
                repo.savePersona(p)
                ToolOutcome("Persona „${p.name}“ gespeichert (ID ${short(p.id)}).", "Persona gespeichert: ${p.name}")
            }
            "delete_persona" -> {
                val p = find(repo.personas.getAll(), { it.id }, { it.name }, arg(call, "persona_id").orEmpty()) ?: return ToolOutcome("Keine passende Persona.", null)
                if (p.builtIn) return ToolOutcome("Eingebaute Personas lassen sich nicht löschen.", null)
                repo.deletePersona(p.id)
                ToolOutcome("Persona gelöscht.", "Persona gelöscht: ${p.name}")
            }
            "set_persona" -> {
                val p = find(repo.personas.getAll(), { it.id }, { it.name }, arg(call, "persona").orEmpty()) ?: return ToolOutcome("Keine passende Persona (list_personas zeigt sie).", null)
                ctx.conversationId?.let { id -> repo.conversations.get(id)?.let { repo.conversations.upsert(it.copy(personaId = p.id)) } }
                if (yes(call, "make_default")) prefs?.setDefaultPersona(p.id)
                ToolOutcome("Ab jetzt spricht ${p.name}${if (yes(call, "make_default")) " (auch in neuen Gesprächen)" else ""}.", "Persona gewechselt: ${p.name}")
            }
            "set_setting" -> setting(call, app)
            else -> null
        }
    }

    private fun setting(call: ToolCall, pa: PixieApp?): ToolOutcome {
        val p = pa?.prefs ?: return ToolOutcome("Nicht verfügbar.", null)
        val key = arg(call, "key")?.lowercase() ?: return ToolOutcome("Kein Schlüsselwort.", null)
        val v = arg(call, "value").orEmpty()
        val on = v.lowercase() in setOf("true", "an", "ein", "ja", "on", "1")
        val off = v.lowercase() in setOf("false", "aus", "nein", "off", "0")
        if (key !in settingKeys) return ToolOutcome("Diese Einstellung ändere ich nie über den Chat (Schlüssel, Tokens, automatische Freigaben und Signierung gehören dazu). Möglich: ${settingKeys.joinToString()}.", null)
        fun flag(): Boolean? = if (on) true else if (off) false else null
        val msg: String = when (key) {
            "agent_name" -> { p.setAgentName(v); "Ich heiße jetzt ${p.agentName.value}." }
            "model" -> {
                val provider = if (v.contains('=')) v.substringBefore('=').trim().lowercase() else ProviderIds.GEMINI
                if (provider !in ProviderIds.order) return ToolOutcome("Unbekannter Anbieter. Möglich: ${ProviderIds.order.joinToString()}.", null)
                p.setModel(provider, v.substringAfter('=').trim()); "Modell für ${ProviderIds.label(provider)}: ${p.model(provider)}."
            }
            "thinking" -> { p.setDefaultThinking(flag() ?: return bad()); "Denkmodus als Standard: ${if (on) "an" else "aus"}." }
            "digest" -> { val f = flag() ?: return bad(); p.setDigest(f); pa.scheduler.scheduleDigest(f, p.digestTime.value); "Tagesübersicht: ${if (f) "an" else "aus"}." }
            "digest_time" -> {
                val t = app.pixie.timesheet.Timesheet.parseTime(v) ?: return ToolOutcome("Uhrzeit nicht lesbar (HH:mm).", null)
                p.setDigestTime(t.hour * 60 + t.minute); pa.scheduler.scheduleDigest(p.digestEnabled.value, p.digestTime.value); "Tagesübersicht um ${app.pixie.timesheet.Timesheet.time(t)} Uhr."
            }
            "sub_agents" -> { p.setSubAgents(flag() ?: return bad()); "Unter-Agenten: ${if (on) "an" else "aus"}." }
            "auto_speak" -> { p.setAutoSpeak(flag() ?: return bad()); "Vorlesen: ${if (on) "an" else "aus"}." }
            "haptics" -> { p.setHaptics(flag() ?: return bad()); "Haptik: ${if (on) "an" else "aus"}." }
            "auto_fallback" -> { p.setAutoFallback(flag() ?: return bad()); "Automatisch wechseln: ${if (on) "an" else "aus"}." }
            "theme" -> { val m = when (v.lowercase()) { "hell", "light" -> ThemeMode.Light; "dunkel", "dark" -> ThemeMode.Dark; "system", "automatisch" -> ThemeMode.System; else -> return ToolOutcome("Möglich: hell, dunkel, system.", null) }; p.setThemeMode(m); "Design: ${v.lowercase()}." }
            "autonomy" -> {
                val k = when (v.lowercase()) { "nachfragen", "ask", "fragen" -> "ask"; "ausgewogen", "balanced", "normal" -> "balanced"; "selbstständig", "selbststaendig", "auto", "selbständig" -> "auto"; else -> return ToolOutcome("Möglich: nachfragen, ausgewogen, selbstständig.", null) }
                p.setAutonomy(k); "Selbstständigkeit: ${when (k) { "ask" -> "Nachfragen"; "auto" -> "Selbstständig"; else -> "Ausgewogen" }}."
            }
            "wake" -> { val f = flag() ?: return bad(); p.setWake(f); app.pixie.autopilot.Autopilot.schedule(pa); "Wach-Runde: ${if (f) "an" else "aus"}." }
            "wake_hours" -> { val h = v.filter { it.isDigit() }.toIntOrNull() ?: return ToolOutcome("Zahl der Stunden fehlt.", null); p.setWakeHours(h); app.pixie.autopilot.Autopilot.schedule(pa); "Wach-Runde alle ${p.wakeHours.value} Stunden." }
            "quiet_from", "quiet_to" -> {
                val t = app.pixie.timesheet.Timesheet.parseTime(v) ?: return ToolOutcome("Uhrzeit nicht lesbar (HH:mm).", null)
                val min = t.hour * 60 + t.minute
                if (key == "quiet_from") p.setQuiet(min, p.quietTo.value) else p.setQuiet(p.quietFrom.value, min)
                "Ruhezeit von ${"%02d:%02d".format(p.quietFrom.value / 60, p.quietFrom.value % 60)} bis ${"%02d:%02d".format(p.quietTo.value / 60, p.quietTo.value % 60)} Uhr."
            }
            "local_mode" -> { val f = flag() ?: return bad(); p.setMode(if (f) "local" else "cloud"); if (f) "Lokal-Modus an (nur mit geladenem Modell)." else "Lokal-Modus aus." }
            "local_fallback" -> { p.setLocalFallback(flag() ?: return bad()); "Lokal als Reserve: ${if (on) "an" else "aus"}." }
            "local_backend" -> { val b = v.lowercase(); if (b !in listOf("auto", "cpu", "gpu")) return ToolOutcome("Möglich: auto, cpu, gpu.", null); p.setLocalBackend(b); "Rechenweg: $b." }
            else -> return ToolOutcome("Unbekannt.", null)
        }
        return ToolOutcome(msg, "Einstellung geändert: $key")
    }

    private fun bad() = ToolOutcome("Wert nicht verständlich (an oder aus).", null)
}
