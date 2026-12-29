package app.pixie.timesheet

import app.pixie.util.logged
import app.pixie.util.runCatchingC

import app.pixie.PixieApp
import app.pixie.data.Tracking
import app.pixie.data.LogKind
import app.pixie.data.TsOverrideEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Verbindet Einstellungen, Ausnahmen und PDF. Alle Zahlen kommen aus [Timesheet], nicht aus einer KI. */
class TimesheetService(private val app: PixieApp) {
    fun config(): TsConfig {
        val t = app.prefs.tsTimes.value.split('|').map { Timesheet.parseTime(it) }
        val d = TsConfig()
        return TsConfig(
            start = t.getOrNull(0) ?: d.start, pauseFrom = t.getOrNull(1) ?: d.pauseFrom, pauseTo = t.getOrNull(2) ?: d.pauseTo, end = t.getOrNull(3) ?: d.end,
            leaveCounts = app.prefs.tsLeaveCounts.value, state = app.prefs.tsState.value,
        )
    }

    fun toData(e: TsOverrideEntity) = TsOverrideData(e.kind, Timesheet.parseTime(e.start), Timesheet.parseTime(e.pauseFrom), Timesheet.parseTime(e.pauseTo), Timesheet.parseTime(e.end), e.note)

    suspend fun rows(ym: YearMonth): List<TsRow> {
        val map = app.repo.timesheet.getAll().mapNotNull { e -> runCatchingC { LocalDate.parse(e.date) to toData(e) }.getOrNull() }.toMap()
        return Timesheet.rows(ym, map, config())
    }

    suspend fun save(date: LocalDate, kind: String?, start: String?, pauseFrom: String?, pauseTo: String?, end: String?, note: String) {
        if (kind == null || kind == "normal") app.repo.timesheet.delete(date.toString())
        else app.repo.timesheet.upsert(TsOverrideEntity(date.toString(), kind, start?.takeIf { it.isNotBlank() }, pauseFrom?.takeIf { it.isNotBlank() }, pauseTo?.takeIf { it.isNotBlank() }, end?.takeIf { it.isNotBlank() }, note.trim()))
        app.repo.addLog(LogKind.TOOL, "Stundenzettel: ${date.format(DateTimeFormatter.ofPattern("dd.MM."))} ${kind ?: "normal"}${if (note.isNotBlank()) " ($note)" else ""}")
        runCatchingC { track("Ausnahme ${date.format(DateTimeFormatter.ofPattern("dd.MM."))} eingetragen", "${kind ?: "normal"}${if (note.isNotBlank()) ": $note" else ""}", emptyList()) }.logged("Ziel Stundenzettel pflegen")
    }

    /** Erstellt (oder aktualisiert) die PDF des Monats und gibt den Anhangs-Eintrag zurück. */
    suspend fun pdf(ym: YearMonth): String {
        val r = rows(ym)
        if (!TemplatePdf.hasTemplate(app)) throw NoTemplateException()
        val entry = TemplatePdf.fill(app, ym, r, app.prefs.tsName.value) ?: throw TemplateUnreadableException()
        runCatchingC { track("Stundenzettel ${Timesheet.monthName(ym)} aktualisiert", summary(ym), listOf(entry)) }.logged("Ziel Stundenzettel pflegen")
        return entry
    }

    /** Das Ziel "Stundenzettel" legt Pixie selbst an und pflegt den Verlauf, ohne dass die Person etwas einträgt. */
    internal suspend fun track(title: String, text: String, files: List<String>) {
        val g = Tracking.ensure(app.repo, Tracking.TIMESHEET_TITLE,
            "Pixie füllt den FSJ/BFD-Stundenzettel an Werktagen aus (normal 8:00–16:00 Uhr, Pause 12:30–13:00, 8 Std.), Wochenenden bleiben leer, Ausnahmen werden berücksichtigt. Die PDF kommt freitags und am letzten Werktag des Monats zum Prüfen und Unterschreiben.")
        Tracking.log(app.repo, g.id, title, text, files, status = text.lineSequence().firstOrNull()?.take(180))
    }

    fun hasTemplate() = TemplatePdf.hasTemplate(app)

    /** Trägt den Monatsbeginn im Ziel "Stundenzettel" ein (Verlauf). */
    suspend fun noteMonthStart(ym: YearMonth, text: String) = track("Neuer Monat: ${Timesheet.monthName(ym)} angelegt", text, emptyList())

    suspend fun summary(ym: YearMonth, today: LocalDate = LocalDate.now()): String {
        val rows = rows(ym)
        val sofar = Timesheet.totalMinutes(rows, today)
        val total = Timesheet.totalMinutes(rows)
        val ask = Timesheet.askDays(rows)
        val ex = rows.filter { it.type == RowType.Exception || it.type == RowType.Leave || it.type == RowType.Absent || it.type == RowType.Open }
        val f = DateTimeFormatter.ofPattern("dd.MM.")
        return buildString {
            appendLine("${Timesheet.monthName(ym)}: bis heute ${Timesheet.hours(sofar)}, ganzer Monat (bei normalem Verlauf) ${Timesheet.hours(total)}.")
            if (ex.isNotEmpty()) appendLine("Besonderheiten: " + ex.joinToString("; ") { "${it.date.format(f)} ${when (it.type) { RowType.Exception -> "${Timesheet.time(it.start)}–${Timesheet.time(it.end)} ${Timesheet.hours(it.minutes)}"; RowType.Leave -> "Urlaub"; RowType.Absent -> "abwesend"; else -> "offen" }}${if (it.note.isNotBlank() && it.type == RowType.Exception) " (${it.note})" else ""}" })
            if (ask.isNotEmpty()) appendLine("Feiertage, die noch offen sind und eine Angabe brauchen: " + ask.joinToString(", ") { "${it.date.format(f)} (${it.note})" })
        }.trim()
    }

    fun isNotifyDay(today: LocalDate): Pair<Boolean, Boolean> {
        val ym = YearMonth.from(today)
        val friday = today.dayOfWeek == java.time.DayOfWeek.FRIDAY
        val last = Timesheet.lastWorkday(ym, config().state) == today
        return friday to last
    }
}

/** Es gibt noch keine gespeicherte Vorlage: Pixie liefert nie eine eigene Tabelle, die von der Vorlage der Person abweicht. */
class NoTemplateException : Exception("Noch keine Vorlage gespeichert")
class TemplateUnreadableException : Exception("Die Tabelle in der Vorlage wurde nicht erkannt")
