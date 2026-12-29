package app.pixie.timesheet

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

object TsKind {
    const val WORK = "work"      // eigene Zeiten (Ausnahme)
    const val LEAVE = "leave"    // Urlaub
    const val ABSENT = "absent"  // zum Beispiel krank, 0 Stunden
    const val OPEN = "open"      // bewusst offen lassen
}

/** Einstellungen für den Normaltag. */
data class TsConfig(
    val start: LocalTime = LocalTime.of(8, 0),
    val pauseFrom: LocalTime = LocalTime.of(12, 30),
    val pauseTo: LocalTime = LocalTime.of(13, 0),
    val end: LocalTime = LocalTime.of(16, 0),
    /** Zählt Urlaub als normale Arbeitsstunden? */
    val leaveCounts: Boolean = true,
    /** Bundesland-Kürzel für Feiertage, leer = nur bundesweite. */
    val state: String = "",
) {
    val normalMinutes: Int get() = minutes(start, end)
}

fun minutes(a: LocalTime, b: LocalTime): Int = (java.time.Duration.between(a, b).toMinutes()).toInt().coerceAtLeast(0)

enum class RowType { Weekend, Normal, Exception, Leave, Absent, Open, Holiday }

class TsRow(
    val date: LocalDate,
    val type: RowType,
    val start: LocalTime?,
    val pauseFrom: LocalTime?,
    val pauseTo: LocalTime?,
    val end: LocalTime?,
    val minutes: Int,
    val note: String,
) {
    val isOpen get() = type == RowType.Open || type == RowType.Holiday
    val counts get() = minutes > 0
}

class TsOverrideData(val kind: String, val start: LocalTime?, val pauseFrom: LocalTime?, val pauseTo: LocalTime?, val end: LocalTime?, val note: String)

object Timesheet {
    /** Zeilen für jeden Tag des Monats. Wochenenden bleiben leer. Feiertage bleiben offen, bis du etwas sagst. */
    fun rows(ym: YearMonth, overrides: Map<LocalDate, TsOverrideData>, cfg: TsConfig): List<TsRow> {
        val holidays = Holidays.of(ym.year, cfg.state)
        return (1..ym.lengthOfMonth()).map { d ->
            val date = ym.atDay(d)
            val o = overrides[date]
            when {
                date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY -> TsRow(date, RowType.Weekend, null, null, null, null, 0, "")
                o != null -> when (o.kind) {
                    TsKind.OPEN -> TsRow(date, RowType.Open, null, null, null, null, 0, o.note)
                    TsKind.LEAVE -> TsRow(date, RowType.Leave, null, null, null, null, if (cfg.leaveCounts) cfg.normalMinutes else 0, o.note.ifBlank { "Urlaub" })
                    TsKind.ABSENT -> TsRow(date, RowType.Absent, null, null, null, null, 0, o.note.ifBlank { "Abwesend" })
                    else -> {
                        val s = o.start ?: cfg.start; val e = o.end ?: cfg.end
                        TsRow(date, RowType.Exception, s, o.pauseFrom ?: cfg.pauseFrom, o.pauseTo ?: cfg.pauseTo, e, minutes(s, e), o.note)
                    }
                }
                holidays.containsKey(date) -> TsRow(date, RowType.Holiday, null, null, null, null, 0, holidays[date].orEmpty())
                else -> TsRow(date, RowType.Normal, cfg.start, cfg.pauseFrom, cfg.pauseTo, cfg.end, cfg.normalMinutes, "")
            }
        }
    }

    fun totalMinutes(rows: List<TsRow>, upTo: LocalDate? = null): Int = rows.filter { upTo == null || !it.date.isAfter(upTo) }.sumOf { it.minutes }

    /** "8 Std.", "7,5 Std." */
    fun hours(minutes: Int): String {
        val h = minutes / 60; val m = minutes % 60
        val v = if (m == 0) "$h" else String.format(Locale.GERMANY, "%.1f", minutes / 60.0)
        return "$v Std."
    }

    /** Tage, nach denen Pixie fragen soll: Feiertage ohne deine Angabe. Bewusst offene Tage (z. B. Urlaub, der noch nicht feststeht) bleiben still. */
    fun askDays(rows: List<TsRow>): List<TsRow> = rows.filter { it.type == RowType.Holiday }

    private val fmt = DateTimeFormatter.ofPattern("HH:mm")
    fun time(t: LocalTime?): String = t?.format(fmt).orEmpty()

    fun parseTime(s: String?): LocalTime? {
        if (s.isNullOrBlank()) return null
        val m = Regex("^(\\d{1,2})[:.](\\d{2})$").matchEntire(s.trim()) ?: Regex("^(\\d{1,2})$").matchEntire(s.trim())?.let { return LocalTime.of(it.groupValues[1].toInt().coerceIn(0, 23), 0) } ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
        return if (h in 0..23 && mi in 0..59) LocalTime.of(h, mi) else null
    }

    /** Letzter Werktag des Monats (Montag bis Freitag, kein Feiertag). */
    fun lastWorkday(ym: YearMonth, state: String): LocalDate {
        val hol = Holidays.of(ym.year, state)
        var d = ym.atEndOfMonth()
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || hol.containsKey(d)) d = d.minusDays(1)
        return d
    }

    /** Erster Werktag des Monats (Montag bis Freitag, kein Feiertag). */
    fun firstWorkday(ym: YearMonth, state: String): LocalDate {
        val hol = Holidays.of(ym.year, state)
        var d = ym.atDay(1)
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || hol.containsKey(d)) d = d.plusDays(1)
        return d
    }

    fun monthName(ym: YearMonth): String = ym.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.GERMAN) + " " + ym.year
}

/** Deutsche Feiertage: bundesweit plus Bundesland. */
object Holidays {
    fun easter(year: Int): LocalDate {
        val a = year % 19; val b = year / 100; val c = year % 100
        val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30; val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31; val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    val states = listOf(
        "BW" to "Baden-Württemberg", "BY" to "Bayern", "BE" to "Berlin", "BB" to "Brandenburg", "HB" to "Bremen", "HH" to "Hamburg",
        "HE" to "Hessen", "MV" to "Mecklenburg-Vorpommern", "NI" to "Niedersachsen", "NW" to "Nordrhein-Westfalen", "RP" to "Rheinland-Pfalz",
        "SL" to "Saarland", "SN" to "Sachsen", "ST" to "Sachsen-Anhalt", "SH" to "Schleswig-Holstein", "TH" to "Thüringen",
    )

    fun of(year: Int, state: String): Map<LocalDate, String> {
        val e = easter(year)
        val m = LinkedHashMap<LocalDate, String>()
        m[LocalDate.of(year, 1, 1)] = "Neujahr"
        m[e.minusDays(2)] = "Karfreitag"
        m[e.plusDays(1)] = "Ostermontag"
        m[LocalDate.of(year, 5, 1)] = "Tag der Arbeit"
        m[e.plusDays(39)] = "Christi Himmelfahrt"
        m[e.plusDays(50)] = "Pfingstmontag"
        m[LocalDate.of(year, 10, 3)] = "Tag der Deutschen Einheit"
        m[LocalDate.of(year, 12, 25)] = "1. Weihnachtstag"
        m[LocalDate.of(year, 12, 26)] = "2. Weihnachtstag"
        val s = state.uppercase()
        if (s in listOf("BW", "BY", "ST")) m[LocalDate.of(year, 1, 6)] = "Heilige Drei Könige"
        if (s in listOf("BW", "BY", "HE", "NW", "RP", "SL")) m[e.plusDays(60)] = "Fronleichnam"
        if (s in listOf("BW", "BY", "NW", "RP", "SL")) m[LocalDate.of(year, 11, 1)] = "Allerheiligen"
        if (s in listOf("BB", "MV", "SN", "ST", "TH", "HB", "HH", "NI", "SH")) m[LocalDate.of(year, 10, 31)] = "Reformationstag"
        if (s == "BE" || s == "MV") m[LocalDate.of(year, 3, 8)] = "Internationaler Frauentag"
        if (s == "TH") m[LocalDate.of(year, 9, 20)] = "Weltkindertag"
        if (s == "SN") {
            var d = LocalDate.of(year, 11, 22)
            while (d.dayOfWeek != DayOfWeek.WEDNESDAY) d = d.minusDays(1)
            m[d] = "Buß- und Bettag"
        }
        if (s == "SL" || s == "BY") m[LocalDate.of(year, 8, 15)] = if (s == "SL") "Mariä Himmelfahrt" else "Mariä Himmelfahrt (je nach Ort)"
        return m
    }
}
