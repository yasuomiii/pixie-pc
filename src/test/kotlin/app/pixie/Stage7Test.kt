package app.pixie

import app.pixie.ai.Tools
import app.pixie.local.LocalTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage7Test {
    private val all = Tools.chat

    @Test fun toolCallIsParsedFromModelOutput() {
        val (text, call) = LocalTools.parse("Ich rechne kurz.\n<<TOOL {\"name\":\"calculate\",\"args\":{\"expression\":\"12*(3+4)\"}}>>")
        assertEquals("Ich rechne kurz.\n", text)
        assertEquals("calculate", call!!.name)
        assertEquals("12*(3+4)", (call.args["expression"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test fun toolCallToleratesMissingEndAndNestedBraces() {
        val (_, call) = LocalTools.parse("<<TOOL {\"name\":\"pdf_fill_form\",\"args\":{\"file\":\"pdf-1\",\"fields\":[{\"name\":\"a\",\"value\":\"{x}\"}]}}")
        assertEquals("pdf_fill_form", call!!.name)
    }

    @Test fun plainTextHasNoToolCall() {
        assertNull(LocalTools.parse("Hallo, wie geht's?").second)
        assertNull(LocalTools.parse("<<TOOL kaputt").second)
    }

    @Test fun toolSelectionIsSmallAndRelevant() {
        val names = LocalTools.select("Füll bitte meine PDF aus", all).map { it.name }
        assertTrue("pdf_fill_form" in names && "calculate" in names)
        assertTrue(names.size <= 7)
        val search = LocalTools.select("Such mir das Wetter für morgen", all).map { it.name }
        assertTrue("web_search" in search)
        assertTrue("pdf_fill_form" !in search)
    }

    @Test fun instructionsListToolsCompactly() {
        val text = LocalTools.instructions(LocalTools.select("Erinnere mich an eine Aufgabe", all))
        assertTrue(text.contains("<<TOOL"))
        assertTrue(text.contains("create_task("))
        assertTrue(text.length < 2500)
    }

    @Test fun streamFilterHidesToolLine() {
        val out = StringBuilder()
        val f = LocalTools.StreamFilter { out.append(it) }
        listOf("<<TO", "OL {\"name\":\"x\"", "}>>").forEach { f.push(it) }
        f.finish()
        assertEquals("", out.toString())
        val out2 = StringBuilder()
        val g = LocalTools.StreamFilter { out2.append(it) }
        listOf("Hal", "lo ", "Welt").forEach { g.push(it) }
        g.finish()
        assertEquals("Hallo Welt", out2.toString())
        assertNotNull(g)
    }
}
