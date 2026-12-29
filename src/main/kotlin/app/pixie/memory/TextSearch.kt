package app.pixie.memory

import kotlin.math.ln

/** Ein durchsuchbares Stück: Eintrag im Gedächtnis, Notiz oder Nachricht. */
class Doc(val id: String, val source: String, val text: String, val at: Long)
class Hit(val doc: Doc, val score: Double, val byMeaning: Boolean)

object TextSearch {
    /** Anteil der Suchwörter, die vorkommen. Zusammengesetzte Wörter zählen auch ("Rechnung" in "Stromrechnung"). */
    fun overlap(query: Set<String>, words: List<String>): Double {
        if (query.isEmpty() || words.isEmpty()) return 0.0
        val have = words.toHashSet()
        return query.sumOf { hit(it, have) } / query.size
    }
    private fun hit(q: String, have: Set<String>): Double = if (q in have) 1.0 else if (q.length >= 4 && have.any { it.length > q.length && it.contains(q) || it.length >= 5 && q.contains(it) }) 0.7 else 0.0

    /** Sucht nach Wörtern, seltene zählen mehr. [meaning] liefert je Dokument-ID die Ähnlichkeit der Bedeutung (0 bis 1), falls verfügbar. */
    fun search(query: String, docs: List<Doc>, limit: Int, meaning: Map<String, Double> = emptyMap()): List<Hit> {
        val q = Words.of(query).toSet(); val phrase = query.trim().lowercase()
        val sets = docs.map { it to Words.of(it.text).toHashSet() }
        // Kommt ein Wort nirgends vor, sagt es wenig aus und soll die übrigen nicht erdrücken.
        val weight = q.associateWith { w -> val n = sets.count { hit(w, it.second) > 0 }; if (n == 0) 0.3 else ln(1.0 + docs.size.toDouble() / n) + 0.1 }
        val total = weight.values.sum().coerceAtLeast(1e-9)
        return sets.mapNotNull { (d, have) ->
            var lex = weight.entries.sumOf { (w, g) -> hit(w, have) * g } / total
            if (phrase.length >= 3 && d.text.lowercase().contains(phrase)) lex = maxOf(lex, 0.9) + 0.1
            val sem = meaning[d.id] ?: 0.0
            if (lex < 0.45 && sem <= 0.0) null else Hit(d, maxOf(lex, sem) + 0.3 * minOf(lex, sem), sem > lex)
        }.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.doc.at }).take(limit)
    }

    /** Die Stelle rund um den ersten Treffer. */
    fun snippet(text: String, query: String, size: Int = 340): String {
        val low = text.lowercase()
        val at = low.indexOf(query.trim().lowercase()).takeIf { it >= 0 } ?: query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 }.map { low.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val from = (at - size / 3).coerceAtLeast(0); val to = (from + size).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") + text.substring(from, to).replace('\n', ' ') + (if (to < text.length) "…" else "")
    }
}
