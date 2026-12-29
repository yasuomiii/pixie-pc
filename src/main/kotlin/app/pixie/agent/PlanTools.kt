package app.pixie.agent

import app.pixie.ai.ToolCall
import app.pixie.ai.ToolContext
import app.pixie.ai.ToolDef
import app.pixie.ai.ToolOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun ToolCall.text(key: String): String? = (args[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

/** Liste aus einem Feld, auch wenn das Modell statt einer Liste einen Text mit Zeilen schickt. */
internal fun ToolCall.list(key: String): List<String> = when (val v = args[key]) {
    is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
    is JsonPrimitive -> v.content.lines().map { it.trim().trimStart('-', '*', ' ') }
    else -> emptyList()
}.filter { it.isNotEmpty() }

object MakePlan : AgentTool {
    override val def = ToolDef(
        "make_plan", "Legt für einen Auftrag mit mehreren Schritten einen kurzen Plan an (2 bis 10 Schritte). Danach arbeitest du ihn ab und hakst Schritte mit plan_step ab.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("steps") { put("type", "array"); put("description", "Die Schritte in Reihenfolge"); putJsonObject("items") { put("type", "string") } } }
            putJsonArray("required") { add(JsonPrimitive("steps")) }
        },
    )

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome {
        val plan = ctx.plan ?: return ToolOutcome("Nicht verfügbar.", null)
        val steps = call.list("steps")
        if (steps.size < 2) return ToolOutcome("Für einen einzelnen Schritt brauchst du keinen Plan. Erledige ihn direkt.", null)
        plan.set(steps)
        return ToolOutcome("Plan steht:\n${plan.render()}\nFang jetzt mit Schritt 1 an.", "Plan mit ${plan.steps.size} Schritten")
    }
}

object PlanStep : AgentTool {
    override val def = ToolDef(
        "plan_step", "Hakt Schritte des Plans ab. Ruf es zusammen mit dem nächsten Werkzeug auf, nicht einzeln.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("steps") { put("type", "string"); put("description", "Nummern, zum Beispiel 1 oder 1,2") }
                putJsonObject("status") { put("type", "string"); put("description", "done = erledigt, skipped = ging nicht oder war unnötig"); putJsonArray("enum") { add(JsonPrimitive("done")); add(JsonPrimitive("skipped")) } }
                putJsonObject("note") { put("type", "string"); put("description", "Bei skipped: der Grund") }
            }
            putJsonArray("required") { add(JsonPrimitive("steps")) }
        },
    )

    override suspend fun run(call: ToolCall, ctx: ToolContext): ToolOutcome {
        val plan = ctx.plan?.takeIf { it.steps.isNotEmpty() } ?: return ToolOutcome("Es gibt gerade keinen Plan. Arbeite einfach weiter.", null)
        val numbers = Regex("\\d+").findAll(call.args["steps"]?.toString().orEmpty()).mapNotNull { it.value.toIntOrNull() }.toList()
        val skipped = call.text("status") == "skipped"
        if (skipped && call.text("note") == null) return ToolOutcome("Fehler: Nenne bei skipped in note den Grund.", null)
        val n = plan.mark(numbers, if (skipped) RunPlan.State.SKIPPED else RunPlan.State.DONE, call.text("note").orEmpty())
        return if (n == 0) ToolOutcome("Fehler: Diese Nummer gibt es im Plan nicht.\n${plan.render()}", null) else ToolOutcome(plan.render(), null)
    }
}
