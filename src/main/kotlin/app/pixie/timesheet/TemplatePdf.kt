package app.pixie.timesheet

import app.pixie.util.runCatchingC

import android.content.Context
import app.pixie.ai.ChatPipeline
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.File
import java.time.YearMonth

/**
 * Füllt DEINE eigene Stundenzettel-Vorlage (die PDF, die du im Chat schickst) 1:1 aus.
 * Die Tabelle wird über die Schrift in der PDF gefunden: Zeilennummern 1.–31., Spaltenköpfe "Arbeits-beginn", "Pausen-…", "Bemerkungen", "Stunden".
 * Findet Pixie die Tabelle nicht (zum Beispiel bei einem Scan), meldet [analyze] null, und es greift die eigene Tabelle.
 */
object TemplatePdf {
    private class W(val text: String, val x: Float, val xEnd: Float, val y: Float, val h: Float)

    class Layout(
        val rowY: Map<Int, Float>,       // Tag -> Grundlinie (von oben)
        val colX: List<Float>,           // Mitte: Arbeitsbeginn, Pause von, Pause bis, Arbeitsende
        val remarkX: Float, val hoursX: Float, val hoursCenter: Float,
        val rowH: Float, val sumY: Float?,
        val year: Pair<Float, Float>?, val month: Pair<Float, Float>?, val name: Pair<Float, Float>?,
        val pageH: Float, val originX: Float, val originY: Float,
    )


    fun templateFile(ctx: Context) = File(ctx.filesDir, "ts-template.pdf")
    fun hasTemplate(ctx: Context) = templateFile(ctx).exists()
    fun clear(ctx: Context) { templateFile(ctx).delete() }

    private fun words(doc: PDDocument): List<W> {
        val out = ArrayList<W>()
        val s = object : PDFTextStripper() {
            override fun writeString(text: String, pos: MutableList<TextPosition>) {
                if (pos.isEmpty() || text.isBlank()) return
                val x = pos.first().xDirAdj
                val e = pos.last().let { it.xDirAdj + it.widthDirAdj }
                out += W(text.trim(), x, e, pos.first().yDirAdj, pos.first().heightDir)
            }
        }
        s.startPage = 1; s.endPage = 1
        s.getText(doc)
        return out
    }

    private fun layout(doc: PDDocument): Layout? {
        val ws = words(doc)
        val page = doc.getPage(0)
        val box = page.cropBox
        val pageW = box.width
        // Zeilennummern am linken Rand
        val rows = HashMap<Int, Float>()
        ws.filter { it.x < pageW * 0.3f }.forEach { w ->
            Regex("^(\\d{1,2})\\.$").find(w.text)?.let { m -> m.groupValues[1].toInt().takeIf { it in 1..31 }?.let { d -> if (d !in rows) rows[d] = w.y } }
        }
        if (rows.size < 28) return null
        val first = rows.getValue(1)
        val header = ws.filter { it.y < first - 2f }
        fun cols(prefix: String): List<W> = header.filter { it.text.startsWith(prefix, true) }.let { l -> val top = l.minOfOrNull { it.y } ?: return emptyList(); l.filter { kotlin.math.abs(it.y - top) < 3f }.sortedBy { it.x } }
        val a = cols("Arbeits"); val p = cols("Pausen")
        val four = (a + p).sortedBy { it.x }
        if (four.size < 4) return null
        val centers = four.take(4).map { (it.x + it.xEnd) / 2 }
        val remark = header.filter { it.text.startsWith("Bemerk", true) }.minByOrNull { it.y } ?: return null
        val hours = header.filter { it.text.startsWith("Stunden", true) }.maxByOrNull { it.x } ?: return null
        val sorted = rows.toSortedMap()
        val rowH = if (sorted.size > 1) (sorted.values.last() - sorted.values.first()) / (sorted.size - 1) else 12f
        fun after(label: String, below: Boolean = false): Pair<Float, Float>? =
            ws.filter { it.text.startsWith(label, true) && it.y < first - 2f }.minByOrNull { it.y }?.let { it.xEnd + 4f to it.y }
        val sum = ws.filter { it.text.startsWith("Stunden des Monats", true) && it.y > rows.getValue(31) }.minByOrNull { it.y }
        return Layout(
            rows, centers, remark.x + 2f, hours.x, (hours.x + hours.xEnd) / 2, rowH, sum?.y,
            after("Jahr"), after("Monat"), after("Name des"), box.height, box.lowerLeftX, box.lowerLeftY,
        )
    }

    /** Prüft, ob die PDF eine Stundenzettel-Tabelle ist. */
    fun analyze(ctx: Context, file: File): Boolean = runCatchingC {
                PDDocument.load(file).use { layout(it) != null }
    }.getOrDefault(false)

    /** Speichert die Datei als Vorlage, wenn die Tabelle erkannt wird. */
    fun adopt(ctx: Context, file: File): Boolean {
        if (!analyze(ctx, file)) return false
        file.copyTo(templateFile(ctx), overwrite = true)
        return true
    }

    private fun latin(s: String) = s.map { if (it.code in 32..255) it else '?' }.joinToString("")

    /** Gibt den Anhangs-Eintrag zurück oder null, wenn keine passende Vorlage da ist. */
    fun fill(ctx: Context, ym: YearMonth, rows: List<TsRow>, name: String): String? = runCatchingC {
                val tpl = templateFile(ctx).takeIf { it.exists() } ?: return null
        PDDocument.load(tpl).use { doc ->
            val lay = layout(doc) ?: return null
            val page = doc.getPage(0)
            val font = PDType1Font.HELVETICA
            val size = (lay.rowH * 0.62f).coerceIn(5f, 9f)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                fun put(text: String, x: Float, yTop: Float, center: Boolean, sz: Float = size) {
                    val t = latin(text); if (t.isBlank()) return
                    val wdt = font.getStringWidth(t) / 1000f * sz
                    val px = lay.originX + if (center) x - wdt / 2 else x
                    val py = lay.originY + (lay.pageH - yTop)
                    cs.beginText(); cs.setFont(font, sz); cs.newLineAtOffset(px, py); cs.showText(t); cs.endText()
                }
                lay.year?.let { put(ym.year.toString(), it.first, it.second, false, size + 1) }
                lay.month?.let { put(ym.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.GERMAN), it.first, it.second, false, size + 1) }
                if (name.isNotBlank()) lay.name?.let { put(name, it.first, it.second, false, size + 1) }
                for (r in rows) {
                    val y = lay.rowY[r.date.dayOfMonth] ?: continue
                    when (r.type) {
                        RowType.Normal, RowType.Exception -> {
                            put(Timesheet.time(r.start), lay.colX[0], y, true)
                            put(Timesheet.time(r.pauseFrom), lay.colX[1], y, true)
                            put(Timesheet.time(r.pauseTo), lay.colX[2], y, true)
                            put(Timesheet.time(r.end), lay.colX[3], y, true)
                            if (r.note.isNotBlank()) put(r.note, lay.remarkX, y, false, size - 0.5f)
                            put(Timesheet.hours(r.minutes), lay.hoursCenter, y, true)
                        }
                        RowType.Leave -> { put("Urlaub", lay.remarkX, y, false, size - 0.5f); if (r.counts) put(Timesheet.hours(r.minutes), lay.hoursCenter, y, true) }
                        RowType.Absent -> put(r.note.ifBlank { "abwesend" }, lay.remarkX, y, false, size - 0.5f)
                        else -> {}
                    }
                }
                lay.sumY?.let { put(Timesheet.hours(Timesheet.totalMinutes(rows)), lay.hoursCenter, it, true, size + 0.5f) }
            }
            val id = "out-ts-$ym.pdf"
            val shown = "Stundenzettel_$ym.pdf"
            doc.save(File(ChatPipeline.attachmentDir(ctx), id))
            runCatchingC { File(ChatPipeline.attachmentDir(ctx), "$id.name").writeText(shown) }
            "$id|$shown"
        }
    }.getOrNull()
}
