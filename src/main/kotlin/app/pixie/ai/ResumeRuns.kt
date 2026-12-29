package app.pixie.ai

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.pixie.PixieApp
import app.pixie.util.logged
import app.pixie.util.runCatchingC
import java.util.concurrent.TimeUnit

/**
 * Sicherheitsnetz für laufende Aufträge: Solange Pixie arbeitet, liegt bei Android ein Weckauftrag bereit. Beendet Android die App
 * mittendrin, holt er sie zurück und der Auftrag geht im Hintergrund weiter. Ist alles fertig, wird der Weckauftrag wieder gelöscht.
 */
object ResumeRuns {
    private fun name(convId: String) = "resume-$convId"

    fun arm(app: PixieApp, convId: String) {
        val net = if (app.prefs.mode.value == "local") NetworkType.NOT_REQUIRED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<ResumeWorker>().setInputData(workDataOf("conv" to convId)).setInitialDelay(3, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build()).build()
        runCatchingC { WorkManager.getInstance(app).enqueueUniqueWork(name(convId), ExistingWorkPolicy.REPLACE, req) }.logged("Weckauftrag anlegen")
    }

    fun disarm(app: PixieApp, convId: String) { runCatchingC { WorkManager.getInstance(app).cancelUniqueWork(name(convId)) }.logged("Weckauftrag löschen") }
}

class ResumeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PixieApp
        app.ready.await()
        val conv = inputData.getString("conv") ?: return Result.success()
        // Arbeitet die App noch selbst daran, später noch einmal nachsehen.
        return if (app.headless.resume(conv)) Result.success() else if (runAttemptCount < 12) Result.retry() else Result.success()
    }
}
