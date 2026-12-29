package app.pixie.agent

import app.pixie.ai.ToolCall
import app.pixie.ai.ToolContext
import app.pixie.ai.ToolDef
import app.pixie.ai.ToolOutcome
import app.pixie.ai.Tools

/** Wie riskant ein Werkzeug ist. Daran hängen Zeitlimit, Protokoll und die Regeln der Selbstständigkeits-Stufen. */
enum class Risk { READ, WRITE, EXTERNAL, DESTRUCTIVE }

/**
 * Ein einzelnes Werkzeug zum Einstecken: Definition und Ausführung zusammen. Neue Werkzeuge werden mit [ToolRegistry.register] angemeldet,
 * ohne dass an der großen Werkzeugliste etwas geändert werden muss.
 */
interface AgentTool {
    val def: ToolDef
    val risk: Risk get() = Risk.READ
    val timeoutMs: Long get() = ToolRegistry.DEFAULT_TIMEOUT_MS
    suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome
}

/** Zentrale Anmeldestelle aller Werkzeuge: die eingebauten aus [Tools] und per [register] angemeldete. */
object ToolRegistry {
    const val DEFAULT_TIMEOUT_MS = 120_000L

    private val extra = LinkedHashMap<String, AgentTool>().apply { (listOf(MakePlan, PlanStep, app.pixie.files.PdfTables, app.pixie.files.ManageFile) + app.pixie.files.Folders.tools).forEach { put(it.def.name, it) } }

    @Synchronized fun register(t: AgentTool) { extra[t.def.name] = t }
    @Synchronized fun unregister(name: String) { extra.remove(name) }
    @Synchronized fun extras(): List<AgentTool> = extra.values.toList()
    @Synchronized fun custom(name: String): AgentTool? = extra[name]

    /** Alle Werkzeuge für diese Unterhaltung (abhängig von verbundenen Modulen und Einstellungen). */
    fun all(ctx: ToolContext): List<ToolDef> = Tools.forContext(ctx)

    fun find(name: String, ctx: ToolContext): ToolDef? = all(ctx).firstOrNull { it.name == name } ?: Tools.chat.firstOrNull { it.name == name }

    private val destructive = Regex("^(delete_.*|forget|forget_all|clear_conversation|stop_watch)$")
    private val external = setOf("draft_email", "create_event", "update_event", "slack_post", "notion_create_page", "browser_submit", "open_link", "open_app", "play_music")
    private val write = Regex("^(create_.*|update_.*|remember|complete_task|assign_to_project|save_persona|set_persona|set_setting|schedule_job|track_goal|goal_log|watch_page|rename_conversation|timesheet_(exception|settings|save_template|pdf)|pdf_(fill_form|add_text|pages|merge)|edit_document|convert_document|download_file|browser_(click|type))$")

    fun riskOf(name: String): Risk = custom(name)?.risk ?: when {
        destructive.matches(name) -> Risk.DESTRUCTIVE
        name in external -> Risk.EXTERNAL
        write.matches(name) -> Risk.WRITE
        else -> Risk.READ
    }

    fun timeoutOf(name: String): Long = custom(name)?.timeoutMs ?: when (name) {
        "browser_show" -> 45 * 60_000L
        "run_subagents" -> 14 * 60_000L
        "deep_research", "fact_check" -> 6 * 60_000L
        "browser_open", "browser_click", "browser_read", "browser_back", "download_file" -> 90_000L
        "get_datetime", "calculate", "remember", "forget", "create_note", "create_task" -> 30_000L
        else -> DEFAULT_TIMEOUT_MS
    }
}
