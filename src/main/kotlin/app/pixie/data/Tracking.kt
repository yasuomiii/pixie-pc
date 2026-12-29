package app.pixie.data

import app.pixie.util.runCatchingC

import app.pixie.ai.AppJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.serializer

/** Daueraufgaben ("Tracking"), die Pixie selbst anlegt und pflegt, ohne dass die Person ein Formular ausfüllt. */
object Tracking {
    /** Findet das Tracking-Ziel mit diesem Titel oder legt es an. */
    suspend fun ensure(repo: PixieRepository, title: String, description: String, status: String = ""): GoalEntity {
        val key = title.trim().lowercase()
        val existing = repo.goals.getAll().firstOrNull { it.tracking && it.title.trim().lowercase() == key }
        val g = existing?.copy(why = description.ifBlank { existing.why }, status = status.ifBlank { existing.status })
            ?: GoalEntity(repo.newId(), title.trim().take(80), description.trim().take(600), accent = 2, createdAt = System.currentTimeMillis(), tracking = true, status = status.take(200))
        repo.goals.upsert(g)
        return g
    }

    suspend fun log(repo: PixieRepository, goalId: String, title: String, text: String = "", files: List<String> = emptyList(), status: String? = null) {
        repo.goalEvents.insert(GoalEventEntity(repo.newId(), goalId, title.take(120), text.take(600),
            if (files.isEmpty()) null else AppJson.encodeToString(ListSerializer(serializer<String>()), files), System.currentTimeMillis()))
        if (status != null) repo.goals.get(goalId)?.let { repo.goals.upsert(it.copy(status = status.take(200))) }
    }

    fun filesOf(json: String): List<String> = runCatchingC { AppJson.decodeFromString(ListSerializer(serializer<String>()), json) }.getOrDefault(emptyList())

    const val TIMESHEET_TITLE = "FSJ/BFD-Stundenzettel"
}
