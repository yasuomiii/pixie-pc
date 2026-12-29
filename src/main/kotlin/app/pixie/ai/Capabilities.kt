package app.pixie.ai

import app.pixie.PixieApp
import app.pixie.modules.ModuleIds
import app.pixie.notify.Notifier
import app.pixie.pc.PcFeatures
import app.pixie.timesheet.TemplatePdf

/**
 * Die ehrliche Fähigkeiten-Übersicht in drei Gruppen. Wird mit dem echten Zustand der App gefüllt (Berechtigungen, Verbindungen, Vorlage),
 * damit Pixie nie etwas als möglich oder unmöglich ausgibt, was nicht stimmt.
 */
object Capabilities {
    class State(
        val hasCloudKey: Boolean, val localModel: Boolean, val calendar: Boolean, val notifications: Boolean,
        val notion: Boolean, val slack: Boolean, val tsTemplate: Boolean, val exactAlarms: Boolean,
        val folder: Boolean = false, val meaning: Boolean = false, val helpers: Boolean = false,
    )

    fun state(a: PixieApp): State = State(
        hasCloudKey = a.engine.configuredProviders().isNotEmpty(),
        localModel = a.localModels.readyModel() != null,
        calendar = a.calendar.canRead() && a.calendar.canWrite(),
        notifications = Notifier.canNotify(a),
        notion = a.modules.isConnected(ModuleIds.NOTION),
        slack = a.modules.isConnected(ModuleIds.SLACK),
        tsTemplate = TemplatePdf.hasTemplate(a),
        exactAlarms = a.scheduler.canExact(),
        folder = app.pixie.files.Folders.current(a) != null,
        meaning = a.localModels.isReady(app.pixie.local.LocalCatalog.meaning),
        helpers = a.prefs.subAgents.value,
    )

    fun report(s: State): String = buildString {
        appendLine("KANN ICH JETZT:")
        appendLine("- Chatten, erklären, schreiben, übersetzen, zusammenfassen, rechnen, recherchieren (Websuche, Tiefenrecherche, Faktencheck), Quellen vergleichen.")
        appendLine("- Dateien erstellen und anhängen: PDF, Word, Excel, PowerPoint, HTML (Tracker, Rechner, Übersichten), Text, CSV; Diagramme aus Excel/CSV-Daten; vorhandene Word/Excel/PowerPoint ändern und umwandeln (immer als neue Datei).")
        appendLine("- PDFs lesen, ausfüllen, beschriften, zusammenführen, Seiten auswählen, Tabellen herausholen (auch als Excel).")
        appendLine("- Programmcode schreiben und als Datei anhängen (ich führe ihn nicht aus). Dateien aus Gesprächen suchen, umbenennen, kopieren, löschen.")
        appendLine("- Mehrschrittige Aufträge planen, abarbeiten und nach einer Unterbrechung fortsetzen.")
        if (s.folder) appendLine("- Den freigegebenen Ordner durchsuchen, lesen und nach deiner Freigabe aufräumen.")
        if (s.helpers) appendLine("- Bis zu drei Helfer gleichzeitig: Recherche, Browser, Dateien, Programmieren, Planen, Prüfen.")
        appendLine("- Notizen, Aufgaben, Erinnerungen (einmalig und wiederkehrend), Ziele, Projekte, Gedächtnis, Gespräche, Personas und Einstellungen verwalten, alles per Chat.")
        appendLine("- Aufgaben für später selbst ausführen (zum Beispiel jeden Freitag um 17 Uhr etwas recherchieren) und Seiten oder Preise beobachten.")
        if (PcFeatures.BROWSER) appendLine("- Webseiten im eingebauten Browser öffnen, lesen, bedienen und Formulare ausfüllen; Produkte, Hotels, Flüge und Tickets suchen und vergleichen; Warenkörbe füllen.")
        else appendLine("- Webseiten lesen und vergleichen, und Seiten im normalen Browser öffnen.")
        appendLine("- Stundenzettel: ${if (s.tsTemplate) "Vorlage ist gespeichert, ich fülle sie automatisch aus." else "sobald du mir deine Vorlage-PDF schickst."}")
        if (s.hasCloudKey) appendLine("- Online-KI ist eingerichtet (Gedächtnis pflegen, Morgenübersicht, Wach-Runde).")
        if (s.localModel) appendLine("- Lokale KI ist geladen: einfache Aufgaben auch ohne Internet.")
        if (s.calendar) appendLine("- Kalender lesen und Termine vorschlagen, ändern oder löschen (immer erst nach deiner Freigabe).")
        if (s.notion) appendLine("- Notion lesen und Seiten vorschlagen (Freigabe).")
        if (s.slack) appendLine("- Slack lesen und Nachrichten vorschlagen (Freigabe).")
        appendLine()
        appendLine("BRAUCHT EINE ERWEITERUNG:")
        if (!s.hasCloudKey) appendLine("- Online-KI: einen kostenlosen Schlüssel (zum Beispiel Gemini) in den Einstellungen eintragen. Ohne ihn läuft nur die lokale KI.")
        if (!s.localModel && PcFeatures.LOCAL_MODELS) appendLine("- Offline-KI: ein lokales Modell laden (Einstellungen → Lokal).")
        if (!s.folder && PcFeatures.FOLDER) appendLine("- Dateien auf dem PC: einmal einen Ordner auswählen. Sag einfach „Zeig mir meinen Ordner“.")
        if (!s.meaning && PcFeatures.LOCAL_MODELS) appendLine("- Suche nach Bedeutung: ein kleines Zusatzmodell laden (Einstellungen → Lokal). Ohne es suche ich nach Wörtern.")
        if (!s.helpers) appendLine("- Mehrere Helfer gleichzeitig: in den Einstellungen einschalten. Verbraucht mehr vom Gratis-Limit.")
        if (!s.calendar && PcFeatures.CALENDAR) appendLine("- Kalender: Zugriff auf den Kalender erlauben.")
        if (!s.notifications) appendLine("- Meldungen: Benachrichtigungen erlauben, sonst kann ich mich nicht melden, wenn ich fertig bin.")
        if (!s.exactAlarms) appendLine("- Pünktliche Erinnerungen: genaue Alarme erlauben, sonst kommen sie einige Minuten später.")
        if (!s.notion) appendLine("- Notion: Zusatzmodul verbinden (Menü → Zusatzmodule).")
        if (!s.slack) appendLine("- Slack: Zusatzmodul verbinden (Menü → Zusatzmodule).")
        if (!s.tsTemplate) appendLine("- Stundenzettel: Vorlage-PDF einmal im Chat schicken.")
        appendLine("- E-Mails (Gmail) lesen oder Dateien aus Google Drive: dafür bräuchte es eine Google-Anmeldung. Das ist noch nicht eingebaut.")
        appendLine("- In der PC-Version noch nicht da: eigener Browser zum Bedienen von Webseiten, Kalender, Ordner durchsuchen, Spracheingabe und Vorlesen, Fotos, Musik, KI-Modelle ohne Internet.")
        appendLine("- Gesundheitsdaten (Schritte, Schlaf über Health Connect): noch nicht eingebaut.")
        appendLine("- Arbeiten bei ausgeschaltetem PC: bräuchte einen Server (zum Beispiel einen Zeitplan bei GitHub). Das ist noch nicht eingebaut.")
        appendLine()
        appendLine("GEHT TECHNISCH AKTUELL NICHT:")
        appendLine("- Passwörter, PINs oder Kartendaten selbst eintippen: Das tippst du immer selbst.")
        appendLine("- Kaufen, Buchen oder Absenden ohne dein ausdrückliches Ja mit Produkt und Summe.")
        appendLine("- Anrufe, WhatsApp, Bilder erzeugen, ein virtueller Computer oder beliebigen Programmcode ausführen.")
        appendLine("- Weiterarbeiten, wenn der PC aus ist oder Pixie beendet wurde.")
    }.trim()
}
