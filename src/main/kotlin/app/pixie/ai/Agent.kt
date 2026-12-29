package app.pixie.ai

import app.pixie.data.Source
import app.pixie.util.runCatchingC
import kotlinx.serialization.json.put
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class AgentResult(val text: String, val provider: String, val sources: List<Source>, val activity: List<String>, val files: List<String> = emptyList())

/**
 * Der Agenten-Kreislauf: Pixie antwortet, ruft bei Bedarf Werkzeuge auf, bekommt die Ergebnisse
 * und antwortet weiter. Höchstens [maxSteps] Runden gegen Endlosschleifen.
 */
/**
 * Erkennt Antworten, bei denen Pixie nur ankündigt oder höflich nachfragt, statt zu handeln
 * ("Ich erstelle jetzt die Datei …", "Soll ich das machen?"). Dann schickt der Kreislauf selbst ein "Ja, mach es".
 */
object Unfinished {
    private val announce = Regex("(ich (werde|erstelle|mache|schreibe|trage|füge|suche|prüfe|lege|rechne|generiere|öffne|lade|aktualisiere|fülle|recherchiere|kümmere)\\b.{0,80}(jetzt|gleich|direkt|nun|sofort|als nächstes)|einen moment|gib mir (kurz|einen|ein)|ich fange (jetzt |gleich )?an|ich lege (jetzt )?los|ich mache mich (jetzt )?(an|auf))", RegexOption.IGNORE_CASE)
    /** Alles, was etwas sendet, löscht oder bezahlt, wird nie automatisch angestoßen. */
    private val risky = Regex("send|schick|verschick|lösch|entfern|zahl|überweis|kauf|buch|bestell|poste|veröffentlich|absag", RegexOption.IGNORE_CASE)

    /**
     * Nur wenn die Antwort selbst eine Absicht ankündigt ("Ich erstelle jetzt …") oder nach Werkzeugen nichts sagt.
     * Echte Rückfragen ("Soll ich …?") bleiben bei der Person, vor allem bei riskanten Aktionen.
     */
    fun check(text: String, afterTools: Boolean): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return afterTools
        if (t.length >= 400 || t.endsWith("?") || risky.containsMatchIn(t)) return false
        return announce.containsMatchIn(t)
    }

    private val claim = Regex("(habe|hab|haben)\\b[^.\\n]{0,60}\\b(erstellt|gespeichert|eingetragen|angelegt|hinzugefügt|gelöscht|geändert|geschickt|gesendet|ausgefüllt|erledigt|aktualisiert|notiert|gemerkt|geplant|beobachtet|bereitgestellt|angehängt)|(ist|sind|wurde|wurden)\\b[^.\\n]{0,30}\\b(erledigt|fertig|erstellt|gespeichert|angehängt|bereitgestellt|eingetragen)|als notiz gespeichert|ich beobachte (die seite )?jetzt", RegexOption.IGNORE_CASE)

    /** Behauptet die Antwort, etwas sei getan, ohne dass ein Werkzeug erfolgreich war? */
    fun claimsDone(text: String) = claim.containsMatchIn(text)

    /** Grobe Erkennung, ob ein Werkzeug-Ergebnis ein Misserfolg war. */
    fun looksFailed(result: String): Boolean {
        val r = result.trim()
        // Fremde Inhalte (Webseite, Datei) sind ein geliefertes Ergebnis, egal was darin steht.
        return !r.startsWith("<<") && (failStart.containsMatchIn(r) || failAnywhere.containsMatchIn(r.take(160)))
    }

    private val failStart = Regex("^(Fehler|Rechenfehler|Kein |Keine |Abgelehnt|Nicht verfügbar|Unbekannt|Dazu gibt es|Datum nicht|Wert nicht|Zeit nicht|Es ist noch keine Vorlage|Aus Sicherheit nicht|Zeitüberschreitung|Das Werkzeug „|${app.pixie.agent.RunJournal.UNCLEAR})")
    private val failAnywhere = Regex("nicht gefunden|gibt es nicht|kenne ich nicht|liegt in der Vergangenheit", RegexOption.IGNORE_CASE)

    private val denies = Regex("(kein|keine|fehlt|fehlen)[^.\\n]{0,60}(werkzeug|funktion|möglichkeit|berechtigung)[^.\\n]{0,80}(export|senden|schick|pdf|datei|erstell|bereitstell)|(kann|könnte|darf)[^.\\n]{0,40}(keine|nicht)[^.\\n]{0,50}(pdf|datei|dokument)[^.\\n]{0,40}(senden|schicken|exportieren|erstellen|bereitstellen|liefern|anhängen)|nicht (direkt )?(exportieren|als pdf (senden|schicken|erstellen))|werkzeug[^.\\n]{0,30}(zum|für) (export|senden)", RegexOption.IGNORE_CASE)

    /** Behauptet die Antwort, Dateien lassen sich nicht erstellen oder senden? Das stimmt in Pixie nie. */
    fun deniesExport(text: String) = denies.containsMatchIn(text)

    private val promise = Regex("(ich )?(melde mich|antworte|schreibe dir|schreib dir|erinnere dich|sage dir bescheid|gebe dir bescheid|komme (dann )?(darauf )?zurück|schicke dir|sende dir|werde mich melden)[^.\\n]{0,50}(in \\d+|gleich|später|morgen|um \\d|nachher|heute abend|nächste)|in \\d+ (minuten|min|stunden|std)[^.\\n]{0,40}(melde|antworte|erinnere|schreibe|gebe|sage)", RegexOption.IGNORE_CASE)
    private val laterWish = Regex("(in|nach)\\s*\\d+\\s*(minuten|min|stunden|std|sekunden|tagen?)|morgen|später|nachher|heute abend|um \\d{1,2}(:\\d{2})? ?uhr|jeden (tag|morgen|abend|montag|dienstag|mittwoch|donnerstag|freitag)", RegexOption.IGNORE_CASE)

    /** Verspricht die Antwort etwas für später (Melden, Erinnern), ohne dass es eingeplant wurde? */
    fun promisesLater(text: String) = promise.containsMatchIn(text)

    /** Hat die Person um etwas zu einer bestimmten späteren Zeit gebeten? */
    fun wantsLater(userText: String) = laterWish.containsMatchIn(userText) && Regex("antworte|melde|sag|schreib|erinner|schick|sende|mach|erstell|prüf|such|zeig|ruf", RegexOption.IGNORE_CASE).containsMatchIn(userText)

    const val SCHEDULE_NUDGE = "Du hast der Person etwas für später versprochen, aber nichts eingeplant. Plane es jetzt wirklich mit schedule_job (für etwas, das DU später tun sollst, mit in_minutes oder when) oder create_task (nur eine Erinnerung). Sag erst danach, dass es eingeplant ist."
    private val tsWords = Regex("stundenzettel|arbeitszeit|stundennachweis|\\bzettel", RegexOption.IGNORE_CASE)
    private val sendWords = Regex("pdf|export|schick|send|sende|mach|erstell|liefer|gib mir|hol|zeig", RegexOption.IGNORE_CASE)

    /** Will die Person ausdrücklich ihren Stundenzettel als PDF? */
    fun wantsTimesheetPdf(userText: String) = tsWords.containsMatchIn(userText) && sendWords.containsMatchIn(userText)

    private val deniesCap = Regex("sprachmodell|ki-assistent[^.\\n]{0,80}(keinen|kein) (direkten )?zugriff|keinen (direkten )?zugriff auf (deinen|den|dein) (browser|app|handy|telefon)|(kann|könnte|darf) [^.\\n]{0,30}(leider )?(keine|nicht)[^.\\n]{0,40}(webseiten?|seiten?|links?|apps?|browser)[^.\\n]{0,40}(aufrufen|öffnen|besuchen|starten|bedienen)|(öffne|öffnest) (den|die|dein)[^.\\n]{0,30}(browser|app) (selbst|auf deinem)|du musst (die|den)[^.\\n]{0,30}(app|browser)[^.\\n]{0,30}öffnen", RegexOption.IGNORE_CASE)

    /** Behauptet die Antwort, Links, Apps oder den Browser nicht bedienen zu können? Das stimmt in Pixie nicht. */
    fun deniesCapability(text: String) = deniesCap.containsMatchIn(text)

    const val CAPABILITY_NUDGE = "Das stimmt nicht: Du hast einen eigenen Browser. Öffne und bediene Webseiten mit browser_open, browser_read, browser_click und browser_type (open_link und open_app nur, wenn die Person ausdrücklich die App oder den Browser will). Ruf jetzt das passende Werkzeug auf, zum Beispiel browser_open mit der Adresse. Sag nicht, du seist nur ein Sprachmodell."
    private val openVerbs = Regex("öffne|öffnen|ruf|geh|gehe|zeig|besuch|starte|mach .{0,15}auf|bring mich", RegexOption.IGNORE_CASE)

    private val externalWords = Regex("in der app|die app|app öffnen|im normalen browser|im handy-?browser|extern|auf dem handy öffnen|chrome", RegexOption.IGNORE_CASE)

    /** Will die Person ausdrücklich die App oder den normalen Browser statt Pixies eigenem Browser? */
    fun wantsExternalApp(userText: String) = externalWords.containsMatchIn(userText)

    /** Adresse, die die Person öffnen will ("öffne youtube.com"), sonst null. */
    fun wantsOpenLink(userText: String): String? = if (openVerbs.containsMatchIn(userText)) DeviceTools.extractUrl(userText) else null

    const val EXPORT_NUDGE = "Das stimmt nicht: Du kannst Dateien erstellen, und sie hängen automatisch an deiner Antwort. Nimm create_document (neues Dokument), timesheet_pdf (Stundenzettel mit gespeicherter Vorlage) oder pdf_fill_form und pdf_add_text (vorhandene PDF) und ruf es jetzt auf. Frag nicht, nenne kein fehlendes Werkzeug."
    const val CLAIM_NUDGE = "Du hast in dieser Antwort gesagt, etwas sei erledigt, aber kein Werkzeug war erfolgreich. Führe es jetzt wirklich mit dem passenden Werkzeug aus, oder sag der Person ehrlich, dass es nicht geklappt hat."
    const val CLAIM_NOTE = "\n\n*Hinweis: Dafür hat gerade kein Werkzeug erfolgreich gearbeitet. Bitte prüf es, bevor du dich darauf verlässt.*"
    const val NUDGE = "Ja, mach es jetzt direkt mit deinen Werkzeugen, ohne weitere Rückfrage, und liefere das fertige Ergebnis. Käufe, Löschungen und Nachrichten an andere nur mit Freigabe."
}

class AgentRunner(private val engine: TurnEngine) {
    /** Legt etwas neu an: Mit denselben Angaben nur einmal pro Lauf, auch wenn das Modell es doppelt aufruft oder der Lauf neu aufgenommen wird. */
    private val once = Regex("create_.*|remember|schedule_job|draft_email|slack_post|notion_create_page|track_goal|goal_log|watch_page")

    suspend fun run(
        system: String,
        history: List<Msg>,
        thinking: Boolean,
        tools: List<ToolDef>,
        ctx: ToolContext,
        maxSteps: Int = 10,
        background: Boolean = false,
        control: app.pixie.agent.RunControl? = null,
        recorder: app.pixie.agent.StepRecorder? = null,
        onTool: (String?) -> Unit = {},
        onProvider: (String) -> Unit = {},
        onDelta: (String) -> Unit = {},
        onActivity: (String) -> Unit = {},
        onSources: (List<Source>) -> Unit = {},
        /** Protokoll zum Weitermachen nach einer Unterbrechung. */
        journal: app.pixie.agent.RunJournal? = null,
        /** Aktueller Schritt des Plans für die Anzeige. */
        onPlan: (String?) -> Unit = {},
    ): AgentResult {
        val msgs = history.toMutableList()
        val text = StringBuilder()
        val sources = LinkedHashMap<String, Source>()
        val activity = java.util.Collections.synchronizedList(ArrayList<String>())
        var provider = ""
        val collect: (List<Source>) -> Unit = { l -> l.forEach { sources.putIfAbsent(it.url, it) }; onSources(sources.values.toList()) }
        val files = java.util.Collections.synchronizedList(ArrayList<String>())
        val plan = app.pixie.agent.RunPlan()
        // Nur die eigenen Worte der Person zählen als Auftrag, nicht der Inhalt angehängter Dateien.
        val asked = Untrusted.ownWords((history.lastOrNull { it is Msg.User } as? Msg.User)?.text.orEmpty())
        val guard = app.pixie.agent.RunGuard(ctx.guard.userText.ifEmpty { asked }, sawForeign = ctx.guard.sawForeign || history.any { it is Msg.User && Untrusted.contains(it.text) })
        val progress: (String) -> Unit = { activity += it; onActivity(it) }
        val toolCtx = ctx.copy(onSources = collect, onFile = { files += it }, onProgress = progress, plan = plan, guard = guard)

        var step = 0
        var nudges = 0
        var toolsDownShown = false
        var successes = 0
        var claimNudges = 0
        var exportNudges = 0
        var scheduleNudges = 0
        var scheduled = false
        var planNudges = 0
        var fileNudges = 0
        val done = HashMap<String, String>()
        val failed = HashMap<String, Int>()
        fun key(c: ToolCall) = c.name + c.args.toString()
        fun note(c: ToolCall, result: String) {
            guard.observe(result)
            if (Unfinished.looksFailed(result)) { failed.merge(key(c), 1, Int::plus); return }
            successes++; done[key(c)] = result
            if (c.name == "schedule_job" || c.name == "create_task") scheduled = true
        }
        // Unterbrochener Auftrag: mit allem weitermachen, was schon getan war.
        journal?.load()?.let { s ->
            if (s.msgs.isNotEmpty()) {
                msgs += s.msgs; files += s.files
                s.msgs.forEach { if (it is Msg.Tool) note(it.call, it.result) }
                plan.set(s.plan.map { it.first }); s.plan.forEachIndexed { i, p -> plan.mark(listOf(i + 1), p.second, "") }
                (s.activity + "Nach Unterbrechung weitergemacht").forEach { activity += it; onActivity(it) }
                step = s.msgs.count { it is Msg.Assistant }.coerceAtMost(maxSteps - 2)
                onPlan(plan.label())
            }
            journal.started()
        }
        while (true) {
            currentCoroutineContext().ensureActive()
            control?.gate()
            (ctx.appContext as? app.pixie.PixieApp)?.browser?.let { if (it.working.value && it.owner.value == ctx.conversationId) it.awaitReturn() }
            val last = step >= (if (tools.any { it.name.startsWith("browser_") }) maxOf(maxSteps, 18) else maxSteps)
            val stepTools = if (last) emptyList() else ToolGroups.select(tools, msgs)
            if (text.isNotEmpty()) onDelta("\n\n").also { text.append("\n\n") }
            val roundStart = text.length
            val out = engine.turn(
                system = system + (if (plan.steps.isEmpty()) "" else "\n\nDein Plan für diesen Auftrag (mit plan_step abhaken):\n${plan.render()}") + if (last) "\n\nDas Schrittlimit ist erreicht. Antworte jetzt abschließend ohne weitere Werkzeuge und sag ehrlich, was offen geblieben ist." else "",
                msgs = msgs, thinking = thinking, tools = stepTools,
                onProvider = { provider = it; onProvider(it) },
                onDelta = { text.append(it); onDelta(it) },
                onSources = collect,
                background = background,
            )
            provider = out.provider
            out.result.toolsDropped?.let { why ->
                if (!toolsDownShown) {
                    toolsDownShown = true
                    val note = "Werkzeuge waren gerade nicht verfügbar"
                    activity += note; onActivity(note)
                    runCatchingC { ctx.repo.addLog(app.pixie.data.LogKind.SYSTEM, "$note: $why", "fehler") }
                    val hint = "\n\n*Hinweis: Meine Werkzeuge sind gerade ausgefallen, deshalb habe ich nichts ausgeführt.*"
                    text.append(hint); onDelta(hint)
                }
            }
            // Auffangnetz für Links: Hat das Modell trotz Anstoß nicht geöffnet, öffnet die App die Adresse selbst (mit offenem Hinweis).
            val canBrowse = tools.any { it.name == "browser_open" }
            val openAsk = if (canBrowse) Unfinished.wantsOpenLink(asked) else null
            if (out.result.calls.isEmpty() && openAsk != null && successes == 0 && (exportNudges >= 1 || claimNudges >= 1 || last) && (Unfinished.deniesCapability(out.result.text) || out.result.text.isBlank() || Unfinished.claimsDone(out.result.text))) {
                val external = Unfinished.wantsExternalApp(asked)
                val o = app.pixie.agent.ToolExecutor.execute(ToolCall("fb${System.nanoTime()}", if (external) "open_link" else "browser_open", kotlinx.serialization.json.buildJsonObject { put("url", openAsk) }), toolCtx)
                o.activity?.let { activity += it; onActivity(it) }
                val msg = "\n\n**Korrektur:** ${if (Unfinished.looksFailed(o.result) || o.result.startsWith("Fehler") || o.result.startsWith("Diese Adresse")) o.result else "Das Modell hat das Werkzeug nicht aufgerufen, deshalb habe ich $openAsk selbst ${if (external) "geöffnet" else "im eigenen Browser geöffnet. Sag mir, was ich dort als Nächstes tun soll"}."}"
                text.append(msg); onDelta(msg)
                break
            }
            if (out.result.calls.isEmpty() && tools.isNotEmpty() && !last && exportNudges < 1 && files.isEmpty() && (Unfinished.deniesExport(out.result.text) || canBrowse && Unfinished.deniesCapability(out.result.text))) {
                exportNudges++
                msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                msgs += Msg.User(if (canBrowse && Unfinished.deniesCapability(out.result.text)) Unfinished.CAPABILITY_NUDGE else Unfinished.EXPORT_NUDGE, emptyList())
                step++
                continue
            }
            // Versprechen für später ohne Einplanung: einmal anstoßen, sonst die App selbst einplanen (mit offenem Hinweis).
            val userAsk = asked
            if (out.result.calls.isEmpty() && !scheduled && tools.isNotEmpty() && Unfinished.wantsLater(userAsk) && (Unfinished.promisesLater(out.result.text) || out.result.text.isBlank() && step > 0 || Unfinished.claimsDone(out.result.text))) {
                if (scheduleNudges < 1 && !last) {
                    scheduleNudges++
                    msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                    msgs += Msg.User(Unfinished.SCHEDULE_NUDGE, emptyList())
                    step++
                    continue
                }
                val rel = Tools.parseRelative(userAsk)
                if (rel != null) {
                    val minutes = ((rel - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
                    val o = app.pixie.agent.ToolExecutor.execute(ToolCall("fb${System.nanoTime()}", "schedule_job", kotlinx.serialization.json.buildJsonObject {
                        put("title", "Auftrag der Person"); put("instruction", "Erledige jetzt, worum die Person gebeten hat: \"${userAsk.take(300)}\". Melde dich dazu im Chat."); put("in_minutes", minutes.toString())
                    }), toolCtx)
                    val msg = if (Unfinished.looksFailed(o.result)) "\n\n**Korrektur:** Das Einplanen hat nicht geklappt: ${o.result}" else "\n\n**Korrektur:** Das Modell hat nichts eingeplant, deshalb habe ich es selbst für in $minutes Minuten eingeplant."
                    o.activity?.let { activity += it; onActivity(it) }
                    text.append(msg); onDelta(msg)
                } else {
                    val msg = "\n\n*Hinweis: Ich habe das nicht wirklich eingeplant. Sag mir bitte die genaue Uhrzeit, dann plane ich es ein.*"
                    text.append(msg); onDelta(msg)
                }
                break
            }
            // Auffangnetz: Hat ein (meist kleines lokales) Modell trotz Anstoß das Werkzeug nicht aufgerufen, erstellt die App die gewünschte
            // Stundenzettel-PDF selbst und sagt das offen dazu. Nur wenn die Person sie ausdrücklich wollte und noch keine Datei entstanden ist.
            if (out.result.calls.isEmpty() && files.isEmpty() && successes == 0 && toolCtx.timesheet != null && (exportNudges >= 1 || claimNudges >= 1 || last) &&
                Unfinished.wantsTimesheetPdf(asked) &&
                (out.result.text.isBlank() || Unfinished.deniesExport(out.result.text) || Unfinished.claimsDone(out.result.text))
            ) {
                val o = app.pixie.agent.ToolExecutor.execute(ToolCall("fb${System.nanoTime()}", "timesheet_pdf", kotlinx.serialization.json.JsonObject(emptyMap())), toolCtx)
                val msg = if (Unfinished.looksFailed(o.result)) "\n\n**Korrektur:** ${o.result}" else "\n\n**Korrektur:** Das Modell hat das Werkzeug nicht aufgerufen, deshalb habe ich die Stundenzettel-PDF selbst erstellt. Sie hängt an dieser Nachricht."
                o.activity?.let { activity += it; onActivity(it) }
                text.append(msg); onDelta(msg)
                break
            }
            if (out.result.calls.isEmpty() && tools.isNotEmpty() && successes == 0 && Unfinished.claimsDone(out.result.text)) {
                if (claimNudges < 1 && !last) {
                    claimNudges++
                    msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                    msgs += Msg.User(Unfinished.CLAIM_NUDGE, emptyList())
                    step++
                    continue
                }
                text.append(Unfinished.CLAIM_NOTE); onDelta(Unfinished.CLAIM_NOTE)
            }
            if (out.result.calls.isEmpty() && !last && nudges < 2 && Unfinished.check(out.result.text, afterTools = step > 0)) {
                // Nur angekündigt oder höflich gefragt: nicht stehen bleiben, sondern weitermachen.
                nudges++
                msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                msgs += Msg.User(Unfinished.NUDGE, emptyList())
                step++
                continue
            }
            // Plan noch nicht fertig: einmal nachhaken, bevor die Antwort als fertig gilt.
            if (out.result.calls.isEmpty() && !last && planNudges < 1 && plan.open.isNotEmpty() && !out.result.text.trim().endsWith("?")) {
                planNudges++
                msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                msgs += Msg.User("Im Plan ist noch offen: ${plan.open.joinToString("; ") { it.text }}. Ist es schon erledigt, hak es mit plan_step ab. Sonst erledige es jetzt oder hak es als skipped mit Grund ab. Antworte danach abschließend und wiederhole nicht, was du schon geschrieben hast.")
                step++
                continue
            }
            // Fertige Dateien prüfen, bevor sie als Anhang erscheinen.
            val checkIn = ctx.appContext
            if (out.result.calls.isEmpty() && files.isNotEmpty() && checkIn != null) {
                val bad = files.toList().mapNotNull { f -> app.pixie.agent.ResultCheck.problem(checkIn, f)?.let { f to it } }
                if (bad.isNotEmpty()) {
                    files.removeAll(bad.map { it.first }.toSet())
                    val why = bad.joinToString(" ") { it.second }
                    if (!last && fileNudges < 1) {
                        fileNudges++
                        msgs += Msg.Assistant(out.result.text.ifBlank { "…" }, emptyList(), null, out.provider)
                        msgs += Msg.User("Ich habe die Datei geprüft: $why Erstelle sie jetzt noch einmal richtig, mit vollständigem Inhalt.")
                        done.clear()
                        step++
                        continue
                    }
                    val n = "\n\n**Korrektur:** $why Ich habe sie deshalb nicht angehängt."
                    text.append(n); onDelta(n)
                }
            }
            if (out.result.calls.isEmpty() || last) {
                if (out.result.text.isBlank() && roundStart > 0) text.setLength(maxOf(0, roundStart - 2))
                break
            }
            if (out.result.text.isBlank() && roundStart > 0) text.setLength(maxOf(0, roundStart - 2))
            val said = Msg.Assistant(out.result.text, out.result.calls, out.result.raw, out.provider)
            msgs += said
            journal?.assistant(said)
            for (c in out.result.calls) {
                currentCoroutineContext().ensureActive()
                onTool(c.name)
                val actBefore = activity.size; val filesBefore = files.size
                val earlier = done[key(c)]?.takeIf { once.matches(c.name) }
                val fails = failed[key(c)] ?: 0
                val o = when {
                    earlier != null -> ToolOutcome("Das ist mit genau diesen Angaben schon erledigt und wird nicht doppelt gemacht. Ergebnis war: ${earlier.take(300)}", null)
                    fails >= 2 -> ToolOutcome("Fehler: Genau dieser Aufruf ist schon $fails-mal gescheitert. Ändere die Angaben, nimm ein anderes Werkzeug oder sag ehrlich, dass es nicht geht.", null)
                    else -> app.pixie.agent.ToolExecutor.execute(c, toolCtx)
                }
                onTool(null)
                o.activity?.let { activity += it; onActivity(it) }
                recorder?.record(o.activity ?: c.name)
                note(c, o.result)
                val answer = Msg.Tool(c, Untrusted.limit(o.result, 8000))
                msgs += answer
                journal?.tool(answer, activity.toList().drop(actBefore), files.toList().drop(filesBefore), plan)
                onPlan(plan.label())
            }
            step++
        }
        // Nie ohne Antwort enden: Hat die KI nach getaner Arbeit keinen Text geschrieben, sagt Pixie selbst, was passiert ist.
        var finalText = text.toString().trim()
        if (finalText.isBlank() && (files.isNotEmpty() || activity.isNotEmpty())) {
            finalText = if (files.isNotEmpty()) "Fertig. Die Datei hängt an dieser Nachricht." + (activity.lastOrNull()?.let { " ($it)" } ?: "")
            else "Erledigt: " + activity.takeLast(3).joinToString("; ")
            onDelta(finalText)
        }
        return AgentResult(finalText, provider, sources.values.toList(), activity, files)
    }
}
