package app.pixie

import app.pixie.ai.Tools
import app.pixie.ai.Turn
import app.pixie.ai.Untrusted
import app.pixie.browser.PageScripts
import app.pixie.local.Gemma
import app.pixie.local.LlamaBackend
import app.pixie.local.LlamaNative
import app.pixie.local.LocalTools
import app.pixie.local.ToolGrammar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Das lokale Modell muss den Browser genauso bedienen können wie die Cloud. */
class LocalBrowserTest {
    private val els = listOf("button „Menü“", "input/search „Suchen“", "a „Startseite“ → /home") + (4..58).map { "a „Irgendein anderes Video Nummer $it mit langem Titel“ → /watch?v=abc$it" } + listOf("a „KuchenTV“ → /@kuchentv", "button „Abonnieren“")
    private val page = Untrusted.web("Seite: Videos (https://video.example)\nText (Teil 1 von 3): " + "Wort ".repeat(700) + "\nElemente:\n" + els.mapIndexed { i, e -> "[${i + 1}] $e" }.joinToString("\n"))

    @Test fun numbersOfButtonsReachTheModel() {
        assertFalse("früher abgeschnitten", page.take(3000).contains("[1]"))
        val c = LocalTools.compactPage(page, "Öffne den Kanal von KuchenTV", true)
        assertTrue(c, c.length < 3300 && "[2] input/search „Suchen“" in c && "[59] a „KuchenTV“" in c && "weitere weggelassen" in c)
        assertTrue(c.startsWith("<<WEBDATEN") && c.endsWith("<<ENDE WEBDATEN>>"))
        assertTrue(LocalTools.compactPage(page, "x", false).length < 450)
        assertTrue(LocalTools.compactPage("Geklickt.", "x", true) == "Geklickt.")
    }

    @Test fun followUpsKeepTheBrowser() {
        fun names(t: String, open: Boolean) = LocalTools.select(t, Tools.chat, pageOpen = open).map { it.name }
        listOf("Klick auf das erste Video", "Such dort nach Käsekuchen", "Geh zurück", "Scroll weiter runter").forEach {
            assertTrue(it, names(it, true).containsAll(listOf("browser_read", "browser_click", "browser_type", "browser_back", "browser_show")))
            assertFalse(it, "browser_click" in names(it, false))
        }
        assertFalse("browser_click" in names("Erinnere mich morgen an den Müll", true))
        assertTrue(names("Öffne youtube.com in der App", false).contains("open_link"))
    }

    /** Mit echtem Modell: Seite ist gelesen, jetzt muss der richtige Klick kommen. */
    @Test fun realModelClicks() = runBlocking {
        val lib = System.getenv("PIXIE_LLAMA_LIB").orEmpty(); val models = System.getenv("PIXIE_GGUF").orEmpty().split(':').filter { it.isNotBlank() }
        assumeTrue(lib.isNotEmpty() && models.isNotEmpty()); System.setProperty("pixie.llama.lib", lib); assertEquals(null, LlamaNative.loadError)
        val wish = "Öffne video.example und geh dort auf den Kanal KuchenTV"
        val t = LocalTools.select(wish, Tools.chat)
        for (path in models) {
            val b = LlamaBackend(4)
            suspend fun next(result: String) = b.generate(path, 4096, "Du bist Pixie, ein Assistent auf dem Handy." + Gemma.TOOLS_MARK + LocalTools.instructions(t), listOf(Turn("user", wish), Turn("assistant", "<<TOOL {\"name\":\"browser_open\",\"args\":{\"url\":\"video.example\"}}>>"),
                Turn("user", "Ergebnis von browser_open:\n$result\n(Ist der Wunsch der Person noch nicht erfüllt, rufe das nächste Werkzeug auf, zum Beispiel browser_click mit der Nummer in den eckigen Klammern. Sonst antworte der Person.)")), false, ToolGrammar.build(t), 200, 0f) {}
            println("BROWSER ${path.substringAfterLast('/')} vorher: ${next(page.take(3000)).replace("\n", " ").take(160)}")
            println("BROWSER ${path.substringAfterLast('/')} jetzt: ${next(LocalTools.compactPage(page, wish, true)).replace("\n", " ").take(160)}")
            b.release()
        }
    }

    @Test fun pointScriptIsPlainText() { assertTrue(PageScripts.point(7).contains("data-pixie-id=\"7\"")); java.io.File("build/pagescripts").mkdirs(); java.io.File("build/pagescripts/point.js").writeText(PageScripts.point(990001)) }
}
