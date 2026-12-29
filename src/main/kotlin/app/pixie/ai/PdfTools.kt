package app.pixie.ai

import app.pixie.util.runCatchingC

import android.content.Context
import org.apache.pdfbox.multipdf.PDFMergerUtility
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import app.pixie.files.PdfLayout
import app.pixie.files.Word
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class PdfText(val page: Int, val x: Float, val y: Float, val size: Float, val text: String)

class PdfResult(val message: String, val outEntry: String? = null)

/**
 * PDFs bearbeiten: lesen, Formulare ausfüllen, Text auf die Seite schreiben, Seiten auswählen und zusammenfügen.
 * Das Original bleibt immer unverändert, Ergebnisse sind neue Dateien (out-….pdf).
 */
object PdfTools {

    private fun dir(ctx: Context) = ChatPipeline.attachmentDir(ctx)

    fun pageCount(ctx: Context, f: File): Int { return PDDocument.load(f).use { it.numberOfPages } }

    /** Findet eine Datei anhand der ID aus der Unterhaltung (pdf-… oder out-….pdf). */
    fun resolve(ctx: Context, id: String): File? {
        val clean = id.trim().substringBefore('|')
        if (!Regex("^(pdf|out)-[A-Za-z0-9-]+(\\.pdf)?$").matches(clean)) return null
        return File(dir(ctx), clean).takeIf { it.exists() } ?: File(dir(ctx), "$clean.pdf").takeIf { it.exists() }
    }

    private fun newOut(ctx: Context, label: String): Pair<File, String> {
        val name = "out-${UUID.randomUUID()}.pdf"
        val base = label.substringBefore(" (").removeSuffix(".pdf").ifBlank { "Dokument" }
        val shown = if (base.endsWith("_bearbeitet")) "$base.pdf" else base + "_bearbeitet.pdf"
        runCatchingC { File(dir(ctx), "$name.name").writeText(shown) }
        return File(dir(ctx), name) to "$name|$shown"
    }

    private fun parsePages(spec: String?, total: Int): List<Int> {
        if (spec.isNullOrBlank()) return (1..total).toList()
        val out = LinkedHashSet<Int>()
        spec.split(',', ';').forEach { part ->
            val p = part.trim()
            if (p.contains('-')) { val (a, b) = p.split('-', limit = 2).map { it.trim().toIntOrNull() ?: 0 }; if (a in 1..total && b >= a) (a..minOf(b, total)).forEach { out += it } }
            else p.toIntOrNull()?.takeIf { it in 1..total }?.let { out += it }
        }
        return out.toList()
    }

    suspend fun info(ctx: Context, id: String): String = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext "Diese PDF-Datei kenne ich nicht. Nutze die Datei-ID aus der Unterhaltung."
        PDDocument.load(f).use { doc ->
            val sb = StringBuilder("Seiten: ${doc.numberOfPages}\n")
            val box = doc.getPage(0).mediaBox
            sb.append("Seitengröße: ${box.width.toInt()} x ${box.height.toInt()} Punkte\n")
            val form = doc.documentCatalog.acroForm
            if (form == null || form.fields.isEmpty()) sb.append("Formularfelder: keine (nutze pdf_add_text, um Text auf die Seite zu schreiben).")
            else {
                sb.append("Formularfelder:\n")
                form.fieldTree.forEach { fld ->
                    if (fld is org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField) {
                        val kind = when (fld) { is PDTextField -> "Text"; is PDCheckBox -> "Kästchen"; is PDRadioButton -> "Auswahl"; is PDComboBox, is PDListBox -> "Liste"; else -> "Feld" }
                        sb.append("- ${fld.fullyQualifiedName} ($kind)").append(runCatchingC { fld.valueAsString }.getOrNull()?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "").append('\n')
                    }
                }
            }
            sb.toString().take(6000)
        }
    }

    suspend fun readText(ctx: Context, id: String, from: Int?, to: Int?): String = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext "Diese PDF-Datei kenne ich nicht."
        PDDocument.load(f).use { doc ->
            val text = layout(doc, from, to).joinToString("\n\n") { PdfLayout.text(it) }.trim()
            if (text.isBlank()) "Auf diesen Seiten ist kein auslesbarer Text (vielleicht ein Scan). Schau dir die Seitenbilder an." else if (text.length > 9000) text.take(9000) + "\n[Hier geht es weiter. Lies die nächsten Seiten mit from_page und to_page. Die PDF hat ${doc.numberOfPages} Seiten.]" else text
        }
    }

    /** Wörter jeder Seite mit ihrer Position, in Lesereihenfolge gebracht. */
    private fun layout(doc: PDDocument, from: Int?, to: Int?): List<List<PdfLayout.Block>> {
        val first = (from ?: 1).coerceIn(1, doc.numberOfPages); val last = (to ?: doc.numberOfPages).coerceIn(first, doc.numberOfPages)
        return (first..last).map { p ->
            val words = ArrayList<Word>()
            val s = object : PDFTextStripper() {
                override fun writeString(text: String, pos: MutableList<TextPosition>) {
                    var run = ArrayList<TextPosition>()
                    fun flush() {
                        if (run.isNotEmpty()) { val a = run.first(); val b = run.last(); val h = run.maxOf { it.heightDir }.coerceAtLeast(a.fontSizeInPt * 0.7f)
                            words += Word(a.xDirAdj, a.yDirAdj - h, b.xDirAdj + b.widthDirAdj - a.xDirAdj, h, run.joinToString("") { it.unicode.orEmpty() }) }
                        run = ArrayList()
                    }
                    for (t in pos) if (t.unicode.isNullOrBlank()) flush() else { run.lastOrNull()?.let { if (t.xDirAdj - (it.xDirAdj + it.widthDirAdj) > it.widthOfSpace * 0.6f) flush() }; run.add(t) }
                    flush()
                }
            }
            s.startPage = p; s.endPage = p
            s.getText(doc)
            PdfLayout.blocks(words)
        }
    }

    /** Alle Tabellen der gewählten Seiten. */
    suspend fun tables(ctx: Context, id: String, from: Int?, to: Int?): List<List<List<String>>>? = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext null
        PDDocument.load(f).use { doc -> layout(doc, from, to).flatten().filterIsInstance<PdfLayout.Table>().map { it.rows } }
    }

    suspend fun fillForm(ctx: Context, id: String, values: Map<String, String>, flatten: Boolean, label: String): PdfResult = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext PdfResult("Diese PDF-Datei kenne ich nicht.")
        PDDocument.load(f).use { doc ->
            val form = doc.documentCatalog.acroForm ?: return@use PdfResult("Diese PDF hat keine Formularfelder. Nutze pdf_add_text.")
            val missing = ArrayList<String>(); var set = 0
            for ((name, value) in values) {
                val fld = form.getField(name) ?: form.fieldTree.firstOrNull { it.partialName == name || it.fullyQualifiedName.equals(name, true) }
                if (fld == null) { missing += name; continue }
                runCatchingC {
                    when (fld) {
                        is PDCheckBox -> if (value.lowercase() in listOf("ja", "true", "x", "an", "1", "ein")) fld.check() else fld.unCheck()
                        is PDRadioButton, is PDChoice -> fld.setValue(value)
                        is PDTextField -> fld.setValue(value)
                        else -> fld.setValue(value)
                    }
                    set++
                }.onFailure { missing += "$name (nicht beschreibbar)" }
            }
            if (flatten) runCatchingC { form.flatten() }
            val (out, entry) = newOut(ctx, label)
            doc.save(out)
            PdfResult("$set Felder ausgefüllt." + if (missing.isNotEmpty()) " Nicht gefunden: ${missing.joinToString()}." else "", entry)
        }
    }

    /** x und y sind Prozent der Seite (0 bis 100) von links oben. Die Schrift ist Helvetica, Umlaute und € gehen. */
    suspend fun addText(ctx: Context, id: String, items: List<PdfText>, label: String): PdfResult = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext PdfResult("Diese PDF-Datei kenne ich nicht.")
        PDDocument.load(f).use { doc ->
            val font = PDType1Font.HELVETICA
            var n = 0
            items.groupBy { it.page }.forEach { (p, list) ->
                if (p !in 1..doc.numberOfPages) return@forEach
                val page: PDPage = doc.getPage(p - 1)
                val w = page.mediaBox.width; val h = page.mediaBox.height
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    list.forEach { t ->
                        val safe = t.text.filter { ch -> runCatchingC { font.encode(ch.toString()); true }.getOrDefault(false) }
                        if (safe.isBlank()) return@forEach
                        cs.beginText(); cs.setFont(font, t.size.coerceIn(5f, 40f))
                        cs.newLineAtOffset(t.x.coerceIn(0f, 100f) / 100f * w, h - t.y.coerceIn(0f, 100f) / 100f * h - t.size)
                        cs.showText(safe); cs.endText(); n++
                    }
                }
            }
            val (out, entry) = newOut(ctx, label)
            doc.save(out)
            PdfResult("$n Textstellen geschrieben.", entry)
        }
    }

    suspend fun pages(ctx: Context, id: String, spec: String?, label: String): PdfResult = withContext(Dispatchers.IO) {
                val f = resolve(ctx, id) ?: return@withContext PdfResult("Diese PDF-Datei kenne ich nicht.")
        PDDocument.load(f).use { src ->
            val keep = parsePages(spec, src.numberOfPages)
            if (keep.isEmpty()) return@use PdfResult("Diese Seiten gibt es nicht. Die PDF hat ${src.numberOfPages} Seiten.")
            PDDocument().use { dst ->
                keep.forEach { dst.importPage(src.getPage(it - 1)) }
                val (out, entry) = newOut(ctx, label)
                dst.save(out)
                PdfResult("Neue PDF mit ${keep.size} Seite(n): ${keep.joinToString(", ")}.", entry)
            }
        }
    }

    suspend fun merge(ctx: Context, ids: List<String>, label: String): PdfResult = withContext(Dispatchers.IO) {
                val files = ids.map { resolve(ctx, it) ?: return@withContext PdfResult("Die PDF „$it“ kenne ich nicht.") }
        if (files.size < 2) return@withContext PdfResult("Zum Zusammenfügen brauche ich mindestens zwei PDFs.")
        val (out, entry) = newOut(ctx, label)
        val m = PDFMergerUtility()
        files.forEach { m.addSource(it) }
        m.destinationFileName = out.absolutePath
        m.mergeDocuments(null)
        PdfResult("${files.size} PDFs zusammengefügt.", entry)
    }
}
