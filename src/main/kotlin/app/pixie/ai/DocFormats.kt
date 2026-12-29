package app.pixie.ai

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Schreibt und liest Word-, Excel- und PowerPoint-Dateien (Office Open XML) ohne Zusatzbibliothek. Reine Kotlin-Logik. */
object DocFormats {
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\n' || it == '\t' || it.code >= 32 }

    private fun zip(parts: List<Pair<String, String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> parts.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray(Charsets.UTF_8)); z.closeEntry() } }
        return bos.toByteArray()
    }

    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

    // ---------- Markdown-ähnlicher Text ----------
    sealed class Block {
        class Heading(val level: Int, val text: String) : Block()
        class Para(val text: String) : Block()
        class Bullet(val text: String) : Block()
        class Table(val rows: List<List<String>>) : Block()
    }

    fun parseBlocks(src: String): List<Block> {
        val out = ArrayList<Block>()
        val tbl = ArrayList<List<String>>()
        fun flush() { if (tbl.isNotEmpty()) { out += Block.Table(tbl.toList()); tbl.clear() } }
        for (raw in src.replace("\r", "").lines()) {
            val l = raw.trimEnd()
            if (l.trim().startsWith("|") && l.trim().endsWith("|") && l.count { it == '|' } >= 2) {
                val cells = l.trim().trim('|').split('|').map { it.trim() }
                if (cells.all { it.matches(Regex(":?-{2,}:?")) }) continue
                tbl += cells; continue
            }
            flush()
            when {
                l.isBlank() -> {}
                l.startsWith("### ") -> out += Block.Heading(3, l.drop(4))
                l.startsWith("## ") -> out += Block.Heading(2, l.drop(3))
                l.startsWith("# ") -> out += Block.Heading(1, l.drop(2))
                Regex("^\\s*[-*•]\\s+").containsMatchIn(l) -> out += Block.Bullet(l.replace(Regex("^\\s*[-*•]\\s+"), ""))
                else -> out += Block.Para(l.trim())
            }
        }
        flush()
        return out
    }

    /** "**fett**" in Stücke teilen: Text + fett-Flag. */
    fun inline(s: String): List<Pair<String, Boolean>> {
        val parts = s.split("**")
        return parts.mapIndexedNotNull { i, p -> if (p.isEmpty()) null else p to (i % 2 == 1) }.ifEmpty { listOf(s to false) }
    }

    // ---------- DOCX ----------
    fun docx(title: String, content: String): ByteArray {
        fun run(t: String, bold: Boolean = false, size: Int? = null) =
            "<w:r><w:rPr>${if (bold) "<w:b/>" else ""}${if (size != null) "<w:sz w:val=\"$size\"/>" else ""}</w:rPr><w:t xml:space=\"preserve\">${esc(t)}</w:t></w:r>"
        fun runs(t: String, boldAll: Boolean = false, size: Int? = null) = inline(t).joinToString("") { (x, b) -> run(x, b || boldAll, size) }
        fun p(inner: String, extra: String = "") = "<w:p><w:pPr>$extra<w:spacing w:after=\"120\"/></w:pPr>$inner</w:p>"
        val body = StringBuilder()
        if (title.isNotBlank()) body.append(p(runs(title, true, 40)))
        for (b in parseBlocks(content)) when (b) {
            is Block.Heading -> body.append(p(runs(b.text, true, when (b.level) { 1 -> 34; 2 -> 28; else -> 24 })))
            is Block.Para -> body.append(p(runs(b.text)))
            is Block.Bullet -> body.append(p(run("•  ") + runs(b.text), "<w:ind w:left=\"360\" w:hanging=\"260\"/>"))
            is Block.Table -> {
                val cols = b.rows.maxOf { it.size }
                body.append("<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>" + listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"888888\"/>" } + "</w:tblBorders></w:tblPr>")
                b.rows.forEachIndexed { ri, r ->
                    body.append("<w:tr>")
                    for (ci in 0 until cols) body.append("<w:tc><w:p>${runs(r.getOrElse(ci) { "" }, ri == 0)}</w:p></w:tc>")
                    body.append("</w:tr>")
                }
                body.append("</w:tbl>" + p(""))
            }
        }
        val doc = XML + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$body<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        return zip(listOf(
            "[Content_Types].xml" to XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
            "_rels/.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
            "word/document.xml" to doc,
        ))
    }

    // ---------- XLSX ----------
    fun colName(i: Int): String { var n = i; val sb = StringBuilder(); do { sb.insert(0, ('A' + n % 26)); n = n / 26 - 1 } while (n >= 0); return sb.toString() }

    /** Zeilen aus Text: Trenner ; oder Tab oder | oder Komma. */
    fun parseGrid(src: String): List<List<String>> {
        val lines = src.replace("\r", "").lines().filter { it.isNotBlank() && !it.trim().matches(Regex("\\|?[\\s:|-]+\\|?")) }
        val sep = listOf(';', '\t', '|', ',').firstOrNull { c -> lines.isNotEmpty() && lines.count { it.contains(c) } >= (lines.size + 1) / 2 } ?: ';'
        return lines.map { l -> l.trim().trim('|').split(sep).map { it.trim() } }
    }

    /** Keine Telefonnummern oder Postleitzahlen mit führender Null als Zahl speichern. */
    fun isPlainNumber(v: String) = v.matches(Regex("-?(0|[1-9]\\d*)([.,]\\d+)?"))

    fun xlsx(title: String, content: String): ByteArray {
        val grid = parseGrid(content)
        val widths = HashMap<Int, Int>()
        val sheet = StringBuilder()
        grid.forEachIndexed { r, row ->
            sheet.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, v ->
                val ref = colName(c) + (r + 1)
                widths[c] = maxOf(widths[c] ?: 8, (v.length + 2).coerceAtMost(60))
                val style = if (r == 0) " s=\"1\"" else ""
                val num = v.replace(',', '.').toDoubleOrNull()
                when {
                    v.isEmpty() -> {}
                    v.startsWith("=") -> sheet.append("<c r=\"$ref\"$style><f>${esc(v.drop(1))}</f></c>")
                    num != null && r > 0 && isPlainNumber(v) -> sheet.append("<c r=\"$ref\"$style><v>${v.replace(',', '.')}</v></c>")
                    else -> sheet.append("<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
                }
            }
            sheet.append("</row>")
        }
        val cols = widths.toSortedMap().entries.joinToString("") { (i, w) -> "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>" }
        val sheetXml = XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" + (if (cols.isNotEmpty()) "<cols>$cols</cols>" else "") + "<sheetData>$sheet</sheetData></worksheet>"
        val name = esc(title.ifBlank { "Tabelle" }.take(30).replace(Regex("[\\[\\]:*?/\\\\]"), " "))
        return zip(listOf(
            "[Content_Types].xml" to XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>",
            "_rels/.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
            "xl/workbook.xml" to XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"$name\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>",
            "xl/styles.xml" to XML + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts><fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs></styleSheet>",
            "xl/worksheets/sheet1.xml" to sheetXml,
        ))
    }

    // ---------- PPTX ----------
    /** Folien durch eine Zeile "---" getrennt; erste Zeile = Titel, der Rest Stichpunkte. */
    fun pptx(title: String, content: String): ByteArray {
        val slides = content.replace("\r", "").split(Regex("\\n\\s*---+\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(title.ifBlank { "Folie" }) }
        val ns = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
        fun para(t: String, size: Int, bold: Boolean, bullet: Boolean) =
            "<a:p><a:pPr${if (bullet) " marL=\"285750\" indent=\"-285750\"" else ""}>${if (bullet) "<a:buChar char=\"•\"/>" else "<a:buNone/>"}</a:pPr>" + inline(t).joinToString("") { (x, b) -> "<a:r><a:rPr lang=\"de-DE\" sz=\"$size\" b=\"${if (bold || b) 1 else 0}\"/><a:t>${esc(x)}</a:t></a:r>" } + "</a:p>"
        fun shape(id: Int, name: String, x: Long, y: Long, w: Long, h: Long, paras: String) =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr><p:txBody><a:bodyPr wrap=\"square\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>"
        val slideXml = slides.mapIndexed { i, s ->
            val lines = s.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val t = lines.first().removePrefix("# ").removePrefix("## ")
            val rest = lines.drop(1).map { it.replace(Regex("^[-*•]\\s+"), "") }
            val first = i == 0 && rest.size <= 1 && slides.size > 1
            val titleShape = if (first) shape(2, "Titel", 914400, 2000000, 10363200, 1200000, para(t, 4400, true, false)) else shape(2, "Titel", 609600, 400000, 10972800, 900000, para(t, 3200, true, false))
            val bodyShape = if (rest.isEmpty()) "" else shape(3, "Inhalt", 609600, if (first) 3300000 else 1500000, 10972800, 4600000, rest.joinToString("") { para(it, if (first) 2000 else 2200, false, !first) })
            XML + "<p:sld $ns><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$titleShape$bodyShape</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
        }
        val parts = ArrayList<Pair<String, String>>()
        val overrides = StringBuilder()
        slides.indices.forEach { overrides.append("<Override PartName=\"/ppt/slides/slide${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>") }
        parts += "[Content_Types].xml" to XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/><Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/><Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/><Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>$overrides</Types>"
        parts += "_rels/.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>"
        val sldIds = slides.indices.joinToString("") { "<p:sldId id=\"${256 + it}\" r:id=\"rId${it + 2}\"/>" }
        parts += "ppt/presentation.xml" to XML + "<p:presentation $ns><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$sldIds</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>"
        parts += "ppt/_rels/presentation.xml.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>" + slides.indices.joinToString("") { "<Relationship Id=\"rId${it + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide${it + 1}.xml\"/>" } + "</Relationships>"
        parts += "ppt/slideMasters/slideMaster1.xml" to XML + "<p:sldMaster $ns><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/><p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>"
        parts += "ppt/slideMasters/_rels/slideMaster1.xml.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/></Relationships>"
        parts += "ppt/slideLayouts/slideLayout1.xml" to XML + "<p:sldLayout $ns type=\"blank\"><p:cSld name=\"Leer\"><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"
        parts += "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>"
        parts += "ppt/theme/theme1.xml" to XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Pixie\"><a:themeElements><a:clrScheme name=\"Pixie\"><a:dk1><a:srgbClr val=\"000000\"/></a:dk1><a:lt1><a:srgbClr val=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"1F2937\"/></a:dk2><a:lt2><a:srgbClr val=\"F3F4F6\"/></a:lt2><a:accent1><a:srgbClr val=\"4F8CFF\"/></a:accent1><a:accent2><a:srgbClr val=\"22C55E\"/></a:accent2><a:accent3><a:srgbClr val=\"F59E0B\"/></a:accent3><a:accent4><a:srgbClr val=\"EF4444\"/></a:accent4><a:accent5><a:srgbClr val=\"A855F7\"/></a:accent5><a:accent6><a:srgbClr val=\"06B6D4\"/></a:accent6><a:hlink><a:srgbClr val=\"2563EB\"/></a:hlink><a:folHlink><a:srgbClr val=\"7C3AED\"/></a:folHlink></a:clrScheme><a:fontScheme name=\"Pixie\"><a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme><a:fmtScheme name=\"Pixie\"><a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"19050\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
        slideXml.forEachIndexed { i, x ->
            parts += "ppt/slides/slide${i + 1}.xml" to x
            parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>"
        }
        return zip(parts)
    }

    // ---------- Lesen ----------
    private fun xmlText(xml: String, paragraphTag: String): String {
        // Word-Tabellen: eine Zeile pro Tabellenzeile, Zellen mit Strich getrennt.
        val rows = Regex("<w:tr[ >].*?</w:tr>", RegexOption.DOT_MATCHES_ALL).replace(xml) { m -> Regex("</w:p>(?=.*?</w:tc>)", RegexOption.DOT_MATCHES_ALL).replace(m.value, " ") + "</w:p>" }
        val withBreaks = rows.replace(Regex("</$paragraphTag>"), "\n").replace(Regex("<w:tab/>"), "\t").replace(Regex("</w:tc>"), " | ")
        return withBreaks.replace(Regex("<[^>]+>"), "").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
            .lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Text aus docx, xlsx oder pptx. Null, wenn das Format unbekannt ist. */
    fun readOffice(ext: String, input: InputStream): String? {
        val entries = HashMap<String, String>()
        ZipInputStream(input).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name.endsWith(".xml") && (e.name.startsWith("word/document") || e.name.startsWith("ppt/slides/slide") || e.name.startsWith("xl/"))) entries[e.name] = String(z.readNBytes(3_000_000), Charsets.UTF_8)
                e = z.nextEntry
            }
        }
        return when (ext.lowercase()) {
            "docx" -> entries["word/document.xml"]?.let { xmlText(it, "w:p") }
            "pptx" -> entries.filterKeys { it.startsWith("ppt/slides/slide") && !it.contains("_rels") }.toSortedMap(compareBy({ it.length }, { it })).entries.mapIndexed { i, (_, x) -> "Folie ${i + 1}:\n" + xmlText(x, "a:p") }.joinToString("\n\n").ifBlank { null }
            "xlsx" -> {
                val shared = entries["xl/sharedStrings.xml"]?.let { x -> Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(x).map { m -> m.groupValues[1].replace(Regex("<[^>]+>"), "") }.toList() }.orEmpty()
                entries.filterKeys { it.startsWith("xl/worksheets/sheet") }.toSortedMap().entries.joinToString("\n\n") { (name, x) ->
                    "Blatt ${name.substringAfterLast("sheet").removeSuffix(".xml")}:\n" + Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(x).joinToString("\n") { row ->
                        Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).joinToString(" ; ") { c ->
                            val attrs = c.groupValues[1]; val inner = c.groupValues[2]
                            val f = Regex("<f[^>]*>(.*?)</f>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                            val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                            val t = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                            when {
                                f != null -> "=$f" + (v?.let { " ($it)" } ?: "")
                                attrs.contains("t=\"s\"") -> shared.getOrNull(v?.toIntOrNull() ?: -1).orEmpty()
                                t != null -> t
                                else -> v.orEmpty()
                            }.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                        }
                    }
                }.ifBlank { null }
            }
            else -> null
        }
    }

    // ---------- HTML ----------
    private val htmlCss = "body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;max-width:760px;margin:24px auto;padding:0 16px;line-height:1.5;color:#111}h1,h2,h3{line-height:1.2}table{border-collapse:collapse;width:100%}td,th{border:1px solid #bbb;padding:6px 8px;text-align:left}th{background:#f0f0f0}input,button{font:inherit;padding:8px;margin:4px 0}button{background:#2563eb;color:#fff;border:0;border-radius:8px}"

    /** Eine einzelne HTML-Datei: Ist [content] schon HTML, wird es übernommen (und bei Bedarf umhüllt), sonst aus Markdown gebaut. */
    fun html(title: String, content: String): ByteArray {
        val t = content.trim()
        val doc = if (t.contains("<html", ignoreCase = true)) t
        else if (t.startsWith("<") ) "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${esc(title)}</title><style>$htmlCss</style></head><body>$t</body></html>"
        else {
            val body = StringBuilder()
            if (title.isNotBlank()) body.append("<h1>${esc(title)}</h1>")
            var inList = false
            fun closeList() { if (inList) { body.append("</ul>"); inList = false } }
            fun spans(x: String) = inline(x).joinToString("") { (a, b) -> if (b) "<b>${esc(a)}</b>" else esc(a) }
            for (b in parseBlocks(content)) when (b) {
                is Block.Bullet -> { if (!inList) { body.append("<ul>"); inList = true }; body.append("<li>${spans(b.text)}</li>") }
                is Block.Heading -> { closeList(); body.append("<h${b.level + 1}>${spans(b.text)}</h${b.level + 1}>") }
                is Block.Para -> { closeList(); body.append("<p>${spans(b.text)}</p>") }
                is Block.Table -> { closeList(); body.append("<table>" + b.rows.mapIndexed { i, r -> "<tr>" + r.joinToString("") { c -> if (i == 0) "<th>${spans(c)}</th>" else "<td>${spans(c)}</td>" } + "</tr>" }.joinToString("") + "</table>") }
            }
            closeList()
            "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${esc(title.ifBlank { "Pixie" })}</title><style>$htmlCss</style></head><body>$body</body></html>"
        }
        return doc.toByteArray(Charsets.UTF_8)
    }

    // ---------- Tabellen lesen (für Diagramme und Umwandlung) ----------
    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun colIndex(ref: String): Int { var n = 0; for (ch in ref.takeWhile { it.isLetter() }) n = n * 26 + (ch.uppercaseChar() - 'A' + 1); return n - 1 }

    /** Das erste Tabellenblatt einer xlsx als Raster aus Texten. */
    fun xlsxGrid(bytes: ByteArray): List<List<String>> {
        val parts = HashMap<String, String>()
        ZipInputStream(bytes.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { if (e.name.startsWith("xl/") && e.name.endsWith(".xml")) parts[e.name] = String(z.readNBytes(5_000_000), Charsets.UTF_8); e = z.nextEntry } }
        val shared = parts["xl/sharedStrings.xml"]?.let { x -> Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(x).map { m -> unesc(m.groupValues[1].replace(Regex("<[^>]+>"), "")) }.toList() }.orEmpty()
        val sheet = parts.keys.filter { it.startsWith("xl/worksheets/sheet") }.sorted().firstOrNull()?.let { parts[it] } ?: return emptyList()
        return Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet).map { row ->
            val cells = HashMap<Int, String>()
            Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).forEach { c ->
                val attrs = c.groupValues[1]; val inner = c.groupValues[2]
                val ref = Regex("r=\"([A-Z]+)\\d+\"").find(attrs)?.groupValues?.get(1) ?: return@forEach
                val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                val t = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                cells[colIndex(ref)] = when { attrs.contains("t=\"s\"") -> shared.getOrNull(v?.toIntOrNull() ?: -1).orEmpty(); t != null -> unesc(t); else -> v.orEmpty() }
            }
            (0..(cells.keys.maxOrNull() ?: -1)).map { cells[it].orEmpty() }
        }.toList()
    }

    /** Eine Folie (Titel und Stichpunkte) als XML, für das Ergänzen in vorhandenen Präsentationen. */
    fun pptxSlideXml(title: String, bullets: List<String>): String {
        val ns = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
        fun para(t: String, size: Int, bold: Boolean, bullet: Boolean) = "<a:p><a:pPr${if (bullet) " marL=\"285750\" indent=\"-285750\"" else ""}>${if (bullet) "<a:buChar char=\"•\"/>" else "<a:buNone/>"}</a:pPr><a:r><a:rPr lang=\"de-DE\" sz=\"$size\" b=\"${if (bold) 1 else 0}\"/><a:t>${esc(t)}</a:t></a:r></a:p>"
        fun shape(id: Int, name: String, y: Long, h: Long, paras: String) = "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"609600\" y=\"$y\"/><a:ext cx=\"10972800\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr><p:txBody><a:bodyPr wrap=\"square\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>"
        val body = if (bullets.isEmpty()) "" else shape(3, "Inhalt", 1500000, 4600000, bullets.joinToString("") { para(it, 2200, false, true) })
        return XML + "<p:sld $ns><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>${shape(2, "Titel", 400000, 900000, para(title, 3200, true, false))}$body</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }
}
