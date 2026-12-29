package app.pixie

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import app.pixie.ai.Charts
import app.pixie.ai.Prompt
import app.pixie.backup.BackupManager
import app.pixie.data.MessageEntity
import app.pixie.data.PixieDb
import app.pixie.data.PixieRepository
import app.pixie.data.Prefs
import app.pixie.pc.PcActions
import app.pixie.pc.PcFeatures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PcTest {
    private fun dir() = Files.createTempDirectory("pixie").toFile()
    private fun ctx() = dir().let { Context(it, File(it, "cache")) }

    @Test fun settingsSurviveRestart() {
        val f = File(dir(), "a b/ä.json")
        SharedPreferences(f).edit().putString("s", "ä\"\n").putInt("i", 7).putBoolean("b", true).putLong("l", 1L shl 40).putStringSet("m", setOf("x", "y")).apply()
        val p = SharedPreferences(f)
        assertEquals("ä\"\n", p.getString("s", null)); assertEquals(7, p.getInt("i", 0)); assertTrue(p.getBoolean("b", false))
        assertEquals(1L shl 40, p.getLong("l", 0)); assertEquals(setOf("x", "y"), p.getStringSet("m", null))
        p.edit().remove("s").apply(); assertNull(SharedPreferences(f).getString("s", null))
    }

    @Test fun brokenSettingsAreKeptAside() {
        val f = File(dir(), "a.json").also { it.writeText("{kaputt") }
        assertEquals("d", SharedPreferences(f).getString("s", "d"))
        assertTrue(f.parentFile.list()!!.any { it.contains("defekt") })
    }

    @Test fun mailDraftCannotSmuggleFields() {
        val m = PcActions.mailto(listOf("a@b.de&bcc=x@y.de"), "Hallo & tschüss", "Zeile 1\nZeile 2")
        assertFalse(m.substringBefore('?').contains('&')); assertFalse(m.contains("&bcc=")); assertTrue(m.contains("Zeile%201%0D%0AZeile%202"))
        java.net.URI(m)
    }

    @Test fun scriptsAreNeverOpened() {
        listOf("a.pdf", "b.DOCX", "c.html").forEach { assertTrue(it, PcActions.canOpen(it)) }
        listOf("a.js", "a.py", "a.exe", "a.bat", "a.pdf.exe", "a.sh", "a.lnk", "a").forEach { assertFalse(it, PcActions.canOpen(it)) }
    }

    @Test fun missingFeaturesAreNotOffered() {
        listOf("create_event", "find_photos", "play_music", "open_app").forEach { assertFalse(it, PcFeatures.offers(it)) }
        listOf("browser_open", "folder_change", "open_link", "create_task", "web_search", "draft_email").forEach { assertTrue(it, PcFeatures.offers(it)) }
        val s = Prompt.system("Pixie", null, false, false)
        listOf("Android", "Handy", "create_event").forEach { assertFalse(it, s.contains(it)) }
    }

    /** Eine Sicherung schreiben und in eine leere Datenbank einlesen, so wie beim Umzug vom Handy. */
    @Test fun backupMovesToAnotherDevice() = runBlocking {
        val a = ctx(); val b = ctx(); val file = Uri.fromFile(File(dir(), "sicherung ä.json"))
        val ra = PixieRepository(PixieDb.create(a)); ra.ensureSeed("frech")
        val main = ra.conversations.getMain()!!
        ra.addMessage(MessageEntity("m1", main.id, "user", "Grüße 😀", createdAt = 1)); ra.remember("Mag Tee", "fact")
        BackupManager(a, ra, Prefs(a)).export(file)
        val rb = PixieRepository(PixieDb.create(b)); rb.ensureSeed("frech")
        BackupManager(b, rb, Prefs(b)).import(file)
        assertEquals("Grüße 😀", rb.messages.getAll().single().text); assertEquals("Mag Tee", rb.memories.getAll().single().text)
    }

    @Test fun failedTransactionChangesNothing() = runBlocking {
        val db = PixieDb.create(ctx()); val r = PixieRepository(db); r.ensureSeed("frech")
        val before = r.personas.count()
        try { db.replaceAll(emptyList(), emptyList(), listOf(MessageEntity("m", "gibt-es-nicht", "user", "x", createdAt = 1))); fail("sollte scheitern") } catch (_: AssertionError) { throw AssertionError("kein Fehler") } catch (_: Exception) {}
        assertEquals(before, r.personas.count())
    }

    @Test fun chartsDraw() {
        for (k in listOf("bar", "line", "pie")) {
            val img = javax.imageio.ImageIO.read(Charts.png(Charts.Series("Test", listOf("a", "b", "c"), listOf(3.0, 1.0, 2.0)), k).inputStream())
            assertEquals(1200, img.width); assertTrue(k, (0 until 1200 step 5).any { x -> (0 until 750 step 5).any { y -> img.getRGB(x, y) and 0xFFFFFF == 0x4F8CFF } })
        }
    }

    @Test fun folderStaysInside() {
        val base = dir(); val root = File(base, "frei").also { it.mkdirs() }; File(base, "geheim.txt").writeText("x")
        File(root, "a").mkdirs(); File(root, "a/b.txt").writeText("hallo")
        val gone = ArrayList<File>()
        val f = app.pixie.files.PcFolder(root) { gone += it; it.deleteRecursively() }
        assertEquals("a/b.txt", f.walk("").single { !it.isDir }.path)
        for (p in listOf("../geheim.txt", "a/../../geheim.txt")) assertTrue(p, runCatching { f.open(p) }.isFailure)
        // Eine Verknüpfung im Ordner, die nach draußen zeigt, führt nirgendwo hin.
        val linked = runCatching { Files.createSymbolicLink(File(root, "raus").toPath(), base.toPath()) }.isSuccess
        if (linked) { assertTrue(runCatching { f.open("raus/geheim.txt") }.isFailure); assertTrue(f.list("").none { it.name == "raus" }) }
        f.write("neu.txt", "text/plain", "eins".byteInputStream()); assertTrue(runCatching { f.write("neu.txt", "text/plain", "zwei".byteInputStream()) }.isFailure)
        assertEquals("eins", File(root, "neu.txt").readText()); assertEquals(2, f.list("").size)
        f.move("neu.txt", "a"); f.rename("a/neu.txt", "um.txt"); assertTrue(File(root, "a/um.txt").exists())
        assertTrue(runCatching { f.delete("") }.isFailure); f.delete("a/um.txt"); assertEquals("um.txt", gone.single().name)
    }

    @Test fun tooBigFoldersAreRefused() {
        val home = File(System.getProperty("user.home"))
        for (d in listOf(home, home.canonicalFile.parentFile, app.pixie.pc.PcPaths.root)) assertTrue("$d", app.pixie.files.PcFolder.refuse(d) != null)
        generateSequence(home.canonicalFile) { it.parentFile }.last().let { assertTrue(app.pixie.files.PcFolder.refuse(it) != null) }
    }

    @Test fun recordingEndsAfterSpeech() {
        val e = app.pixie.voice.SpeechEnd(100)
        repeat(5) { assertFalse(e.push(0.003)) }; assertFalse(e.heard)
        repeat(20) { assertFalse(e.push(0.1)) }; assertTrue(e.heard)
        var n = 0; while (!e.push(0.003)) n++; assertEquals(15, n)
        val silent = app.pixie.voice.SpeechEnd(100); var m = 0; while (!silent.push(0.003)) m++; assertEquals(69, m); assertFalse(silent.heard)
        val w = app.pixie.voice.VoiceInput.wav(ByteArray(3200)); assertEquals("RIFF", String(w, 0, 4)); assertEquals(3244, w.size)
    }
}
