package app.pixie.notify

import app.pixie.PixieApp
import app.pixie.ai.AgentJobs
import app.pixie.ai.AppJson
import app.pixie.autopilot.Autopilot
import app.pixie.data.Defaults
import app.pixie.data.LogKind
import app.pixie.data.MessageEntity
import app.pixie.data.Repeat
import app.pixie.data.TaskLogic
import app.pixie.timesheet.Timesheet
import app.pixie.util.runCatchingC

/** Was passiert, wenn ein Wecker klingelt. */
object Reminders {
    const val FIRE = "fire"
    const val SNOOZE_FIRE = "snooze_fire"
    const val DONE = "done"
    const val SNOOZE = "snooze"
    const val DIGEST = "digest"
    const val TIMESHEET = "timesheet"

    suspend fun handle(app: PixieApp, action: String, taskId: String) {
        val repo = app.repo
        when (action) {
            FIRE, SNOOZE_FIRE -> {
                val t = repo.tasks.get(taskId) ?: return
                if (t.done || !t.remind) return
                if (t.job) {
                    repo.addLog(LogKind.REMINDER, "Automatische Aufgabe startet: ${t.title}")
                    AgentJobs.enqueue(app, t.id)
                } else {
                    Notifier.showReminder(app, t)
                    repo.addLog(LogKind.REMINDER, "Erinnerung ausgelöst: ${t.title}")
                }
                // Wiederkehrende rücken sofort zum nächsten Termin vor, damit auch morgen wieder erinnert wird.
                if (action == FIRE && t.repeat != Repeat.NONE) {
                    TaskLogic.nextDue(t)?.let { repo.saveTask(t.copy(dueAt = it)) }
                }
                // Einmalige automatische Aufgaben gelten erst nach einem erfolgreichen Lauf als erledigt (macht der Worker).
            }
            DONE -> {
                val t = repo.tasks.get(taskId) ?: return
                // Wiederkehrende wurden schon beim Auslösen vorgerückt: hier nur bestätigen.
                if (t.repeat == Repeat.NONE) repo.completeTask(taskId)
                repo.addLog(LogKind.REMINDER, "Als erledigt markiert: ${t.title}")
            }
            SNOOZE -> {
                app.scheduler.snooze(taskId, 15)
                repo.tasks.get(taskId)?.let { repo.addLog(LogKind.REMINDER, "Erinnerung verschoben (15 Minuten): ${it.title}") }
            }
            DIGEST -> {
                // Nächsten Tag zuerst planen, dann die KI-Übersicht als eigenen Arbeitsauftrag erstellen (dauert länger als ein Empfänger darf).
                app.scheduler.scheduleDigest(app.prefs.digestEnabled.value, app.prefs.digestTime.value)
                Autopilot.enqueueMorning(app)
            }
            TIMESHEET -> {
                if (app.prefs.tsAuto.value) {
                    val today = java.time.LocalDate.now()
                    if (today.dayOfWeek != java.time.DayOfWeek.SATURDAY && today.dayOfWeek != java.time.DayOfWeek.SUNDAY) {
                        val ym = java.time.YearMonth.from(today)
                        val result = runCatchingC { app.timesheet.pdf(ym) }
                        val entry = result.getOrNull()
                        if (entry == null) {
                            val noTemplate = result.exceptionOrNull() is app.pixie.timesheet.NoTemplateException
                            repo.addLog(LogKind.SYSTEM, if (noTemplate) "Stundenzettel: keine Vorlage gespeichert" else "Stundenzettel konnte nicht aktualisiert werden: ${result.exceptionOrNull()?.message ?: "?"}", "fehler")
                            val (fr, lastDay) = app.timesheet.isNotifyDay(today)
                            if (fr || lastDay || !noTemplate) {
                                val msg = if (noTemplate) "Ich kann den Stundenzettel nicht ausfüllen, weil mir deine Vorlage fehlt. Schick mir die PDF einmal hier im Chat." else "Das Aktualisieren des Stundenzettels hat nicht geklappt: ${result.exceptionOrNull()?.message ?: "unbekannter Fehler"}. Ich versuche es morgen wieder."
                                repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", msg, provider = "Stundenzettel", createdAt = System.currentTimeMillis()))
                                Notifier.showSimple(app, "Stundenzettel", msg.take(110))
                            }
                        } else {
                            repo.addLog(LogKind.TOOL, "Stundenzettel aktualisiert: ${Timesheet.monthName(ym)}")
                            val (friday, last) = app.timesheet.isNotifyDay(today)
                            if (friday || last) {
                                val rows = app.timesheet.rows(ym)
                                val text = buildString {
                                    append(if (last) "Der Monats-Stundenzettel für ${Timesheet.monthName(ym)} ist fertig zum Prüfen und Unterschreiben: ${Timesheet.hours(Timesheet.totalMinutes(rows))}." else "Stand ${Timesheet.monthName(ym)}: bisher ${Timesheet.hours(Timesheet.totalMinutes(rows, today))}.")
                                    Timesheet.askDays(rows).takeIf { it.isNotEmpty() }?.let { d -> append(" Offen: " + d.joinToString(", ") { it.date.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.")) + " (" + it.note + ")" } + ". Sag mir im Chat, wie ich sie eintragen soll.") }
                                }
                                Notifier.showTimesheet(app, if (last) "Stundenzettel zum Unterschreiben" else "Stundenzettel", text, entry)
                                repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", text, provider = "Stundenzettel", attachmentsJson = AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), listOf(entry)), createdAt = System.currentTimeMillis()))
                                if (last) app.prefs.setAutopilotState("ts_final_$ym", "1")
                            }
                            // Neuer Monat: Am ersten Werktag beginnt ein neuer Zettel aus der gespeicherten Vorlage (die PDF ist oben schon entstanden).
                            // Die Person bekommt dazu nur eine Nachricht mit den Feiertagsfragen, die PDF selbst weiter nur freitags und am letzten Werktag.
                            val state = app.prefs.tsState.value
                            if (Timesheet.firstWorkday(ym, state) == today && app.prefs.autopilotState("ts_start_$ym").isEmpty()) {
                                app.prefs.setAutopilotState("ts_start_$ym", "1")
                                val rows = app.timesheet.rows(ym)
                                val ask = Timesheet.askDays(rows)
                                val msg = buildString {
                                    append("Neuer Monat: Ich habe den Stundenzettel für ${Timesheet.monthName(ym)} aus deiner Vorlage angelegt (Montag bis Freitag normal, Wochenenden leer).")
                                    if (ask.isNotEmpty()) append(" Feiertage, die ich offen gelassen habe: " + ask.joinToString(", ") { it.date.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.")) + " (" + it.note + ")" } + ". Soll ich sie als frei, als Urlaub oder anders eintragen?")
                                    else append(" In diesem Monat gibt es keine Feiertage.")
                                    append(" Weicht ein Tag ab (später angefangen, früher gegangen, andere Pause), sag es mir einfach.")
                                }
                                repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", msg, provider = "Stundenzettel", createdAt = System.currentTimeMillis()))
                                runCatchingC { app.timesheet.noteMonthStart(ym, msg) }
                                // Falls der Monats-Zettel des Vormonats am letzten Werktag nicht kam (PC war aus), kommt er jetzt nachgereicht.
                                val prev = ym.minusMonths(1)
                                if (app.prefs.autopilotState("ts_final_$prev").isEmpty()) {
                                    val old = runCatchingC { app.timesheet.pdf(prev) }.getOrNull()
                                    if (old != null) {
                                        val t2 = "Nachgereicht: Der Stundenzettel für ${Timesheet.monthName(prev)} ist fertig zum Prüfen und Unterschreiben (${Timesheet.hours(Timesheet.totalMinutes(app.timesheet.rows(prev)))})."
                                        Notifier.showTimesheet(app, "Stundenzettel zum Unterschreiben", t2, old)
                                        repo.addMessage(MessageEntity(repo.newId(), Defaults.MAIN_ID, "assistant", t2, provider = "Stundenzettel", attachmentsJson = AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), listOf(old)), createdAt = System.currentTimeMillis() + 1))
                                        app.prefs.setAutopilotState("ts_final_$prev", "1")
                                    }
                                }
                            }
                        }
                    }
                    app.scheduler.scheduleTimesheet(true)
                }
            }
        }
    }
}
