package app.pixie

import app.pixie.data.MemoryEntity
import app.pixie.data.MemoryKind
import app.pixie.memory.Doc
import app.pixie.memory.Embedder
import app.pixie.memory.LlamaEmbedder
import app.pixie.memory.MemoryLogic
import app.pixie.memory.SemanticIndex
import app.pixie.memory.TextSearch
import app.pixie.memory.Words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryLogicTest {
    private fun m(t: String, project: String? = null, at: Long = 0, id: String = t) = MemoryEntity(id, t, MemoryKind.FACT, project, at, at)
    private fun kind(old: String, new: String) = when (MemoryLogic.compare(new, null, listOf(m(old)))) { is MemoryLogic.Same -> "gleich"; is MemoryLogic.Replaces -> "ersetzt"; MemoryLogic.New -> "neu" }

    @Test fun duplicatesContradictionsAndNews() {
        for ((old, new, want) in listOf(
            Triple("Mag Kaffee ohne Zucker", "mag kaffee ohne zucker", "gleich"),
            Triple("Liebt Kaffee ohne Zucker", "Mag den Kaffee ohne Zucker", "gleich"),
            Triple("Wohnt in Köln", "Wohnt jetzt in Bonn", "ersetzt"),
            Triple("Ich wohne in Köln", "Wohnt in Köln.", "gleich"),
            Triple("Arbeitet bei REWE", "Arbeitet bei der Telekom", "ersetzt"),
            Triple("Ist 29 Jahre alt", "Ist 30 Jahre alt", "ersetzt"),
            Triple("Lieblingsfarbe ist Blau", "Lieblingsfarbe ist Grün", "ersetzt"),
            Triple("Lieblingsfarbe ist Blau", "Lieblingsessen ist Pizza", "neu"),
            Triple("Mag Tomaten", "Mag keine Tomaten", "ersetzt"),
            Triple("Hasst Tomaten", "Mag Tomaten", "ersetzt"),
            // Hier darf nichts verloren gehen
            Triple("Wohnt in Köln", "Wohnt in einer WG", "neu"),
            Triple("Wohnt in Köln und arbeitet bei REWE", "Wohnt in Bonn", "neu"),
            Triple("Schwester wohnt in Berlin", "Wohnt in Köln", "neu"),
            Triple("Wohnte früher in Köln", "Wohnt in Bonn", "neu"),
            Triple("Mag Kaffee", "Mag Tee", "neu"),
            Triple("Geht jeden Montag um 18 Uhr ins Fitnessstudio in der Stadt", "Geht jeden Dienstag um 18 Uhr ins Fitnessstudio in der Stadt", "neu"),
            Triple("Trainiert dreimal pro Woche 45 Minuten", "Trainiert dreimal pro Woche 60 Minuten", "neu"),
            Triple("Mag Tomaten", "Mag keine Gurken", "neu"),
            Triple("Arbeitet bei REWE", "Arbeitet als Koch", "neu"),
        )) assertEquals("$old | $new", want, kind(old, new))
        assertEquals(MemoryLogic.New, MemoryLogic.compare("Wohnt in Bonn", "p1", listOf(m("Wohnt in Köln"))))
    }

    @Test fun marksOutdatedButNotBirthdays() {
        val now = 1_800_000_000_000L // Januar 2027
        assertTrue(MemoryLogic.outdated(m("Fliegt am 3. Mai 2026 nach Rom", at = now), now))
        assertTrue(MemoryLogic.outdated(m("Urlaub bis 10.06.2026", at = now), now))
        assertTrue(MemoryLogic.outdated(m("Hat nächste Woche Prüfung", at = now - 20 * 86_400_000L), now))
        for (ok in listOf("Hat nächste Woche Prüfung", "Geboren am 3.5.1996", "Seit 1.1.2020 verheiratet", "Fliegt am 3. Mai 2030 nach Rom", "Joggt morgens")) assertFalse(ok, MemoryLogic.outdated(m(ok, at = now), now))
        assertFalse(MemoryLogic.outdated(m("Joggt morgens", at = 0), now))
    }

    @Test fun picksWhatFitsTheQuestion() {
        val all = (1..200).map { m("Eintrag Nummer $it über Dinge", at = it.toLong()) } + m("Hat eine Allergie gegen Erdnüsse", at = 0)
        assertEquals(50, MemoryLogic.pick(all, "x").size)
        assertFalse(MemoryLogic.pick(all, "Wie wird das Wetter?").any { "Allergie" in it.text })
        assertTrue(MemoryLogic.pick(all, "Kann ich mit meiner Allergie das essen?").any { "Allergie" in it.text })
    }
}

class TextSearchTest {
    private val docs = listOf("Die Stromrechnung war 84 Euro", "Morgen gehen wir ins Kino", "Der Hund heißt Balu", "Das Passwort für den Drucker liegt im Schrank").mapIndexed { i, t -> Doc("$i", "x", t, i.toLong()) }
    private fun find(q: String) = TextSearch.search(q, docs, 5).map { it.doc.id }
    @Test fun findsWordsInAnyFormAndOrder() {
        assertEquals("0", find("Rechnung vom Strom").first()); assertEquals("2", find("wie heißt mein Hund").first()); assertEquals(listOf("1"), find("Kinos"))
        assertTrue(find("Zahnarzt Termin").isEmpty()); assertTrue(find("der die das").isEmpty()); assertTrue(find("").isEmpty())
    }
    @Test fun snippetShowsTheSpot() { val t = "a ".repeat(500) + "Balu bellt " + "b ".repeat(500); val s = TextSearch.snippet(t, "wo ist Balu"); assertTrue(s, "Balu" in s && s.startsWith("…") && s.length < 350) }
    @Test fun fastEnough() {
        val many = (1..4000).map { Doc("$it", "x", "Nachricht $it " + "irgendein längerer Text über Rechnungen und Termine ".repeat(6), it.toLong()) }
        TextSearch.search("Termin beim Zahnarzt", many, 8); val t0 = System.nanoTime(); TextSearch.search("Termin beim Zahnarzt", many, 8)
        val ms = (System.nanoTime() - t0) / 1_000_000; println("4000 Nachrichten durchsucht in $ms ms"); assertTrue("$ms ms", ms < 1500)
    }
}

class SemanticIndexTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private class Fake : Embedder { var calls = 0; var fail = false; var released = 0
        override fun embed(text: String): FloatArray { calls++; if (fail) throw IllegalStateException("kaputt"); return FloatArray(768) { if (it == ("Hund" in text || "Tier" in text).compareTo(false)) 1f else 0f } }
        override fun release() { released++ } }

    @Test fun keepsVectorsNotTextAndForgetsDeleted() = runBlocking {
        val f = File(tmp.root, "i.bin"); val e = Fake(); val docs = listOf(Doc("1", "x", "Der Hund bellt", 1), Doc("2", "x", "Regenwetter", 2))
        assertEquals(setOf("1"), SemanticIndex(f, scope) { e }.match("mein Tier", docs).keys); assertEquals(3, e.calls)
        assertFalse(f.readBytes().decodeToString().contains("Hund")); val full = f.length()
        val again = SemanticIndex(f, scope) { e }; again.match("mein Tier", docs); assertEquals(4, e.calls) // nur noch die Frage
        assertEquals(0, again.refresh(docs.take(1), 1000)); assertTrue(f.length() < full)
        f.writeBytes(byteArrayOf(1, 2, 3)); assertEquals(setOf("1"), SemanticIndex(f, scope) { e }.match("mein Tier", docs).keys)
        again.clear(); assertFalse(f.exists())
    }
    @Test fun worksWithoutModelAndSurvivesErrors() = runBlocking {
        val docs = listOf(Doc("1", "x", "Der Hund bellt", 1))
        val none = SemanticIndex(File(tmp.root, "a"), scope) { null }; assertTrue(none.match("Hund", docs).isEmpty()); assertNull(none.refresh(docs, 100))
        val e = Fake().apply { fail = true }; val i = SemanticIndex(File(tmp.root, "b"), scope) { e }
        assertTrue(i.match("Hund", docs).isEmpty()); assertEquals(1, e.released); e.fail = false; assertEquals(1, i.match("Hund", docs).size)
    }

    /** Mit dem echten Modell: Findet es Gemerktes bei ganz anderen Worten, und bleibt bei fremden Fragen still? */
    @Test fun realModelFindsMeaning() = runBlocking {
        val lib = System.getenv("PIXIE_LLAMA_LIB").orEmpty(); val model = System.getenv("PIXIE_EMB").orEmpty(); assumeTrue(lib.isNotEmpty() && model.isNotEmpty())
        System.setProperty("pixie.llama.lib", lib)
        val docs = listOf("Hat eine Allergie gegen Erdnüsse", "Fährt einen roten VW Golf", "Der Hund heißt Balu", "Arbeitet als Krankenpfleger im Nachtdienst", "Die Stromrechnung war diesmal 84 Euro", "Spielt am liebsten Gitarre", "Zieht im Sommer nach Hamburg um", "Der Router steht hinter dem Fernseher", "Mag keinen Fisch", "Oma hat am 4. März Geburtstag").mapIndexed { i, t -> Doc("$i", "x", t, i.toLong()) }
        val e = LlamaEmbedder(model); val i = SemanticIndex(File(tmp.root, "r"), scope) { e }
        val t0 = System.currentTimeMillis(); i.refresh(docs, 60_000); println("BEDEUTUNG 10 Texte in ${System.currentTimeMillis() - t0} ms")
        val q = listOf("Welches Auto habe ich?" to 1, "Name meines Haustiers" to 2, "Was darf ich nicht essen?" to 0, "Welchen Beruf habe ich?" to 3, "Was kostet meine Energie?" to 4, "Welches Instrument spiele ich?" to 5, "In welche Stadt ziehe ich?" to 6, "Wo ist mein WLAN-Gerät?" to 7)
        var top = 0
        for ((text, want) in q) { val r = i.match(text, docs).entries.sortedByDescending { it.value }; println("BEDEUTUNG $text → ${r.take(4).map { docs[it.key.toInt()].text to "%.2f".format(it.value) }}"); if (r.firstOrNull()?.key == "$want") top++ }
        for (text in listOf("Wie funktioniert Photosynthese?", "Schreib ein Python-Programm", "Wer gewann die Weltmeisterschaft 1990?")) println("BEDEUTUNG fremd $text → ${i.match(text, docs).values.map { "%.2f".format(it) }}")
        i.release(); println("BEDEUTUNG richtig zuerst: $top von ${q.size}"); assertTrue("$top", top >= 6)
    }
}
