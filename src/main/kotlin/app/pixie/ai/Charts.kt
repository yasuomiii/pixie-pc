package app.pixie.ai

import java.io.ByteArrayOutputStream

/** Einfache Diagramme (Balken, Linie, Kreis) aus Tabellendaten: als PNG-Bild oder als SVG für HTML-Dateien. */
object Charts {
    class Series(val title: String, val labels: List<String>, val values: List<Double>)

    private val palette = listOf("#4F8CFF", "#22C55E", "#F59E0B", "#EF4444", "#A855F7", "#06B6D4", "#EC4899", "#84CC16")

    private fun num(s: String): Double? = s.trim().replace(" ", "").replace("€", "").replace("%", "").let { t -> if (t.contains(',') && !t.contains('.')) t.replace(',', '.') else t.replace(",", "") }.toDoubleOrNull()

    /** Wählt aus einem Raster Beschriftungen und Zahlen. [x] und [y] sind Spaltennamen oder Nummern (ab 1), sonst erste und zweite Spalte. */
    fun series(grid: List<List<String>>, x: String? = null, y: String? = null, title: String = ""): Series? {
        if (grid.isEmpty()) return null
        val first = grid.first()
        val header = grid.size > 1 && first.drop(1).all { num(it) == null } && grid[1].drop(1).any { num(it) != null }
        val body = if (header) grid.drop(1) else grid
        fun col(spec: String?, default: Int): Int {
            if (spec == null) return default
            spec.toIntOrNull()?.let { return (it - 1).coerceAtLeast(0) }
            return first.indexOfFirst { it.trim().equals(spec.trim(), true) }.takeIf { it >= 0 } ?: default
        }
        val xi = col(x, 0)
        var yi = col(y, if (xi == 0) 1 else 0)
        if (y == null && body.none { num(it.getOrNull(yi).orEmpty()) != null }) yi = (first.indices.firstOrNull { c -> c != xi && body.any { num(it.getOrNull(c).orEmpty()) != null } } ?: yi)
        val rows = body.mapNotNull { r -> num(r.getOrNull(yi).orEmpty())?.let { r.getOrNull(xi).orEmpty().ifBlank { "?" } to it } }.take(40)
        if (rows.isEmpty()) return null
        return Series(title.ifBlank { if (header) first.getOrNull(yi).orEmpty() else "" }, rows.map { it.first }, rows.map { it.second })
    }

    private fun fmt(v: Double) = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e9) v.toLong().toString() else String.format(java.util.Locale.GERMANY, "%.2f", v)
    private fun esc(s: String) = DocFormats.esc(s)

    /** SVG-Text des Diagramms (für HTML-Dateien oder als eigene Datei). Reine Logik, ohne Android. */
    fun svg(s: Series, kind: String): String {
        val w = 640; val h = 400; val left = 56; val right = 16; val top = 48; val bottom = 70
        val sb = StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $w $h\" width=\"100%\" font-family=\"sans-serif\" font-size=\"12\"><rect width=\"$w\" height=\"$h\" fill=\"#fff\"/>")
        sb.append("<text x=\"${w / 2}\" y=\"28\" text-anchor=\"middle\" font-size=\"16\" font-weight=\"bold\">${esc(s.title)}</text>")
        val max = (s.values.maxOrNull() ?: 1.0).coerceAtLeast(1e-9); val min = minOf(0.0, s.values.minOrNull() ?: 0.0)
        val n = s.values.size
        if (kind == "pie") {
            val total = s.values.filter { it > 0 }.sum().coerceAtLeast(1e-9)
            var angle = -Math.PI / 2
            val cx = 220.0; val cy = 220.0; val r = 130.0
            s.values.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val a = v / total * 2 * Math.PI
                val x1 = cx + r * Math.cos(angle); val y1 = cy + r * Math.sin(angle)
                val x2 = cx + r * Math.cos(angle + a); val y2 = cy + r * Math.sin(angle + a)
                sb.append("<path d=\"M$cx,$cy L${"%.1f".format(java.util.Locale.ROOT, x1)},${"%.1f".format(java.util.Locale.ROOT, y1)} A$r,$r 0 ${if (a > Math.PI) 1 else 0} 1 ${"%.1f".format(java.util.Locale.ROOT, x2)},${"%.1f".format(java.util.Locale.ROOT, y2)} Z\" fill=\"${palette[i % palette.size]}\"/>")
                sb.append("<rect x=\"400\" y=\"${70 + i * 22}\" width=\"12\" height=\"12\" fill=\"${palette[i % palette.size]}\"/><text x=\"418\" y=\"${81 + i * 22}\">${esc(s.labels[i].take(22))}: ${fmt(v)} (${(v / total * 100).toInt()} %)</text>")
                angle += a
            }
        } else {
            val pw = w - left - right; val ph = h - top - bottom
            fun yOf(v: Double) = top + ph - (v - min) / (max - min).coerceAtLeast(1e-9) * ph
            for (g in 0..4) { val v = min + (max - min) * g / 4; val y = yOf(v); sb.append("<line x1=\"$left\" y1=\"${"%.1f".format(java.util.Locale.ROOT, y)}\" x2=\"${w - right}\" y2=\"${"%.1f".format(java.util.Locale.ROOT, y)}\" stroke=\"#ddd\"/><text x=\"${left - 6}\" y=\"${"%.1f".format(java.util.Locale.ROOT, y + 4)}\" text-anchor=\"end\">${fmt(v)}</text>") }
            val slot = pw.toDouble() / n
            if (kind == "line") {
                val pts = s.values.mapIndexed { i, v -> "${"%.1f".format(java.util.Locale.ROOT, left + slot * (i + 0.5))},${"%.1f".format(java.util.Locale.ROOT, yOf(v))}" }
                sb.append("<polyline fill=\"none\" stroke=\"${palette[0]}\" stroke-width=\"3\" points=\"${pts.joinToString(" ")}\"/>")
                pts.forEach { p -> sb.append("<circle cx=\"${p.substringBefore(',')}\" cy=\"${p.substringAfter(',')}\" r=\"4\" fill=\"${palette[0]}\"/>") }
            } else s.values.forEachIndexed { i, v ->
                val bw = slot * 0.7; val x = left + slot * i + (slot - bw) / 2; val y0 = yOf(maxOf(v, 0.0)); val y1 = yOf(minOf(v, 0.0))
                sb.append("<rect x=\"${"%.1f".format(java.util.Locale.ROOT, x)}\" y=\"${"%.1f".format(java.util.Locale.ROOT, y0)}\" width=\"${"%.1f".format(java.util.Locale.ROOT, bw)}\" height=\"${"%.1f".format(java.util.Locale.ROOT, (y1 - y0).coerceAtLeast(1.0))}\" fill=\"${palette[0]}\"/>")
            }
            s.labels.forEachIndexed { i, l -> val x = left + slot * (i + 0.5); sb.append("<text transform=\"translate(${"%.1f".format(java.util.Locale.ROOT, x)},${h - bottom + 14}) rotate(35)\" font-size=\"11\">${esc(l.take(14))}</text>") }
        }
        return sb.append("</svg>").toString()
    }

    /** Das Diagramm als PNG-Bild. */
    fun png(s: Series, kind: String): ByteArray {
        val w = 1200; val h = 750
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = java.awt.Color.WHITE; g.fillRect(0, 0, w, h)
        fun col(hex: String) = java.awt.Color.decode(hex)
        fun rect(x0: Float, y0: Float, x1: Float, y1: Float) = java.awt.geom.Rectangle2D.Float(x0, y0, x1 - x0, y1 - y0)
        /** [align] -1: rechtsbündig, 0: mittig, 1: ab hier nach rechts. */
        fun text(t: String, x: Float, y: Float, size: Float, align: Int = 1, bold: Boolean = false) {
            g.font = java.awt.Font(java.awt.Font.SANS_SERIF, if (bold) java.awt.Font.BOLD else java.awt.Font.PLAIN, size.toInt()); g.color = col("#111111")
            val tw = g.fontMetrics.stringWidth(t)
            g.drawString(t, when (align) { 1 -> x; 0 -> x - tw / 2f; else -> x - tw }, y)
        }
        text(s.title, w / 2f, 52f, 34f, 0, true)
        val left = 110f; val right = 30f; val top = 90f; val bottom = 150f
        val max = (s.values.maxOrNull() ?: 1.0).coerceAtLeast(1e-9); val min = minOf(0.0, s.values.minOrNull() ?: 0.0)
        val n = s.values.size
        if (kind == "pie") {
            val total = s.values.filter { it > 0 }.sum().coerceAtLeast(1e-9)
            var start = 90.0
            s.values.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val sweep = v / total * 360
                g.color = col(palette[i % palette.size])
                g.fill(java.awt.geom.Arc2D.Double(60.0, 120.0, 500.0, 500.0, start, -sweep, java.awt.geom.Arc2D.PIE))
                start -= sweep
                g.fill(rect(620f, 130f + i * 42f, 650f, 160f + i * 42f))
                text("${s.labels[i].take(24)}: ${fmt(v)} (${(v / total * 100).toInt()} %)", 665f, 155f + i * 42f, 26f)
            }
        } else {
            val pw = w - left - right; val ph = h - top - bottom
            fun yOf(v: Double) = (top + ph - (v - min) / (max - min).coerceAtLeast(1e-9) * ph).toFloat()
            for (k in 0..4) {
                val v = min + (max - min) * k / 4; val y = yOf(v)
                g.color = col("#DDDDDD"); g.stroke = java.awt.BasicStroke(2f); g.draw(java.awt.geom.Line2D.Float(left, y, w - right, y))
                text(fmt(v), left - 10f, y + 9f, 22f, -1)
            }
            val slot = pw / n
            if (kind == "line") {
                var px = 0f; var py = 0f
                g.stroke = java.awt.BasicStroke(6f); g.color = col(palette[0])
                s.values.forEachIndexed { i, v ->
                    val x = left + slot * (i + 0.5f); val y = yOf(v)
                    if (i > 0) g.draw(java.awt.geom.Line2D.Float(px, py, x, y))
                    g.fill(java.awt.geom.Ellipse2D.Float(x - 12f, y - 12f, 24f, 24f)); px = x; py = y
                }
            } else s.values.forEachIndexed { i, v ->
                val bw = slot * 0.7f; val x = left + slot * i + (slot - bw) / 2; val y0 = yOf(maxOf(v, 0.0))
                g.color = col(palette[0]); g.fill(rect(x, y0, x + bw, yOf(minOf(v, 0.0)).coerceAtLeast(y0 + 2f)))
            }
            s.labels.forEachIndexed { i, l ->
                val x = left + slot * (i + 0.5f); val y = h - bottom + 28f; val old = g.transform
                g.rotate(Math.toRadians(35.0), x.toDouble(), y.toDouble()); text(l.take(14), x, y, 22f); g.transform = old
            }
        }
        g.dispose()
        val bos = ByteArrayOutputStream(); javax.imageio.ImageIO.write(img, "png", bos)
        return bos.toByteArray()
    }
}
