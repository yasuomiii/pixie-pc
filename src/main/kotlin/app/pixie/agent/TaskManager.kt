package app.pixie.agent

import app.pixie.data.AgentRunEntity
import app.pixie.data.PixieRepository
import app.pixie.data.RunStatus
import app.pixie.util.runCatchingC
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Verwaltet Agenten-Läufe: laufend, pausiert, erledigt, fehlgeschlagen, abgebrochen, unterbrochen.
 * Ein Lauf, der beim App-Start noch als "läuft" steht, war durch Android oder einen Absturz unterbrochen und wird so markiert.
 */
class TaskManager(private val repo: PixieRepository, private val scope: CoroutineScope) {
    private val steps = ConcurrentHashMap<String, Int>()

    suspend fun start(conversationId: String?, title: String): String {
        val id = repo.newId()
        steps[id] = 0
        runCatchingC { repo.runs.upsert(AgentRunEntity(id, conversationId, title.take(80), RunStatus.RUNNING, null, System.currentTimeMillis(), null, 0, "", null)) }
        return id
    }

    /** Wird aus der Agenten-Schleife gerufen (nicht suspendierend), das Schreiben passiert im Hintergrund. */
    fun recorder(id: String): StepRecorder = StepRecorder { text -> step(id, text) }

    fun step(id: String, text: String) {
        val n = steps.merge(id, 1) { a, b -> a + b } ?: 1
        scope.launch { runCatchingC { repo.runs.get(id)?.let { repo.runs.upsert(it.copy(steps = n, lastStep = text.take(120))) } } }
    }

    fun setProvider(id: String, provider: String) { scope.launch { runCatchingC { repo.runs.get(id)?.let { if (it.provider != provider) repo.runs.upsert(it.copy(provider = provider)) } } } }

    suspend fun setPaused(id: String, paused: Boolean) {
        runCatchingC { repo.runs.get(id)?.let { if (it.status == RunStatus.RUNNING || it.status == RunStatus.PAUSED) repo.runs.upsert(it.copy(status = if (paused) RunStatus.PAUSED else RunStatus.RUNNING)) } }
    }

    suspend fun finish(id: String, status: String, error: String? = null) {
        steps.remove(id)
        runCatchingC { repo.runs.get(id)?.let { repo.runs.upsert(it.copy(status = status, endedAt = System.currentTimeMillis(), error = error?.take(200))) } }
    }

    private val busy = HashSet<String>()

    /** Reserviert ein Gespräch, damit nie zwei Läufe gleichzeitig darin antworten (Chat, Hintergrund, Neuaufnahme). */
    fun tryClaim(conversationId: String): Boolean = synchronized(busy) { busy.add(conversationId) }
    suspend fun claim(conversationId: String) { while (!tryClaim(conversationId)) kotlinx.coroutines.delay(300) }
    fun unclaim(conversationId: String) { synchronized(busy) { busy.remove(conversationId) } }

    /** Beim App-Start: Läufe, die nie beendet wurden, gelten als unterbrochen. Alte, beendete Läufe werden nach 30 Tagen aufgeräumt. */
    suspend fun recoverAfterRestart() {
        runCatchingC { repo.runs.markInterrupted(System.currentTimeMillis()); repo.runs.deleteOlderThan(System.currentTimeMillis() - 30L * 86_400_000L) }
    }
}
