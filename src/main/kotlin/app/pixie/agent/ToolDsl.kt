package app.pixie.agent

import app.pixie.ai.ToolDef
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Kurzform für Werkzeuge, deren Angaben einfache Texte sind. */
internal fun toolDef(name: String, description: String, vararg props: Pair<String, String>, required: List<String> = emptyList(), enum: Map<String, List<String>> = emptyMap()) = ToolDef(
    name, description,
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            props.forEach { (n, d) -> putJsonObject(n) { put("type", "string"); put("description", d); enum[n]?.let { e -> putJsonArray("enum") { e.forEach { add(JsonPrimitive(it)) } } } } }
        }
        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    },
)
