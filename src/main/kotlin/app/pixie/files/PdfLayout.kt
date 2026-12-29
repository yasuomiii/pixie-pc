package app.pixie.files

/** Ein Wort auf einer PDF-Seite. y zählt von oben nach unten. */
class Word(val x: Float, val y: Float, val w: Float, val h: Float, val text: String) { val right get() = x + w }

/**
 * Bringt die Wörter einer Seite in Lesereihenfolge: erkennt mehrspaltigen Satz (Spalte für Spalte) und Tabellen (Zelle für Zelle),
 * statt alles Zeile für Zeile quer über die Seite zu mischen.
 */
object PdfLayout {
    sealed interface Block
    class Text(val lines: List<String>) : Block
    class Table(val rows: List<List<String>>) : Block

    private class Cell(val x: Float, val right: Float, val text: String)
    private class Line(val y: Float, val h: Float, val cells: List<Cell>) { val x get() = cells.first().x; val right get() = cells.last().right }

    fun blocks(words: List<Word>): List<Block> {
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<Block>()
        for (region in columns(words)) out += regionBlocks(lines(region))
        return out
    }

    fun text(blocks: List<Block>): String = blocks.joinToString("\n\n") { b ->
        when (b) { is Text -> b.lines.joinToString("\n"); is Table -> b.rows.joinToString("\n") { r -> "| " + r.joinToString(" | ") { it.replace("|", "/") } + " |" } }
    }.trim()

    private fun lines(words: List<Word>): List<Line> {
        val rows = ArrayList<MutableList<Word>>()
        for (w in words.sortedBy { it.y + it.h / 2 }) {
            val mid = w.y + w.h / 2
            val row = rows.lastOrNull()?.takeIf { r -> val m = r.map { it.y + it.h / 2 }.average(); kotlin.math.abs(m - mid) < maxOf(w.h, r[0].h) * 0.45f }
            if (row != null) row += w else rows += mutableListOf(w)
        }
        return rows.map { r ->
            val s = r.sortedBy { it.x }; val h = s.maxOf { it.h }
            val cells = ArrayList<Cell>(); var from = s[0].x; var right = s[0].right; val sb = StringBuilder(s[0].text)
            for (w in s.drop(1)) {
                // Eine Lücke von mehr als gut einer Zeilenhöhe trennt Zellen, alles darunter ist ein normaler Wortabstand.
                if (w.x - right > h * 1.1f) { cells += Cell(from, right, sb.toString()); sb.clear(); from = w.x } else if (w.x - right > h * 0.12f) sb.append(' ')
                sb.append(w.text); right = maxOf(right, w.right)
            }
            cells += Cell(from, right, sb.toString())
            Line(s.minOf { it.y }, h, cells)
        }
    }

    /** Zerlegt die Seite in Bereiche: Überschriften über die ganze Breite und dazwischen die einzelnen Spalten. */
    private fun columns(words: List<Word>): List<List<Word>> {
        val gap = gutter(words) ?: return listOf(words)
        val out = ArrayList<List<Word>>(); val left = ArrayList<Word>(); val right = ArrayList<Word>()
        fun flush() { if (left.isNotEmpty()) out += columns(left.toList()); if (right.isNotEmpty()) out += columns(right.toList()); left.clear(); right.clear() }
        for (l in rowsOf(words)) {
            if (l.any { it.x < gap && it.right > gap }) { flush(); out += listOf(l) }
            else l.forEach { if (it.x < gap) left += it else right += it }
        }
        flush()
        // Aufeinanderfolgende Zeilen über die ganze Breite gehören wieder zusammen.
        val merged = ArrayList<MutableList<Word>>(); var wide = false
        for (r in out) { val w = r.any { it.x < gap } && r.any { it.right > gap } ; if (w && wide) merged.last() += r else merged += r.toMutableList(); wide = w }
        return merged
    }

    private fun rowsOf(words: List<Word>): List<List<Word>> {
        val rows = ArrayList<MutableList<Word>>()
        for (w in words.sortedBy { it.y }) { val r = rows.lastOrNull()?.takeIf { kotlin.math.abs(it[0].y - w.y) < w.h * 0.5f }; if (r != null) r += w else rows += mutableListOf(w) }
        return rows
    }

    /** x-Position einer durchgehenden Lücke zwischen zwei Textspalten oder null. */
    private fun gutter(words: List<Word>): Float? {
        val rows = rowsOf(words)
        if (rows.size < 6) return null
        val x0 = words.minOf { it.x }; val x1 = words.maxOf { it.right }; val width = x1 - x0
        if (width < 200) return null
        val h = words.map { it.h }.sorted()[words.size / 2]
        var best: Pair<Float, Int>? = null
        var x = x0 + width * 0.25f
        while (x < x0 + width * 0.75f) {
            val crossing = rows.count { r -> r.any { it.x < x + h * 0.4f && it.right > x - h * 0.4f } }
            // Fließtext erkennt man daran, dass die Zeilen links und rechts der Lücke gut gefüllt sind. Bei Tabellen sind sie es nicht.
            val both = rows.filter { r -> r.any { it.right <= x } && r.any { it.x >= x } && r.none { it.x < x && it.right > x } }
            if (both.size >= 5 && crossing <= rows.size * 0.25f) {
                val fill = { side: (Word) -> Boolean, from: Float, to: Float -> both.count { r -> r.filter(side).sumOf { it.w.toDouble() } > (to - from) * 0.55 } }
                if (fill({ it.right <= x }, x0, x) >= both.size * 0.6 && fill({ it.x >= x }, x, x1) >= both.size * 0.6 && (best == null || both.size - crossing > best.second)) best = x to both.size - crossing
            }
            x += 3f
        }
        return best?.first
    }

    private fun regionBlocks(lines: List<Line>): List<Block> {
        val out = ArrayList<Block>(); val text = ArrayList<String>()
        fun flush() { if (text.isNotEmpty()) out += Text(text.toList()); text.clear() }
        var i = 0
        while (i < lines.size) {
            var j = i
            while (j < lines.size && lines[j].cells.size >= 2 && (j == i || lines[j].y - lines[j - 1].y < maxOf(lines[j].h, lines[j - 1].h) * 4f)) j++
            val t = if (j - i >= 2) table(lines.subList(i, j)) else null
            if (t != null) { flush(); out += t; i = j; continue }
            val l = lines[i]
            if (i > 0 && l.y - lines[i - 1].y > l.h * 2.2f && text.isNotEmpty()) text += ""
            text += l.cells.joinToString("   ") { it.text }
            i++
        }
        flush()
        return out
    }

    /** Ordnet die Zellen gemeinsamen Spalten zu. Passt es nicht zusammen, war es keine Tabelle. */
    private fun table(lines: List<Line>): Table? {
        class Band(var from: Float, var to: Float)
        val bands = ArrayList<Band>()
        for (c in lines.flatMap { it.cells }.sortedBy { it.right - it.x }) {
            val hit = bands.filter { it.from <= c.right && it.to >= c.x }
            when (hit.size) { 0 -> bands += Band(c.x, c.right); 1 -> { hit[0].from = minOf(hit[0].from, c.x); hit[0].to = maxOf(hit[0].to, c.right) }; else -> {} }
        }
        bands.sortBy { it.from }
        for (k in bands.size - 1 downTo 1) if (bands[k].from <= bands[k - 1].to) { bands[k - 1].to = maxOf(bands[k - 1].to, bands[k].to); bands.removeAt(k) }
        if (bands.size < 2) return null
        val rows = lines.map { l ->
            val r = Array(bands.size) { "" }
            l.cells.forEach { c -> val b = bands.indices.maxBy { minOf(bands[it].to, c.right) - maxOf(bands[it].from, c.x) }; r[b] = (r[b] + " " + c.text).trim() }
            r.toList()
        }
        val filled = rows.count { r -> r.count { it.isNotEmpty() } >= 2 }
        return if (filled >= rows.size * 0.8) Table(rows) else null
    }
}
