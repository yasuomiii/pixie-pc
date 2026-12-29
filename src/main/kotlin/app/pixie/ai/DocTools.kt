package app.pixie.ai

import app.pixie.util.runCatchingC

import android.content.Context
import java.io.File
import java.util.UUID

/** Dateien erzeugen, lesen und aus dem Netz holen. Ergebnisse sind neue Dateien (out-….ext), die als Anhang im Chat erscheinen. */
object DocTools {
    val formats = listOf("pdf", "docx", "xlsx", "pptx", "html", "txt", "md", "csv")
    /** Quelltext wird als Textdatei gespeichert und nie ausgeführt. */
    val codeFormats = listOf("py", "js", "ts", "kt", "java", "css", "sql", "json", "xml", "yaml", "sh", "c", "cpp")

    private fun dir(ctx: Context) = ChatPipeline.attachmentDir(ctx)

    private fun safeName(title: String, ext: String): String {
        val base = title.trim().ifBlank { "Dokument" }.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().replace(' ', '_').take(60).ifBlank { "Dokument" }
        return if (base.endsWith(".$ext", true)) base else "$base.$ext"
    }

    /** Gibt den Anhangs-Eintrag "out-….ext|Name.ext" zurück. */
    fun create(ctx: Context, format: String, title: String, content: String, filename: String?): String {
        val ext = format.lowercase().trim('.').let { if (it == "doc") "docx" else if (it == "xls") "xlsx" else if (it == "ppt") "pptx" else it }
        require(ext in formats || ext in codeFormats) { "Unbekanntes Format. Möglich: ${formats.joinToString(", ")}" }
        val bytes: ByteArray = when (ext) {
            "docx" -> DocFormats.docx(title, content)
            "xlsx" -> DocFormats.xlsx(title, content)
            "pptx" -> DocFormats.pptx(title, content)
            "pdf" -> pdf(title, content)
            "html" -> DocFormats.html(title, content)
            "csv" -> DocFormats.parseGrid(content).joinToString("\n") { r -> r.joinToString(";") { c -> if (c.contains(';') || c.contains('"')) "\"" + c.replace("\"", "\"\"") + "\"" else c } }.toByteArray(Charsets.UTF_8).let { "\uFEFF".toByteArray() + it }
            else -> (if (ext in codeFormats) "" else if (title.isNotBlank() && ext == "md") "# $title\n\n" else "").plus(content).toByteArray(Charsets.UTF_8)
        }
        val id = "out-${UUID.randomUUID()}.$ext"
        val shown = safeName(filename?.takeIf { it.isNotBlank() } ?: title, ext)
        File(dir(ctx), id).writeBytes(bytes)
        runCatchingC { File(dir(ctx), "$id.name").writeText(shown) }
        return "$id|$shown"
    }

    /** Speichert fertige Bytes als neue Ausgabe-Datei und gibt den Anhangs-Eintrag zurück. */
    fun saveBytes(ctx: Context, ext: String, shownName: String, bytes: ByteArray): String {
        val id = "out-${UUID.randomUUID()}.$ext"
        File(dir(ctx), id).writeBytes(bytes)
        val shown = safeName(shownName.substringBeforeLast('.', shownName), ext)
        runCatchingC { File(dir(ctx), "$id.name").writeText(shown) }
        return "$id|$shown"
    }

    fun bytesOf(ctx: Context, id: String): ByteArray? = resolve(ctx, id)?.readBytes()

    /** Reiner Text einer Datei für Umwandlungen: Office, Text, PDF. */
    suspend fun textOf(ctx: Context, id: String): String? {
        val f = resolve(ctx, id) ?: return null
        return when (val ext = extOf(ctx, id)) {
            "docx", "pptx" -> f.inputStream().use { DocFormats.readOffice(ext, it) }
            "xlsx" -> DocFormats.xlsxGrid(f.readBytes()).joinToString("\n") { it.joinToString(";") }
            "pdf" -> PdfTools.readText(ctx, id.substringBefore('|'), null, null)
            else -> f.readText()
        }
    }

    /** Tabelle aus csv, txt oder xlsx. */
    fun gridOf(ctx: Context, id: String): List<List<String>>? {
        val f = resolve(ctx, id) ?: return null
        return if (extOf(ctx, id) == "xlsx") DocFormats.xlsxGrid(f.readBytes()) else DocFormats.parseGrid(f.readText())
    }

    /** A4-PDF aus Markdown-ähnlichem Text, mit Seitenumbruch. */
    internal fun pdf(title: String, content: String): ByteArray = app.pixie.pc.PdfWriter().use { out ->
        val w = out.width; val h = out.height; val m = 50f
        var y = 0f
        fun newPage() { out.newPage(); y = m }
        fun wrap(text: String, size: Float, bold: Boolean, width: Float): List<String> {
            val lines = ArrayList<String>(); var cur = ""
            for (word in text.split(' ')) {
                val t = if (cur.isEmpty()) word else "$cur $word"
                if (out.measure(t, size, bold) <= width || cur.isEmpty()) cur = t else { lines += cur; cur = word }
            }
            if (cur.isNotEmpty()) lines += cur
            return lines.ifEmpty { listOf("") }
        }
        fun write(text: String, size: Float, bold: Boolean, indent: Float = 0f, gap: Float = 4f) {
            for (ln in wrap(text.replace("**", ""), size, bold, w - 2 * m - indent)) {
                if (y + size > h - m) newPage()
                out.text(ln, m + indent, y + size, size, bold); y += size * 1.3f
            }
            y += gap
        }
        newPage()
        if (title.isNotBlank()) write(title, 22f, true, gap = 10f)
        for (b in DocFormats.parseBlocks(content)) when (b) {
            is DocFormats.Block.Heading -> write(b.text, when (b.level) { 1 -> 18f; 2 -> 15f; else -> 13f }, true, gap = 6f)
            is DocFormats.Block.Para -> write(b.text, 11f, false)
            is DocFormats.Block.Bullet -> write("•  " + b.text, 11f, false, indent = 10f, gap = 2f)
            is DocFormats.Block.Table -> {
                val cols = b.rows.maxOf { it.size }; val cw = (w - 2 * m) / cols
                b.rows.forEachIndexed { ri, r ->
                    val cells = (0 until cols).map { wrap(r.getOrElse(it) { "" }, 10f, ri == 0, cw - 6f) }
                    val rowH = cells.maxOf { it.size } * 13f + 6f
                    if (y + rowH > h - m) newPage()
                    cells.forEachIndexed { ci, ls ->
                        out.box(m + ci * cw, y, m + (ci + 1) * cw, y + rowH)
                        ls.forEachIndexed { li, t -> out.text(t, m + ci * cw + 3f, y + 12f + li * 13f, 10f, ri == 0) }
                    }
                    y += rowH
                }
                y += 8f
            }
        }
        out.bytes()
    }

    private val placeholder = Regex("hier wird|wird (gleich |hier )?(bereitgestellt|angehängt|erstellt)|platzhalter|placeholder|lorem ipsum|\\[\\s*(datei|pdf|dokument|inhalt|text)[^\\]]*\\]", RegexOption.IGNORE_CASE)

    /** Leere oder erfundene Inhalte wie "[Hier wird die PDF bereitgestellt]" sind kein Dokument. */
    fun isPlaceholder(content: String): Boolean {
        val t = content.trim()
        if (t.length < 3) return true
        if (t.length <= 200 && placeholder.containsMatchIn(t)) return true
        return t.length <= 120 && t.startsWith("[") && t.endsWith("]")
    }

    fun resolve(ctx: Context, id: String): File? {
        val clean = id.trim().substringBefore('|')
        if (!Regex("^(pdf|out|doc|src)-[A-Za-z0-9-]+(\\.[A-Za-z0-9]+)?$").matches(clean)) return null
        return File(dir(ctx), clean).takeIf { it.exists() }
    }

    fun extOf(ctx: Context, id: String): String {
        val clean = id.trim().substringBefore('|')
        val shown = runCatchingC { File(dir(ctx), "$clean.name").readText() }.getOrNull().orEmpty()
        return (shown.substringAfterLast('.', "").ifEmpty { clean.substringAfterLast('.', "") }).lowercase()
    }

    /** Text einer Datei: docx, xlsx, pptx, Textformate. PDFs gehen über die PDF-Werkzeuge. */
    fun read(ctx: Context, id: String): String {
        val f = resolve(ctx, id) ?: return "Datei nicht gefunden."
        val ext = extOf(ctx, id)
        val text = when (ext) {
            "docx", "xlsx", "pptx" -> f.inputStream().use { DocFormats.readOffice(ext, it) } ?: "Kein lesbarer Inhalt."
            "pdf" -> return "Das ist eine PDF: nutze pdf_read_text."
            else -> f.readText()
        }
        return text.take(60_000)
    }

    /** Lädt eine Datei (https, bis 25 MB). PDFs werden als bearbeitbare Eingabe gespeichert, alles andere als Ausgabe-Datei. */
    suspend fun download(ctx: Context, url: String): Pair<String, String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(url.startsWith("https://")) { "Nur https-Adressen." }
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Pixie").build()
        if (!Web.isSafeUrl(url)) throw IllegalArgumentException("Diese Adresse darf ich nicht öffnen.")
        Http.safeClient().newCall(req).execute().use { r ->
            require(r.isSuccessful) { "Der Server antwortet mit ${r.code}." }
            val len = r.body.contentLength()
            require(len < 25_000_000) { "Die Datei ist größer als 25 MB." }
            val bytes = r.body.source().let { s -> s.request(25_000_000L); s.buffer.readByteArray() }
            val name = (r.header("Content-Disposition")?.let { Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)").find(it)?.groupValues?.get(1) } ?: url.substringBefore('?').substringAfterLast('/')).ifBlank { "Download" }
            val ext = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..5 } ?: if (r.header("Content-Type").orEmpty().contains("pdf")) "pdf" else "bin"
            val isPdf = ext == "pdf" || bytes.take(4) == "%PDF".toByteArray().toList()
            val id = if (isPdf) "pdf-${UUID.randomUUID()}" else "out-${UUID.randomUUID()}.$ext"
            val shown = if (name.contains('.')) name else "$name.$ext"
            File(dir(ctx), id).writeBytes(bytes)
            runCatchingC { File(dir(ctx), "$id.name").writeText(shown) }
            id to shown
        }
    }
}
