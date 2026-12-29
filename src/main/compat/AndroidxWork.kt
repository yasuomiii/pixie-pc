@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.work

import android.content.Context
import app.pixie.pc.Net
import app.pixie.util.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/*
 * Hintergrundarbeit, solange Pixie läuft (Fenster offen oder unten rechts im Infobereich). Nachbau des kleinen Teils von
 * Androids WorkManager, den Pixie benutzt. Regelmäßige Aufträge merken sich ihren letzten Lauf auch über einen Neustart.
 */
enum class NetworkType { NOT_REQUIRED, CONNECTED, UNMETERED }
enum class BackoffPolicy { LINEAR }
enum class ExistingWorkPolicy { REPLACE }
enum class ExistingPeriodicWorkPolicy { KEEP, UPDATE }
enum class OutOfQuotaPolicy { RUN_AS_NON_EXPEDITED_WORK_REQUEST }

class Constraints private constructor(val network: NetworkType) {
    class Builder { private var n = NetworkType.NOT_REQUIRED; fun setRequiredNetworkType(t: NetworkType) = apply { n = t }; fun build() = Constraints(n) }
}

class Data(private val map: Map<String, Any?>) { fun getString(k: String): String? = map[k] as? String }
fun workDataOf(vararg pairs: Pair<String, Any?>) = Data(pairs.toMap())

class WorkerParameters(val inputData: Data, val runAttemptCount: Int)

abstract class CoroutineWorker(ctx: Context, private val params: WorkerParameters) {
    enum class Result { SUCCESS, RETRY, FAILURE; companion object { fun success() = SUCCESS; fun retry() = RETRY; fun failure() = FAILURE } }
    val applicationContext: Context = ctx.applicationContext
    val inputData get() = params.inputData
    val runAttemptCount get() = params.runAttemptCount
    abstract suspend fun doWork(): Result
}

class WorkRequest(val make: (Context, WorkerParameters) -> CoroutineWorker, val data: Data, val network: NetworkType, val delayMs: Long, val backoffMs: Long, val periodMs: Long?)

class WorkBuilder(private val make: (Context, WorkerParameters) -> CoroutineWorker, private val periodMs: Long?) {
    private var data = Data(emptyMap()); private var net = NetworkType.NOT_REQUIRED; private var delayMs = 0L; private var backoff = 30_000L
    fun setInputData(d: Data) = apply { data = d }
    fun setConstraints(c: Constraints) = apply { net = c.network }
    fun setInitialDelay(v: Long, u: TimeUnit) = apply { delayMs = u.toMillis(v) }
    fun setBackoffCriteria(@Suppress("UNUSED_PARAMETER") p: BackoffPolicy, v: Long, u: TimeUnit) = apply { backoff = u.toMillis(v) }
    fun setExpedited(@Suppress("UNUSED_PARAMETER") p: OutOfQuotaPolicy) = this
    fun build() = WorkRequest(make, data, net, delayMs, backoff, periodMs)
}

inline fun <reified W : CoroutineWorker> workerMaker(): (Context, WorkerParameters) -> CoroutineWorker =
    { c, p -> W::class.java.getConstructor(Context::class.java, WorkerParameters::class.java).newInstance(c, p) }
inline fun <reified W : CoroutineWorker> OneTimeWorkRequestBuilder() = WorkBuilder(workerMaker<W>(), null)
inline fun <reified W : CoroutineWorker> PeriodicWorkRequestBuilder(every: Long, unit: TimeUnit, @Suppress("UNUSED_PARAMETER") flex: Long = 0, @Suppress("UNUSED_PARAMETER") flexUnit: TimeUnit = unit) =
    WorkBuilder(workerMaker<W>(), unit.toMillis(every))

class WorkManager private constructor(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = HashMap<String, Job>()
    private val sp = ctx.getSharedPreferences("pixie_work", 0)

    fun enqueue(r: WorkRequest) { scope.launch { delay(r.delayMs); runOnce(r) } }

    @Synchronized fun enqueueUniqueWork(name: String, @Suppress("UNUSED_PARAMETER") p: ExistingWorkPolicy, r: WorkRequest) {
        jobs.remove(name)?.cancel()
        jobs[name] = scope.launch { delay(r.delayMs); runOnce(r) }
    }

    @Synchronized fun enqueueUniquePeriodicWork(name: String, p: ExistingPeriodicWorkPolicy, r: WorkRequest) {
        if (p == ExistingPeriodicWorkPolicy.KEEP && jobs[name]?.isActive == true) return
        jobs.remove(name)?.cancel()
        val period = r.periodMs ?: return
        jobs[name] = scope.launch {
            delay(30_000) // Den Start der App nicht ausbremsen.
            while (true) {
                // In kleinen Schritten warten: Nach dem Ruhezustand des PCs stimmt sonst die Uhrzeit nicht mehr.
                while (System.currentTimeMillis() - sp.getLong("last_$name", 0L) < period) delay(60_000)
                sp.edit().putLong("last_$name", System.currentTimeMillis()).apply()
                runOnce(r)
            }
        }
    }

    @Synchronized fun cancelUniqueWork(name: String) { jobs.remove(name)?.cancel() }

    private suspend fun runOnce(r: WorkRequest) {
        var attempt = 0
        while (true) {
            if (r.network != NetworkType.NOT_REQUIRED) while (!Net.online()) delay(30_000)
            val res = try { r.make(ctx, WorkerParameters(r.data, attempt)).doWork() }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { AppLog.e("Hintergrundarbeit", e); CoroutineWorker.Result.FAILURE }
            if (res != CoroutineWorker.Result.RETRY) return
            attempt++
            delay(r.backoffMs * attempt)
        }
    }

    companion object {
        private var one: WorkManager? = null
        @Synchronized fun getInstance(ctx: Context): WorkManager = one ?: WorkManager(ctx.applicationContext).also { one = it }
    }
}
