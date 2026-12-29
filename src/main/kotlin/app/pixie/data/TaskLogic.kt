package app.pixie.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object TaskLogic {
    /** Nächster Termin einer wiederkehrenden Aufgabe, sonst null. */
    fun nextDue(t: TaskEntity, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        val due = t.dueAt ?: return null
        if (t.repeat == Repeat.NONE) return null
        var dt = Instant.ofEpochMilli(due).atZone(zone)
        val limit = Instant.ofEpochMilli(now).atZone(zone)
        do {
            dt = when (t.repeat) {
                Repeat.DAILY -> dt.plusDays(1)
                Repeat.WEEKLY -> dt.plusWeeks(1)
                Repeat.WEEKDAYS -> dt.plusDays(1).let { n -> when (n.dayOfWeek) { java.time.DayOfWeek.SATURDAY -> n.plusDays(2); java.time.DayOfWeek.SUNDAY -> n.plusDays(1); else -> n } }
                else -> dt.plusMonths(1)
            }
        } while (dt.isBefore(limit))
        return dt.toInstant().toEpochMilli()
    }

    enum class Bucket { Overdue, Today, Upcoming, NoDate, Done }

    fun bucket(t: TaskEntity, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone), now: Long = System.currentTimeMillis()): Bucket {
        if (t.done) return Bucket.Done
        val due = t.dueAt ?: return Bucket.NoDate
        val d = Instant.ofEpochMilli(due).atZone(zone)
        val day = d.toLocalDate()
        return when {
            day.isBefore(today) -> Bucket.Overdue
            day == today -> if (t.hasTime && due < now) Bucket.Overdue else Bucket.Today
            else -> Bucket.Upcoming
        }
    }
}
