package app.pixie.ai

import app.pixie.util.runCatchingC

import app.pixie.data.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class SearchResult(val text: String, val sources: List<Source>)

class WebHit(val title: String, val url: String, val snippet: String)

object Web {
    private const val UA = "Mozilla/5.0 (Linux; Android 16; Pixel 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"

    /** Suche: erst Geminis eingebaute Google-Suche, sonst DuckDuckGo, zuletzt Wikipedia. */
    suspend fun search(query: String, geminiKey: String?, geminiModel: String): SearchResult {
        val q = query.trim().take(300)
        if (q.isEmpty()) return SearchResult("Leere Suchanfrage.", emptyList())
        if (!geminiKey.isNullOrBlank()) {
            runCatchingC { geminiSearch(q, geminiKey, geminiModel) }.getOrNull()?.let { if (it.text.isNotBlank()) return it }
        }
        runCatchingC { duckDuckGo(q) }.getOrNull()?.let { if (it.sources.isNotEmpty()) return it }
        return runCatchingC { wikipedia(q) }.getOrNull() ?: SearchResult("Keine Treffer. Die Suche ist gerade nicht erreichbar.", emptyList())
    }

    private suspend fun geminiSearch(q: String, key: String, model: String): SearchResult {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", "Du bist eine Suchmaschine. Fasse aktuelle, belegbare Fakten zur Anfrage sachlich auf Deutsch zusammen: konkrete Zahlen, Daten, Namen. Keine Floskeln.") }) }
            }
            putJsonArray("contents") { add(buildJsonObject { put("role", "user"); putJsonArray("parts") { add(buildJsonObject { put("text", q) }) } }) }
            putJsonArray("tools") { add(buildJsonObject { putJsonObject("google_search") {} }) }
        }.toString()
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val resp = Http.postText(Http.post(url, mapOf("x-goog-api-key" to key), body))
        val obj = AppJson.parseToJsonElement(resp) as? JsonObject ?: return SearchResult("", emptyList())
        val cand = obj.arr("candidates")?.firstOrNull() as? JsonObject ?: return SearchResult("", emptyList())
        val text = cand.obj("content")?.arr("parts")?.mapNotNull { (it as? JsonObject)?.str("text") }?.joinToString("") ?: ""
        val sources = cand.obj("groundingMetadata")?.arr("groundingChunks")?.mapNotNull { c ->
            val web = (c as? JsonObject)?.obj("web") ?: return@mapNotNull null
            val uri = web.str("uri") ?: return@mapNotNull null
            Source(web.str("title") ?: uri, uri)
        }?.distinctBy { it.url }.orEmpty()
        return SearchResult(text.trim(), sources)
    }

    private suspend fun duckDuckGo(q: String): SearchResult {
        val req = Request.Builder().url("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8")).header("User-Agent", UA).build()
        val html = Http.getText(req)
        val hits = parseDuckDuckGo(html).take(6)
        val text = hits.mapIndexed { i, h -> "${i + 1}. ${h.title}: ${h.snippet} (${h.url})" }.joinToString("\n")
        return SearchResult(text, hits.map { Source(it.title, it.url) })
    }

    private suspend fun wikipedia(q: String): SearchResult {
        val req = Request.Builder().url("https://de.wikipedia.org/w/api.php?action=query&list=search&srlimit=5&format=json&srsearch=" + URLEncoder.encode(q, "UTF-8")).header("User-Agent", "Pixie/0.2").build()
        val obj = AppJson.parseToJsonElement(Http.getText(req)) as? JsonObject ?: return SearchResult("", emptyList())
        val list = obj.obj("query")?.arr("search")?.mapNotNull { it as? JsonObject }.orEmpty()
        val hits = list.map { WebHit(it.str("title").orEmpty(), "https://de.wikipedia.org/wiki/" + URLEncoder.encode(it.str("title").orEmpty().replace(' ', '_'), "UTF-8"), htmlToText(it.str("snippet").orEmpty())) }
        return SearchResult(hits.mapIndexed { i, h -> "${i + 1}. ${h.title}: ${h.snippet} (${h.url})" }.joinToString("\n"), hits.map { Source(it.title, it.url) })
    }

    private val ddgLink = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val ddgSnippet = Regex("""<a[^>]*class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)

    fun parseDuckDuckGo(html: String): List<WebHit> {
        val links = ddgLink.findAll(html).toList()
        val snippets = ddgSnippet.findAll(html).toList()
        return links.mapIndexedNotNull { i, m ->
            var href = decodeEntities(m.groupValues[1])
            if (href.startsWith("//")) href = "https:$href"
            val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
            val url = if (uddg != null) URLDecoder.decode(uddg, "UTF-8") else href
            if (!url.startsWith("http")) return@mapIndexedNotNull null
            WebHit(htmlToText(m.groupValues[2]), url, snippets.getOrNull(i)?.let { htmlToText(it.groupValues[1]) }.orEmpty())
        }
    }

    /** Liest eine Webseite und gibt nur den Text zurück. Nur öffentliche http(s)-Adressen. */
    suspend fun readPage(url: String, maxChars: Int = 6000): String {
        val u = url.trim()
        if (!isSafeUrl(u)) return "Diese Adresse darf ich nicht öffnen."
        val req = Request.Builder().url(u).header("User-Agent", UA).header("Accept-Language", "de,en;q=0.8").build()
        val html = Http.getText(req, maxBytes = 1_500_000)
        val title = Regex("<title[^>]*>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)?.let { htmlToText(it) }.orEmpty()
        val text = htmlToText(html)
        return (if (title.isNotBlank()) "Titel: $title\n\n" else "") + text.take(maxChars)
    }

    suspend fun isSafeUrl(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatchingC {
            val uri = URI(url)
            if (uri.scheme != "http" && uri.scheme != "https") return@runCatchingC false
            val host = uri.host ?: return@runCatchingC false
            if (host.equals("localhost", true) || host.endsWith(".local") || host.endsWith(".internal")) return@runCatchingC false
            InetAddress.getAllByName(host).none { it.isAnyLocalAddress || it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress }
        }.getOrDefault(false)
    }

    private val blocks = Regex("<(script|style|noscript|svg|head|nav|footer|form|iframe)[^>]*>.*?</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val breaks = Regex("</?(p|div|li|ul|ol|tr|h[1-6]|br|section|article|header|table)[^>]*>", RegexOption.IGNORE_CASE)
    private val tags = Regex("<[^>]+>")
    private val comments = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)

    fun htmlToText(html: String): String {
        var s = comments.replace(html, " ")
        s = blocks.replace(s, " ")
        s = breaks.replace(s, "\n")
        s = tags.replace(s, "")
        s = decodeEntities(s)
        return s.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun decodeEntities(s: String): String {
        var r = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&auml;", "ä").replace("&ouml;", "ö")
            .replace("&uuml;", "ü").replace("&Auml;", "Ä").replace("&Ouml;", "Ö").replace("&Uuml;", "Ü").replace("&szlig;", "ß")
            .replace("&ndash;", "–").replace("&mdash;", "—").replace("&hellip;", "…")
        r = Regex("&#(\\d+);").replace(r) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        return r
    }
}
