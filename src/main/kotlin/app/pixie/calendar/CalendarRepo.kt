package app.pixie.calendar

import android.content.Context

class CalEvent(
    val id: Long,
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val location: String,
    val calendar: String,
)

/** Ein Kalender ist am PC noch nicht angebunden. Alles meldet deshalb "kein Zugriff", und Pixie bietet Termine nicht an. */
@Suppress("UNUSED_PARAMETER")
class CalendarRepo(ctx: Context) {
    companion object {
        fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long) = aStart < bEnd && bStart < aEnd
    }

    fun canRead() = false
    fun canWrite() = false
    fun events(from: Long, to: Long): List<CalEvent> = emptyList()
    fun conflicts(start: Long, end: Long): List<CalEvent> = emptyList()
    fun insert(title: String, start: Long, end: Long, location: String?, description: String?): Long? = null
    fun update(eventId: Long, title: String?, start: Long?, end: Long?, location: String?): Boolean = false
    fun delete(eventId: Long): Boolean = false
    fun find(eventId: Long): CalEvent? = null
}
