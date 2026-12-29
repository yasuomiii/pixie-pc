package app.pixie

import app.pixie.timesheet.*
import org.junit.Assert.*
import kotlinx.serialization.json.put
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

class Stage8Test {
    @Test fun holidays2026() {
        val h = Holidays.of(2026, "")
        assertTrue(h.containsKey(LocalDate.of(2026, 4, 3)))
        assertTrue(h.containsKey(LocalDate.of(2026, 4, 6)))
        assertTrue(h.containsKey(LocalDate.of(2026, 5, 14)))
        assertTrue(h.containsKey(LocalDate.of(2026, 5, 25)))
        assertTrue(h.containsKey(LocalDate.of(2026, 12, 25)))
    }

    @Test fun decemberTotals() {
        val t = { h: Int, m: Int -> LocalTime.of(h, m) }
        val ov = mapOf(
            LocalDate.of(2026, 12, 7) to TsOverrideData(TsKind.WORK, t(9, 0), t(12, 30), t(13, 0), t(16, 0), "Verschlafen"),
            LocalDate.of(2026, 12, 9) to TsOverrideData(TsKind.WORK, t(8, 0), t(12, 23), t(12, 53), t(16, 0), ""),
            LocalDate.of(2026, 12, 11) to TsOverrideData(TsKind.WORK, t(8, 0), t(12, 20), t(12, 50), t(16, 0), ""),
        )
        val rows = Timesheet.rows(YearMonth.of(2026, 12), ov, TsConfig())
        // 12 Werktage bis 16.12. (1-4,7-11,14-16) = 12; 11 * 8 + 7 = 95
        assertEquals(95 * 60, Timesheet.totalMinutes(rows, LocalDate.of(2026, 12, 16)))
        val weekend = rows.first { it.date == LocalDate.of(2026, 12, 5) }
        assertEquals(RowType.Weekend, weekend.type)
        assertEquals(RowType.Holiday, rows.first { it.date == LocalDate.of(2026, 12, 25) }.type)
        assertEquals("95 Std.", Timesheet.hours(95 * 60))
        assertEquals("7,5 Std.", Timesheet.hours(450))
    }

    @Test fun lastWorkday() {
        assertEquals(LocalDate.of(2026, 12, 31), Timesheet.lastWorkday(YearMonth.of(2026, 12), ""))
        assertEquals(LocalDate.of(2026, 11, 30), Timesheet.lastWorkday(YearMonth.of(2026, 11), ""))
    }
}

class DocFormatsTest {
    private fun names(b: ByteArray) = java.util.zip.ZipInputStream(b.inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }

    @Test fun docxRoundTrip() {
        val b = app.pixie.ai.DocFormats.docx("Bericht", "# Teil 1\nHallo **Welt** & Co\n- Punkt A\n- Punkt B\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertTrue("word/document.xml" in names(b))
        val t = app.pixie.ai.DocFormats.readOffice("docx", b.inputStream())!!
        assertTrue(t.contains("Bericht")); assertTrue(t.contains("Hallo Welt & Co")); assertTrue(t.contains("Punkt B"))
    }

    @Test fun xlsxRoundTripAndFormula() {
        val b = app.pixie.ai.DocFormats.xlsx("Budget", "Posten;Betrag\nMiete;500\nStrom;45,5\n=Summe;=SUM(B2:B3)")
        val t = app.pixie.ai.DocFormats.readOffice("xlsx", b.inputStream())!!
        assertTrue(t, t.contains("Miete ; 500")); assertTrue(t.contains("45.5")); assertTrue(t.contains("=SUM(B2:B3)"))
        assertEquals("AA", app.pixie.ai.DocFormats.colName(26))
        assertFalse(app.pixie.ai.DocFormats.isPlainNumber("0123"))
    }

    @Test fun pptxSlides() {
        val b = app.pixie.ai.DocFormats.pptx("Titel", "Willkommen\nUntertitel\n---\nPunkte\n- eins\n- zwei")
        assertTrue(names(b).containsAll(listOf("ppt/presentation.xml", "ppt/slides/slide1.xml", "ppt/slides/slide2.xml")))
        val t = app.pixie.ai.DocFormats.readOffice("pptx", b.inputStream())!!
        assertTrue(t, t.contains("Folie 2") && t.contains("zwei"))
    }

    @Test fun allPartsAreWellFormedXml() {
        val files = listOf(
            app.pixie.ai.DocFormats.docx("T", "# H\ntext\n- a\n| x | y |\n| 1 | 2 |"),
            app.pixie.ai.DocFormats.xlsx("T", "a;b\n1;2\n=SUM(A2:B2);x & y"),
            app.pixie.ai.DocFormats.pptx("T", "A\nB\n---\nC\n- d"),
        )
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        for (b in files) java.util.zip.ZipInputStream(b.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { f.newDocumentBuilder().parse(java.io.ByteArrayInputStream(z.readBytes())); e = z.nextEntry }
        }
    }

    @Test fun weekdaysRepeat() {
        val fri = java.time.ZonedDateTime.of(2026, 12, 18, 17, 0, 0, 0, java.time.ZoneId.systemDefault())
        val t = app.pixie.data.TaskEntity("x", "t", "", fri.toInstant().toEpochMilli(), true, app.pixie.data.Repeat.WEEKDAYS, createdAt = 0)
        val next = app.pixie.data.TaskLogic.nextDue(t, now = fri.toInstant().toEpochMilli())!!
        assertEquals(java.time.DayOfWeek.MONDAY, java.time.Instant.ofEpochMilli(next).atZone(java.time.ZoneId.systemDefault()).dayOfWeek)
    }
}

class UnfinishedTest {
    private val u = app.pixie.ai.Unfinished
    @Test fun detects() {
        assertTrue(u.check("Alles klar, ich erstelle jetzt die Excel-Datei für dich.", false))
        assertFalse(u.check("Ich habe die Daten. Soll ich daraus eine PDF machen?", false))
        assertFalse(u.check("Ich schicke jetzt die E-Mail ab.", false))
        assertTrue(u.check("", true))
        assertFalse(u.check("Hier ist deine Datei. Sie enthält 12 Zeilen.", true))
        assertFalse(u.check("Soll ich dir ein Word oder eine PDF machen?", false))
        assertFalse(u.check("Für welchen Monat?", false))
    }
}

class Stage9Test {
    private fun tool(n: String) = app.pixie.ai.ToolDef(n, "x", kotlinx.serialization.json.JsonObject(emptyMap()))

    @Test fun toolNamesAreUnique() {
        val names = app.pixie.ai.Tools.chat.map { it.name }
        assertEquals(names.distinct().size, names.size)
        assertTrue(names.containsAll(listOf("update_note", "delete_task", "assign_to_project", "set_setting", "update_event", "suggest_ideas", "save_persona", "clear_conversation")))
    }

    @Test fun toolGroupsSendMatchingGroupAndCoreAlways() {
        val all = app.pixie.ai.Tools.chat
        val core = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Wie wird das Wetter morgen?"))).map { it.name }
        assertTrue(core.containsAll(listOf("watch_page", "list_watches", "stop_watch", "create_note", "create_task", "remember", "web_search")))
        assertFalse("pdf_fill_form" in core)
        assertFalse("set_setting" in core)
        val settings = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Stell die App auf dunkel um"))).map { it.name }
        assertTrue("set_setting" in settings)
        val proj = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Ordne die Notiz dem Projekt Umzug zu"))).map { it.name }
        assertTrue(proj.containsAll(listOf("assign_to_project", "update_note")))
        val ev = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Verschieb meinen Termin morgen"))).map { it.name }
        assertTrue(ev.containsAll(listOf("update_event", "delete_event")))
        assertTrue(app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Fülle die PDF aus"))).any { it.name == "pdf_fill_form" })
        // Beschreibungen sind gekürzt
        assertTrue(app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Erstelle eine Excel"))).all { it.description.length <= 200 })
    }

    @Test fun geminiModelPickIsDynamic() {
        val json = """{"models":[
          {"name":"models/gemini-3.5-flash","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-2.5-flash-image","supportedGenerationMethods":["generateContent"]},
          {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
          {"name":"models/gemini-3.5-flash-preview-09-2026","supportedGenerationMethods":["generateContent"]}]}"""
        assertEquals(listOf("gemini-3.5-flash", "gemini-2.5-flash", "gemini-3.5-flash-lite"), app.pixie.ai.GeminiModels.pick(json))
        assertTrue(app.pixie.ai.GeminiModels.pick("kaputt").isEmpty())
    }

    @Test fun toolRulesNeverCutWhenShrinking() {
        val tools = app.pixie.local.Gemma.TOOLS_MARK + "WERKZEUGREGELN-ANFANG " + "x".repeat(3000) + " WERKZEUGREGELN-ENDE"
        val base = "Allgemeiner Text. ".repeat(400)
        val turns = listOf(app.pixie.ai.Turn("user", "Hallo ".repeat(300)))
        // winziges Budget, trotzdem darf es keine Endlosschleife geben und die Regeln bleiben ganz
        val p = app.pixie.local.Gemma.trimToFit(base + tools, turns) { it.length < 2000 }
        assertTrue(p.contains("WERKZEUGREGELN-ANFANG") && p.contains("WERKZEUGREGELN-ENDE"))
        val s = app.pixie.local.Gemma.shrinkSystem(base + tools, 1500)
        assertTrue(s.contains("WERKZEUGREGELN-ENDE"))
    }

    @Test fun compactForLocalIsSmallAndConsistent() {
        val sys = app.pixie.ai.Prompt.system("Pixie", null, false, false)
        val withTools = app.pixie.ai.Prompt.compactForLocal(sys, true)
        val without = app.pixie.ai.Prompt.compactForLocal(sys, false)
        assertTrue(withTools.length < 1900)
        assertFalse(withTools.contains("ohne Werkzeuge"))
        assertTrue(without.contains("keine Werkzeuge"))
        assertFalse(withTools.contains("create_note"))
    }

    @Test fun ioErrorsAreDistinguished() {
        assertEquals(app.pixie.ai.ErrorKind.Dns, app.pixie.ai.Http.mapIo(java.net.UnknownHostException("x")).kind)
        assertEquals(app.pixie.ai.ErrorKind.Timeout, app.pixie.ai.Http.mapIo(java.net.SocketTimeoutException("x")).kind)
        assertEquals(app.pixie.ai.ErrorKind.Dropped, app.pixie.ai.Http.mapIo(java.io.IOException("Connection reset")).kind)
    }

    @Test fun imageMimeIsDetected() {
        val f = java.io.File.createTempFile("img", ".bin")
        f.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 0, 0, 0, 0, 0, 0))
        assertEquals("image/png", app.pixie.ai.imageMime(f.absolutePath))
        f.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0))
        assertEquals("image/jpeg", app.pixie.ai.imageMime(f.absolutePath))
        f.delete()
    }

    @Test fun cancellationIsNotSwallowed() {
        var thrown = false
        try { app.pixie.util.runCatchingC { throw kotlin.coroutines.cancellation.CancellationException("stop") } } catch (e: kotlin.coroutines.cancellation.CancellationException) { thrown = true }
        assertTrue(thrown)
        assertTrue(app.pixie.util.runCatchingC { error("x") }.isFailure)
    }
}

class Stage10Test {
    private fun run(pieces: List<String>): String {
        val sb = StringBuilder()
        val f = app.pixie.local.LocalTools.StreamFilter { sb.append(it) }
        pieces.forEach { f.push(it) }; f.finish()
        return sb.toString()
    }

    @Test fun toolCallNeverVisibleEvenMidText() {
        assertEquals("Moment. ", run(listOf("Moment. <<TOOL {\"name\":\"x\",", "\"args\":{}}>>")))
        assertEquals("Hallo", run(listOf("Hal", "lo<<TO", "OL {\"name\":\"x\"}")))
        assertEquals("A B", run(listOf("A <<TOOL {\"name\":\"x\"}>> ", " B")))
        assertEquals("Ein << Operator", run(listOf("Ein << Operator")))
        assertEquals("", run(listOf("<<TOOL {\"name\":\"nie geschlossen")))
        assertEquals("Fertig <", run(listOf("Fertig <")))
    }

    @Test fun brokenJsonIsRepaired() {
        val p = app.pixie.local.LocalTools::parseDetailed
        assertEquals("create_note", p("<<TOOL {\"name\":\"create_note\",\"args\":{\"title\":\"A\"\n\"body\":\"B\"}}>>").call?.name)
        assertEquals("x", p("<<TOOL {\"name\" \"x\", \"args\":{}}>>").call?.name)
        assertEquals("x", p("<<TOOL {\"name\":\"x\",\"args\":{\"a\":\"b\"},}>>").call?.name)
        assertEquals("x", p("<<TOOL {\"name\":\"x\",\"args\":{\"a\":\"b\"}").call?.name)
        assertEquals("x", p("<<TOOL {'name':'x','args':{}}>>").call?.name)
        val bad = p("<<TOOL {{{ kaputt >>")
        assertNull(bad.call); assertNotNull(bad.error)
        assertNull(p("Nur Text").call); assertNull(p("Nur Text").error)
    }

    @Test fun aliasesAreMapped() {
        val def = app.pixie.ai.Tools.createDocument
        val args = kotlinx.serialization.json.buildJsonObject {
            put("file_name", "Bericht"); put("file_type", "docx"); put("text", "Inhalt")
        }
        val n = app.pixie.local.LocalTools.normalizeArgs(def, args)
        assertEquals("Bericht", (n["filename"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("docx", (n["format"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("Inhalt", (n["content"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test fun placeholderDocumentsAreRejected() {
        val d = app.pixie.ai.DocTools
        assertTrue(d.isPlaceholder("[Hier wird die PDF bereitgestellt]"))
        assertTrue(d.isPlaceholder("Hier wird gleich die Datei bereitgestellt."))
        assertTrue(d.isPlaceholder("[Inhalt]"))
        assertFalse(d.isPlaceholder("# Packliste\n- Zahnbürste\n- Ladekabel\n- Jacke"))
    }

    @Test fun doneClaimsAreDetectedAndFailuresRecognized() {
        val u = app.pixie.ai.Unfinished
        assertTrue(u.claimsDone("Ich habe die Datei erstellt und angehängt."))
        assertTrue(u.claimsDone("Als Notiz gespeichert."))
        assertFalse(u.claimsDone("Hier ist eine Zusammenfassung der Seite."))
        assertTrue(u.looksFailed("Kein Titel."))
        assertTrue(u.looksFailed("Abgelehnt: create_document ..."))
        assertFalse(u.looksFailed("Gemerkt."))
    }
}

class Stage11Test {
    @Test fun menuEntriesAreComplete() {
        assertEquals(listOf("Einstellungen", "Personas", "Zusatzmodule", "Companion"), app.pixie.ui.screens.MenuEntries.settingsGroup)
        assertEquals(listOf("Gespräche", "Freigaben", "Gedächtnis", "Notizen", "Projekte", "Kalender", "Aktivität"), app.pixie.ui.screens.MenuEntries.libraryGroup)
    }

    @Test fun hubSourceActuallyBuildsEveryMenuEntry() {
        // Schützt davor, dass Zeilen im Menü still verschwinden: jeder Titel muss im Quelltext als Eintrag vorkommen.
        val src = java.io.File("src/main/java/app/pixie/ui/screens/Hub.kt").readText()
        (app.pixie.ui.screens.MenuEntries.settingsGroup + app.pixie.ui.screens.MenuEntries.libraryGroup).forEach { t -> assertTrue("Eintrag fehlt: $t", src.contains("Row2(PIcon") && src.contains("\"$t\", ")) }
    }

    @Test fun toolSchemasAreAcceptedByGemini() {
        app.pixie.ai.Tools.chat.forEach { t ->
            val c = app.pixie.ai.ToolSchema.clean(t.params)
            if (c != null) {
                val props = (c["properties"] as kotlinx.serialization.json.JsonObject)
                assertTrue("${t.name}: leere properties", props.isNotEmpty())
                (c["required"] as? kotlinx.serialization.json.JsonArray)?.forEach { r -> assertTrue("${t.name}: required ${r} fehlt", (r as kotlinx.serialization.json.JsonPrimitive).content in props.keys) }
            }
        }
        assertNull(app.pixie.ai.ToolSchema.clean(app.pixie.ai.Tools.datetime.params))
    }

    @Test fun exportDenialsAreCaught() {
        val u = app.pixie.ai.Unfinished
        assertTrue(u.deniesExport("Leider fehlt mir das Werkzeug zum Exportieren einer PDF."))
        assertTrue(u.deniesExport("Ich kann dir keine PDF senden."))
        assertTrue(u.deniesExport("Dafür habe ich keine Möglichkeit, die Datei zu erstellen."))
        assertFalse(u.deniesExport("Hier ist deine PDF, sie hängt an dieser Nachricht."))
    }

    @Test fun fileWordsAlwaysBringCreationTools() {
        val all = app.pixie.ai.Tools.chat
        val n = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Schick mir die PDF"))).map { it.name }
        assertTrue(n.containsAll(listOf("create_document", "timesheet_pdf")))
        val local = app.pixie.local.LocalTools.select("Schick mir den Zettel als PDF", all).map { it.name }
        assertTrue(local.containsAll(listOf("timesheet_pdf", "create_document")))
        val edit = app.pixie.local.LocalTools.select("Füll die angehängte PDF aus", all).map { it.name }
        assertTrue(edit.containsAll(listOf("pdf_info", "pdf_fill_form")))
    }
}

class Stage12Test {
    @Test fun timesheetWishIsRecognized() {
        val u = app.pixie.ai.Unfinished
        assertTrue(u.wantsTimesheetPdf("Schick mir den Stundenzettel als PDF"))
        assertTrue(u.wantsTimesheetPdf("Exportiere meinen Zettel"))
        assertFalse(u.wantsTimesheetPdf("Wie viele Stunden habe ich diese Woche?"))
        assertFalse(u.wantsTimesheetPdf("Schick mir eine Packliste als PDF"))
    }

    @Test fun localInstructionsContainExamples() {
        val all = app.pixie.ai.Tools.chat
        val sel = app.pixie.local.LocalTools.select("Exportiere den Stundenzettel als PDF", all)
        val text = app.pixie.local.LocalTools.instructions(sel)
        assertTrue(text.contains("timesheet_pdf"))
        assertTrue(text.contains("kein extra Exportieren"))
    }
}

class Stage13Test {
    @Test fun relativeTimes() {
        val now = 1_000_000_000_000L
        val t = app.pixie.ai.Tools
        assertEquals(now + 10 * 60_000L, t.parseRelative("in 10 Minuten", now))
        assertEquals(now + 10 * 60_000L, t.parseRelative("+10m", now))
        assertEquals(now + 2 * 3_600_000L, t.parseRelative("in 2 Stunden", now))
        assertEquals(now + 3 * 86_400_000L, t.parseRelative("nach 3 Tagen", now))
        assertNull(t.parseRelative("2026-12-17T10:20", now))
        assertNotNull(t.parseDue("in 5 Minuten").first)
        assertNotNull(t.parseDue("2026-12-17T10:20").first)
        assertNull(t.parseDue("bald").first)
    }

    @Test fun emptyPromisesAreCaught() {
        val u = app.pixie.ai.Unfinished
        assertTrue(u.promisesLater("Alles klar, ich melde mich in 10 Minuten bei dir."))
        assertTrue(u.promisesLater("Okay, ich antworte dir gleich nochmal."))
        assertFalse(u.promisesLater("Hier ist die Antwort auf deine Frage."))
        assertTrue(u.wantsLater("Antworte mal in 10 Minuten"))
        assertTrue(u.wantsLater("Erinner mich morgen daran"))
        assertFalse(u.wantsLater("Wie spät ist es?"))
    }
}

class Stage14Test {
    @Test fun memoryPlanParsing() {
        val p = app.pixie.ai.MemoryAutopilot.parse("Klar: {\"remember\":[{\"text\":\"Mag Kaffee ohne Zucker\",\"kind\":\"preference\"},{\"text\":\"ab\"}],\"forget\":[\"abcd1234\"]}")!!
        assertEquals(1, p.remember.size)
        assertEquals("preference", p.remember[0].second)
        assertEquals(listOf("abcd1234"), p.forget)
        assertTrue(app.pixie.ai.MemoryAutopilot.parse("{\"remember\":[],\"forget\":[]}")!!.remember.isEmpty())
        assertNull(app.pixie.ai.MemoryAutopilot.parse("nichts"))
    }
}

class Stage15Test {
    private fun ev(id: Long, title: String, start: Long, end: Long, allDay: Boolean = false) = app.pixie.calendar.CalEvent(id, title, start, end, allDay, "", "")
    private fun task(id: String, due: Long?, done: Boolean = false, goal: String? = null, doneAt: Long? = null, hasTime: Boolean = true) =
        app.pixie.data.TaskEntity(id, "T$id", dueAt = due, hasTime = hasTime, done = done, doneAt = doneAt, goalId = goal, createdAt = 0)

    @Test fun quietHours() {
        val q = app.pixie.autopilot.Quiet
        assertTrue(q.isQuiet(23 * 60, 22 * 60, 7 * 60)); assertTrue(q.isQuiet(3 * 60, 22 * 60, 7 * 60))
        assertFalse(q.isQuiet(12 * 60, 22 * 60, 7 * 60)); assertFalse(q.isQuiet(7 * 60, 22 * 60, 7 * 60))
        assertTrue(q.isQuiet(13 * 60, 12 * 60, 14 * 60)); assertFalse(q.isQuiet(1, 5, 5))
    }

    @Test fun snapshotFindsConflictsOverdueAndStalledGoals() {
        val now = 10_000_000_000L; val h = 3_600_000L; val day = 24 * h
        val events = listOf(ev(1, "Zahnarzt", now + h, now + 2 * h), ev(2, "Meeting", now + h + 30 * 60_000L, now + 3 * h), ev(3, "Später", now + 5 * h, now + 6 * h))
        val goal = app.pixie.data.GoalEntity("g1", "Laufen", createdAt = now - 10 * day)
        val tasks = listOf(task("a", now - 2 * day), task("b", now + 3 * h), task("s1", now + day, goal = "g1"), task("s2", null, done = true, goal = "g1", doneAt = now - 9 * day), task("j", now - day).copy(job = true))
        val s = app.pixie.autopilot.Snapshot.build(events, tasks, listOf(goal), now)
        assertEquals(1, s.conflicts.size)
        assertEquals(listOf("a"), s.overdue.map { it.id })     // die automatische Aufgabe zählt nicht
        assertEquals(listOf("b", "s1"), s.dueSoon.map { it.id })
        assertEquals(1, s.stalled.size); assertTrue(s.stalled[0].daysIdle >= 9)
        assertTrue(s.urgent)                                    // Kollision beginnt in einer Stunde
        assertFalse(s.isEmpty())
        assertTrue(app.pixie.autopilot.Snapshot.build(emptyList(), emptyList(), emptyList(), now).isEmpty())
        assertEquals(s.fingerprint(), app.pixie.autopilot.Snapshot.build(events, tasks, listOf(goal), now + 60_000).fingerprint())
    }

    @Test fun freeWindowsAndSentLog() {
        val zone = java.time.ZoneId.systemDefault()
        val day = java.time.LocalDate.of(2026, 12, 18)
        fun ms(h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        val free = app.pixie.autopilot.Snapshot.freeWindows(listOf(ev(1, "A", ms(9), ms(12)), ev(2, "B", ms(13), ms(14))), ms(7), zone)
        assertTrue(free, free.contains("12:00–13:00") && free.contains("14:00–20:00"))
        val log = app.pixie.autopilot.SentLog
        var l = listOf<app.pixie.autopilot.SentNote>()
        val now = ms(12)
        repeat(3) { l = log.add(l, app.pixie.autopilot.SentNote("k$it", now), now) }
        assertEquals(3, log.shownToday(l, now, zone)); assertTrue(log.seen(l, "k1", now + 1000))
        assertFalse(log.seen(l, "k1", now + 25 * 3_600_000L))
        l = log.add(l, app.pixie.autopilot.SentNote("u", now, urgent = true), now)
        assertEquals(3, log.shownToday(l, now, zone))           // dringende zählen nicht zum Limit
        assertEquals(l.size, log.parse(log.encode(l)).size)
    }

    @Test fun patternsDetectRepeatedWeeklyRequestAndRespectDecline() {
        val p = app.pixie.autopilot.Patterns
        val zone = java.time.ZoneId.systemDefault()
        val mon = java.time.LocalDate.of(2026, 11, 2)   // Montag
        fun m(w: Int) = app.pixie.autopilot.Patterns.Msg(mon.plusWeeks(w.toLong()).atTime(9, 5).atZone(zone).toInstant().toEpochMilli(), "Fass mir bitte die Nachrichten der Woche zusammen")
        val s = p.detect(listOf(m(0), m(1)), m(2))!!
        assertTrue(s.text, s.text.contains("Montag") && s.text.contains("09:05"))
        assertTrue(s.message.contains("Ja oder Nein"))
        assertNull(p.detect(listOf(m(0)), m(1)))                                                    // erst zwei Mal: noch kein Muster
        assertNull(p.detect(listOf(m(0), m(1)), m(2), existingJobTexts = listOf("Fass die Nachrichten der Woche zusammen")))  // gibt es schon als automatische Aufgabe
        assertNull(p.detect(listOf(app.pixie.autopilot.Patterns.Msg(m(0).at, "Wie spät ist es gerade eigentlich"), m(1)), m(2)))
        assertTrue(p.tokens("Fass mir bitte die Nachrichten zusammen").contains("nachrichten"))
    }

    @Test fun batteryHints() {
        val b = app.pixie.util.Battery
        assertNull(b.message(true, false, 10))
        assertNotNull(b.message(false, false, 10))
        assertTrue(b.message(true, true, 10)!!.contains("eingeschränkt"))
        assertTrue(b.message(true, false, 45)!!.contains("gedrosselt"))
    }

    @Test fun autonomyIsInPrompt() {
        val ask = app.pixie.ai.Prompt.system("Pixie", null, false, false, autonomy = "ask")
        val auto = app.pixie.ai.Prompt.system("Pixie", null, false, false, autonomy = "auto", acceptedSuggestion = "Fass die Woche zusammen")
        val bal = app.pixie.ai.Prompt.system("Pixie", null, false, false)
        assertTrue(ask.contains("NACHFRAGEN")); assertTrue(auto.contains("SELBSTSTÄNDIG")); assertTrue(bal.contains("AUSGEWOGEN"))
        assertTrue(auto.contains("schedule_job") && auto.contains("Fass die Woche zusammen"))
        assertFalse(bal.contains("gerade zugestimmt"))
    }
}

class Stage16Test {
    private fun names(b: ByteArray) = java.util.zip.ZipInputStream(b.inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
    private fun wellFormed(b: ByteArray) {
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        java.util.zip.ZipInputStream(b.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { f.newDocumentBuilder().parse(java.io.ByteArrayInputStream(z.readBytes())); e = z.nextEntry } }
    }

    @Test fun docxEditKeepsFileValid() {
        val src = app.pixie.ai.DocFormats.docx("Bericht", "Hallo Welt\nZweite Zeile")
        val r = app.pixie.ai.DocEdit.docx(src, app.pixie.ai.DocEdit.Ops(replaceFrom = "Welt", replaceTo = "Pixie & Co", appendParagraphs = listOf("Neuer Absatz")))
        assertEquals(1, r.replaced); wellFormed(r.bytes)
        val t = app.pixie.ai.DocFormats.readOffice("docx", r.bytes.inputStream())!!
        assertTrue(t, t.contains("Hallo Pixie & Co") && t.contains("Neuer Absatz"))
        assertTrue(app.pixie.ai.DocEdit.docx(src, app.pixie.ai.DocEdit.Ops(replaceFrom = "gibtsnicht", replaceTo = "x")).notes.isNotEmpty())
    }

    @Test fun xlsxEditCellsAndRows() {
        val src = app.pixie.ai.DocFormats.xlsx("Budget", "Posten;Betrag\nMiete;500\nStrom;45")
        val r = app.pixie.ai.DocEdit.xlsx(src, app.pixie.ai.DocEdit.Ops(setCells = mapOf("B2" to "550", "C1" to "Notiz", "A6" to "Weit unten"), appendRows = listOf(listOf("Internet", "30"))))
        wellFormed(r.bytes)
        val g = app.pixie.ai.DocFormats.xlsxGrid(r.bytes)
        assertEquals("550", g[1][1]); assertEquals("Notiz", g[0][2]); assertEquals("Weit unten", g.first { it.firstOrNull() == "Weit unten" }[0]); assertEquals("Internet", g.last()[0])
        val rep = app.pixie.ai.DocEdit.xlsx(src, app.pixie.ai.DocEdit.Ops(replaceFrom = "Miete", replaceTo = "Wohnung"))
        assertEquals(1, rep.replaced); assertEquals("Wohnung", app.pixie.ai.DocFormats.xlsxGrid(rep.bytes)[1][0])
    }

    @Test fun pptxAddSlide() {
        val src = app.pixie.ai.DocFormats.pptx("T", "Start\nIntro\n---\nZweite\n- a")
        val r = app.pixie.ai.DocEdit.pptx(src, app.pixie.ai.DocEdit.Ops(replaceFrom = "Intro", replaceTo = "Einleitung", addSlides = listOf("Neue Folie" to listOf("Punkt 1", "Punkt 2"))))
        wellFormed(r.bytes)
        assertTrue(names(r.bytes).contains("ppt/slides/slide3.xml"))
        val t = app.pixie.ai.DocFormats.readOffice("pptx", r.bytes.inputStream())!!
        assertTrue(t, t.contains("Einleitung") && t.contains("Neue Folie") && t.contains("Punkt 2"))
    }

    @Test fun htmlAndCharts() {
        val h = String(app.pixie.ai.DocFormats.html("Plan", "# Woche\n- Montag\n| a | b |\n|---|---|\n| 1 | 2 |"))
        assertTrue(h.contains("<html") && h.contains("<li>Montag</li>") && h.contains("<th>a</th>"))
        assertTrue(String(app.pixie.ai.DocFormats.html("X", "<button>Klick</button>")).contains("<body><button>"))
        val grid = app.pixie.ai.DocFormats.parseGrid("Monat;Umsatz\nJan;100\nFeb;150,5\nMär;90")
        val s = app.pixie.ai.Charts.series(grid, null, null, "Umsatz")!!
        assertEquals(listOf("Jan", "Feb", "Mär"), s.labels); assertEquals(150.5, s.values[1], 0.001)
        for (k in listOf("bar", "line", "pie")) {
            val svg = app.pixie.ai.Charts.svg(s, k)
            javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(java.io.ByteArrayInputStream(svg.toByteArray()))
        }
        assertNull(app.pixie.ai.Charts.series(listOf(listOf("a", "b"), listOf("x", "y")), null, null))
    }
}

class Stage17Test {
    @Test fun firstWorkday() {
        val t = app.pixie.timesheet.Timesheet
        assertEquals(java.time.LocalDate.of(2027, 1, 4), t.firstWorkday(java.time.YearMonth.of(2027, 1), ""))   // 1.1. Feiertag, 2./3. Wochenende
        assertEquals(java.time.LocalDate.of(2026, 12, 1), t.firstWorkday(java.time.YearMonth.of(2026, 12), ""))
        assertEquals(java.time.LocalDate.of(2026, 5, 4), t.firstWorkday(java.time.YearMonth.of(2026, 5), ""))   // 1.5. Feiertag (Freitag), dann Wochenende
    }
}

class Stage18Test {
    private val r = app.pixie.browser.BrowserRules

    @Test fun committingClicksNeedApproval() {
        assertTrue(r.isCommitting("Jetzt kaufen", "submit", "button"))
        assertTrue(r.isCommitting("Zahlungspflichtig bestellen", "", "button"))
        assertTrue(r.isCommitting("Place order", "submit", "button"))
        assertTrue(r.isCommitting("Weiter", "submit", "button").not())          // Weiter ist kein Kauf
        assertFalse(r.isCommitting("Suchen", "submit", "button"))
        assertFalse(r.isCommitting("In den Warenkorb", "", "button"))
        assertFalse(r.isCommitting("Zur Kasse", "", "a"))
        assertTrue(r.isCommitting("OK", "submit", "input"))                      // unbekannter Absenden-Knopf: lieber fragen
    }

    @Test fun sensitiveFieldsAreNeverTyped() {
        assertTrue(r.isSensitiveField("password", "pw", "Passwort"))
        assertTrue(r.isSensitiveField("text", "cardnumber", "Kartennummer"))
        assertTrue(r.isSensitiveField("text", "x", "IBAN"))
        assertTrue(r.isSensitiveField("text", "cc-csc", "Code"))
        assertFalse(r.isSensitiveField("text", "q", "Suche"))
        assertFalse(r.isSensitiveField("email", "email", "E-Mail"))
    }

    @Test fun onlyPublicWebAddressesAreAllowed() {
        assertTrue(r.isAllowedUrl("https://www.example.com/a?b=1"))
        assertFalse(r.isAllowedUrl("file:///etc/passwd")); assertFalse(r.isAllowedUrl("intent://x#Intent;end"))
        assertFalse(r.isAllowedUrl("http://localhost:8080")); assertFalse(r.isAllowedUrl("http://192.168.1.1/admin"))
        assertFalse(r.isAllowedUrl("https://10.0.0.5")); assertFalse(r.isAllowedUrl("javascript:alert(1)"))
    }

    @Test fun neverAlwaysAllowedTypesAndBrowserTools() {
        assertTrue(app.pixie.data.ActionType.BROWSER_SUBMIT in app.pixie.data.ActionType.neverAlways)
        assertTrue(app.pixie.data.ActionType.CALENDAR_DELETE in app.pixie.data.ActionType.neverAlways)
        val names = app.pixie.ai.Tools.chat.map { it.name }
        assertTrue(names.containsAll(listOf("browser_open", "browser_read", "browser_click", "browser_type", "browser_submit", "browser_show", "browser_close")))
        assertTrue(app.pixie.ai.ToolGroups.select(app.pixie.ai.Tools.chat, listOf(app.pixie.ai.Msg.User("Bestell mir Kopfhörer"))).any { it.name == "browser_submit" })
    }
}

class Stage19Test {
    @Test fun deviceToolsAndCapabilitiesAreHonest() {
        val names = app.pixie.ai.Tools.chat.map { it.name }
        assertTrue(names.containsAll(listOf("find_photos", "play_music", "capabilities", "edit_document", "convert_document", "create_chart")))
        assertEquals(names.distinct().size, names.size)
        val s = app.pixie.ai.Capabilities.State(true, false, false, false, false, false, false, false)
        val r = app.pixie.ai.Capabilities.report(s)
        assertTrue(r.contains("KANN ICH JETZT") && r.contains("BRAUCHT EINE ERWEITERUNG") && r.contains("GEHT TECHNISCH AKTUELL NICHT"))
        assertTrue(r.contains("Kalender: Zugriff") && r.contains("Vorlage-PDF") && r.contains("Gesundheitsdaten"))
        val all = app.pixie.ai.Capabilities.report(app.pixie.ai.Capabilities.State(true, true, true, true, true, true, true, true))
        assertFalse(all.contains("Kalender: Zugriff")); assertTrue(all.contains("Vorlage ist gespeichert"))
        assertTrue(app.pixie.ai.ToolGroups.select(app.pixie.ai.Tools.chat, listOf(app.pixie.ai.Msg.User("Zeig mir Fotos vom Urlaub"))).any { it.name == "find_photos" })
    }
}

class Stage20Test {
    @Test fun capabilityDenialsAreCaught() {
        val u = app.pixie.ai.Unfinished
        assertTrue(u.deniesCapability("Ich kann leider keine Webseiten für dich aufrufen oder öffnen, auch nicht youtube.com. Ich bin ein Sprachmodell und kann nur hier mit dir chatten."))
        assertTrue(u.deniesCapability("Ich verstehe, du möchtest auf YouTube.com gelangen, aber ich kann das nicht direkt für dich öffnen. Ich bin ein KI-Assistent und habe keinen direkten Zugriff auf deinen Browser oder deine App-Funktionen."))
        assertTrue(u.deniesCapability("Du musst die App oder den Browser auf deinem Handy öffnen."))
        assertFalse(u.deniesCapability("Ich habe youtube.com für dich geöffnet."))
    }

    @Test fun linkAndAppRequestsGetTheRightTools() {
        val all = app.pixie.ai.Tools.chat
        assertEquals("https://www.youtube.com", app.pixie.ai.DeviceTools.extractUrl("Öffne YouTube"))
        assertEquals("https://youtube.com", app.pixie.ai.DeviceTools.extractUrl("geh auf youtube.com"))
        assertEquals("https://example.de/x", app.pixie.ai.DeviceTools.extractUrl("öffne https://example.de/x."))
        assertEquals("https://www.youtube.com", app.pixie.ai.Unfinished.wantsOpenLink("öffne mal youtube"))
        assertNull(app.pixie.ai.Unfinished.wantsOpenLink("Wie funktioniert YouTube eigentlich?"))
        val cloud = app.pixie.ai.ToolGroups.select(all, listOf(app.pixie.ai.Msg.User("Öffne youtube.com"))).map { it.name }
        assertTrue(cloud.containsAll(listOf("open_link", "browser_open")))
        val local = app.pixie.local.LocalTools.select("Öffne youtube.com", all).map { it.name }
        assertTrue(local.toString(), local.contains("browser_open"))
        assertTrue(app.pixie.local.LocalTools.instructions(all.filter { it.name == "browser_open" }).contains("sag nie, du seist nur ein Sprachmodell"))
    }
}

class Stage21Test {
    private fun run(vararg pieces: String): String { val sb = StringBuilder(); val f = app.pixie.local.LocalTools.StreamFilter { sb.append(it) }; pieces.forEach { f.push(it) }; f.finish(); return sb.toString() }
    private val p = app.pixie.local.LocalTools::parseDetailed

    @Test fun singleAngleBracketCallsAreHiddenAndParsed() {
        val raw = " <TOOL {\"name\":\"open_link\",\"args\":{\"url\":\"youtube.com\"}}>>"
        assertEquals("", run(" <TOOL {\"name\":\"open_link\",\"args\":{\"url\":\"youtube.com\"}}>>").trim())
        assertEquals("Moment. ", run("Moment. <TOOL {\"name\":\"x\",", "\"args\":{}}>"))
        assertEquals("A B", run("A ", "<TOOL {\"name\":\"x\"}>>", " B").replace("  ", " "))
        assertEquals("Hallo", run("Hallo<<tool {\"name\":\"x\",\"args\":{\"s\":\"a>b\"}}>>"))
        val c = p(raw)
        assertEquals("open_link", c.call?.name)
        assertEquals("youtube.com", (c.call?.args?.get("url") as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test fun normalAngleBracketsStayVisible() {
        assertEquals("a < b und c <3 und <div>", run("a < b und c <3 und <div>"))
        assertEquals("x <", run("x <"))
        assertEquals("Ein << Operator", run("Ein << Operator"))
    }

    @Test fun variantsAndBareJsonAreAccepted() {
        assertEquals("x", p("<< TOOL {\"name\":\"x\",\"args\":{}}>>").call?.name)
        assertEquals("x", p("<<TOOL{\"name\":\"x\"}>").call?.name)
        assertEquals("open_link", p("{\"name\":\"open_link\",\"args\":{\"url\":\"a.de\"}}").call?.name)
        assertNull(p("Das ist {\"name\":\"kein Aufruf\"} ohne args").call)
    }
}

class Stage22Test {
    @Test fun ownBrowserIsTheDefault() {
        val u = app.pixie.ai.Unfinished
        assertFalse(u.wantsExternalApp("Öffne youtube.com, geh auf KuchenTVs Kanal und öffne sein erstes Video"))
        assertTrue(u.wantsExternalApp("Öffne youtube.com in der App"))
        assertTrue(u.wantsExternalApp("Mach das im normalen Browser auf"))
        val all = app.pixie.ai.Tools.chat
        assertTrue(all.first { it.name == "open_link" }.description.contains("AUSSERHALB"))
        assertTrue(all.first { it.name == "browser_open" }.description.contains("EIGENEN Browser"))
        val sel = app.pixie.local.LocalTools.select("Öffne youtube.com und such KuchenTV", all).map { it.name }
        assertTrue(sel.toString(), sel.indexOf("browser_open") in 0..2 && sel.contains("browser_click"))
        assertTrue(app.pixie.ai.Prompt.system("Pixie", null, false, false).contains("EIGENEN Browser"))
    }
}
