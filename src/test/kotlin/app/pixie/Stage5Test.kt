package app.pixie

import app.pixie.ai.Prompt
import app.pixie.ai.Turn
import app.pixie.local.Gemma
import app.pixie.local.LocalCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage5Test {
    @Test fun gemmaTemplate() {
        val p = Gemma.prompt("Sei nett.", listOf(Turn("user", "Hallo"), Turn("assistant", "Hi!"), Turn("user", "Wie geht's?")))
        assertEquals(
            "<start_of_turn>user\nSei nett.\n\nHallo<end_of_turn>\n<start_of_turn>model\nHi!<end_of_turn>\n<start_of_turn>user\nWie geht's?<end_of_turn>\n<start_of_turn>model\n",
            p,
        )
    }

    @Test fun consecutiveSameRolesAreMerged() {
        val p = Gemma.prompt("", listOf(Turn("user", "a"), Turn("user", "b")))
        assertEquals("<start_of_turn>user\na\n\nb<end_of_turn>\n<start_of_turn>model\n", p)
    }

    @Test fun trimmingDropsOldestFirstAndKeepsLastQuestion() {
        val turns = (1..20).flatMap { listOf(Turn("user", "Frage $it " + "x".repeat(200)), Turn("assistant", "Antwort $it " + "y".repeat(200))) } + Turn("user", "LETZTE")
        val p = Gemma.trimToFit("System", turns) { it.length < 1500 }
        assertTrue(p.length < 1500)
        assertTrue(p.contains("LETZTE"))
        assertTrue(!p.contains("Frage 1 "))
        assertTrue(p.indexOf("<start_of_turn>user") == 0)
    }

    @Test fun streamingPiecesAreNormalized() {
        assertEquals("llo", Gemma.newPart("He", "Hello"))
        assertEquals("wor", Gemma.newPart("Hallo ", "wor"))
        assertEquals("A", Gemma.newPart("", "A"))
    }

    @Test fun compactSystemDropsToolLines() {
        val full = Prompt.system("Pixie", null, false, false)
        val small = Prompt.compactForLocal(full, hasTools = false)
        assertTrue(!small.contains("create_task"))
        assertTrue(!small.contains("remember"))
        assertTrue(small.contains("lokal"))
        assertTrue(small.length <= 3200)
    }

    @Test fun catalogHasExactSizesAndChecksums() {
        LocalCatalog.all.forEach { assertTrue(it.bytes > 100_000_000L); assertEquals(64, it.sha256.length) }
        assertEquals("qwen3.5-2b", LocalCatalog.byId("unbekannt").id); assertTrue(LocalCatalog.all.all { it.file.endsWith(".gguf") && !it.gated })
    }
}
