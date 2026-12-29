package app.pixie.watch

import java.util.Locale

/** Findet Preise in Webseiten: erst strukturierte Angaben (JSON-LD, Meta-Tags), dann Text. */
object PriceExtractor {
    fun parseNumber(raw: String): Double? {
        val s = raw.replace(" ", "").replace(" ", "").replace(" ", "").trim()
        if (s.isEmpty() || !s[0].isDigit()) return null
        val dot = s.lastIndexOf('.'); val comma = s.lastIndexOf(',')
        val normalized = when {
            dot >= 0 && comma >= 0 -> if (comma > dot) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            comma >= 0 -> if (Regex("^\\d{1,3}(,\\d{3})+$").matches(s)) s.replace(",", "") else s.replace(',', '.')
            dot >= 0 -> if (Regex("^\\d{1,3}(\\.\\d{3})+$").matches(s)) s.replace(".", "") else s
            else -> s
        }
        return normalized.toDoubleOrNull()?.takeIf { it > 0 && it < 10_000_000 }
    }

    fun format(v: Double): String {
        val s = String.format(Locale.GERMANY, "%,.2f", v)
        return "$s €"
    }

    private val jsonLd = Regex("\"(?:price|lowPrice)\"\\s*:\\s*\"?([0-9][0-9.,]*)")
    private val metaA = Regex("(?:itemprop|property|name)=[\"'](?:price|product:price:amount|og:price:amount)[\"'][^>]*?content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val metaB = Regex("content=[\"']([^\"']+)[\"'][^>]*?(?:itemprop|property|name)=[\"'](?:price|product:price:amount|og:price:amount)[\"']", RegexOption.IGNORE_CASE)
    private val money1 = Regex("(?<![\\d.,])(\\d{1,3}(?:[.\\u202f\\u00a0 ]\\d{3})*(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)\\s*(?:€|EUR|Euro)\\b?")
    private val money2 = Regex("(?:€|EUR)\\s*(\\d{1,3}(?:[.\\u202f\\u00a0 ]\\d{3})*(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)")

    /** Alle Geldbeträge im Text. */
    fun amounts(text: String): List<Double> =
        (money1.findAll(text).map { it.groupValues[1] } + money2.findAll(text).map { it.groupValues[1] }).mapNotNull { parseNumber(it) }.toList()

    /** Bester Treffer ohne KI: mit Stichwort der erste Betrag in der Nähe, sonst strukturierte Angaben, sonst erster Betrag. */
    fun extract(html: String, text: String, hint: String): Double? {
        if (hint.isNotBlank()) {
            val i = text.indexOf(hint, ignoreCase = true)
            if (i >= 0) amounts(text.substring(i, (i + 300).coerceAtMost(text.length))).firstOrNull()?.let { return it }
        }
        jsonLd.find(html)?.groupValues?.get(1)?.let { parseNumber(it) }?.let { return it }
        (metaA.find(html) ?: metaB.find(html))?.groupValues?.get(1)?.let { parseNumber(it) }?.let { return it }
        return amounts(text).firstOrNull()
    }
}
