package app.pixie.data

import app.pixie.memory.MemoryLogic
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/** Ergebnis des Merkens: [replaced] ist der alte Wortlaut bei einem Widerspruch, [known] heißt, es stand schon da. */
class Remembered(val memory: MemoryEntity, val replaced: String?, val known: Boolean)

class PixieRepository(val db: PixieDb) {
    val personas get() = db.personas()
    val conversations get() = db.conversations()
    val messages get() = db.messages()
    val projects get() = db.projects()
    val memories get() = db.memories()
    val notes get() = db.notes()
    val tasks get() = db.tasks()
    val actions get() = db.actions()
    val log get() = db.log()
    val watches get() = db.watches()
    val goals get() = db.goals()
    val timesheet get() = db.timesheet()
    val goalEvents get() = db.goalEvents()
    val runs get() = db.runs()

    /** Wird von der App gesetzt: plant oder streicht Alarme, wenn sich Aufgaben ändern. */
    var onTaskChanged: (TaskEntity) -> Unit = {}
    var onTaskRemoved: (String) -> Unit = {}

    suspend fun saveTask(t: TaskEntity) { tasks.upsert(t); onTaskChanged(t) }
    suspend fun removeTask(id: String) { tasks.delete(id); onTaskRemoved(id) }

    suspend fun addLog(kind: String, text: String, status: String = "ok") {
        log.insert(LogEntity(newId(), System.currentTimeMillis(), kind, text.take(300), status))
    }

    fun newId(): String = UUID.randomUUID().toString()

    /** Legt beim ersten Start die Standard-Personas und den Hauptchat an. */
    suspend fun ensureSeed(defaultPersona: String) {
        db.withTransaction {
            if (personas.count() == 0) personas.upsertAll(Defaults.personas)
            if (conversations.getMain() == null) {
                val now = System.currentTimeMillis()
                conversations.upsert(
                    ConversationEntity(
                        id = Defaults.MAIN_ID,
                        title = "Hauptchat",
                        personaId = defaultPersona,
                        isMain = true,
                        isPrivate = false,
                        thinking = false,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    suspend fun createConversation(personaId: String, thinking: Boolean, projectId: String? = null): ConversationEntity {
        val now = System.currentTimeMillis()
        val c = ConversationEntity(
            id = newId(), title = "Neues Gespräch", personaId = personaId, isMain = false,
            isPrivate = false, thinking = thinking, createdAt = now, updatedAt = now, projectId = projectId,
        )
        conversations.upsert(c)
        return c
    }

    suspend fun deleteConversation(id: String) = conversations.deleteSide(id)

    suspend fun clearConversation(id: String) {
        messages.deleteForConversation(id)
        conversations.get(id)?.let { conversations.upsert(it.copy(updatedAt = System.currentTimeMillis())) }
    }

    suspend fun addMessage(m: MessageEntity) {
        messages.upsert(m)
        conversations.get(m.conversationId)?.let { c ->
            var title = c.title
            if (!c.isMain && c.title == "Neues Gespräch" && m.role == "user") {
                title = m.text.trim().lineSequence().first().take(48).ifEmpty { c.title }
            }
            conversations.upsert(c.copy(updatedAt = System.currentTimeMillis(), title = title))
        }
    }

    suspend fun updateConversation(c: ConversationEntity) = conversations.upsert(c)

    suspend fun savePersona(p: PersonaEntity) = personas.upsert(p)

    suspend fun deletePersona(id: String) = personas.deleteCustom(id)

    suspend fun deleteProject(id: String) = db.withTransaction {
        projects.detachConversations(id); projects.detachMemories(id)
        projects.detachNotes(id); projects.detachTasks(id)
        projects.delete(id)
    }

    suspend fun deleteGoal(id: String) = db.withTransaction { goals.detachTasks(id); goalEvents.deleteFor(id); goals.delete(id) }

    /** Merkt sich etwas. Doppeltes wird zusammengelegt, ein Widerspruch ersetzt den alten Eintrag (der alte Wortlaut bleibt im Protokoll). */
    suspend fun remember(text: String, kind: String, projectId: String? = null): Remembered = db.withTransaction {
        val now = System.currentTimeMillis()
        val clean = text.trim().take(400)
        when (val c = MemoryLogic.compare(clean, projectId, memories.getAll())) {
            is MemoryLogic.Same -> { val m = c.old.copy(text = c.text, updatedAt = now); memories.upsert(m); Remembered(m, null, true) }
            is MemoryLogic.Replaces -> {
                val m = c.old.copy(text = clean, kind = kind, updatedAt = now); memories.upsert(m)
                addLog(LogKind.TOOL, "Gedächtnis ersetzt: „${c.old.text}“ durch „$clean“")
                Remembered(m, c.old.text, false)
            }
            MemoryLogic.New -> { val m = MemoryEntity(newId(), clean, kind, projectId, now, now); memories.upsert(m); Remembered(m, null, false) }
        }
    }

    /** Erledigt eine Aufgabe. Wiederkehrende rücken zum nächsten Termin vor. */
    suspend fun completeTask(id: String): TaskEntity? {
        val t = tasks.get(id) ?: return null
        val now = System.currentTimeMillis()
        val next = TaskLogic.nextDue(t)
        val updated = if (next != null) t.copy(dueAt = next, done = false, doneAt = now) else t.copy(done = true, doneAt = now)
        saveTask(updated)
        return updated
    }

    fun observeMessageCount(): Flow<Int> = messages.observeCount()
    fun observeConversationCount(): Flow<Int> = conversations.observeCount()
}
