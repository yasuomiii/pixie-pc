package app.pixie.ai

/**
 * Schickt nicht alle Werkzeuge bei jeder Anfrage mit (das sprengt die Minutenlimits der Gratis-Anbieter),
 * sondern die Grundausstattung für alle Alltags-Aufgaben plus die Gruppen, die zur Unterhaltung passen.
 */
object ToolGroups {
    /** Immer dabei: alles, womit Pixie Dinge von selbst einordnet (Notiz, Aufgabe, Erinnerung, Termin, Beobachtung, Ziel, Projekt, Gedächtnis, Recherche). */
    val core = setOf(
        "get_datetime", "calculate", "web_search", "read_page", "deep_research",
        "remember", "forget", "create_note", "update_note", "find_notes",
        "create_task", "list_tasks", "complete_task", "schedule_job",
        "calendar_events", "create_event", "draft_email",
        "watch_page", "list_watches", "stop_watch",
        "create_goal", "list_goals", "track_goal", "goal_log", "create_project", "search_chats", "capabilities",
        "make_plan", "plan_step",
    )

    private val groups: List<Pair<Regex, Set<String>>> = listOf(
        // Alles rund um Dateien: Wer "PDF", "Datei", "export", "schick" oder "Zettel" sagt, bekommt IMMER auch die Werkzeuge zum Erstellen und zum Stundenzettel.
        Regex("pdf|formular|ausfüll|angehängt|dokument|datei|export|schick|send|sende|speicher|zettel|anhang|ausdruck|herunterlad", RegexOption.IGNORE_CASE) to setOf("pdf_info", "pdf_read_text", "pdf_tables", "pdf_fill_form", "pdf_add_text", "pdf_pages", "pdf_merge", "read_document", "list_files", "create_document", "edit_document", "convert_document", "create_chart", "timesheet_pdf", "timesheet_save_template", "timesheet_status"),
        Regex("datei|dokument|word|excel|powerpoint|pptx|docx|xlsx|csv|tabelle|präsentation|folien|bericht|liste|plan|rechnung|lebenslauf|bewerbung|erstell|download|herunterlad|als pdf|anhang|\\.pdf|html|code|programm|skript|diagramm|chart|grafik|tracker|umwandel|konvertier|ersetze|ergänze|spalte|zelle|folie|balken|kreisdiagramm|webseite bauen", RegexOption.IGNORE_CASE) to setOf("create_document", "edit_document", "convert_document", "create_chart", "read_document", "download_file", "list_files"),
        Regex("ordner|dateien|downloads?\\b|verschieb|kopier|umbenenn|aufräum|sortier|datei.{0,20}(lösch|entfern|such|find)", RegexOption.IGNORE_CASE) to setOf("folder_list", "folder_read", "folder_change", "manage_file", "list_files"),
        Regex("faktencheck|stimmt das|stimmt es|wahr|prüf|fake|quelle|beleg", RegexOption.IGNORE_CASE) to setOf("fact_check"),
        Regex("stundenzettel|arbeitszeit|arbeitsstunden|stunden|verschlaf|später gekommen|früher gegangen|urlaub|krank|pause|feiertag|bundesland|fsj|bfd", RegexOption.IGNORE_CASE) to setOf("timesheet_status", "timesheet_exception", "timesheet_pdf", "timesheet_save_template", "timesheet_settings", "pdf_info"),
        Regex("notiz|notier|aufschreib|zusammenfass|zusammenführ|aufräum|sortier", RegexOption.IGNORE_CASE) to setOf("update_note", "delete_note", "list_notes", "assign_to_project"),
        Regex("aufgabe|todo|to-do|erinner|fällig|erledigt|abhak|verschieb|änder|lösch|aufräum|sortier", RegexOption.IGNORE_CASE) to setOf("update_task", "delete_task", "list_tasks", "complete_task"),
        Regex("\\bziel|ziele|tracking|daueraufgabe|gewohnheit", RegexOption.IGNORE_CASE) to setOf("update_goal", "delete_goal", "list_goals", "track_goal", "goal_log"),
        Regex("projekt|zuordn|ordne|bereich|sortier|aufräum", RegexOption.IGNORE_CASE) to setOf("update_project", "delete_project", "assign_to_project", "create_project"),
        Regex("gedächtnis|merk|vergiss|vergessen|weißt du|vorliebe|korrigier|stimmt nicht", RegexOption.IGNORE_CASE) to setOf("list_memories", "update_memory", "forget_all", "forget"),
        Regex("termin|kalender|treffen|verschieb|absag|meeting", RegexOption.IGNORE_CASE) to setOf("update_event", "delete_event", "calendar_events", "create_event"),
        Regex("gespräch|nebenchat|neuer chat|chat anlegen|verlauf|leer|umbenenn|thema", RegexOption.IGNORE_CASE) to setOf("create_conversation", "rename_conversation", "delete_conversation", "clear_conversation", "list_conversations"),
        Regex("idee|vorschlag|inspir|wobei kannst|was kannst du|langweil", RegexOption.IGNORE_CASE) to setOf("suggest_ideas"),
        Regex("persona|stimme|charakter|ton |sprich wie|sei wie|stil", RegexOption.IGNORE_CASE) to setOf("list_personas", "save_persona", "delete_persona", "set_persona"),
        Regex("einstellung|ändere dein|nenn dich|dein name|heiß|dunkel|hell|design|theme|vibrier|haptik|vorles|denkmodus|tagesübersicht|unter-agent|lokal|offline|modell|anbieter|gemini|groq", RegexOption.IGNORE_CASE) to setOf("set_setting"),
        Regex("browser|webseite|website|öffne die seite|auf der seite|im internet|kaufen|kauf |bestell|buchen|buch |reserv|warenkorb|flug|flüge|hotel|ticket|vergleich|preis|angebot|lieferung|sendungs|paket|anmeld|einlogg|login|formular|ausfüllen im|shop", RegexOption.IGNORE_CASE) to setOf("browser_open", "browser_read", "browser_click", "browser_type", "browser_back", "browser_submit", "browser_show", "browser_close"),
        // Links und Apps: bei einer Adresse, einem bekannten Namen oder Verben wie öffnen/aufrufen/starten immer dabei
        Regex("öffne|öffnen|aufrufen|ruf .{0,20}auf|geh auf|gehe auf|starte|start |\\.(com|de|org|net|io|tv|at|ch|eu)\\b|https?://|www\\.|youtube|spotify|whatsapp|instagram|netflix|open_link|open_app|browser_open", RegexOption.IGNORE_CASE) to setOf("open_link", "open_app", "browser_open", "browser_read", "browser_click", "browser_type", "browser_back", "browser_submit", "browser_show"),
        Regex("foto|bild(er)? (von|suchen|aus)|fotos|galerie|aufnahme|selfie", RegexOption.IGNORE_CASE) to setOf("find_photos"),
        Regex("musik|spiel|song|lied|playlist|podcast|album", RegexOption.IGNORE_CASE) to setOf("play_music"),
        Regex("recherch|vergleich|untersuch|überblick|parallel|gleichzeitig|helfer|agent|programm|code|skript|app bauen|plan", RegexOption.IGNORE_CASE) to setOf("run_subagents"),
    )

    /** Textteile der letzten Nachrichten, an denen sich erkennen lässt, worum es gerade geht. */
    fun contextOf(msgs: List<Msg>): String = msgs.takeLast(4).joinToString("\n") { m ->
        when (m) {
            is Msg.User -> m.text.take(600)
            is Msg.Assistant -> m.text.take(300) + " " + m.calls.joinToString(" ") { it.name }
            is Msg.Tool -> m.call.name
        }
    }

    fun select(all: List<ToolDef>, msgs: List<Msg>): List<ToolDef> {
        if (all.size <= core.size + 2) return all.map(::slim)
        val ctx = contextOf(msgs)
        val wanted = HashSet(core)
        for ((re, names) in groups) if (re.containsMatchIn(ctx)) wanted += names
        // Module (Notion, Slack) werden nur angeboten, wenn sie verbunden sind. Dann bleiben sie immer dabei.
        return all.filter { it.name in wanted || it.name.startsWith("notion_") || it.name.startsWith("slack_") }.map(::slim)
    }

    /** Kürzt die Beschreibung auf den ersten Satz (höchstens ~190 Zeichen). Die genaue Nutzung steht im Systemtext. */
    fun slim(t: ToolDef): ToolDef {
        val d = t.description
        if (d.length <= 190) return t
        val cut = d.take(190)
        val end = cut.lastIndexOf(". ").takeIf { it > 60 } ?: cut.lastIndexOf(' ').coerceAtLeast(60)
        return ToolDef(t.name, cut.substring(0, end).trimEnd('.', ' ') + ".", t.params)
    }
}
