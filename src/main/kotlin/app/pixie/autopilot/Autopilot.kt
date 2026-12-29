package app.pixie.autopilot

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.pixie.PixieApp
import app.pixie.ai.AiException
import app.pixie.ai.AppJson
import app.pixie.ai.ErrorKind
import app.pixie.calendar.CalEvent
import app.pixie.data.Defaults
import app.pixie.data.GoalEntity
import app.pixie.data.LogKind
import app.pixie.data.MessageEntity
import app.pixie.data.TaskEntity
import app.pixie.notify.Notifier
import app.pixie.util.AppLog
import app.pixie.util.runCatchingC
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Ruhezeit: von [from] bis [to] (Minuten seit Mitternacht), auch über Mitternacht hinweg. */
object Quiet {
    fun isQuiet(nowMin: Int, from: Int, to: Int): Boolean = when {
        from == to -> false
        from < to -> nowMin in from until to
        else -> nowMin >= from || nowMin < to
    }
}

@Serializable
data class SentNote(val k: String, val t: Long, val shown: Boolean = true, val urgent: Boolean = false)

/** Merkt, welche Meldungen schon kamen: nichts doppelt, höchstens drei am Tag (außer dringend). */
object SentLog {
    const val DAILY_CAP = 3

    fun parse(json: String): List<SentNote> =
        if (json.isBlank()) emptyList() else runCatchingC { AppJson.decodeFromString(ListSerializer(SentNote.serializer()), json) }.getOrDefault(emptyList())

    fun seen(list: List<SentNote>, key: String, now: Long, windowMs: Long = 24 * 3_600_000L) = list.any { it.k == key && now - it.t < windowMs }

    fun shownToday(list: List<SentNote>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return list.count { it.shown && !it.urgent && Instant.ofEpochMilli(it.t).atZone(zone).toLocalDate() == today }
    }

    fun add(list: List<SentNote>, n: SentNote, now: Long): List<SentNote> = (list.filter { now - it.t < 48 * 3_600_000L } + n).takeLast(60)
    fun encode(list: List<SentNote>): String = AppJson.encodeToString(ListSerializer(SentNote.serializer()), list)
}

/** Die Daten der Wach-Runde, bewusst klein und von der App selbst gesammelt: Die KI bekommt nur, was nötig ist. */
class Snapshot(
    val conflicts: List<Pair<CalEvent, CalEvent>>,
    val overdue: List<TaskEntity>,
    val dueSoon: List<TaskEntity>,
    val stalled: List<Stalled>,
    val urgent: Boolean,
) {
    class Stalled(val goal: GoalEntity, val done: Int, val total: Int, val daysIdle: Int, val nextStep: String?)

    fun isEmpty() = conflicts.isEmpty() && overdue.isEmpty() && dueSoon.isEmpty() && stalled.isEmpty()

    /** Gleicher Inhalt = gleicher Fingerabdruck: Dann muss weder die KI gefragt noch noch einmal gemeldet werden. */
    fun fingerprint(): String = (conflicts.map { "c${it.first.id}-${it.second.id}" } + overdue.map { "o${it.id}" } + dueSoon.map { "d${it.id}" } + stalled.map { "g${it.goal.id}" }).sorted().joinToString(",").hashCode().toString()

    fun toPrompt(now: Long): String = buildString {
        val f = DateTimeFormatter.ofPattern("EEE d.M. HH:mm", Locale.GERMAN)
        fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)
        appendLine("Jetzt: ${t(now)}")
        if (conflicts.isNotEmpty()) appendLine("Terminkollisionen: " + conflicts.joinToString("; ") { "${it.first.title} (${t(it.first.start)}) und ${it.second.title} (${t(it.second.start)})" })
        if (overdue.isNotEmpty()) appendLine("Überfällig: " + overdue.joinToString("; ") { it.title + (it.dueAt?.let { d -> " (fällig ${t(d)})" } ?: "") })
        if (dueSoon.isNotEmpty()) appendLine("Bald fällig: " + dueSoon.joinToString("; ") { it.title + (it.dueAt?.let { d -> " (${t(d)})" } ?: "") })
        if (stalled.isNotEmpty()) appendLine("Ziele ohne Fortschritt: " + stalled.joinToString("; ") { "${it.goal.title}: ${it.done} von ${it.total} Schritten, seit ${it.daysIdle} Tagen nichts getan" + (it.goal.targetDate?.let { d -> ", Ziel-Datum ${t(d)}" } ?: "") + (it.nextStep?.let { s -> ", nächster Schritt: $s" } ?: "") })
    }

    companion object {
        /** Sammelt alles Relevante. [events] sind Termine der nächsten 48 Stunden. */
        fun build(events: List<CalEvent>, tasks: List<TaskEntity>, goals: List<GoalEntity>, now: Long): Snapshot {
            val timed = events.filter { !it.allDay && it.end > now }.sortedBy { it.start }
            val conflicts = ArrayList<Pair<CalEvent, CalEvent>>()
            for (i in timed.indices) for (j in i + 1 until timed.size) { if (timed[j].start >= timed[i].end) break; conflicts += timed[i] to timed[j] }
            val open = tasks.filter { !it.done && !it.job }
            val overdue = open.filter { t -> t.dueAt != null && t.dueAt < now - 3_600_000L && (t.hasTime || t.dueAt < now - 12 * 3_600_000L) }.sortedBy { it.dueAt }.take(5)
            val dueSoon = open.filter { t -> t.dueAt != null && t.dueAt >= now - 3_600_000L && t.dueAt <= now + 24 * 3_600_000L }.sortedBy { it.dueAt }.take(5)
            val stalled = goals.filter { !it.done && !it.tracking }.mapNotNull { g ->
                val steps = tasks.filter { it.goalId == g.id }
                val openSteps = steps.filter { !it.done }
                if (steps.isEmpty() || openSteps.isEmpty()) return@mapNotNull null
                val last = maxOf(g.createdAt, steps.maxOfOrNull { it.doneAt ?: 0L } ?: 0L)
                val idle = ((now - last) / 86_400_000L).toInt()
                val targetClose = g.targetDate != null && g.targetDate - now in 0..(7 * 86_400_000L)
                if (idle >= 4 || targetClose) Stalled(g, steps.size - openSteps.size, steps.size, idle, openSteps.minByOrNull { it.dueAt ?: Long.MAX_VALUE }?.title) else null
            }.take(3)
            val urgent = conflicts.any { it.first.start in now..(now + 4 * 3_600_000L) } || dueSoon.any { it.dueAt != null && it.dueAt <= now + 2 * 3_600_000L }
            return Snapshot(conflicts.take(3), overdue, dueSoon, stalled, urgent)
        }

        /** Freie Zeitfenster heute (mindestens 45 Minuten) zwischen 8 und 20 Uhr, als Text für die Morgenübersicht. */
        fun freeWindows(events: List<CalEvent>, dayStart: Long, zone: ZoneId = ZoneId.systemDefault()): String {
            val day = Instant.ofEpochMilli(dayStart).atZone(zone).toLocalDate()
            val from = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
            val to = day.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
            var cursor = maxOf(from, dayStart)
            val out = ArrayList<String>()
            val fmt = DateTimeFormatter.ofPattern("HH:mm")
            fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(fmt)
            for (e in events.filter { !it.allDay && it.end > cursor && it.start < to }.sortedBy { it.start }) {
                if (e.start - cursor >= 45 * 60_000L) out += "${t(cursor)}–${t(e.start)}"
                cursor = maxOf(cursor, e.end)
            }
            if (to - cursor >= 45 * 60_000L) out += "${t(cursor)}–${t(to)}"
            return out.joinToString(", ").ifBlank { "keine" }
        }
    }
}

object Autopilot {
    private const val WAKE_WORK = "pixie-wake"

    // ---------- Planung ----------
    /** Plant die Wach-Runde neu (Intervall oder Schalter geändert, App gestartet). Läuft nur mit Netz und wird bei Fehlern wiederholt. */
    fun schedule(app: PixieApp) {
        val wm = WorkManager.getInstance(app)
        if (!app.prefs.wakeEnabled.value) { wm.cancelUniqueWork(WAKE_WORK); return }
        val hours = app.prefs.wakeHours.value.coerceIn(1, 24).toLong()
        val req = PeriodicWorkRequestBuilder<AutopilotWorker>(hours, TimeUnit.HOURS, 20, TimeUnit.MINUTES)
            .setInputData(workDataOf("kind" to "wake"))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WAKE_WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** Morgenübersicht jetzt erstellen (der Alarm zur eingestellten Uhrzeit ruft das). Ohne Netz greift der feste Rückfall. */
    fun enqueueMorning(ctx: Context) {
        WorkManager.getInstance(ctx).enqueue(
            OneTimeWorkRequestBuilder<AutopilotWorker>().setInputData(workDataOf("kind" to "morning"))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES).build(),
        )
    }

    // ---------- Daten ----------
    private suspend fun events(app: PixieApp, from: Long, to: Long): List<CalEvent> = if (app.calendar.canRead()) app.calendar.events(from, to) else emptyList()

    private suspend fun post(app: PixieApp, text: String, provider: String) {
        val repo = app.repo
        repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", text, provider = provider, createdAt = System.currentTimeMillis()))
    }

    private fun clean(raw: String): String = raw.trim().removePrefix("```").removeSuffix("```").trim()

    // ---------- 1. Morgenübersicht ----------
    suspend fun morning(app: PixieApp): String {
        val now = System.currentTimeMillis()
        val ev = events(app, now, now + 24 * 3_600_000L)
        val tasks = app.repo.tasks.getAll()
        val open = tasks.filter { !it.done && !it.job }
        val today = open.filter { t -> t.dueAt != null && t.dueAt <= now + 20 * 3_600_000L }.sortedBy { it.dueAt }.take(8)
        val goals = app.repo.goals.getAll().filter { !it.done }.take(4).map { g -> val st = tasks.filter { it.goalId == g.id }; "${g.title}" + if (st.isNotEmpty()) " (${st.count { it.done }} von ${st.size} Schritten)" else if (g.status.isNotBlank()) " (${g.status.take(60)})" else "" }
        val memories = app.repo.memories.getAll().sortedByDescending { it.updatedAt }.take(6).map { it.text.take(80) }
        val watches = app.repo.watches.getAll().filter { it.lastChangedAt != null && now - it.lastChangedAt < 24 * 3_600_000L }.take(3).map { "${it.title}: ${it.lastValue?.take(60) ?: "geändert"}" }
        val f = DateTimeFormatter.ofPattern("HH:mm")
        fun hhmm(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)
        val prompt = buildString {
            appendLine("Termine: " + ev.take(8).joinToString("; ") { "${if (it.allDay) "ganztägig" else hhmm(it.start)} ${it.title}" }.ifBlank { "keine" })
            appendLine("Aufgaben heute oder überfällig: " + today.joinToString("; ") { it.title }.ifBlank { "keine" })
            appendLine("Ziele: " + goals.joinToString("; ").ifBlank { "keine" })
            appendLine("Freie Zeit heute: " + Snapshot.freeWindows(ev, now))
            if (watches.isNotEmpty()) appendLine("Beobachtungen mit Änderung: " + watches.joinToString("; "))
            if (memories.isNotEmpty()) appendLine("Zur Person: " + memories.joinToString("; "))
        }
        val ai = if (app.engine.configuredProviders().isNotEmpty()) try {
            clean(app.engine.complete(
                "Du bist Pixie und schreibst die Morgenübersicht für die Person. Höchstens 6 kurze Zeilen auf Deutsch, du-Form, locker. Erst ein Satz zum Tag, dann 1 bis 3 KONKRETE Vorschläge, zum Beispiel \"Zwischen 14 und 15 Uhr ist Zeit für X\". Erfinde nichts, was nicht in den Daten steht. Keine Überschrift, kein Markdown.",
                prompt, light = true, background = true,
            ))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { if ((e as? AiException)?.kind != ErrorKind.Privacy) AppLog.e("Morgenübersicht (KI)", e); null } else null
        val text = ai?.lines()?.filter { it.isNotBlank() }?.take(6)?.joinToString("\n")?.take(700)?.takeIf { it.length >= 20 }
            ?: app.digestText()   // Rückfall: die feste Liste
            ?: return "nichts zu sagen"
        post(app, text, "Morgenübersicht")
        if (!app.inForeground) Notifier.showDigest(app, text)
        app.repo.addLog(LogKind.TOOL, "Morgenübersicht ${if (ai != null) "von der KI" else "(feste Liste)"} geschickt")
        return "ok"
    }

    // ---------- 2./3. Wach-Runde ----------
    /** Schließt Ziele ab, deren Schritte alle erledigt sind, und sagt es. Gibt die Titel zurück. */
    suspend fun autoCompleteGoals(app: PixieApp): List<String> {
        if (app.prefs.autonomy.value == "ask") return emptyList()
        val tasks = app.repo.tasks.getAll()
        val done = ArrayList<String>()
        app.repo.goals.getAll().filter { !it.done && !it.tracking }.forEach { g ->
            val st = tasks.filter { it.goalId == g.id }
            if (st.isNotEmpty() && st.all { it.done }) {
                app.repo.goals.upsert(g.copy(done = true, doneAt = System.currentTimeMillis()))
                app.repo.addLog(LogKind.TOOL, "Ziel erreicht und abgehakt: ${g.title}")
                done += g.title
            }
        }
        return done
    }

    suspend fun wake(app: PixieApp): String {
        val p = app.prefs
        if (!p.wakeEnabled.value) return "aus"
        val local = LocalDateTime.now()
        if (Quiet.isQuiet(local.hour * 60 + local.minute, p.quietFrom.value, p.quietTo.value)) return "Ruhezeit"
        val now = System.currentTimeMillis()
        autoCompleteGoals(app).forEach { title ->
            post(app, "Geschafft: Alle Schritte von „$title“ sind erledigt, ich habe das Ziel abgehakt. Stark!", "Wach-Runde")
            if (!app.inForeground) Notifier.showDone(app, p.agentName.value, "Ziel erreicht: $title")
        }
        val snap = Snapshot.build(events(app, now, now + 48 * 3_600_000L), app.repo.tasks.getAll(), app.repo.goals.getAll(), now)
        if (snap.isEmpty()) { app.repo.addLog(LogKind.SYSTEM, "Wach-Runde: nichts zu melden"); return "still" }
        val fp = snap.fingerprint()
        var sent = SentLog.parse(p.autopilotState("sent"))
        if (SentLog.seen(sent, fp, now)) return "schon gemeldet"
        if (!snap.urgent && SentLog.shownToday(sent, now) >= SentLog.DAILY_CAP) { app.repo.addLog(LogKind.SYSTEM, "Wach-Runde: Tageslimit erreicht"); return "Tageslimit" }
        var text: String? = null
        var notify = false
        if (app.engine.configuredProviders().isNotEmpty()) {
            val raw = try {
                app.engine.complete(
                    "Du bist Pixies Wach-Runde. Du bekommst Probleme, die die App gefunden hat. Entscheide, ob sich eine Meldung an die Person WIRKLICH lohnt (dringend, hilfreich, noch nicht erledigt). Wenn ja, schreibe höchstens 3 kurze Sätze auf Deutsch, du-Form, konkret, mit einem Vorschlag für den nächsten Schritt. Bei einem Ziel ohne Fortschritt frag nach, ob du den Plan anpassen sollst, und schlag einen kleineren nächsten Schritt vor. Erfinde nichts. " +
                        "Antworte NUR mit JSON: {\"notify\":true,\"text\":\"...\"} oder {\"notify\":false}.",
                    snap.toPrompt(now), light = true, background = true,
                )
            } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { if ((e as? AiException)?.kind != ErrorKind.Privacy) AppLog.e("Wach-Runde (KI)", e); null }
            val obj = raw?.let { r -> val s = r.indexOf('{'); val e = r.lastIndexOf('}'); if (s >= 0 && e > s) runCatchingC { AppJson.parseToJsonElement(r.substring(s, e + 1)) as? JsonObject }.getOrNull() else null }
            notify = (obj?.get("notify") as? JsonPrimitive)?.content == "true"
            text = (obj?.get("text") as? JsonPrimitive)?.content?.trim()?.take(500)
        }
        // Fällt die KI aus und es ist dringend, sagt die App es selbst in einem Satz.
        if (text.isNullOrBlank() && snap.urgent) { text = snap.toPrompt(now).lines().drop(1).take(2).joinToString(" ").take(300); notify = true }
        if (!notify || text.isNullOrBlank()) {
            sent = SentLog.add(sent, SentNote(fp, now, shown = false), now); p.setAutopilotState("sent", SentLog.encode(sent))
            app.repo.addLog(LogKind.SYSTEM, "Wach-Runde: geprüft, nichts Wichtiges")
            return "still"
        }
        post(app, text, "Wach-Runde")
        if (!app.inForeground) Notifier.showDone(app, p.agentName.value, text)
        sent = SentLog.add(sent, SentNote(fp, now, shown = true, urgent = snap.urgent), now); p.setAutopilotState("sent", SentLog.encode(sent))
        app.repo.addLog(LogKind.TOOL, "Wach-Runde gemeldet: ${text.take(80)}")
        return "gemeldet"
    }
}

class AutopilotWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PixieApp
        app.ready.await()
        val kind = inputData.getString("kind").orEmpty()
        return try {
            if (kind == "morning") Autopilot.morning(app) else Autopilot.wake(app)
            Result.success()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.repo.addLog(LogKind.SYSTEM, "Autopilot ($kind) Versuch ${runAttemptCount + 1} fehlgeschlagen: ${e.message?.take(100) ?: e::class.java.simpleName}", "fehler")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
