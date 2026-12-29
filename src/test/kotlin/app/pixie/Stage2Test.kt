package app.pixie

import app.pixie.ai.Calculator
import app.pixie.ai.ResearchEngine
import app.pixie.ai.Tools
import app.pixie.ai.Web
import app.pixie.data.Repeat
import app.pixie.data.TaskEntity
import app.pixie.data.TaskLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class Stage2Test {
    private fun calc(s: String) = Calculator.format(Calculator.evaluate(s))

    @Test fun calculatorBasics() {
        assertEquals("14", calc("2+3*4"))
        assertEquals("20", calc("(2+3)*4"))
        assertEquals("1024", calc("2^10"))
        assertEquals("10", calc("200*5%"))
        assertEquals("3.5", calc("7/2"))
        assertEquals("3.5", calc("3,5"))
        assertEquals("1500.5", calc("1.500,5"))
        assertEquals("5", calc("sqrt(25)"))
        assertEquals("6", calc("2(3)"))
        assertEquals("120", calc("5!"))
        assertEquals("-3", calc("-1-2"))
        assertEquals("0.1", calc("0,1"))
    }

    @Test fun calculatorErrors() {
        for (bad in listOf("1/0", "2+", "(3", "abc", "sqrt(-1)")) {
            try { Calculator.evaluate(bad); fail("sollte werfen: $bad") } catch (_: Calculator.CalcError) {}
        }
    }

    @Test fun recurringTaskAdvances() {
        val zone = ZoneId.of("Europe/Berlin")
        val due = LocalDate.of(2026, 1, 31).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val now = LocalDate.of(2026, 2, 1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val t = TaskEntity("a", "x", dueAt = due, repeat = Repeat.MONTHLY, createdAt = 0)
        val next = TaskLogic.nextDue(t, zone, now)!!
        assertEquals(LocalDate.of(2026, 2, 28), java.time.Instant.ofEpochMilli(next).atZone(zone).toLocalDate())
        assertNull(TaskLogic.nextDue(t.copy(repeat = Repeat.NONE), zone, now))
        val daily = TaskLogic.nextDue(t.copy(repeat = Repeat.DAILY), zone, now)!!
        assertTrue(daily > now)
    }

    @Test fun buckets() {
        val zone = ZoneId.of("Europe/Berlin")
        val today = LocalDate.of(2026, 5, 10)
        fun at(d: LocalDate) = d.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val now = at(today)
        fun b(t: TaskEntity) = TaskLogic.bucket(t, zone, today, now)
        assertEquals(TaskLogic.Bucket.Overdue, b(TaskEntity("1", "a", dueAt = at(today.minusDays(1)), createdAt = 0)))
        assertEquals(TaskLogic.Bucket.Today, b(TaskEntity("2", "a", dueAt = at(today), createdAt = 0)))
        assertEquals(TaskLogic.Bucket.Upcoming, b(TaskEntity("3", "a", dueAt = at(today.plusDays(2)), createdAt = 0)))
        assertEquals(TaskLogic.Bucket.NoDate, b(TaskEntity("4", "a", createdAt = 0)))
        assertEquals(TaskLogic.Bucket.Done, b(TaskEntity("5", "a", done = true, createdAt = 0)))
    }

    @Test fun duckDuckGoParsing() {
        val html = """<div class="result"><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fx%3Fa%3D1&amp;rut=abc">Beispiel <b>Titel</b></a>
            <a class="result__snippet" href="x">Ein <b>Snippet</b> &amp; mehr</a></div>"""
        val hits = Web.parseDuckDuckGo(html)
        assertEquals(1, hits.size)
        assertEquals("https://example.org/x?a=1", hits[0].url)
        assertEquals("Beispiel Titel", hits[0].title)
        assertEquals("Ein Snippet & mehr", hits[0].snippet)
    }

    @Test fun htmlToTextDropsScripts() {
        val t = Web.htmlToText("<html><head><title>x</title></head><body><script>alert(1)</script><p>Hallo&nbsp;Welt</p><div>Zeile&auml;</div></body></html>")
        assertTrue(t.contains("Hallo Welt"))
        assertTrue(t.contains("Zeileä"))
        assertTrue(!t.contains("alert"))
    }

    @Test fun dueParsing() {
        val (a, timeA) = Tools.parseDue("2026-12-24")
        assertNotNull(a); assertTrue(!timeA)
        val (b, timeB) = Tools.parseDue("2026-12-24T18:30")
        assertNotNull(b); assertTrue(timeB)
        assertNull(Tools.parseDue("quatsch").first)
        assertNull(Tools.parseDue(null).first)
    }
}
