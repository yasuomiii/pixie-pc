package app.pixie

import app.pixie.util.logged
import app.pixie.util.runCatchingC

import android.app.Application
import app.pixie.actions.ActionCenter
import app.pixie.ai.ChatEngine
import app.pixie.ai.HeadlessChat
import app.pixie.backup.BackupManager
import app.pixie.calendar.CalendarRepo
import app.pixie.data.PixieDb
import app.pixie.data.PixieRepository
import app.pixie.data.Prefs
import app.pixie.data.SecureStore
import app.pixie.data.TaskLogic
import app.pixie.notify.AlarmScheduler
import app.pixie.share.SharedContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class PixieApp : Application() {
    /** Fehler in Hintergrundarbeit sollen die App nicht beenden. Sie landen im Aktivitätsprotokoll und im Absturzbericht. */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            runCatchingC { java.io.File(filesDir, "last_error.txt").writeText(CrashReporter.report(this@PixieApp, "Hintergrund", e)) }
            runCatchingC { if (::repo.isInitialized) kotlinx.coroutines.runBlocking { repo.addLog(app.pixie.data.LogKind.SYSTEM, "Fehler im Hintergrund: ${e.javaClass.simpleName}: ${e.message?.take(120)}", "fehler") } }
        },
    )

    lateinit var prefs: Prefs
        private set
    lateinit var secure: SecureStore
        private set
    lateinit var repo: PixieRepository
        private set
    lateinit var engine: ChatEngine
        private set
    lateinit var backup: BackupManager
        private set
    lateinit var scheduler: AlarmScheduler
        private set
    lateinit var calendar: CalendarRepo
        private set
    lateinit var tasks: app.pixie.agent.TaskManager
        private set
    val browser by lazy { app.pixie.browser.BrowserSession(this) }
    lateinit var actions: ActionCenter
        private set
    lateinit var headless: HeadlessChat
        private set
    lateinit var watcher: app.pixie.watch.WatchEngine
        private set
    lateinit var speaker: app.pixie.voice.Speaker
        private set
    lateinit var modules: app.pixie.modules.ModuleClient
        private set
    lateinit var timesheet: app.pixie.timesheet.TimesheetService
        private set
    lateinit var localModels: app.pixie.local.LocalModels
        private set
    lateinit var localLlm: app.pixie.local.LocalLlm
        private set
    val recall by lazy { app.pixie.memory.Recall(this) }

    /** Inhalt, der aus einer anderen App geteilt wurde und noch bearbeitet werden muss. */
    val sharedContent = MutableStateFlow<SharedContent?>(null)

    /** Text, der als Faktencheck vorbelegt starten soll (aus dem Teilen-Menü). */
    val pendingFactCheck = MutableStateFlow<String?>(null)

    /** Link, der im Beobachten-Bereich vorbelegt werden soll (aus dem Teilen-Menü). */
    val pendingWatchUrl = MutableStateFlow<String?>(null)

    /** Wohin eine Benachrichtigung die App öffnen soll ("tasks", "approvals"). */
    val openRequest = MutableStateFlow<String?>(null)
    /** Eine Berechtigung, die die Oberfläche gleich anfragen soll (erst beim ersten Gebrauch, zum Beispiel Fotos). */
    val permissionRequest = MutableStateFlow<String?>(null)
    /** Pixie bittet um die Auswahl eines Ordners. */
    val folderRequest = MutableStateFlow(false)

    /** Wird fertig, sobald Datenbank und Standarddaten bereit sind. */
    val ready = CompletableDeferred<Unit>()

    /** Ist das Hauptfenster offen? Ist es zu, meldet Pixie fertige Arbeit per Benachrichtigung. */
    val windowOpen = MutableStateFlow(false)
    val inForeground: Boolean get() = windowOpen.value

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        prefs = Prefs(this)
        secure = SecureStore(this)
        val db = PixieDb.create(this)
        repo = PixieRepository(db)
        engine = ChatEngine(this, secure, prefs)
        scheduler = AlarmScheduler(this)
        calendar = CalendarRepo(this)
        modules = app.pixie.modules.ModuleClient(secure)
        actions = ActionCenter(this, repo, prefs, calendar, modules)
        headless = HeadlessChat(this)
        watcher = app.pixie.watch.WatchEngine(this)
        timesheet = app.pixie.timesheet.TimesheetService(this)
        speaker = app.pixie.voice.Speaker(this)
        localModels = app.pixie.local.LocalModels(this)
        localLlm = app.pixie.local.LocalLlm(this)
        engine.local = app.pixie.local.LocalProvider(this)
        engine.localReady = { localModels.readyModel() != null }
        tasks = app.pixie.agent.TaskManager(repo, appScope)
        app.pixie.ui.components.Mascot.pool = app.pixie.ui.components.FigurePool(prefs::figures, prefs::setFigures)
        backup = BackupManager(this, repo, prefs, scheduler)
        repo.onTaskChanged = { scheduler.schedule(it) }
        repo.onTaskRemoved = { scheduler.cancel(it) }
        app.pixie.util.AppLog.sink = { m -> appScope.launch { runCatchingC { repo.addLog(app.pixie.data.LogKind.SYSTEM, m, "fehler") } } }
        appScope.launch {
            runCatchingC { repo.ensureSeed(prefs.defaultPersona.value) }.logged("Start: Grunddaten")
            runCatchingC {
                app.pixie.ui.components.Mascot.pool.keepOnly((repo.conversations.getAll().map { it.id } + repo.personas.getAll().map { app.pixie.ui.components.FigurePool.PERSONA + it.id }).toSet())
            }.logged("Start: Figuren aufräumen")
            runCatchingC { app.pixie.agent.RunJournal.tidy(filesDir, System.currentTimeMillis() - 2 * 86_400_000L) }.logged("Start: alte Protokolle")
            runCatchingC { tasks.recoverAfterRestart() }.logged("Start: unterbrochene Läufe markieren")
            runCatchingC { scheduler.catchUp(repo); scheduler.rescheduleAll(repo); scheduler.scheduleDigest(prefs.digestEnabled.value, prefs.digestTime.value); scheduler.scheduleTimesheet(prefs.tsAuto.value) }.logged("Start: Alarme planen")
            runCatchingC { watcher.ensureScheduled() }.logged("Start: Beobachtungen planen")
            runCatchingC { app.pixie.autopilot.Autopilot.schedule(this@PixieApp) }.logged("Start: Wach-Runde planen")
            scheduler.start()
            ready.complete(Unit)
        }
    }

    /** Text für die tägliche Übersicht oder null, wenn nichts ansteht. */
    suspend fun digestText(): String? {
        val tasks = repo.tasks.getAll()
        val overdue = tasks.filter { TaskLogic.bucket(it) == TaskLogic.Bucket.Overdue }
        val today = tasks.filter { TaskLogic.bucket(it) == TaskLogic.Bucket.Today }
        val goals = repo.goals.getAll().filter { !it.done }.mapNotNull { g -> tasks.filter { it.goalId == g.id }.takeIf { it.isNotEmpty() }?.let { st -> "Ziel „${g.title}“: ${st.count { it.done }} von ${st.size} Schritten" } }
        if (overdue.isEmpty() && today.isEmpty()) return goals.firstOrNull()
        return buildString {
            if (today.isNotEmpty()) appendLine("Heute: " + today.take(5).joinToString(", ") { it.title } + if (today.size > 5) " und ${today.size - 5} weitere" else "")
            if (overdue.isNotEmpty()) appendLine("Überfällig: " + overdue.take(5).joinToString(", ") { it.title })
            goals.firstOrNull()?.let { append(it) }
        }.trim()
    }

}
}
