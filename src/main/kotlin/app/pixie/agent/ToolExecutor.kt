package app.pixie.agent

import app.pixie.ai.ToolCall
import app.pixie.ai.ToolContext
import app.pixie.ai.ToolOutcome
import app.pixie.ai.Tools
import app.pixie.data.LogKind
import app.pixie.util.runCatchingC
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive

/**
 * Führt ein Werkzeug kontrolliert aus: bekannt? Argumente gültig? Stufe "Nachfragen" bei Löschen beachtet? Zeitlimit?
 * Danach geht das Ergebnis (auch jeder Fehler als Text) zurück an das Modell.
 */
object ToolExecutor {
    suspend fun execute(call: ToolCall, ctx: ToolContext): ToolOutcome {
        val custom = ToolRegistry.custom(call.name)
        val def = custom?.def ?: ToolRegistry.find(call.name, ctx)
        if (def == null) {
            val similar = ToolRegistry.all(ctx).map { it.name }.filter { n -> n.take(4) == call.name.take(4) || call.name.contains(n.substringBefore('_')) }.take(4)
            return ToolOutcome("Das Werkzeug „${call.name}“ gibt es nicht." + if (similar.isNotEmpty()) " Meintest du: ${similar.joinToString()}?" else "", null)
        }
        ArgValidator.validate(def, call)?.let { return ToolOutcome(it, null) }
        val risk = ToolRegistry.riskOf(call.name)
        val known = if (ctx.guard.sawForeign && (call.name in RunGuard.outgoing || call.name == "browser_type")) runCatchingC { ctx.repo.memories.getAll().map { it.text } }.getOrDefault(emptyList()) else emptyList()
        ctx.guard.check(call, risk, known)?.let { why ->
            runCatchingC { ctx.repo.addLog(LogKind.TOOL, "Blockiert: ${call.name}. $why".take(280), "fehler") }
            return ToolOutcome(why, "Aus Sicherheit nicht ausgeführt")
        }
        // Stufe "Nachfragen": Löschendes wird erst nach einem ausdrücklichen Ja ausgeführt (nur dort, wo das Werkzeug "confirm" kennt).
        if (risk == Risk.DESTRUCTIVE && ctx.autonomy == "ask" && (def.params["properties"] as? kotlinx.serialization.json.JsonObject)?.containsKey("confirm") == true &&
            !(call.args["confirm"] as? JsonPrimitive)?.content.equals("true", true)
        ) return ToolOutcome("Stufe „Nachfragen“: Frag die Person kurz, ob du ${call.name} wirklich ausführen sollst, und rufe es nach ihrem Ja mit confirm=true erneut auf.", null)
        if (call.name.startsWith("browser_")) (ctx.appContext as? app.pixie.PixieApp)?.browser?.let { b ->
            // Bedient die Person den Browser gerade selbst, wartet Pixie. Das zählt nicht zum Zeitlimit.
            b.awaitReturn()
            b.begin(ctx.conversationId)
        }
        val started = System.currentTimeMillis()
        val out = try {
            withTimeout(ToolRegistry.timeoutOf(call.name)) { custom?.run(call, ctx) ?: Tools.execute(call, ctx) }
        } catch (e: TimeoutCancellationException) {
            ToolOutcome("Zeitüberschreitung: ${call.name} hat zu lange gebraucht und wurde abgebrochen.", null)
        }
        ctx.guard.observe(out.result, call.name)
        if (risk != Risk.READ) runCatchingC { ctx.repo.addLog(LogKind.TOOL, "${call.name} (${risk.name.lowercase()}, ${System.currentTimeMillis() - started} ms)") }
        return out
    }
}
