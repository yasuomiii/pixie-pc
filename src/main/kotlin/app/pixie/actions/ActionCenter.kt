package app.pixie.actions

import app.pixie.util.runCatchingC

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.pixie.ai.AppJson
import app.pixie.calendar.CalendarRepo
import app.pixie.data.ActionEntity
import app.pixie.data.ActionStatus
import app.pixie.data.ActionType
import app.pixie.data.LogKind
import app.pixie.data.PixieRepository
import app.pixie.data.Prefs
import app.pixie.notify.Notifier
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface ExecResult {
    class Done(val message: String) : ExecResult
    /** Muss von der Oberfläche gestartet werden (zum Beispiel das Mailprogramm). */
    class Launch(val intent: Intent, val message: String) : ExecResult
    class Failed(val message: String, val needsPermission: Boolean = false) : ExecResult
}

class ProposeResult(val action: ActionEntity, val autoRan: Boolean, val message: String)

/**
 * Die Genehmigungs-Warteschlange. Jede Aktion mit Wirkung nach außen wird hier zuerst als Vorschau
 * abgelegt. Erst nach deiner Freigabe (einmal oder allgemein) wird sie ausgeführt.
 */
class ActionCenter(
    private val ctx: Context,
    private val repo: PixieRepository,
    private val prefs: Prefs,
    private val calendar: CalendarRepo,
    private val modules: app.pixie.modules.ModuleClient? = null,
) {
    companion object {
        private val dayFmt = DateTimeFormatter.ofPattern("EEE, d. MMM yyyy 'um' HH:mm", Locale.GERMAN)
        private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMAN)

        fun fmt(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dayFmt)
        fun fmtTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

        fun mailIntent(to: String?, subject: String, body: String): Intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                if (!to.isNullOrBlank()) putExtra(Intent.EXTRA_EMAIL, to.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray())
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }
    }

    suspend fun proposeEvent(title: String, start: Long, end: Long, location: String?, description: String?, convId: String?): ProposeResult {
        val conflicts = if (calendar.canRead()) calendar.conflicts(start, end) else emptyList()
        val preview = buildString {
            appendLine(title)
            appendLine("${fmt(start)} bis ${fmtTime(end)} Uhr")
            if (!location.isNullOrBlank()) appendLine("Ort: $location")
            if (!description.isNullOrBlank()) appendLine(description.take(200))
            if (conflicts.isNotEmpty()) append("⚠ Überschneidet sich mit: " + conflicts.joinToString { "${it.title} (${fmtTime(it.start)}–${fmtTime(it.end)})" })
            else if (calendar.canRead()) append("Keine Überschneidung im Kalender.")
        }.trim()
        val params = buildJsonObject {
            put("title", title); put("start", start); put("end", end)
            location?.let { put("location", it) }; description?.let { put("description", it) }
        }
        return propose(ActionType.CALENDAR_EVENT, "Termin: $title", preview, params, convId)
    }

    suspend fun proposeEventUpdate(eventId: Long, title: String?, start: Long?, end: Long?, location: String?, convId: String?): ProposeResult {
        val old = calendar.find(eventId)
        val preview = buildString {
            appendLine("Bisher: ${old?.let { "${it.title}, ${fmt(it.start)}" } ?: "Termin $eventId"}")
            append("Neu: ")
            append(listOfNotNull(title, start?.let { fmt(it) }, end?.let { "bis ${fmtTime(it)} Uhr" }, location?.let { "Ort: $it" }).joinToString(", "))
        }.trim()
        val params = buildJsonObject { put("id", eventId); title?.let { put("title", it) }; start?.let { put("start", it) }; end?.let { put("end", it) }; location?.let { put("location", it) } }
        return propose(ActionType.CALENDAR_UPDATE, "Termin ändern: ${old?.title ?: eventId}", preview, params, convId)
    }

    suspend fun proposeEventDelete(eventId: Long, convId: String?): ProposeResult {
        val old = calendar.find(eventId)
        val preview = "Termin löschen: ${old?.let { "${it.title}, ${fmt(it.start)}" } ?: eventId.toString()}"
        return propose(ActionType.CALENDAR_DELETE, "Termin löschen: ${old?.title ?: eventId}", preview, buildJsonObject { put("id", eventId) }, convId)
    }

    /** Verbindlicher Schritt im Browser (Absenden, Kaufen, Buchen). Immer mit Freigabe, mit Produkt und Summe in der Vorschau. */
    suspend fun proposeBrowserSubmit(summary: String, index: Int, label: String, host: String, convId: String?): ProposeResult {
        val preview = "Auf $host: Klick auf „$label“\n\n${summary.take(500)}"
        val params = buildJsonObject { put("index", index); put("label", label); put("host", host); put("summary", summary) }
        return propose(ActionType.BROWSER_SUBMIT, "Absenden auf $host: ${summary.take(60)}", preview, params, convId)
    }

    suspend fun proposeEmail(to: String?, subject: String, body: String, convId: String?): ProposeResult {
        val preview = buildString {
            if (!to.isNullOrBlank()) appendLine("An: $to")
            appendLine("Betreff: $subject")
            append(body.take(500))
        }.trim()
        val params = buildJsonObject { to?.let { put("to", it) }; put("subject", subject); put("body", body) }
        return propose(ActionType.EMAIL_DRAFT, "E-Mail: $subject", preview, params, convId)
    }

    suspend fun proposeNotion(title: String, content: String, parentId: String?, convId: String?): ProposeResult {
        val preview = "In Notion anlegen:\n$title\n\n" + content.take(500)
        val params = buildJsonObject { put("title", title); put("content", content); parentId?.let { put("parent", it) } }
        return propose(ActionType.NOTION_PAGE, "Notion: $title", preview.trim(), params, convId)
    }

    suspend fun proposeSlack(channel: String, text: String, convId: String?): ProposeResult {
        val preview = "In Slack an #${channel.removePrefix("#")} senden:\n\n" + text.take(600)
        val params = buildJsonObject { put("channel", channel); put("text", text) }
        return propose(ActionType.SLACK_MESSAGE, "Slack: #${channel.removePrefix("#")}", preview, params, convId)
    }

    /** Änderungen im freigegebenen Ordner. Jedes Mal mit Freigabe und vollständiger Liste der Löschungen. */
    suspend fun proposeFolder(count: Int, preview: String, ops: kotlinx.serialization.json.JsonArray, folder: String, convId: String?): ProposeResult =
        propose(ActionType.FOLDER_CHANGE, "$count Änderung${if (count == 1) "" else "en"} im Ordner", preview, buildJsonObject { put("ops", ops); put("folder", folder) }, convId)

    private suspend fun propose(type: String, title: String, preview: String, params: JsonObject, convId: String?): ProposeResult {
        val a = ActionEntity(repo.newId(), type, title, preview, params.toString(), ActionStatus.PENDING, convId, System.currentTimeMillis())
        repo.actions.upsert(a)
        repo.addLog(LogKind.ACTION, "Möchte: $title", "wartet")
        // Stufe "Selbstständig": Eine Routine mit Außenwirkung, die genau so schon einmal freigegeben und ausgeführt wurde, läuft ohne neue Frage.
        // Nie bei Löschen oder Ändern von Terminen, nie bei E-Mails (die braucht dein Mailprogramm) und nie bei Käufen (die gibt es nicht).
        val repeatedRoutine = prefs.autonomy.value == "auto" && type in listOf(ActionType.CALENDAR_EVENT, ActionType.NOTION_PAGE, ActionType.SLACK_MESSAGE) &&
            repo.actions.getAll().any { it.type == type && it.title == title && it.status == ActionStatus.DONE && it.id != a.id }
        if ((type in prefs.autoApprove.value && type !in ActionType.neverAlways) || repeatedRoutine) {
            val r = approve(a.id, always = false, background = true)
            val msg = when (r) { is ExecResult.Done -> r.message; is ExecResult.Launch -> r.message; is ExecResult.Failed -> r.message }
            return ProposeResult(repo.actions.get(a.id) ?: a, r !is ExecResult.Failed, "Laut deiner allgemeinen Erlaubnis sofort ausgeführt: $msg")
        }
        Notifier.showApprovalWaiting(ctx, title)
        return ProposeResult(a, false, "Liegt zur Freigabe bereit. Die Person bestätigt es im Pop-up im Chat (oder in der Bibliothek → Freigaben). Sag ihr das.")
    }

    /** [always] merkt sich die Erlaubnis für diesen Aktionstyp. */
    suspend fun approve(id: String, always: Boolean, background: Boolean = false): ExecResult {
        val a = repo.actions.get(id) ?: return ExecResult.Failed("Die Aktion gibt es nicht mehr.")
        if (a.status != ActionStatus.PENDING) return ExecResult.Failed("Das wurde schon entschieden.")
        if (always && a.type !in ActionType.neverAlways) prefs.setAutoApprove(a.type, true)
        val r = execute(a)
        val now = System.currentTimeMillis()
        when (r) {
            is ExecResult.Done -> { repo.actions.upsert(a.copy(status = ActionStatus.DONE, decidedAt = now, result = r.message)); repo.addLog(LogKind.ACTION, "Ausgeführt: ${a.title}") }
            is ExecResult.Launch -> {
                repo.actions.upsert(a.copy(status = ActionStatus.DONE, decidedAt = now, result = r.message)); repo.addLog(LogKind.ACTION, "Übergeben: ${a.title}")
                if (background) Notifier.showMailReady(ctx, r.intent, a.title)
            }
            is ExecResult.Failed -> {
                if (r.needsPermission) repo.addLog(LogKind.ACTION, "Wartet auf Erlaubnis: ${a.title}", "wartet")
                else { repo.actions.upsert(a.copy(status = ActionStatus.FAILED, decidedAt = now, result = r.message)); repo.addLog(LogKind.ACTION, "Fehlgeschlagen: ${a.title} (${r.message})", "fehler") }
            }
        }
        return r
    }

    suspend fun reject(id: String) {
        val a = repo.actions.get(id) ?: return
        if (a.status != ActionStatus.PENDING) return
        repo.actions.upsert(a.copy(status = ActionStatus.REJECTED, decidedAt = System.currentTimeMillis(), result = "Abgelehnt"))
        repo.addLog(LogKind.ACTION, "Abgelehnt: ${a.title}", "abgelehnt")
    }

    private suspend fun execute(a: ActionEntity): ExecResult {
        val p = runCatchingC { AppJson.parseToJsonElement(a.paramsJson) as JsonObject }.getOrNull() ?: return ExecResult.Failed("Die Daten der Aktion sind kaputt.")
        fun str(k: String) = (p[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
        fun lng(k: String) = str(k)?.toLongOrNull()
        return when (a.type) {
            ActionType.CALENDAR_EVENT -> {
                if (!calendar.canWrite() || !calendar.canRead()) return ExecResult.Failed("Dafür brauche ich Zugriff auf deinen Kalender.", needsPermission = true)
                val id = calendar.insert(str("title").orEmpty(), lng("start") ?: return ExecResult.Failed("Startzeit fehlt."), lng("end") ?: return ExecResult.Failed("Endzeit fehlt."), str("location"), str("description"))
                if (id == null) ExecResult.Failed("Der Termin konnte nicht eingetragen werden. Gibt es einen beschreibbaren Kalender auf dem PC?")
                else ExecResult.Done("Im Kalender eingetragen.")
            }
            ActionType.BROWSER_SUBMIT -> {
                val pa = ctx.applicationContext as? app.pixie.PixieApp ?: return ExecResult.Failed("Nicht verfügbar.")
                val msg = pa.browser.clickApproved((lng("index") ?: return ExecResult.Failed("Element fehlt.")).toInt(), str("label").orEmpty(), str("host").orEmpty())
                if (msg.startsWith("Geklickt")) ExecResult.Done("Im Browser abgeschickt. Lies die Seite, um die Bestätigung zu sehen.") else ExecResult.Failed(msg)
            }
            ActionType.FOLDER_CHANGE -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val pa = ctx.applicationContext as? app.pixie.PixieApp ?: return@withContext ExecResult.Failed("Nicht verfügbar.")
                val f = app.pixie.files.Folders.current(pa)
                if (f == null || pa.prefs.folderUri.value != str("folder")) return@withContext ExecResult.Failed("Der freigegebene Ordner hat sich geändert. Es wurde nichts gemacht.")
                val ops = app.pixie.files.Folders.parse(p["ops"] as? kotlinx.serialization.json.JsonArray ?: return@withContext ExecResult.Failed("Die Daten der Aktion sind kaputt."))
                val (ok, bad) = app.pixie.files.FolderOps.execute(f, ops) { id -> app.pixie.ai.DocTools.resolve(pa, id)?.let { it.inputStream() to app.pixie.files.FolderOps.mime(app.pixie.ai.Attachments.attachmentLabel(pa, id)) } }
                when {
                    bad.isEmpty() -> ExecResult.Done("$ok erledigt.")
                    ok == 0 -> ExecResult.Failed("Nichts davon hat geklappt. ${bad.take(3).joinToString(" ")}")
                    else -> ExecResult.Done("$ok erledigt, ${bad.size} nicht: ${bad.take(3).joinToString(" ")}")
                }
            }
            ActionType.CALENDAR_UPDATE -> {
                if (!calendar.canWrite() || !calendar.canRead()) return ExecResult.Failed("Dafür brauche ich Zugriff auf deinen Kalender.", needsPermission = true)
                val ok = calendar.update(lng("id") ?: return ExecResult.Failed("Termin fehlt."), str("title"), lng("start"), lng("end"), str("location"))
                if (ok) ExecResult.Done("Termin geändert.") else ExecResult.Failed("Der Termin konnte nicht geändert werden.")
            }
            ActionType.CALENDAR_DELETE -> {
                if (!calendar.canWrite() || !calendar.canRead()) return ExecResult.Failed("Dafür brauche ich Zugriff auf deinen Kalender.", needsPermission = true)
                if (calendar.delete(lng("id") ?: return ExecResult.Failed("Termin fehlt."))) ExecResult.Done("Termin gelöscht.") else ExecResult.Failed("Der Termin konnte nicht gelöscht werden.")
            }
            ActionType.EMAIL_DRAFT -> ExecResult.Launch(
                mailIntent(str("to"), str("subject").orEmpty(), str("body").orEmpty()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                "An dein Mailprogramm übergeben.",
            )
            ActionType.NOTION_PAGE -> try {
                val url = modules?.notionCreate(str("title").orEmpty(), str("content").orEmpty(), str("parent")) ?: return ExecResult.Failed("Notion ist nicht verbunden.")
                ExecResult.Done("In Notion angelegt.")
            } catch (e: app.pixie.ai.AiException) { ExecResult.Failed(e.detail.ifBlank { "Notion hat nicht geklappt." }) }
            ActionType.SLACK_MESSAGE -> try {
                modules?.slackPost(str("channel").orEmpty(), str("text").orEmpty()) ?: return ExecResult.Failed("Slack ist nicht verbunden.")
                ExecResult.Done("In Slack gesendet.")
            } catch (e: app.pixie.ai.AiException) { ExecResult.Failed(e.detail.ifBlank { "Slack hat nicht geklappt." }) }
            else -> ExecResult.Failed("Diese Aktion kenne ich nicht.")
        }
    }
}
