package app.pixie.ai

import app.pixie.util.logged
import app.pixie.util.runCatchingC

import android.content.Context
import app.pixie.data.MessageEntity
import app.pixie.data.Source
import app.pixie.data.PixieRepository
import app.pixie.data.Prefs
import java.io.File

class Prepared(val system: String, val msgs: List<Msg>, val ctx: ToolContext, val thinking: Boolean, val isPrivate: Boolean)

object ChatPipeline {
    fun attachmentDir(context: Context) = File(context.filesDir, "attachments").also { it.mkdirs() }

    fun attachmentsOf(m: MessageEntity): List<String> =
        m.attachmentsJson?.let { runCatchingC { AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), it) }.getOrNull() }.orEmpty()

    /** Baut Systemtext, Verlauf und Werkzeug-Umgebung für ein Gespräch. */
    suspend fun prepare(context: Context, repo: PixieRepository, prefs: Prefs, engine: ChatEngine, convId: String, actions: app.pixie.actions.ActionCenter?, calendar: app.pixie.calendar.CalendarRepo?, spoken: Boolean = false): Prepared {
        val conv = repo.conversations.get(convId)
        val persona = conv?.personaId?.let { repo.personas.get(it) }
        val project = conv?.projectId?.let { repo.projects.get(it) }
        val memories = repo.memories.getAll()
        val dir = attachmentDir(context)
        // Reine Datei-Antworten (ohne Text) bleiben im Verlauf, mit Platzhalter, damit das Modell seine eigenen Dateien kennt.
        fun textOf(m: MessageEntity): String = m.text.ifBlank {
            "[Datei: " + attachmentsOf(m).filter { !Attachments.isImage(it) }.joinToString(", ") { "${Attachments.label(it)}, Datei-ID ${it.substringBefore('|')}" }.ifBlank { "Bild" } + "]"
        }
        val all = repo.messages.getForConversation(convId).filter { !it.isError && (it.text.isNotBlank() || attachmentsOf(it).isNotEmpty()) }
        val turns = Prompt.trim(all.map { Turn(it.role, textOf(it)) })
        // Höchstens zwölf Bilder mitschicken (zum Beispiel die Seiten einer PDF), damit Anfragen klein bleiben.
        var imageBudget = 12
        val withImages = all.takeLast(turns.size).reversed().map { m ->
            val files = if (m.role == "user" && imageBudget > 0) attachmentsOf(m).filter { Attachments.isImage(it) }.map { File(dir, it) }.filter { it.exists() }.take(imageBudget).also { imageBudget -= it.size } else emptyList()
            m to files
        }.reversed()
        val msgs = withImages.map { (m, files) ->
            if (m.role == "user") Msg.User(textOf(m) + Attachments.docBlock(context, attachmentsOf(m)), files.map { it.absolutePath })
            else Msg.Assistant((if (m.text.isBlank()) "" else m.text) + attachmentsOf(m).filter { Attachments.isOut(it) }.joinToString("") { "\n[Erzeugte Datei „${Attachments.label(it)}“, Datei-ID: ${it.substringBefore('|')}]" })
        }.dropWhile { it !is Msg.User }
        val thinking = conv?.thinking ?: false
        val isPrivate = conv?.isPrivate ?: false
        val system = Prompt.system(prefs.agentName.value, persona, thinking, isPrivate, memories, project, query = all.lastOrNull { it.role == "user" }?.text.orEmpty(), autonomy = prefs.autonomy.value, acceptedSuggestion = app.pixie.autopilot.Patterns.acceptedInstruction(context.applicationContext as app.pixie.PixieApp)) +
            if (spoken) "\n\nDas Gespräch läuft gerade per Sprache oder in einem kleinen Fenster: Antworte in höchstens drei kurzen Sätzen, ohne Markdown, Listen oder Links." else ""
        val ctx = ToolContext(repo, conv?.projectId, isPrivate, { engine.geminiKey() }, { engine.geminiModel() }, actions = actions, calendar = calendar, conversationId = convId, canNotify = { app.pixie.notify.Notifier.canNotify(context) }, watcher = (context.applicationContext as? app.pixie.PixieApp)?.watcher, appContext = context.applicationContext, timesheet = (context.applicationContext as? app.pixie.PixieApp)?.timesheet, autonomy = prefs.autonomy.value,
            research = { topic, progress -> runResearch(engine, topic, progress) },
            factCheck = { claim, progress -> runFactCheck(engine, repo, claim, progress) }, planner = { g -> GoalPlanner.plan(engine, g, emptyList()) },
            modules = (context.applicationContext as? app.pixie.PixieApp)?.modules,
            subAgents = if (prefs.subAgents.value) { tasks, own -> app.pixie.agent.SubAgents.run(engine, own, tasks, if (prefs.mode.value == "local") 1 else 3) } else null)
        return Prepared(system, msgs, ctx, thinking, isPrivate)
    }

    /** Tiefenrecherche aus dem Chat heraus. Gibt Bericht und Quellen zurück, meldet Schritte als Fortschritt. */
    suspend fun runResearch(engine: ChatEngine, topic: String, progress: (String) -> Unit): Pair<String, List<Source>> {
        var report = ""; var sources: List<Source> = emptyList(); var last = ""
        ResearchEngine(engine).run(topic, { engine.geminiKey() }, { engine.geminiModel() }).collect { ev ->
            when (ev) {
                is ResearchEvent.Progress -> ev.steps.firstOrNull { it.state == StepState.Running }?.label?.let { if (it != last) { last = it; progress("Recherche: $it") } }
                is ResearchEvent.Done -> { report = ev.report; sources = ev.sources }
                is ResearchEvent.Failed -> report = "Die Recherche hat nicht geklappt: ${ev.message}"
                is ResearchEvent.Delta -> {}
            }
        }
        return report to sources
    }

    suspend fun runFactCheck(engine: ChatEngine, repo: PixieRepository, claim: String, progress: (String) -> Unit): String {
        val base = ToolContext(repo, null, true, { engine.geminiKey() }, { engine.geminiModel() })
        return AgentRunner(engine).run(FactCheck.SYSTEM, listOf(Msg.User(claim)), true, Tools.research, base, maxSteps = 6, onActivity = progress).text
    }
}
