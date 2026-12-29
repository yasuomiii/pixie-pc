package app.pixie.notify

import app.pixie.PixieApp
import app.pixie.data.PixieRepository
import app.pixie.data.TaskEntity
import app.pixie.util.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Wecker für Erinnerungen und tägliche Aufgaben. Läuft, solange Pixie offen ist oder im Infobereich wartet.
 * Was fällig wurde, während der PC aus oder Pixie beendet war, holt [catchUp] beim nächsten Start nach.
 */
class AlarmScheduler(private val app: PixieApp) {
    private class Alarm(val at: Long, val action: String, val id: String)
    private val alarms = HashMap<String, Alarm>()
    private val sp = app.getSharedPreferences("pixie_alarms", 0)

    fun canExact() = true

    /** Die Uhr: schaut alle paar Sekunden nach, was fällig ist. Das übersteht auch den Ruhezustand des PCs. */
    fun start() {
        app.appScope.launch {
            app.ready.await()
            var lastSaved = 0L
            while (true) {
                val now = System.currentTimeMillis()
                val due = synchronized(alarms) { alarms.filterValues { it.at <= now }.also { d -> d.keys.forEach { alarms.remove(it) } }.values.toList() }
                due.forEach { fire(it.action, it.id) }
                if (now - lastSaved > 60_000) { lastSaved = now; sp.edit().putLong("alive", now).apply() }
                delay(5_000)
            }
        }
    }

    private suspend fun fire(action: String, id: String) {
        try { Reminders.handle(app, action, id) } catch (e: CancellationException) { throw e } catch (e: Exception) { AppLog.e("Wecker", e) }
    }

    /** Beim Start: Erinnerungen und automatische Aufgaben nachholen, deren Zeit seit dem letzten Lauf vorbeiging. */
    suspend fun catchUp(repo: PixieRepository) {
        val since = sp.getLong("alive", 0L).takeIf { it > 0 } ?: return
        val now = System.currentTimeMillis()
        val missed = repo.tasks.getAll().filter { t -> t.remind && !t.done && (t.dueAt ?: 0L) in since until now }
        app.appScope.launch { app.ready.await(); delay(4_000); missed.forEach { fire(Reminders.FIRE, it.id) } }
    }

    private fun set(key: String, a: Alarm) = synchronized(alarms) { alarms[key] = a }
    private fun drop(key: String) = synchronized(alarms) { alarms.remove(key); Unit }

    fun schedule(t: TaskEntity, now: Long = System.currentTimeMillis()) {
        val due = t.dueAt
        if (!t.remind || t.done || due == null || due <= now) { cancel(t.id); return }
        set("fire${t.id}", Alarm(due, Reminders.FIRE, t.id))
    }

    fun cancel(taskId: String) = drop("fire$taskId")

    suspend fun rescheduleAll(repo: PixieRepository) {
        val now = System.currentTimeMillis()
        repo.tasks.getAll().forEach { schedule(it, now) }
    }

    private fun millis(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Stundenzettel: jeden Werktag gegen 16:33 Uhr (Montag bis Freitag). */
    fun scheduleTimesheet(enabled: Boolean) {
        if (!enabled) { drop("timesheet"); return }
        var at = LocalDateTime.now().withHour(16).withMinute(33).withSecond(0).withNano(0)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        while (at.dayOfWeek == DayOfWeek.SATURDAY || at.dayOfWeek == DayOfWeek.SUNDAY) at = at.plusDays(1)
        set("timesheet", Alarm(millis(at), Reminders.TIMESHEET, "daily"))
    }

    /** Tägliche Übersicht zur gewünschten Uhrzeit (Minuten seit Mitternacht). Danach plant sie sich selbst neu. */
    fun scheduleDigest(enabled: Boolean, minutes: Int) {
        if (!enabled) { drop("digest"); return }
        var at = LocalDateTime.now().withHour(minutes / 60).withMinute(minutes % 60).withSecond(0).withNano(0)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        set("digest", Alarm(millis(at), Reminders.DIGEST, "daily"))
    }
}
