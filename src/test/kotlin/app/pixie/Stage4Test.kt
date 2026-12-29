package app.pixie

import app.pixie.ai.Attachments
import app.pixie.voice.Speaker
import app.pixie.watch.PriceExtractor
import app.pixie.watch.WatchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage4Test {
    @Test fun priceNumbers() {
        assertEquals(1299.0, PriceExtractor.parseNumber("1.299,00")!!, 0.001)
        assertEquals(1299.0, PriceExtractor.parseNumber("1,299.00")!!, 0.001)
        assertEquals(249.9, PriceExtractor.parseNumber("249,90")!!, 0.001)
        assertEquals(19.99, PriceExtractor.parseNumber("19.99")!!, 0.001)
        assertEquals(1299.0, PriceExtractor.parseNumber("1.299")!!, 0.001)
        assertNull(PriceExtractor.parseNumber("abc"))
        assertNull(PriceExtractor.parseNumber("0"))
    }

    @Test fun priceFormat() {
        assertEquals("1.299,00 €", PriceExtractor.format(1299.0))
        assertEquals("19,99 €", PriceExtractor.format(19.99))
    }

    @Test fun priceFromJsonLd() {
        val html = """<script type="application/ld+json">{"@type":"Product","offers":{"price":"199.90","priceCurrency":"EUR"}}</script>"""
        assertEquals(199.9, PriceExtractor.extract(html, "Irgendwas 5 € Versand", "")!!, 0.001)
    }

    @Test fun priceFromMetaTag() {
        val html = """<meta property="product:price:amount" content="89,50">"""
        assertEquals(89.5, PriceExtractor.extract(html, "", "")!!, 0.001)
    }

    @Test fun priceNearHintWins() {
        val text = "Gratis Versand ab 50 €. Unser Angebot: Kaffeemaschine Deluxe jetzt nur 129,99 € statt 199 €."
        assertEquals(129.99, PriceExtractor.extract("", text, "Kaffeemaschine")!!, 0.001)
        assertEquals(50.0, PriceExtractor.extract("", text, "")!!, 0.001)
    }

    @Test fun amountsFindsEuroFormats() {
        val a = PriceExtractor.amounts("Ab 1.049,00 € oder € 79,90 und 12 EUR")
        assertTrue(a.containsAll(listOf(1049.0, 79.9, 12.0)))
    }

    @Test fun watchFocusAndFingerprint() {
        val text = "Header " + "x ".repeat(300) + "Verfügbar: ja " + "y ".repeat(300)
        val f = WatchEngine.focus(text, "verfügbar")
        assertTrue(f.contains("Verfügbar: ja"))
        assertTrue(f.length < text.length)
        assertEquals(WatchEngine.sha(WatchEngine.normalize("A  b\nc")), WatchEngine.sha(WatchEngine.normalize("a b c")))
        assertNotEquals(WatchEngine.sha("a"), WatchEngine.sha("b"))
    }

    @Test fun speechStripsMarkdown() {
        val s = Speaker.plain("## Titel\n- **fett** und `code`\n[Link](https://x.de) https://y.de\n```\nval a\n```")
        assertTrue(!s.contains("*") && !s.contains("#") && !s.contains("http") && !s.contains("val a"))
        assertTrue(s.contains("fett und code"))
    }

    @Test fun attachmentKinds() {
        assertTrue(Attachments.isImage("img-1.jpg"))
        assertTrue(Attachments.isDoc("doc-1.txt|Notizen.txt"))
        assertTrue(Attachments.isPdf("pdf-1|Vertrag.pdf (3 Seiten)"))
        assertEquals("Notizen.txt", Attachments.label("doc-1.txt|Notizen.txt"))
    }
}
