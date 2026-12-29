package app.pixie.pc

import app.pixie.PixieApp
import app.pixie.ai.Charts
import app.pixie.ai.DocTools
import app.pixie.ai.Http
import app.pixie.ai.PdfTools
import app.pixie.data.Defaults
import app.pixie.data.MessageEntity
import app.pixie.data.ProviderIds
import app.pixie.notify.Notifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Robot
import java.awt.Window
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * Prüft das fertige Programm nach dem Bauen: Datenbank, Verschlüsselung, Dokumente und Oberfläche. Macht Bilder von den wichtigsten Seiten.
 * Läuft nur mit dem Startwort --selbsttest=Ordner und nur mit eigenem Datenordner, nie mit echten Daten.
 */
object SelfTest {
    fun start(app: PixieApp, out: File) {
        check(System.getenv("PIXIE_DATEN") != null) { "Der Selbsttest braucht einen eigenen Datenordner" }
        out.mkdirs()
        val lines = ArrayList<String>()
        var failed = false
        suspend fun step(name: String, block: suspend () -> String) {
            val r = try { "OK      $name: ${block()}" } catch (e: Throwable) { failed = true; "FEHLER  $name: ${e.stackTraceToString().take(1500)}" }
            lines += r; File(out, "ergebnis.txt").writeText(lines.joinToString("\n"))
        }
        app.appScope.launch {
            step("Datenbank") { app.ready.await(); "${app.repo.personas.count()} Personas" }
            step("Verschlüsselung") {
                app.secure.set(ProviderIds.GEMINI, "test-schluessel-123")
                check(app.secure.get(ProviderIds.GEMINI) == "test-schluessel-123")
                check("test-schluessel" !in File(app.filesDir, "pixie_secrets.json").readText()) { "Schlüssel steht lesbar in der Datei" }
                "gespeichert, gelesen, nicht im Klartext"
            }
            step("PDF") {
                val e = DocTools.create(app, "pdf", "Prüfung äöüß €", "# Überschrift\n- Punkt eins 😀\n| A | B |\n| 1 | 2 |", null)
                val t = PdfTools.readText(app, e.substringBefore('|'), null, null).toString()
                check("Prüfung äöüß €" in t) { t }; "erstellt und gelesen"
            }
            step("Diagramm") { "${Charts.png(Charts.Series("Test", listOf("a", "b"), listOf(1.0, 2.0)), "bar").size} Bytes" }
            step("Verschlüsselte Verbindung") { "Antwort ${Http.client.newCall(okhttp3.Request.Builder().url("https://generativelanguage.googleapis.com/").build()).execute().use { it.code }}" }
            app.prefs.setWelcomed()
            delay(3500)
            shot(out, "1-leer")
            val now = System.currentTimeMillis()
            app.repo.addMessage(MessageEntity(app.repo.newId(), Defaults.MAIN_ID, "user", "Was kannst du alles?", createdAt = now - 60_000))
            app.repo.addMessage(MessageEntity(app.repo.newId(), Defaults.MAIN_ID, "assistant", "Zum Beispiel:\n\n- **Fragen** beantworten\n- Notizen und Aufgaben anlegen\n- Dateien erstellen, etwa `bericht.pdf`\n\n```\nEin Codeblock\n```", provider = "Beispiel", createdAt = now - 50_000))
            delay(1800); shot(out, "2-chat")
            for ((i, r) in listOf("tasks", "settings", "personas", "conversations", "memory", "notes", "projects", "approvals", "activity", "modules").withIndex()) {
                app.openRequest.value = r; delay(1500); step("Seite $r") { shot(out, "${i + 3}-$r"); "gezeigt" }
            }
            step("Absturzbericht") { check(!File(app.filesDir, "last_crash.txt").exists()) { File(app.filesDir, "last_crash.txt").readText() }; check(!File(app.filesDir, "last_error.txt").exists()) { File(app.filesDir, "last_error.txt").readText() }; "keiner" }
            step("Meldungen") { check(Notifier.canNotify(app)) { "Infobereich fehlt" }; "Infobereich vorhanden" }
            exitProcess(if (failed) 1 else 0)
        }
    }

    private fun shot(out: File, name: String) {
        val w = Window.getWindows().first { it.isVisible && it is androidx.compose.ui.awt.ComposeWindow }
        ImageIO.write(Robot().createScreenCapture(w.bounds), "png", File(out, "$name.png"))
    }
}
