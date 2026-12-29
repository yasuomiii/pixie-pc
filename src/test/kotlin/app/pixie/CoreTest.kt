package app.pixie

import app.pixie.ai.AiException
import app.pixie.ai.ErrorKind
import app.pixie.ai.Prompt
import app.pixie.ai.Turn
import app.pixie.ui.components.Markdown
import app.pixie.ui.components.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test
    fun markdownBlocks() {
        val blocks = Markdown.parse("# Titel\n\nText mit **fett**.\n\n- eins\n- zwei\n\n```kotlin\nval x = 1\n```\n")
        assertTrue(blocks[0] is MdBlock.Heading)
        assertTrue(blocks[1] is MdBlock.Para)
        assertEquals(2, (blocks[2] as MdBlock.ListBlock).items.size)
        val code = blocks[3] as MdBlock.Code
        assertEquals("kotlin", code.lang)
        assertTrue(code.closed)
    }

    @Test
    fun unclosedCodeWhileStreaming() {
        val blocks = Markdown.parse("Hier:\n```\nfun a() {")
        val code = blocks.last() as MdBlock.Code
        assertTrue(!code.closed)
    }

    @Test
    fun historyStartsWithUserAndIsLimited() {
        val turns = (1..100).map { Turn(if (it % 2 == 1) "user" else "assistant", "Nachricht $it") }
        val out = Prompt.trim(turns, maxTurns = 10)
        assertTrue(out.size <= 10)
        assertEquals("user", out.first().role)
    }

    @Test
    fun friendlyErrorsAreGerman() {
        assertTrue(AiException(ErrorKind.RateLimit).friendly("Gemini").contains("Limit"))
        assertTrue(AiException(ErrorKind.Offline).friendly().contains("Netz"))
    }
}
