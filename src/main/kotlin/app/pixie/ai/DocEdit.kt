package app.pixie.ai

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Ändert vorhandene Word-, Excel- und PowerPoint-Dateien direkt im Dateiinneren (Text ersetzen, Zeilen und Zellen ändern, Folien ergänzen).
 * Alles andere in der Datei bleibt unangetastet. Es entsteht immer ein neues Bytefeld, das Original ändert nichts.
 */
object DocEdit {
    class Ops(
        val replaceFrom: String? = null, val replaceTo: String = "",
        val setCells: Map<String, String> = emptyMap(),
        val appendRows: List<List<String>> = emptyList(),
        val appendParagraphs: List<String> = emptyList(),
        val addSlides: List<Pair<String, List<String>>> = emptyList(),
    )

    class Result(val bytes: ByteArray, val replaced: Int, val notes: List<String>)

    private fun unzip(b: ByteArray): LinkedHashMap<String, ByteArray> {
        val m = LinkedHashMap<String, ByteArray>()
        ZipInputStream(b.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { m[e.name] = z.readBytes(); e = z.nextEntry } }
        return m
    }

    private fun zip(m: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> m.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c); z.closeEntry() } }
        return bos.toByteArray()
    }

    private fun str(m: Map<String, ByteArray>, k: String) = m[k]?.let { String(it, Charsets.UTF_8) }

    /** Ersetzt Text innerhalb der Textknoten (tag = "w:t", "a:t" oder "t"). Gibt neuen Text und die Zahl der Ersetzungen zurück. */
    fun replaceInNodes(xml: String, tag: String, from: String, to: String): Pair<String, Int> {
        var n = 0
        val ef = DocFormats.esc(from); val et = DocFormats.esc(to)
        val out = Regex("(<$tag(?: [^>]*)?>)(.*?)(</$tag>)", RegexOption.DOT_MATCHES_ALL).replace(xml) { m ->
            val inner = m.groupValues[2]
            val count = inner.windowed(ef.length.coerceAtLeast(1)).count { it == ef }
            if (ef.isNotEmpty() && inner.contains(ef)) { n += count.coerceAtLeast(1); m.groupValues[1] + inner.replace(ef, et) + m.groupValues[3] } else m.value
        }
        return out to n
    }

    // ---------- docx ----------
    fun docx(bytes: ByteArray, ops: Ops): Result {
        val m = unzip(bytes)
        var xml = str(m, "word/document.xml") ?: error("Keine gültige Word-Datei")
        var n = 0; val notes = ArrayList<String>()
        if (ops.replaceFrom != null) { val (x, c) = replaceInNodes(xml, "w:t", ops.replaceFrom, ops.replaceTo); xml = x; n += c; if (c == 0) notes += "„${ops.replaceFrom}“ kommt in der Datei nicht als zusammenhängender Text vor (oder ist in der Formatierung geteilt)." }
        if (ops.appendParagraphs.isNotEmpty()) {
            val paras = ops.appendParagraphs.joinToString("") { "<w:p><w:r><w:t xml:space=\"preserve\">${DocFormats.esc(it)}</w:t></w:r></w:p>" }
            val i = xml.lastIndexOf("<w:sectPr").takeIf { it >= 0 } ?: xml.lastIndexOf("</w:body>")
            xml = xml.substring(0, i) + paras + xml.substring(i)
        }
        m["word/document.xml"] = xml.toByteArray(Charsets.UTF_8)
        return Result(zip(m), n, notes)
    }

    // ---------- xlsx ----------
    private fun colName(i: Int) = DocFormats.colName(i)
    private fun colIdx(ref: String): Int { var n = 0; for (ch in ref.takeWhile { it.isLetter() }) n = n * 26 + (ch.uppercaseChar() - 'A' + 1); return n - 1 }
    private fun rowNum(ref: String) = ref.dropWhile { it.isLetter() }.toIntOrNull() ?: 1

    private fun cellXml(ref: String, value: String, style: String = ""): String {
        val v = value.trim()
        return when {
            v.isEmpty() -> "<c r=\"$ref\"$style/>"
            v.startsWith("=") -> "<c r=\"$ref\"$style><f>${DocFormats.esc(v.drop(1))}</f></c>"
            DocFormats.isPlainNumber(v) -> "<c r=\"$ref\"$style><v>${v.replace(',', '.')}</v></c>"
            else -> "<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${DocFormats.esc(v)}</t></is></c>"
        }
    }

    /** Setzt eine Zelle (zum Beispiel "B3") im Blatt-XML, legt Zeile und Zelle bei Bedarf an. */
    fun setCell(sheet: String, ref: String, value: String): String {
        val r = rowNum(ref)
        val rowRe = Regex("<row r=\"$r\"([^>]*?)(?:/>|>(.*?)</row>)", RegexOption.DOT_MATCHES_ALL)
        val rowMatch = rowRe.find(sheet)
        if (rowMatch == null) {
            // Zeile anlegen, an der richtigen Stelle
            val newRow = "<row r=\"$r\">${cellXml(ref, value)}</row>"
            val later = Regex("<row r=\"(\\d+)\"").findAll(sheet).firstOrNull { it.groupValues[1].toInt() > r }
            return if (later != null) sheet.substring(0, later.range.first) + newRow + sheet.substring(later.range.first)
            else if (sheet.contains("<sheetData/>")) sheet.replace("<sheetData/>", "<sheetData>$newRow</sheetData>") else sheet.replace("</sheetData>", "$newRow</sheetData>")
        }
        val attrs = rowMatch.groupValues[1]; val inner = rowMatch.groupValues[2]
        val cellRe = Regex("<c r=\"$ref\"([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
        val cm = cellRe.find(inner)
        val newInner = if (cm != null) {
            val style = Regex(" s=\"\\d+\"").find(cm.groupValues[1])?.value.orEmpty()
            inner.replaceRange(cm.range, cellXml(ref, value, style))
        } else {
            val cell = cellXml(ref, value)
            val after = Regex("<c r=\"([A-Z]+)\\d+\"").findAll(inner).firstOrNull { colIdx(it.groupValues[1]) > colIdx(ref) }
            if (after != null) inner.substring(0, after.range.first) + cell + inner.substring(after.range.first) else inner + cell
        }
        return sheet.replaceRange(rowMatch.range, "<row r=\"$r\"$attrs>$newInner</row>")
    }

    fun xlsx(bytes: ByteArray, ops: Ops): Result {
        val m = unzip(bytes)
        val sheetName = m.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }.sorted().firstOrNull() ?: error("Keine gültige Excel-Datei")
        var sheet = str(m, sheetName)!!
        var n = 0; val notes = ArrayList<String>()
        if (ops.replaceFrom != null) {
            val (x, c1) = replaceInNodes(sheet, "t", ops.replaceFrom, ops.replaceTo); sheet = x; n += c1
            str(m, "xl/sharedStrings.xml")?.let { ss -> val (y, c2) = replaceInNodes(ss, "t", ops.replaceFrom, ops.replaceTo); m["xl/sharedStrings.xml"] = y.toByteArray(Charsets.UTF_8); n += c2 }
            if (n == 0) notes += "„${ops.replaceFrom}“ steht in keiner Zelle."
        }
        ops.setCells.forEach { (ref, v) -> sheet = setCell(sheet, ref.uppercase(), v) }
        if (ops.appendRows.isNotEmpty()) {
            var last = Regex("<row r=\"(\\d+)\"").findAll(sheet).maxOfOrNull { it.groupValues[1].toInt() } ?: 0
            val rows = ops.appendRows.joinToString("") { r -> last++; "<row r=\"$last\">" + r.mapIndexed { i, v -> cellXml(colName(i) + last, v) }.joinToString("") + "</row>" }
            sheet = if (sheet.contains("<sheetData/>")) sheet.replace("<sheetData/>", "<sheetData>$rows</sheetData>") else sheet.replace("</sheetData>", "$rows</sheetData>")
        }
        // Die gespeicherten Rechenwerte sind nach einer Änderung veraltet: Excel soll beim Öffnen neu rechnen.
        if (ops.setCells.isNotEmpty() || ops.appendRows.isNotEmpty()) str(m, "xl/workbook.xml")?.let { wb ->
            if (!wb.contains("fullCalcOnLoad")) m["xl/workbook.xml"] = (if (wb.contains("<calcPr")) wb else wb.replace("</workbook>", "<calcPr fullCalcOnLoad=\"1\"/></workbook>")).toByteArray(Charsets.UTF_8)
        }
        m[sheetName] = sheet.toByteArray(Charsets.UTF_8)
        return Result(zip(m), n, notes)
    }

    // ---------- pptx ----------
    fun pptx(bytes: ByteArray, ops: Ops): Result {
        val m = unzip(bytes)
        var n = 0; val notes = ArrayList<String>()
        if (ops.replaceFrom != null) {
            m.keys.filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }.forEach { k ->
                val (x, c) = replaceInNodes(str(m, k)!!, "a:t", ops.replaceFrom, ops.replaceTo); m[k] = x.toByteArray(Charsets.UTF_8); n += c
            }
            if (n == 0) notes += "„${ops.replaceFrom}“ steht auf keiner Folie."
        }
        if (ops.addSlides.isNotEmpty()) {
            var count = m.keys.count { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
            val layoutRel = m.keys.filter { it.startsWith("ppt/slides/_rels/") }.sorted().firstOrNull()?.let { str(m, it) }
                ?: "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>"
            var pres = str(m, "ppt/presentation.xml") ?: error("Keine gültige PowerPoint-Datei")
            var presRels = str(m, "ppt/_rels/presentation.xml.rels") ?: error("Keine gültige PowerPoint-Datei")
            var types = str(m, "[Content_Types].xml") ?: error("Keine gültige PowerPoint-Datei")
            var nextRid = (Regex("Id=\"rId(\\d+)\"").findAll(presRels).maxOfOrNull { it.groupValues[1].toInt() } ?: 0)
            var nextId = (Regex("<p:sldId id=\"(\\d+)\"").findAll(pres).maxOfOrNull { it.groupValues[1].toInt() } ?: 255)
            ops.addSlides.forEach { (title, bullets) ->
                count++; nextRid++; nextId++
                m["ppt/slides/slide$count.xml"] = DocFormats.pptxSlideXml(title, bullets).toByteArray(Charsets.UTF_8)
                m["ppt/slides/_rels/slide$count.xml.rels"] = layoutRel.toByteArray(Charsets.UTF_8)
                types = types.replace("</Types>", "<Override PartName=\"/ppt/slides/slide$count.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/></Types>")
                presRels = presRels.replace("</Relationships>", "<Relationship Id=\"rId$nextRid\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide$count.xml\"/></Relationships>")
                pres = if (pres.contains("</p:sldIdLst>")) pres.replace("</p:sldIdLst>", "<p:sldId id=\"$nextId\" r:id=\"rId$nextRid\"/></p:sldIdLst>") else pres
            }
            m["ppt/presentation.xml"] = pres.toByteArray(Charsets.UTF_8); m["ppt/_rels/presentation.xml.rels"] = presRels.toByteArray(Charsets.UTF_8); m["[Content_Types].xml"] = types.toByteArray(Charsets.UTF_8)
        }
        return Result(zip(m), n, notes)
    }
}
