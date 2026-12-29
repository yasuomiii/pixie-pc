package app.pixie.local


import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.pixie.PixieApp
import app.pixie.notify.Notifier

/** Lädt das Modell im Hintergrund, mit Fortschritts-Benachrichtigung. Läuft nur im WLAN, wenn nicht anders erlaubt. */
class ModelDownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val extra = params.inputData.getString("model") == LocalCatalog.meaning.id

    override suspend fun doWork(): Result {
        val app = applicationContext as PixieApp
        val model = LocalCatalog.byId(inputData.getString("model"))
        val token = app.secure.get(LocalModels.SECRET)
        if (model.gated && token.isEmpty()) {
            app.localModels.setState(model, DownloadState(model.id, 0, model.bytes, Phase.Failed, "Der Zugangsschlüssel fehlt."))
            return Result.failure()
        }
        app.localModels.setState(model, DownloadState(model.id, 0, model.bytes, Phase.Running))
        val r = try {
            app.localModels.download(model, token) { done, total ->
                app.localModels.setState(model, DownloadState(model.id, done, total, Phase.Running))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Pausiert: die halbe Datei bleibt liegen, das nächste Mal geht es dort weiter.
            app.localModels.setState(model, DownloadState(model.id, 0, model.bytes, Phase.Idle, "Pausiert."))
            throw e
        }
        return if (r.isSuccess) {
            app.localModels.setState(model, DownloadState())
            if (extra) Notifier.showSimple(applicationContext, "Suche nach Bedeutung ist bereit", "Pixie findet Gemerktes jetzt auch, wenn du andere Worte benutzt.", target = "local")
            else {
                app.prefs.setLocalModel(model.id)
                Notifier.showSimple(applicationContext, "Lokales Modell ist bereit", "Du kannst Pixie jetzt auch ohne Internet nutzen.", target = "local")
            }
            Result.success()
        } else {
            val msg = when (val m = r.exceptionOrNull()?.message) {
                "AUTH" -> "Der Zugangsschlüssel wird nicht akzeptiert."
                "LICENSE" -> "Die Gemma-Lizenz ist auf Hugging Face noch nicht angenommen."
                else -> m ?: "Das Laden hat nicht geklappt."
            }
            app.localModels.setState(model, DownloadState(model.id, 0, model.bytes, Phase.Failed, msg))
            if (r.exceptionOrNull()?.message in listOf("AUTH", "LICENSE")) Result.failure() else if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}
