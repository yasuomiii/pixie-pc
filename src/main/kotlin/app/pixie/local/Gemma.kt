package app.pixie.local

import app.pixie.ai.Turn

/** Baut Gemma-Eingaben und bereitet Texte für kleine Modelle auf. */
object Gemma {
    /** Trennt Systemtext und Werkzeugregeln. Die Werkzeugregeln stehen immer hinten und werden nie gekürzt. */
    const val TOOLS_MARK = "\u0001"

    /** Kürzt nur den Systemtext vor der Markierung, die Werkzeugregeln bleiben vollständig. */
    fun shrinkSystem(system: String, limit: Int): String {
        val i = system.indexOf(TOOLS_MARK)
        if (i < 0) return system.take(limit)
        val base = system.substring(0, i); val tools = system.substring(i + 1)
        val room = (limit - tools.length).coerceAtLeast(300)
        // Die Markierung bleibt erhalten, sonst hält der nächste Kürzungsschritt die Werkzeugregeln für normalen Text und schneidet sie ab.
        return (if (base.length > room) base.take(room) else base) + "\n\n" + TOOLS_MARK + tools
    }

    /** Länge des kürzbaren Teils (alles vor den Werkzeugregeln). */
    fun baseLength(system: String): Int = system.indexOf(TOOLS_MARK).let { if (it < 0) system.length else it }

    /**
     * Gemma kennt keine System-Rolle. Der Systemtext steht deshalb am Anfang der ersten Nutzer-Nachricht.
     * [turns] wechseln zwischen "user" und "assistant" und enden mit "user".
     */
    fun prompt(system: String, turns: List<Turn>): String {
        val merged = merge(turns)
        val sb = StringBuilder()
        merged.forEachIndexed { i, t ->
            val role = if (t.role == "assistant") "model" else "user"
            sb.append("<start_of_turn>").append(role).append('\n')
            if (i == 0 && role == "user" && system.isNotBlank()) sb.append(system.replace(TOOLS_MARK, "").trim()).append("\n\n")
            sb.append(defuse(t.text).trim()).append("<end_of_turn>\n")
        }
        sb.append("<start_of_turn>model\n")
        return sb.toString()
    }

    /** Zwei Beiträge derselben Seite hintereinander werden zu einem, die meisten Modelle verlangen den Wechsel. */
    fun merge(turns: List<Turn>): List<Turn> {
        val merged = ArrayList<Turn>()
        for (t in turns) {
            if (merged.isNotEmpty() && merged.last().role == t.role) merged[merged.lastIndex] = Turn(t.role, merged.last().text + "\n\n" + t.text)
            else merged += t
        }
        return merged
    }

    private val control = Regex("<\\|([A-Za-z_]{2,30})\\|>|<(/?)(start_of_turn|end_of_turn|bos|eos|s|think)>|\\[(/?)(INST|SYSTEM_PROMPT)]")

    /** Steuerzeichen, mit denen Modelle Rollen trennen. In fremden Texten (Webseiten, Dateien) dürfen sie nicht wirken, sonst täuscht der Text eine andere Rolle vor. */
    fun defuse(s: String): String = control.replace(s) { "(" + it.value.filter { ch -> ch.isLetter() || ch == '_' } + ")" }

    /** Wirft die ältesten Beiträge weg, bis [fits] zufrieden ist. Der letzte Nutzer-Beitrag bleibt immer. */
    fun trimToFit(system: String, turns: List<Turn>, fits: (String) -> Boolean): String =
        fit(system, turns) { s, t -> fits(prompt(s, t)) }.let { (s, t) -> prompt(s, t) }

    fun fit(system: String, turns: List<Turn>, fits: (String, List<Turn>) -> Boolean): Pair<String, List<Turn>> {
        var list = turns
        var sys = system
        var guard = 0
        while (guard++ < 200) {
            if (fits(sys, list)) return sys to list
            if (list.size > 1) {
                list = list.drop(1).dropWhile { it.role != "user" }.ifEmpty { listOf(list.last()) }
                continue
            }
            // Nur der allgemeine Systemtext wird gekürzt. Die Werkzeugregeln hinter der Markierung bleiben immer vollständig.
            if (baseLength(sys) > 320) {
                val shrunk = shrinkSystem(sys, sys.length - maxOf(100, baseLength(sys) / 3))
                if (shrunk.length < sys.length) { sys = shrunk; continue }
            }
            val last = list.last()
            if (last.text.length < 200) return sys to list
            list = listOf(Turn(last.role, last.text.takeLast(last.text.length * 2 / 3)))
        }
        return sys to list
    }

    /**
     * Manche Versionen liefern jedes Stück einzeln, andere den bisherigen Gesamttext.
     * Diese Funktion macht daraus immer nur das neue Stück.
     */
    fun newPart(soFar: String, partial: String): String =
        if (soFar.isNotEmpty() && partial.length > soFar.length && partial.startsWith(soFar)) partial.substring(soFar.length) else partial
}
