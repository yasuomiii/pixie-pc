package app.pixie.pc

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import java.awt.Color
import java.io.ByteArrayOutputStream
import java.io.File

/** Schreibt eine neue A4-PDF. Positionen zählen wie auf dem Bildschirm von oben links. */
class PdfWriter : AutoCloseable {
    val width = 595f
    val height = 842f
    private val doc = PDDocument()
    private var cs: PDPageContentStream? = null
    private val regular = font("arial.ttf")
    private val bold = font("arialbd.ttf")

    /** Arial von Windows (auch fett), sonst die mitgelieferte Schrift Inter. */
    private fun font(windowsFile: String): PDFont {
        val f = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts\\$windowsFile")
        return if (PcPaths.isWindows && f.exists()) PDType0Font.load(doc, f)
        else PDType0Font.load(doc, PdfWriter::class.java.getResourceAsStream("/font/inter_variable.ttf"))
    }

    private val known = HashMap<Pair<Boolean, Int>, Boolean>()
    /** Zeichen, die die Schrift nicht kennt (zum Beispiel Emojis), fallen weg, statt die ganze PDF scheitern zu lassen. */
    private fun clean(text: String, b: Boolean): String {
        val f = if (b) bold else regular
        val sb = StringBuilder()
        text.replace('\t', ' ').codePoints().forEach { cp ->
            val s = String(Character.toChars(cp))
            if (known.getOrPut(b to cp) { try { f.encode(s); !Character.isISOControl(cp) } catch (_: Exception) { false } }) sb.append(s)
        }
        return sb.toString()
    }

    fun measure(text: String, size: Float, b: Boolean): Float = (if (b) bold else regular).getStringWidth(clean(text, b)) / 1000f * size

    fun newPage() {
        cs?.close()
        val page = PDPage(PDRectangle(width, height)); doc.addPage(page)
        cs = PDPageContentStream(doc, page)
    }

    fun text(text: String, x: Float, y: Float, size: Float, b: Boolean) {
        val t = clean(text, b); if (t.isBlank()) return
        cs!!.run { beginText(); setFont(if (b) bold else regular, size); setNonStrokingColor(Color.BLACK); newLineAtOffset(x, height - y); showText(t); endText() }
    }

    fun box(left: Float, top: Float, right: Float, bottom: Float) {
        cs!!.run { setStrokingColor(Color.GRAY); setLineWidth(0.6f); addRect(left, height - bottom, right - left, bottom - top); stroke() }
    }

    fun bytes(): ByteArray { cs?.close(); cs = null; return ByteArrayOutputStream().also { doc.save(it) }.toByteArray() }
    override fun close() { cs?.close(); doc.close() }
}
