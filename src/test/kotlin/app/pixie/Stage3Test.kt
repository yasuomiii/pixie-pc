package app.pixie

import app.pixie.ai.Msg
import app.pixie.ai.Prompt
import app.pixie.calendar.CalendarRepo
import app.pixie.share.SharedContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3Test {
    @Test fun overlapDetection() {
        assertTrue(CalendarRepo.overlaps(10, 20, 15, 25))
        assertTrue(CalendarRepo.overlaps(10, 20, 12, 18))
        assertFalse(CalendarRepo.overlaps(10, 20, 20, 30))
        assertFalse(CalendarRepo.overlaps(10, 20, 0, 10))
    }

    @Test fun sharedLinkDetection() {
        assertTrue(SharedContent("https://example.org/a?b=1", emptyList()).isLink)
        assertFalse(SharedContent("Schau mal https://example.org", emptyList()).isLink)
        assertFalse(SharedContent("Hallo", emptyList()).isLink)
        assertTrue(SharedContent(null, emptyList()).isEmpty)
        assertFalse(SharedContent(null, listOf("a.jpg")).isEmpty)
    }

    @Test fun systemPromptMentionsApprovals() {
        val p = Prompt.system("Pixie", null, false, false)
        assertTrue(p.contains("Freigabe"))
        assertTrue(p.contains("draft_email"))
    }

    @Test fun userMessagesKeepImages() {
        val m = Msg.User("Was ist das?", listOf("/x/a.jpg"))
        assertEquals(1, m.images.size)
    }
}
