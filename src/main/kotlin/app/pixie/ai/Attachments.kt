package app.pixie.ai

import app.pixie.util.runCatchingC

import android.content.Context
import android.net.Uri
import app.pixie.share.ShareParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Anhänge einer Nachricht als Texte:
 *  img-….jpg           Bild (wird dem Modell mitgeschickt)
 *  doc-….txt|Name      Textdatei (der Inhalt wird dem Modell als Daten mitgegeben)
 *  pdf-…|Name (n S.)   Markierung für ein PDF; die Seiten liegen als img-Einträge daneben
 */
object Attachments {
    const val MAX_PDF_PAGES = 10
    private const val MAX_TEXT_CHARS = 120_000
    private val textExt = setOf("txt", "md", "csv", "json", "xml", "html", "htm", "log", "kt", "java", "py", "js", "ts", "yaml", "yml", "ini", "tex", "srt", "tsv", "rtf")

    /** Was die Dateiauswahl anbietet. */
    val pickable = arrayOf(
        "application/pdf", "text/*", "application/json", "application/xml",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

    fun isImage(e: String) = e.startsWith("img-")
    fun isDoc(e: String) = e.startsWith("doc-")
    fun isPdf(e: String) = e.startsWith("pdf-")
    fun isSrc(e: String) = e.startsWith("src-")
    fun label(e: String) = e.substringAfter('|', e)
    fun file(ctx: Context, e: String) = File(ChatPipeline.attachmentDir(ctx), e.substringBefore('|'))

    fun displayName(ctx: Context, uri: Uri): String =
        uri.lastPathSegment ?: "Datei"

    /** Nimmt eine Datei oder ein Bild auf. Leer, wenn der Typ nicht unterstützt wird. */
    suspend fun ingest(ctx: Context, uri: Uri): List<String> = withContext(Dispatchers.IO) {
        val name = displayName(ctx, uri)
        val mime = ctx.contentResolver.getType(uri).orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        runCatchingC {
            when {
                mime.startsWith("image/") -> listOfNotNull(ShareParser.copyImage(ctx, uri))
                mime == "application/pdf" || ext == "pdf" -> pdf(ctx, uri, name)
                ext in setOf("docx", "xlsx", "pptx") -> office(ctx, uri, name, ext)
                mime.startsWith("text/") || ext in textExt || mime == "application/json" || mime == "application/xml" -> text(ctx, uri, name)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    /** Word, Excel, PowerPoint: der Text wird gelesen. Zum Ändern erzeugt Pixie eine neue Datei (create_document). */
    private fun office(ctx: Context, uri: Uri, name: String, ext: String): List<String> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(30_000_000) } ?: return emptyList()
        if (DocFormats.readOffice(ext, bytes.inputStream()).isNullOrBlank()) return emptyList()
        // Das Original bleibt erhalten (src-…), damit Pixie es ändern und umwandeln kann. Gelesen wird sein Text.
        val id = "src-${UUID.randomUUID()}.$ext"
        File(ChatPipeline.attachmentDir(ctx), id).writeBytes(bytes)
        runCatchingC { File(ChatPipeline.attachmentDir(ctx), "$id.name").writeText(name) }
        return listOf("$id|$name")
    }

    private fun text(ctx: Context, uri: Uri, name: String): List<String> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(600_000) } ?: return emptyList()
        var s = String(bytes, Charsets.UTF_8)
        if (name.endsWith(".html", true) || name.endsWith(".htm", true)) s = app.pixie.ai.Web.htmlToText(s)
        s = s.take(MAX_TEXT_CHARS)
        if (s.isBlank()) return emptyList()
        val id = "doc-${UUID.randomUUID()}.txt"
        File(ChatPipeline.attachmentDir(ctx), id).writeText(s)
        return listOf("$id|$name")
    }

    private fun pdf(ctx: Context, uri: Uri, name: String): List<String> {
        val out = ArrayList<String>()
        val pdfId = "pdf-${UUID.randomUUID()}"
        val dir = ChatPipeline.attachmentDir(ctx)
        // Das Original bleibt für die PDF-Werkzeuge erhalten.
        (ctx.contentResolver.openInputStream(uri) ?: return emptyList()).use { i -> File(dir, pdfId).outputStream().use { o -> i.copyTo(o) } }
        runCatchingC { File(dir, "$pdfId.name").writeText(name) }
        org.apache.pdfbox.pdmodel.PDDocument.load(File(dir, pdfId)).use { doc ->
            val r = org.apache.pdfbox.rendering.PDFRenderer(doc)
            val total = doc.numberOfPages
            for (i in 0 until minOf(total, MAX_PDF_PAGES)) {
                val box = doc.getPage(i).cropBox
                // Etwa 1100 Pixel breit, sehr hohe Seiten entsprechend schmaler.
                val scale = minOf(1100f / box.width, 2200f / box.height)
                val fname = "img-${UUID.randomUUID()}.jpg"
                javax.imageio.ImageIO.write(r.renderImage(i, scale, org.apache.pdfbox.rendering.ImageType.RGB), "jpg", File(dir, fname))
                out += fname
            }
            val note = if (total > MAX_PDF_PAGES) "$name (erste $MAX_PDF_PAGES von $total Seiten)" else "$name ($total Seite${if (total == 1) "" else "n"})"
            out.add(0, "$pdfId|$note")
        }
        return out
    }

    /** Dem Modell mitgegebene Dateitexte, sicher als Daten markiert. */
    fun docBlock(ctx: Context, entries: List<String>): String = entries.filter { isDoc(it) }.joinToString("") { e ->
        val f = file(ctx, e)
        if (!f.exists()) "" else "\n\n" + Untrusted.file(label(e), f.readText().take(MAX_TEXT_CHARS))
    } + entries.filter { isSrc(it) }.joinToString("") { e ->
        val f = file(ctx, e)
        val ext = f.name.substringAfterLast('.', "")
        val text = runCatchingC { f.inputStream().use { DocFormats.readOffice(ext, it) } }.getOrNull().orEmpty().take(MAX_TEXT_CHARS)
        "\n\n" + Untrusted.file(label(e), text) + "\n[Angehängte Datei „${label(e)}“, Datei-ID: ${e.substringBefore('|')}. Mit edit_document änderst du sie (als neue Datei), mit convert_document wandelst du sie um, mit read_document liest du sie.]"
    } + entries.filter { isPdf(it) }.joinToString("") { e ->
        "\n\n[Angehängte PDF „${label(e)}“, Datei-ID: ${e.substringBefore('|')}. Mit den PDF-Werkzeugen (pdf_info, pdf_read_text, pdf_fill_form, pdf_add_text, pdf_pages, pdf_merge) kannst du sie lesen und bearbeiten. Ist es ein Stundenzettel, speichere sie mit timesheet_save_template als Vorlage. Eine vorhandene PDF beschriftest du NIE mit create_document.]"
    }

    fun isOut(e: String) = e.startsWith("out-")

    /** Anzeigename einer Datei-ID aus den gespeicherten Anhängen (Fallback: die ID). */
    fun attachmentLabel(ctx: Context?, id: String): String {
        val clean = id.substringBefore('|')
        return ctx?.let { runCatchingC { File(ChatPipeline.attachmentDir(it), "$clean.name").readText() }.getOrNull() } ?: id.substringAfter('|', "Dokument")
    }
}
