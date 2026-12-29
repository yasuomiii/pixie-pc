package app.pixie

import app.pixie.browser.BrowserRules
import app.pixie.files.Folder
import app.pixie.files.FolderEntry
import app.pixie.files.FolderOp
import app.pixie.files.FolderOps
import app.pixie.files.PdfLayout
import app.pixie.files.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

class DiskFolder(private val root: File) : Folder {
    private fun f(p: String) = File(root, p)
    private fun e(x: File) = FolderEntry(x.relativeTo(root).path, x.isDirectory, x.length(), x.lastModified())
    override fun list(path: String) = f(path).listFiles().orEmpty().map(::e)
    override fun find(path: String) = f(path).takeIf { it.exists() }?.let(::e)
    override fun open(path: String): InputStream = f(path).inputStream()
    override fun mkdir(path: String) { check(f(path).mkdir()) }
    override fun write(path: String, mime: String, input: InputStream) { f(path).outputStream().use { input.copyTo(it) } }
    override fun rename(path: String, newName: String) { check(f(path).renameTo(File(f(path).parentFile, newName))) }
    override fun move(from: String, toDir: String) { check(f(from).renameTo(File(f(toDir), f(from).name))) }
    override fun delete(path: String) { check(f(path).delete()) }
}

class FolderOpsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val folder get() = DiskFolder(tmp.root)
    private fun put(p: String, t: String = p) = File(tmp.root, p).apply { parentFile.mkdirs(); writeText(t) }
    private fun problem(vararg o: FolderOp) = FolderOps.problem(folder, o.toList()) { it == "out-1.pdf" }

    @Test fun tidiesUpByKind() {
        put("a.pdf"); put("b.JPG"); put("c.xlsx"); put("Bilder/alt.png"); put("ohne")
        val ops = FolderOps.organize(folder, "", "type")
        assertNull(FolderOps.problem(folder, ops) { false })
        assertEquals(3, ops.count { it.op == "mkdir" }) // Bilder gibt es schon
        assertEquals(ops.size to emptyList<String>(), FolderOps.execute(folder, ops) { null })
        assertEquals(setOf("PDF/a.pdf", "Bilder/b.JPG", "Bilder/alt.png", "Tabellen/c.xlsx", "Sonstiges/ohne"), folder.walk("").filter { !it.isDir }.map { it.path.replace(File.separatorChar, '/') }.toSet())
    }

    @Test fun neverOverwritesAndNeverLeavesTheFolder() {
        put("a.txt"); put("b.txt"); put("x/a.txt")
        assertTrue(problem(FolderOp("rename", "a.txt", "b.txt"))!!.contains("gibt es schon"))
        assertTrue(problem(FolderOp("move", "a.txt", "x"))!!.contains("gibt es schon"))
        assertTrue(problem(FolderOp("copy", "a.txt", "fehlt"))!!.contains("fehlt"))
        assertTrue(problem(FolderOp("move", "x", "x"))!!.contains("in sich selbst"))
        assertTrue(problem(FolderOp("format", "a.txt", ""))!!.contains("Unbekannte"))
        for (bad in listOf("../geheim", "a/../../b", "x\u0000y", "a:b")) assertTrue(bad, runCatching { FolderOps.clean(bad) }.isFailure)
        // Entsteht das Ziel erst nach der Freigabe, bleibt es trotzdem unberührt.
        put("neu.txt", "wichtig")
        val (ok, err) = FolderOps.execute(folder, listOf(FolderOp("rename", "a.txt", "neu.txt"), FolderOp("copy", "b.txt", "x"))) { null }
        assertEquals(1, ok); assertEquals(1, err.size); assertEquals("wichtig", File(tmp.root, "neu.txt").readText()); assertTrue(File(tmp.root, "x/b.txt").exists())
    }

    @Test fun followsTheListInOrder() {
        put("a.txt")
        assertNull(problem(FolderOp("mkdir", "", "Neu"), FolderOp("move", "a.txt", "Neu"), FolderOp("rename", "Neu/a.txt", "b.txt"), FolderOp("save", "out-1.pdf", "Neu/r.pdf")))
        assertTrue(problem(FolderOp("delete", "a.txt", ""), FolderOp("copy", "a.txt", ""))!!.contains("gibt es nicht"))
        assertTrue(problem(FolderOp("save", "out-2.pdf", "r.pdf"))!!.contains("kenne ich nicht"))
    }

    @Test fun showsEveryDeletionBeforeAnythingElse() {
        val ops = (1..40).map { FolderOp("move", "$it.txt", "x") } + (1..20).map { FolderOp("delete", "weg$it", "") }
        val t = FolderOps.describe(ops) { it }.lines()
        assertEquals(20, t.count { it.startsWith("LÖSCHEN") }); assertTrue(t.first().startsWith("LÖSCHEN")); assertTrue(t.last().contains("37 weitere"))
    }
}

class PdfLayoutTest {
    private fun line(x: Float, y: Float, text: String): List<Word> { var p = x; return text.split(' ').map { w -> Word(p, y, w.length * 5f, 9f, w).also { p += w.length * 5f + 3f } } }

    @Test fun readsColumnByColumn() {
        val l = (1..10).map { "links$it lorem ipsum dolor sit amet consect" }; val r = (1..10).map { "rechts$it viel text steht hier auch noch" }
        val words = line(50f, 30f, "Eine Überschrift über die ganze Breite der Seite geht hier quer durch alles hinweg und so") + l.flatMapIndexed { i, t -> line(50f, 60f + i * 12, t) } + r.flatMapIndexed { i, t -> line(310f, 60f + i * 12, t) }
        val t = PdfLayout.text(PdfLayout.blocks(words))
        assertTrue(t, t.indexOf("Überschrift") < t.indexOf("links1 ") && t.indexOf("links10") < t.indexOf("rechts1 "))
        assertFalse(t, t.contains("|"))
    }

    @Test fun findsTablesWithGapsAndLeavesTextAlone() {
        val rows = listOf(listOf("Posten", "Menge", "Preis"), listOf("Miete warm", "1", "500,00"), listOf("Strom", "", "45,50"), listOf("Summe", "2", "545,50"))
        val words = line(50f, 40f, "Das ist die Rechnung für den Monat Mai") + rows.flatMapIndexed { i, r -> r.flatMapIndexed { c, t -> if (t.isEmpty()) emptyList() else line(listOf(50f, 200f, 300f)[c], 80f + i * 16, t) } } + line(50f, 180f, "Bitte bis Freitag zahlen")
        val b = PdfLayout.blocks(words)
        assertEquals(rows, (b.single { it is PdfLayout.Table } as PdfLayout.Table).rows)
        val t = PdfLayout.text(b); assertTrue(t, t.startsWith("Das ist die Rechnung für den Monat Mai") && t.endsWith("Bitte bis Freitag zahlen"))
    }

    @Test fun emptyPage() = assertTrue(PdfLayout.blocks(emptyList()).isEmpty())
}

class BrowserHandoffTest {
    @Test fun callsThePersonForCaptchaAndLogin() {
        assertTrue(BrowserRules.handoff(true, false, "x")!!.contains("CAPTCHA"))
        assertNotNull(BrowserRules.handoff(false, false, "Our systems have detected unusual traffic from your network"))
        assertTrue(BrowserRules.handoff(false, true, "Anmelden")!!.contains("Anmeldung"))
        assertNull(BrowserRules.handoff(false, false, "Ein langer Artikel über captcha. " + "Text ".repeat(400)))
    }
    @Test fun enterOnlyInSearchFields() {
        assertTrue(BrowserRules.isSearchField("text", "search_query  ", "Suchen")); assertTrue(BrowserRules.isSearchField("", "q", ""))
        for ((n, l) in listOf("email" to "E-Mail", "name" to "Name", "comment" to "Kommentar", "researcher" to "Forscher")) assertFalse(n, BrowserRules.isSearchField("text", n, l))
    }
}
