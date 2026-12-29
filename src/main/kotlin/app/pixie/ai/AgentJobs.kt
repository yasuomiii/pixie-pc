package app.pixie.ai

import app.pixie.data.RunStatus
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.pixie.PixieApp
import app.pixie.data.Defaults
import app.pixie.data.LogKind
import app.pixie.data.MessageEntity
import app.pixie.data.ProviderIds
import app.pixie.data.Repeat
import app.pixie.data.TaskEntity
import app.pixie.notify.Notifier
import app.pixie.util.runCatchingC
import java.util.concurrent.TimeUnit

/**
 * Automatische Aufgaben: Zur Fälligkeit führt Pixie den gespeicherten Auftrag selbst aus (mit allen Werkzeugen),
 * schreibt das Ergebnis samt Dateien in den Hauptchat und meldet sich per Benachrichtigung.
 * Riskante Dinge (E-Mails, Termine, Slack, Notion) landen weiter in der Freigabe.
 *
 * Zuverlässigkeit: braucht Netz, läuft als Vordergrund-Dienst, wird bei Fehlern bis zu zweimal wiederholt (3 Versuche insgesamt),
 * als erledigt gilt die Aufgabe erst nach einem erfolgreichen Lauf, und ein endgültiges Scheitern steht sichtbar im Chat.
 */
object AgentJobs {
    const val MAX_ATTEMPTS = 3

    fun enqueue(ctx: Context, taskId: String) {
        val req = OneTimeWorkRequestBuilder<AgentJobWorker>()
            .setInputData(workDataOf("task" to taskId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 2, TimeUnit.MINUTES)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("job-$taskId", ExistingWorkPolicy.REPLACE, req)
    }

    /** Antwort auf eine Benachrichtigung ("Antworten"-Feld): die KI darf dafür so lange brauchen, wie sie will. */
    fun enqueueReply(ctx: Context, taskId: String, text: String) {
        val req = OneTimeWorkRequestBuilder<ReplyWorker>()
            .setInputData(workDataOf("task" to taskId, "text" to text))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }

    private const val BACKGROUND = "\n\nDu arbeitest gerade im Hintergrund, die Person schaut nicht zu und kann nicht antworten. Erledige den Auftrag vollständig mit deinen Werkzeugen. Hänge fertige Dateien an. Fasse das Ergebnis in wenigen Sätzen zusammen. Frage nur dann zurück, wenn ohne Antwort wirklich nichts geht. Käufe, Löschungen und Nachrichten an andere führst du nie ohne Freigabe aus."

    /** Führt den Auftrag aus. Wirft bei einem Fehler, damit der Worker es wiederholen kann. */
    suspend fun run(app: PixieApp, title: String, prompt: String, firstAttempt: Boolean) {
        val repo = app.repo
        if (firstAttempt) repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "user", "⏰ Automatische Aufgabe „$title“:\n$prompt", createdAt = System.currentTimeMillis()))
        val prep = ChatPipeline.prepare(app, repo, app.prefs, app.engine, Defaults.MAIN_ID, app.actions, app.calendar)
        val runId = app.tasks.start(Defaults.MAIN_ID, "Auto: $title")
        val r = try {
            AgentRunner(app.engine).run(system = prep.system + BACKGROUND, history = prep.msgs, thinking = false, tools = Tools.forContext(prep.ctx), ctx = prep.ctx, maxSteps = 12, background = true, recorder = app.tasks.recorder(runId))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { app.tasks.finish(runId, RunStatus.CANCELLED) }; throw e
        } catch (e: Exception) {
            app.tasks.finish(runId, RunStatus.FAILED, e.message); throw e
        } finally {
            app.browser.idle(Defaults.MAIN_ID)
        }
        app.tasks.finish(runId, RunStatus.DONE)
        val text = r.text.ifBlank { "Fertig." }
        repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", text, provider = ProviderIds.label(r.provider),
            attachmentsJson = if (r.files.isEmpty()) null else AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), r.files),
            createdAt = System.currentTimeMillis()))
        repo.addLog(LogKind.TOOL, "Automatische Aufgabe erledigt: $title")
        Notifier.showSimple(app, title, text.lineSequence().firstOrNull { it.isNotBlank() }?.take(120) ?: "Erledigt.")
    }

    /** Endgültiges Scheitern: sichtbar im Chat, im Protokoll und als Benachrichtigung. */
    suspend fun reportFailure(app: PixieApp, title: String, e: Throwable) {
        val why = (e as? AiExceptionWithProvider)?.error?.friendly(ProviderIds.label(e.provider)) ?: (e as? AiException)?.friendly() ?: e.message ?: "unbekannter Fehler"
        app.repo.addMessage(MessageEntity(app.repo.newId(), Defaults.MAIN_ID, "assistant", "Die automatische Aufgabe „$title“ hat auch nach $MAX_ATTEMPTS Versuchen nicht geklappt: $why", provider = "Automatik", isError = false, createdAt = System.currentTimeMillis()))
        app.repo.addLog(LogKind.SYSTEM, "Automatische Aufgabe endgültig fehlgeschlagen: $title ($why)".take(280), "fehler")
        Notifier.showSimple(app, title, "Das hat nicht geklappt. Details stehen im Chat.")
    }

    suspend fun markDone(app: PixieApp, t: TaskEntity) {
        val now = app.repo.tasks.get(t.id) ?: return
        if (now.repeat == Repeat.NONE && !now.done) app.repo.saveTask(now.copy(done = true, doneAt = System.currentTimeMillis()))
    }
}

class AgentJobWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PixieApp
        app.ready.await()
        val t = app.repo.tasks.get(inputData.getString("task").orEmpty()) ?: return Result.success()
        return try {
            AgentJobs.run(app, t.title, t.notes, firstAttempt = runAttemptCount == 0)
            AgentJobs.markDone(app, t)
            Result.success()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.repo.addLog(LogKind.SYSTEM, "Automatische Aufgabe Versuch ${runAttemptCount + 1} fehlgeschlagen: ${t.title}", "fehler")
            if (runAttemptCount + 1 < AgentJobs.MAX_ATTEMPTS) Result.retry()
            else { runCatchingC { AgentJobs.reportFailure(app, t.title, e) }; AgentJobs.markDone(app, t); Result.failure() }
        }
    }
}

class ReplyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PixieApp
        app.ready.await()
        val taskId = inputData.getString("task").orEmpty()
        val text = inputData.getString("text").orEmpty().trim()
        if (text.isEmpty()) return Result.success()
        val title = app.repo.tasks.get(taskId)?.title
        val answer = app.headless.reply(app.headless.mainId(), if (title != null) "Zu meiner Erinnerung „$title“: $text" else text)
        app.repo.addLog(LogKind.REMINDER, "Antwort auf Benachrichtigung bearbeitet")
        Notifier.showReply(applicationContext, taskId, app.prefs.agentName.value, answer ?: "Das hat gerade nicht geklappt. Schau bitte im Chat nach.")
        return Result.success()
    }
}
