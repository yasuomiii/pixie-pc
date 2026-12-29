package app.pixie.modules

import app.pixie.ai.AiException
import app.pixie.ai.AppJson
import app.pixie.ai.ErrorKind
import app.pixie.ai.Http
import app.pixie.data.SecureStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val JSON = "application/json; charset=utf-8".toMediaType()

object ModuleIds {
    const val NOTION = "notion"
    const val SLACK = "slack"
    val all = listOf(NOTION, SLACK)
    fun label(id: String) = when (id) { NOTION -> "Notion"; SLACK -> "Slack"; else -> id }
}

class NotionHit(val id: String, val title: String, val type: String, val url: String)
class SlackChannel(val id: String, val name: String, val isPrivate: Boolean)

/** Zusatzmodule mit eigenem Zugangsschlüssel pro Dienst. Schlüssel liegen verschlüsselt im Keystore. */
class ModuleClient(private val secure: SecureStore) {
    fun isConnected(id: String) = secure.get(id).isNotEmpty()

    private fun fail(msg: String): Nothing = throw AiException(ErrorKind.Other, msg, fallbackWorthy = false)

    private fun obj(text: String): JsonObject = AppJson.parseToJsonElement(text) as? JsonObject ?: fail("Unerwartete Antwort.")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content
    private fun JsonObject.arr(k: String) = this[k] as? JsonArray
    private fun JsonObject.o(k: String) = this[k] as? JsonObject

    // ---------- Notion ----------
    private fun notionReq(path: String, body: String?): Request {
        val b = Request.Builder().url("https://api.notion.com/v1$path")
            .header("Authorization", "Bearer ${secure.get(ModuleIds.NOTION)}").header("Notion-Version", "2022-06-28")
        return if (body == null) b.get().build() else b.post(body.toRequestBody(JSON)).build()
    }

    private suspend fun notion(path: String, body: String?): JsonObject = try {
        obj(if (body == null) Http.getText(notionReq(path, null)) else Http.postText(notionReq(path, body)))
    } catch (e: AiException) {
        when (e.kind) {
            ErrorKind.Auth -> fail("Notion lehnt den Schlüssel ab. Prüfe ihn in der Bibliothek → Zusatzmodule.")
            ErrorKind.BadRequest -> fail("Notion findet das nicht. Ist die Seite mit der Integration geteilt?")
            else -> throw e
        }
    }

    suspend fun notionTest(): String {
        val me = notion("/users/me", null)
        return me.str("name") ?: "verbunden"
    }

    private fun titleOf(o: JsonObject): String {
        o.arr("title")?.let { t -> return t.joinToString("") { (it as? JsonObject)?.str("plain_text").orEmpty() }.ifBlank { "Ohne Titel" } }
        val props = o.o("properties") ?: return "Ohne Titel"
        for ((_, v) in props) {
            val po = v as? JsonObject ?: continue
            if (po.str("type") == "title") return po.arr("title")?.joinToString("") { (it as? JsonObject)?.str("plain_text").orEmpty() }?.ifBlank { null } ?: "Ohne Titel"
        }
        return "Ohne Titel"
    }

    suspend fun notionSearch(query: String, pagesOnly: Boolean = false): List<NotionHit> {
        val body = buildJsonObject {
            if (query.isNotBlank()) put("query", query)
            put("page_size", 10)
            if (pagesOnly) putJsonObject("filter") { put("property", "object"); put("value", "page") }
        }.toString()
        return notion("/search", body).arr("results").orEmpty().mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            NotionHit(o.str("id") ?: return@mapNotNull null, titleOf(o), o.str("object").orEmpty(), o.str("url").orEmpty())
        }
    }

    suspend fun notionRead(pageId: String): String {
        val res = notion("/blocks/${pageId.trim()}/children?page_size=60", null)
        return res.arr("results").orEmpty().mapNotNull { b ->
            val o = b as? JsonObject ?: return@mapNotNull null
            val type = o.str("type") ?: return@mapNotNull null
            val inner = o.o(type) ?: return@mapNotNull null
            val text = inner.arr("rich_text")?.joinToString("") { (it as? JsonObject)?.str("plain_text").orEmpty() }.orEmpty()
            if (text.isBlank()) null else when {
                type.startsWith("heading") -> "## $text"
                type == "bulleted_list_item" -> "- $text"
                type == "numbered_list_item" -> "1. $text"
                type == "to_do" -> (if ((inner["checked"] as? JsonPrimitive)?.content == "true") "[x] " else "[ ] ") + text
                else -> text
            }
        }.joinToString("\n").ifBlank { "(Die Seite hat keinen lesbaren Text.)" }
    }

    /** Legt eine Seite unter [parentId] an. Ohne Angabe nimmt Pixie die erste geteilte Seite. */
    suspend fun notionCreate(title: String, content: String, parentId: String?): String {
        val parent = parentId?.takeIf { it.isNotBlank() } ?: notionSearch("", pagesOnly = true).firstOrNull()?.id
            ?: fail("Ich finde keine Seite, unter der ich etwas anlegen darf. Teile in Notion eine Seite mit der Integration.")
        val blocks = content.lines().filter { it.isNotBlank() }.take(90).map { line ->
            buildJsonObject {
                put("object", "block"); put("type", "paragraph")
                putJsonObject("paragraph") { putJsonArray("rich_text") { add(buildJsonObject { putJsonObject("text") { put("content", line.take(1900)) } }) } }
            }
        }
        val body = buildJsonObject {
            putJsonObject("parent") { put("page_id", parent) }
            putJsonObject("properties") { putJsonObject("title") { putJsonArray("title") { add(buildJsonObject { putJsonObject("text") { put("content", title.take(150)) } }) } } }
            put("children", JsonArray(blocks))
        }.toString()
        return notion("/pages", body).str("url") ?: "angelegt"
    }

    // ---------- Slack ----------
    private fun slackErr(code: String?): Nothing = fail(
        when (code) {
            "invalid_auth", "not_authed", "account_inactive", "token_revoked" -> "Slack lehnt den Schlüssel ab. Prüfe ihn in der Bibliothek → Zusatzmodule."
            "not_in_channel" -> "Der Bot ist nicht in diesem Kanal. Schreib dort „/invite @DeinBot“."
            "channel_not_found" -> "Diesen Kanal finde ich nicht."
            "missing_scope" -> "Dem Bot fehlt eine Berechtigung (Scope). Ergänze sie in der Slack-App und installiere sie neu."
            else -> "Slack meldet: ${code ?: "unbekannter Fehler"}."
        },
    )

    private suspend fun slackGet(method: String, query: String = ""): JsonObject {
        val r = obj(Http.getText(Request.Builder().url("https://slack.com/api/$method$query").header("Authorization", "Bearer ${secure.get(ModuleIds.SLACK)}").build()))
        if ((r["ok"] as? JsonPrimitive)?.content != "true") slackErr(r.str("error"))
        return r
    }

    suspend fun slackTest(): String = slackGet("auth.test").let { (it.str("team") ?: "verbunden") + (it.str("user")?.let { u -> " als $u" } ?: "") }

    suspend fun slackChannels(): List<SlackChannel> =
        slackGet("conversations.list", "?types=public_channel,private_channel&limit=100&exclude_archived=true").arr("channels").orEmpty().mapNotNull { c ->
            val o = c as? JsonObject ?: return@mapNotNull null
            SlackChannel(o.str("id") ?: return@mapNotNull null, o.str("name").orEmpty(), (o["is_private"] as? JsonPrimitive)?.content == "true")
        }

    private suspend fun channelId(nameOrId: String): String {
        val n = nameOrId.trim().removePrefix("#")
        if (Regex("^[CGD][A-Z0-9]{8,}$").matches(n)) return n
        return slackChannels().firstOrNull { it.name.equals(n, true) }?.id ?: slackErr("channel_not_found")
    }

    suspend fun slackRead(channel: String, limit: Int = 15): String {
        val id = channelId(channel)
        val msgs = slackGet("conversations.history", "?channel=$id&limit=${limit.coerceIn(1, 30)}").arr("messages").orEmpty()
        return msgs.reversed().joinToString("\n") { m -> "- " + ((m as? JsonObject)?.str("text").orEmpty().replace("\n", " ").take(300)) }.ifBlank { "(Keine Nachrichten.)" }
    }

    suspend fun slackPost(channel: String, text: String) {
        val id = channelId(channel)
        val body = buildJsonObject { put("channel", id); put("text", text) }.toString()
        val r = obj(Http.postText(Request.Builder().url("https://slack.com/api/chat.postMessage").header("Authorization", "Bearer ${secure.get(ModuleIds.SLACK)}")
            .post(body.toRequestBody(JSON)).build()))
        if ((r["ok"] as? JsonPrimitive)?.content != "true") slackErr(r.str("error"))
    }
}
