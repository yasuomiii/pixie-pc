package app.pixie.ui.components

/** Aussehen einer Figur: Form und Farbe (Nummern aus [Mascot]). */
data class Character(val shape: Int, val color: Int)

/**
 * Vergibt die Figuren der Nebenchats und Personas der Reihe nach, damit sich keine zwei gleichen:
 * erst alle sechs Formen einmal, dann dieselben Formen in einer anderen Farbe.
 * Die Vergabe wird gespeichert, ein Chat behält seine Figur also für immer.
 */
class FigurePool(private val load: () -> Map<String, Int> = { emptyMap() }, private val save: (Map<String, Int>) -> Unit = {}) {
    private val taken by lazy { LinkedHashMap(load()) }

    @Synchronized
    fun of(key: String): Character {
        val n = taken[key] ?: run {
            // Chats und Personas zählen getrennt, sonst nähmen die Personas den Chats die Formen weg.
            val used = taken.filterKeys { group(it) == group(key) }.values.toSet()
            val free = generateSequence(0) { it + 1 }.first { it !in used }
            taken[key] = free
            save(taken.toMap())
            free
        }
        return figure(n)
    }

    /** Gibt die Figuren gelöschter Chats und Personas wieder frei. */
    @Synchronized
    fun keepOnly(keys: Set<String>) {
        if (taken.keys.retainAll(keys)) save(taken.toMap())
    }

    companion object {
        const val PERSONA = "persona:"
        private fun group(key: String) = key.startsWith(PERSONA)

        // Reihenfolge der Formen: Stern, Kissen, Wolke, Blume, Dreieck, Bohne.
        private val order = listOf(2, 3, 1, 0, 4, 5)
        // Grundfarbe je Form: Blume orange, Wolke pink, Stern gelb, Kissen türkis, Dreieck pink, Bohne pink.
        private val base = listOf(4, 3, 2, 6, 3, 3)
        // Schritt zur nächsten Farbe. Sieben ist eine Primzahl, so kommt jede Farbe genau einmal dran.
        private val step = listOf(1, 2, 3, 1, 5, 6)
        private const val COLORS = 7

        fun figure(n: Int): Character {
            val shape = order[n % order.size]
            val round = n / order.size
            return Character(shape, 1 + (base[shape] - 1 + round * step[shape]) % COLORS)
        }
    }
}
