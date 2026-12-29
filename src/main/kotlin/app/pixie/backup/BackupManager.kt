package app.pixie.backup

import android.content.Context
import android.net.Uri
import app.pixie.ai.AppJson
import app.pixie.data.ConversationEntity
import app.pixie.data.Defaults
import app.pixie.data.MemoryEntity
import app.pixie.data.MessageEntity
import app.pixie.data.NoteEntity
import app.pixie.data.ProjectEntity
import app.pixie.data.TaskEntity
import app.pixie.data.PersonaEntity
import app.pixie.data.PixieRepository
import app.pixie.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class BackupFile(
    val app: String = "Pixie",
    val version: Int = 7,
    val exportedAt: Long,
    val agentName: String,
    val personas: List<PersonaEntity>,
    val conversations: List<ConversationEntity>,
    val messages: List<MessageEntity>,
    val projects: List<ProjectEntity> = emptyList(),
    val memories: List<MemoryEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val actions: List<app.pixie.data.ActionEntity> = emptyList(),
    val log: List<app.pixie.data.LogEntity> = emptyList(),
    val watches: List<app.pixie.data.WatchEntity> = emptyList(),
    val goals: List<app.pixie.data.GoalEntity> = emptyList(),
    val timesheet: List<app.pixie.data.TsOverrideEntity> = emptyList(),
    val goalEvents: List<app.pixie.data.GoalEventEntity> = emptyList(),
)

class BackupSummary(val personas: Int, val conversations: Int, val messages: Int, val extras: Int = 0)

/**
 * Sicherung aller Daten als eine JSON-Datei. API-Schlüssel sind absichtlich NICHT enthalten,
 * damit die Datei gefahrlos aufbewahrt werden kann.
 */
class BackupManager(
    private val context: Context,
    private val repo: PixieRepository,
    private val prefs: Prefs,
    private val scheduler: app.pixie.notify.AlarmScheduler? = null,
) {
    suspend fun export(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val file = BackupFile(
            exportedAt = System.currentTimeMillis(),
            agentName = prefs.agentName.value,
            personas = repo.personas.getAll(),
            conversations = repo.conversations.getAll(),
            messages = repo.messages.getAll(),
            projects = repo.projects.getAll(),
            memories = repo.memories.getAll(),
            notes = repo.notes.getAll(),
            tasks = repo.tasks.getAll(),
            actions = repo.actions.getAll(),
            log = repo.log.getAll(),
            watches = repo.watches.getAll(),
            goals = repo.goals.getAll(),
            timesheet = repo.timesheet.getAll(),
            goalEvents = repo.goalEvents.getAll(),
        )
        val text = AppJson.encodeToString(BackupFile.serializer(), file)
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Datei kann nicht geschrieben werden")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        BackupSummary(file.personas.size, file.conversations.size, file.messages.size, file.memories.size + file.notes.size + file.tasks.size + file.projects.size)
    }

    suspend fun import(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Datei kann nicht gelesen werden")
        val file = AppJson.decodeFromString(BackupFile.serializer(), text)
        require(file.app == "Pixie") { "Das ist keine Pixie-Sicherung" }
        require(file.version <= 7) { "Diese Sicherung ist neuer als die App" }
        val personas = file.personas.ifEmpty { Defaults.personas }
        val convIds = file.conversations.map { it.id }.toSet()
        val messages = file.messages.filter { it.conversationId in convIds }
        repo.db.replaceAll(personas, file.conversations, messages, file.projects, file.memories, file.notes, file.tasks, file.actions, file.log, file.watches, file.goals, file.timesheet, file.goalEvents)
        prefs.setAgentName(file.agentName)
        repo.ensureSeed(prefs.defaultPersona.value)
        scheduler?.rescheduleAll(repo)
        BackupSummary(personas.size, file.conversations.size, messages.size, file.memories.size + file.notes.size + file.tasks.size + file.projects.size)
    }
}
