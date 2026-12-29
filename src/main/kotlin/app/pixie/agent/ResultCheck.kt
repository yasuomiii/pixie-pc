package app.pixie.agent

import android.content.Context
import app.pixie.ai.Attachments
import app.pixie.ai.DocFormats
import app.pixie.ai.PdfTools
import app.pixie.util.runCatchingC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Prüft fertige Dateien auf dem PC, bevor sie im Chat landen: vorhanden, nicht leer und wirklich zu öffnen. Kostet keine KI-Anfrage. */
object ResultCheck {
    /** Was mit der Datei nicht stimmt oder null. */
    suspend fun problem(ctx: Context, entry: String): String? = withContext(Dispatchers.IO) {
        val f = Attachments.file(ctx, entry); val name = Attachments.label(entry)
        if (!f.exists() || f.length() == 0L) return@withContext "„$name“ ist leer oder fehlt."
        val ok = runCatchingC {
            when (val ext = f.name.substringAfterLast('.', "").lowercase()) {
                "pdf" -> PdfTools.pageCount(ctx, f) > 0
                "docx", "xlsx", "pptx" -> !f.inputStream().use { DocFormats.readOffice(ext, it) }.isNullOrBlank()
                "txt", "md", "csv", "html", "json", "xml", "svg" -> f.readText().any { !it.isWhitespace() && it != '\uFEFF' }
                else -> true
            }
        }.getOrDefault(false)
        if (ok) null else "„$name“ lässt sich nicht öffnen oder hat keinen Inhalt."
    }
}
