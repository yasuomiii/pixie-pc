package app.pixie

import app.pixie.ai.GoalPlanner
import app.pixie.data.ActionType
import app.pixie.ai.IdeasEngine
import app.pixie.ui.screens.daysLeftLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage6Test {
    @Test fun planParsing() {
        val raw = "Hier ist dein Plan:\n[{\"title\":\"Laufschuhe kaufen\",\"days\":2},{\"title\":\"Erste 10 Minuten laufen\",\"days\":5},{\"title\":\"\",\"days\":3},{\"title\":\"Zu spät\",\"days\":400}]"
        val steps = GoalPlanner.parse(raw, maxDays = 30)
        assertEquals(3, steps.size)
        assertEquals("Laufschuhe kaufen", steps[0].title)
        assertEquals(30, steps[2].days)
    }

    @Test fun planParsingSurvivesGarbage() {
        assertTrue(GoalPlanner.parse("kein json").isEmpty())
        assertTrue(GoalPlanner.parse("[1,2,3]").isEmpty())
    }

    @Test fun ideaParsing() {
        val list = IdeasEngine.parseModelAnswer("[{\"title\":\"Wochenplan\",\"prompt\":\"Hilf mir bei meiner Woche.\"},{\"title\":\"\",\"prompt\":\"x\"}]")
        assertEquals(1, list.size)
        assertEquals("Wochenplan", list[0].title)
    }

    @Test fun daysLabels() {
        val day = 86_400_000L
        assertNull(daysLeftLabel(null))
        assertEquals("heute fällig", daysLeftLabel(System.currentTimeMillis()))
        assertTrue(daysLeftLabel(System.currentTimeMillis() + 10 * day)!!.startsWith("noch"))
        assertTrue(daysLeftLabel(System.currentTimeMillis() - 3 * day)!!.contains("überfällig"))
    }

    @Test fun moduleActionsAreKnown() {
        assertTrue(ActionType.NOTION_PAGE in ActionType.all && ActionType.SLACK_MESSAGE in ActionType.all)
        ActionType.all.forEach { assertTrue(ActionType.label(it) != it) }
    }
}
