package app.pixie.agent

import app.pixie.ai.ToolCall
import app.pixie.ai.ToolDef
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Prüft die Argumente eines Werkzeug-Aufrufs gegen das Schema, bevor etwas passiert. Fehler kommen als kurzer Text zurück,
 * damit das Modell den Aufruf korrigieren kann (statt dass ein halber Aufruf etwas Falsches tut).
 */
object ArgValidator {
    fun validate(def: ToolDef, call: ToolCall): String? {
        val props = def.params["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val required = (def.params["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        for (r in required) {
            val v = call.args[r]
            val blank = v == null || v is JsonNull || (v is JsonPrimitive && v.content.isBlank())
            if (blank) return "Pflicht-Angabe „$r“ fehlt für ${def.name}. Ruf das Werkzeug mit allen Pflicht-Angaben nochmal auf: ${required.joinToString()}."
        }
        for ((k, v) in call.args) {
            val spec = props[k] as? JsonObject ?: continue
            val prim = v as? JsonPrimitive ?: continue
            val text = prim.content
            if (text.isBlank()) continue
            when ((spec["type"] as? JsonPrimitive)?.content) {
                "integer" -> if (text.toIntOrNull() == null && text.toDoubleOrNull() == null) return "„$k“ muss eine ganze Zahl sein, nicht „${text.take(30)}“."
                "number" -> if (text.replace(',', '.').toDoubleOrNull() == null) return "„$k“ muss eine Zahl sein, nicht „${text.take(30)}“."
            }
            val enum = (spec["enum"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
            if (enum != null && enum.none { it.equals(text.trim(), true) }) return "„$k“ hat den ungültigen Wert „${text.take(30)}“. Erlaubt: ${enum.joinToString()}."
        }
        return null
    }
}
