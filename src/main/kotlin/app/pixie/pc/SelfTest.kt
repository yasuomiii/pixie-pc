package app.pixie.pc

import app.pixie.browser.PageScripts
import app.pixie.PixieApp
import app.pixie.ai.Charts
import app.pixie.ai.DocTools
import app.pixie.ai.Http
import app.pixie.ai.PdfTools
import app.pixie.data.Defaults
import app.pixie.data.MessageEntity
import app.pixie.data.ProviderIds
import app.pixie.data.TaskEntity
import app.pixie.files.FolderOps
import app.pixie.files.Folders
import app.pixie.local.LocalCatalog
import app.pixie.notify.Reminders
import app.pixie.voice.Speaker
import app.pixie.voice.VoiceInput
import app.pixie.notify.Notifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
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
            val r = try { "OK      $name: ${block()}" } catch (e: Throwable) { failed = true; "FEHLER  $name: ${e.stackTraceToString().take(900)}" }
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
            app.openRequest.value = "chat"; delay(1500)
            step("Tippen und Senden") {
                val w = window(); val bot = Robot().apply { autoDelay = 60 }
                bot.mouseMove(w.x + w.width * 2 / 3, w.y + w.height - 45); click(bot); delay(400)
                for (k in "HALLO") { bot.keyPress(k.code); bot.keyRelease(k.code) }
                shot(out, "13-getippt")
                bot.keyPress(KeyEvent.VK_ENTER); bot.keyRelease(KeyEvent.VK_ENTER); delay(9000)
                shot(out, "14-gesendet")
                val all = app.repo.messages.getAll()
                check(all.any { it.role == "user" && it.text == "hallo" }) { "Nachricht nicht angekommen: ${all.map { it.text }}" }
                // Der Testschlüssel ist ungültig, also muss Pixie das verständlich melden.
                "gesendet, Antwort: ${all.last().text.take(120)}"
            }
            step("Menü öffnen und mit Esc schließen") {
                val w = window(); val bot = Robot().apply { autoDelay = 60 }
                bot.mouseMove(w.x + w.width - 32, w.y + 62); click(bot); delay(1200); shot(out, "15-optionen")
                bot.keyPress(KeyEvent.VK_ESCAPE); bot.keyRelease(KeyEvent.VK_ESCAPE); delay(1200); shot(out, "16-geschlossen"); "gezeigt"
            }
            step("Fenster schließen, weiterlaufen, wieder öffnen") {
                val w = window(); java.awt.EventQueue.invokeLater { w.dispatchEvent(WindowEvent(w, WindowEvent.WINDOW_CLOSING)) }; delay(1500)
                check(!app.inForeground && !w.isVisible) { "Fenster ist noch da: offen=${app.inForeground}, sichtbar=${w.isVisible}" }
                File(PcPaths.cache, "zeigen").writeText("1"); delay(2500)
                check(app.inForeground && w.isVisible) { "Fenster kam nicht zurück" }; "geht"
            }
            step("Erinnerung mit Knöpfen") {
                val now2 = System.currentTimeMillis()
                app.repo.saveTask(TaskEntity(id = "t1", title = "Wasser trinken", dueAt = now2 + 3000, remind = true, createdAt = now2)); delay(11_000)
                check(Notifier.reminders.value.any { it.id == "t1" }) { "keine Erinnerung" }; full(out, "17-erinnerung")
                Reminders.handle(app, Reminders.SNOOZE, "t1"); Notifier.dismiss("t1"); Reminders.handle(app, Reminders.DONE, "t1")
                check(app.repo.tasks.get("t1")!!.done); "kam pünktlich, verschoben, erledigt"
            }
            step("Start mit Windows") {
                check(Autostart.possible) { "nicht möglich" }; Autostart.set(true); check(Autostart.isOn()); Autostart.set(false); check(!Autostart.isOn()); "ein und aus"
            }
            step("Ordner") {
                val d = File(out.parentFile, "ordnertest").also { it.mkdirs() }; File(d, "a.txt").writeText("hallo"); File(d, "b.pdf").writeText("x")
                Folders.choose(app, d)?.let { error(it) }; val f = Folders.current(app)!!
                val r = FolderOps.execute(f, FolderOps.organize(f, "", "type")) { null }; check(r.second.isEmpty()) { r.second }
                f.delete("Dokumente/a.txt"); check(!File(d, "Dokumente/a.txt").exists() && File(d, "PDF/b.pdf").exists()); "sortiert, gelöscht in den Papierkorb"
            }
            step("Browser öffnen und lesen") {
                app.browser.begin(Defaults.MAIN_ID)
                val p1 = app.browser.open("https://de.wikipedia.org/wiki/Wikipedia:Hauptseite"); check(p1.elements.isNotEmpty()) { p1.text.take(200) }
                delay(2500); shot(out, "18-browser-karte"); app.browser.setVisible(true); delay(2000); shot(out, "19-browser-gross"); full(out, "20-taskleiste")
                "${p1.title}, ${p1.elements.size} Elemente"
            }
            step("Browser: suchen, klicken, zurück") {
                val home = app.browser.read(); val link = home.elements.firstOrNull { it.label == "Geographie" } ?: error("Link fehlt: " + home.elements.joinToString { it.label }.take(600))
                app.browser.click(link.i); val p3 = app.browser.read(); check(p3.url != home.url) { "${link.label} ${link.href} -> ${p3.url}" }
                val p4 = app.browser.back(); check(p4 != null && p4.url == home.url) { "zurück: ${p4?.url}" }
                val els = app.browser.read().elements; val e = els.firstOrNull { it.tag == "input" && it.name.contains("search", true) } ?: error("kein Suchfeld: " + els.take(25).joinToString { "${it.tag}/${it.name}/${it.label}" })
                val r = app.browser.type(e.i, "Düsseldorf", enter = true); val p2 = app.browser.read()
                check(p2.title.contains("Düsseldorf")) { "$r / ${p2.title} / ${p2.url}" }
                shot(out, "21-browser-suche"); "Geographie -> ${p3.title} -> zurück -> gesucht: ${p2.title}"
            }
            step("Browser: wirklich live") {
                // Ein Balken ändert in der Seite bei jedem Bild seine Farbe. Sieht man das in Pixies Fenster?
                app.browser.js("(function(){var d=document.createElement('div');d.id='pixietest';d.style.cssText='position:fixed;inset:0;z-index:2147483646';document.body.appendChild(d);var n=0;(function f(){n++;d.style.background='rgb('+(n*7%256)+','+(n*13%256)+',90)';if(d.isConnected)requestAnimationFrame(f)})();return 'ok'})()")
                delay(600)
                val w = window(); val bot = Robot(); val at = java.awt.Rectangle(w.x + w.width * 88 / 100, w.y + w.height / 2, 4, 4)
                val seen = HashSet<Int>(); var shots = 0; val until = System.currentTimeMillis() + 2000
                while (System.currentTimeMillis() < until) { seen += bot.createScreenCapture(at).getRGB(1, 1); shots++ }
                app.browser.js("(function(){document.getElementById('pixietest').remove();return 'ok'})()")
                check(!app.browser.liveFailed.value && app.browser.frame.value == null) { "Notlösung mit Einzelbildern aktiv" }
                check(seen.size >= 20) { "nur ${seen.size} verschiedene Bilder in 2 Sekunden ($shots Messungen)" }; "${seen.size} verschiedene Bilder in 2 Sekunden ($shots Messungen), keine Screenshots"
            }
            step("Browser: Mauszeiger und Menü über dem Live-Bild") {
                app.browser.js(PageScripts.cursor(0.8f, 0.9f, 0.5f, 0.4f)); delay(800); shot(out, "25-zeiger")
                app.browser.setVisible(false); delay(1200)
                val w = window(); val bot = Robot().apply { autoDelay = 60 }
                bot.mouseMove(w.x + w.width - 32, w.y + 62); click(bot); delay(1200); shot(out, "26-menue-ueber-karte")
                check(Covers.count == 1) { "Menü nicht gezählt: ${Covers.count}" }
                bot.keyPress(KeyEvent.VK_ESCAPE); bot.keyRelease(KeyEvent.VK_ESCAPE); delay(1200); shot(out, "27-karte-wieder-da")
                check(Covers.count == 0) { "Menü noch gezählt: ${Covers.count}" }; app.browser.setVisible(true); delay(800); "gezeigt"
            }
            step("Browser: lokale Adressen gesperrt") {
                check(runCatching { app.browser.open("http://127.0.0.1:80/") }.isFailure); "ja"
            }
            step("Browser: übernehmen und zurückgeben") {
                app.browser.takeOver(); delay(3000); full(out, "22-uebernommen"); app.browser.handBack(); delay(2500); full(out, "23-zurueckgegeben")
                val back = app.browser.read(); check(back.title.contains("Düsseldorf")) { back.title }; app.browser.idle(Defaults.MAIN_ID); app.browser.close(); "Seite blieb erhalten"
            }
            step("Vorlesen") {
                val de = Speaker.say("Hallo", "de", silent = true); val en = Speaker.say("Hello", "en", silent = true)
                check(de in setOf(0, Speaker.NO_VOICE) && en == 0) { "de=$de en=$en" }; "deutsche Stimme: ${if (de == 0) "ja" else "auf diesem Rechner nicht installiert"}, englische geht"
            }
            step("Mikrofon") { val v = VoiceInput(app); "Meldung ohne Mikrofon: ${v.problem()?.let { VoiceInput.message(it) } ?: "Mikrofon da"}" }
            step("KI ohne Internet") {
                val m = LocalCatalog.qwen2b; app.openRequest.value = "local"; delay(1500); shot(out, "24-modelle")
                app.localModels.download(m, "") { _, _ -> }.getOrThrow(); check(app.localModels.isReady(m)); app.prefs.setMode("local")
                val t0 = System.currentTimeMillis(); val a = app.engine.test("local").getOrThrow(); val t1 = System.currentTimeMillis()
                val b = app.headless.reply(Defaults.MAIN_ID, "Notier dir bitte: Milch und Eier kaufen") ?: error("keine Antwort"); val t2 = System.currentTimeMillis()
                "„${a.take(60)}“ (${(t1 - t0) / 1000} s), dann „${b.take(100)}“ (${(t2 - t1) / 1000} s), Notizen: ${app.repo.notes.getAll().map { it.title }}"
            }
            step("Absturzbericht") { check(!File(app.filesDir, "last_crash.txt").exists()) { File(app.filesDir, "last_crash.txt").readText() }; check(!File(app.filesDir, "last_error.txt").exists()) { File(app.filesDir, "last_error.txt").readText() }; "keiner" }
            step("Meldungen") { check(Notifier.canNotify(app)) { "Infobereich fehlt" }; "Infobereich vorhanden" }
            app.browser.quit(); exitProcess(if (failed) 1 else 0)
        }
    }

    private fun window(): Window = Window.getWindows().first { it.isVisible && it is androidx.compose.ui.awt.ComposeWindow }
    /** Der ganze Bildschirm, für Fenster außerhalb von Pixie. */
    private fun full(out: File, name: String) { ImageIO.write(Robot().createScreenCapture(java.awt.Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize)), "png", File(out, "$name.png")) }
    private fun click(bot: Robot) { bot.mousePress(InputEvent.BUTTON1_DOWN_MASK); bot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }

    private fun shot(out: File, name: String) {
        val w = window()
        ImageIO.write(Robot().createScreenCapture(w.bounds), "png", File(out, "$name.png"))
    }
}
