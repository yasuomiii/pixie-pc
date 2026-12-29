package app.pixie.local

import app.pixie.ai.ToolDef
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Formatregel (GBNF) für Werkzeug-Aufrufe. Sobald ein Modell "<<TOOL" schreibt, kann es nur noch einen gültigen Aufruf bilden:
 * ein vorhandenes Werkzeug, alle Pflichtangaben, richtige Typen. Freier Text davor bleibt unberührt.
 */
object ToolGrammar {
    const val TRIGGER = "[\\s\\S]*?(<<TOOL[\\s\\S]*)"

    private fun lit(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun value(spec: JsonObject?): String {
        val enum = (spec?.get("enum") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
        if (!enum.isNullOrEmpty()) return "(" + enum.joinToString(" | ") { lit("\"" + it.replace("\"", "") + "\"") } + ")"
        return when ((spec?.get("type") as? JsonPrimitive)?.content) {
            "integer" -> "int"; "number" -> "num"; "boolean" -> "bool"; "array" -> "arr"; "object" -> "obj"; else -> "str"
        }
    }

    fun build(tools: List<ToolDef>): String? {
        if (tools.isEmpty()) return null
        val sb = StringBuilder()
        sb.append("root ::= \"<<TOOL {\\\"name\\\":\" call \"}>>\"\n")
        sb.append("call ::= ").append(tools.indices.joinToString(" | ") { "t$it" }).append('\n')
        tools.forEachIndexed { i, t ->
            val props = (t.params["properties"] as? JsonObject).orEmpty()
            val req = (t.params["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().filter { it in props }
            val pair = { k: String -> lit("\"$k\":") + " " + value(props[k] as? JsonObject) }
            val opt = props.keys.filter { it !in req }
            val body = if (req.isNotEmpty()) (req.map(pair).joinToString(" \",\" ") + opt.joinToString("") { " (\",\" ${pair(it)})?" })
            else if (opt.isEmpty()) "" else "(" + opt.indices.joinToString(" | ") { a -> pair(opt[a]) + opt.drop(a + 1).joinToString("") { " (\",\" ${pair(it)})?" } } + ")?"
            sb.append("t$i ::= ").append(lit("\"${t.name}\",\"args\":{")).append(' ').append(body).append(" \"}\"\n")
        }
        sb.append("""
            str ::= "\"" char* "\""
            char ::= [^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F] [0-9a-fA-F])
            int ::= "-"? [0-9] [0-9]*
            num ::= int ("." [0-9] [0-9]*)?
            bool ::= "true" | "false"
            val ::= str | num | bool | "null" | arr | obj
            arr ::= "[" (val ("," " "? val)*)? "]"
            obj ::= "{" (str ":" " "? val ("," " "? str ":" " "? val)*)? "}"
        """.trimIndent())
        return sb.append('\n').toString()
    }
}
