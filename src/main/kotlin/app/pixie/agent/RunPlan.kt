package app.pixie.agent

/** Der Arbeitsplan eines Laufs. Das Modell legt ihn an und hakt ab, die App achtet darauf, dass nichts still liegen bleibt. */
class RunPlan {
    enum class State { OPEN, DONE, SKIPPED }
    class Step(val text: String, var state: State = State.OPEN, var note: String = "")

    private val list = ArrayList<Step>()
    val steps: List<Step> @Synchronized get() = list.toList()
    val open: List<Step> get() = steps.filter { it.state == State.OPEN }

    /** Neuer Plan. Schon Erledigtes mit gleichem Wortlaut bleibt erledigt, wenn das Modell mitten im Lauf umplant. */
    @Synchronized fun set(texts: List<String>) {
        val before = list.associateBy { it.text }
        list.clear()
        texts.map { it.trim().take(120) }.filter { it.isNotEmpty() }.distinct().take(10).forEach { list += before[it] ?: Step(it) }
    }

    @Synchronized fun mark(numbers: List<Int>, state: State, note: String): Int {
        val hit = numbers.distinct().filter { it in 1..list.size }
        hit.forEach { list[it - 1].state = state; list[it - 1].note = note.take(160) }
        return hit.size
    }

    /** Kurzer Stand für die Arbeitszeile im Chat, zum Beispiel "Schritt 2 von 4: Preise vergleichen". */
    fun label(): String? {
        val all = steps
        val i = all.indexOfFirst { it.state == State.OPEN }
        return if (i < 0) null else "Schritt ${i + 1} von ${all.size}: ${all[i].text}"
    }

    fun render(): String = steps.mapIndexed { i, s ->
        val sign = when (s.state) { State.OPEN -> "[ ]"; State.DONE -> "[x]"; State.SKIPPED -> "[-]" }
        "$sign ${i + 1}. ${s.text}" + if (s.note.isBlank()) "" else " (${s.note})"
    }.joinToString("\n")
}
