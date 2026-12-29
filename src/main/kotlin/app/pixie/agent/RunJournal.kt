package app.pixie.agent

import app.pixie.ai.AppJson
import app.pixie.ai.Msg
import app.pixie.ai.ToolCall
import app.pixie.util.runCatchingC
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

/**
 * Fortlaufendes Protokoll eines Laufs auf dem PC. Beendet Android die App mitten in einem Auftrag oder fällt die KI aus,
 * macht Pixie an der letzten Stelle weiter, statt von vorn anzufangen und etwa eine Notiz doppelt anzulegen.
 */
class RunJournal(private val file: File) {
    class State(val msgs: List<Msg>, val activity: List<String>, val files: List<String>, val starts: Int, val plan: List<Pair<String, RunPlan.State>>) {
        val steps get() = msgs.count { it is Msg.Tool }
    }

    private fun append(o: JsonObject) { runCatchingC { file.parentFile?.mkdirs(); file.appendText("$o\n") } }

    fun started() = append(buildJsonObject { put("k", "start") })

    fun assistant(m: Msg.Assistant) = append(buildJsonObject {
        put("k", "a"); put("text", m.text); m.raw?.let { put("raw", it) }; m.provider?.let { put("p", it) }
        putJsonArray("calls") { m.calls.forEach { c -> add(buildJsonObject { put("id", c.id); put("name", c.name); put("args", c.args) }) } }
    })

    fun tool(m: Msg.Tool, activity: List<String>, files: List<String>, plan: RunPlan) = append(buildJsonObject {
        put("k", "t"); put("id", m.call.id); put("result", m.result)
        putJsonArray("act") { activity.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("files") { files.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("plan") { plan.steps.forEach { s -> add(JsonPrimitive("${s.state.name}|${s.text}")) } }
    })

    fun clear() { runCatchingC { file.delete() } }

    /** Liest den Stand. Eine halb geschriebene letzte Zeile wird übergangen. */
    fun load(): State {
        val msgs = ArrayList<Msg>(); val open = LinkedHashMap<String, ToolCall>()
        val act = ArrayList<String>(); val files = ArrayList<String>(); var starts = 0
        var plan: List<Pair<String, RunPlan.State>> = emptyList()
        // Ergebnisse müssen direkt hinter ihrem Aufruf stehen, sonst lehnen die Anbieter den Verlauf ab.
        fun closeOpen() { open.values.forEach { msgs += Msg.Tool(it, unclear(it)) }; open.clear() }
        val lines = runCatchingC { if (file.exists()) file.readLines() else emptyList() }.getOrDefault(emptyList())
        for (l in lines) {
            val o = runCatchingC { AppJson.parseToJsonElement(l) as? JsonObject }.getOrNull() ?: continue
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            fun all(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            when (s("k")) {
                "start" -> starts++
                "a" -> {
                    closeOpen()
                    val calls = (o["calls"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { c ->
                        ToolCall((c["id"] as? JsonPrimitive)?.content.orEmpty(), (c["name"] as? JsonPrimitive)?.content.orEmpty(), c["args"] as? JsonObject ?: JsonObject(emptyMap()))
                    }
                    msgs += Msg.Assistant(s("text").orEmpty(), calls, s("raw"), s("p"))
                    calls.forEach { open[it.id] = it }
                }
                "t" -> {
                    val c = open.remove(s("id").orEmpty()) ?: continue
                    msgs += Msg.Tool(c, s("result").orEmpty())
                    act += all("act"); files += all("files")
                    plan = all("plan").mapNotNull { p -> runCatchingC { p.substringAfter('|') to RunPlan.State.valueOf(p.substringBefore('|')) }.getOrNull() }
                }
            }
        }
        closeOpen()
        return State(msgs, act, files, starts, plan)
    }

    companion object {
        /** So oft wird ein Auftrag höchstens neu aufgenommen. Bringt er die App zum Absturz, darf das keine Endlosschleife werden. */
        const val MAX_STARTS = 4
        const val UNCLEAR = "Unklar"

        private fun unclear(c: ToolCall) = if (ToolRegistry.riskOf(c.name) == Risk.READ) "$UNCLEAR: Die App wurde dabei unterbrochen. Ruf es bei Bedarf noch einmal auf."
        else "$UNCLEAR: Die App wurde dabei unterbrochen. Es kann schon passiert sein. Prüf das zuerst (zum Beispiel mit einer Liste), bevor du es wiederholst."

        private fun dir(filesDir: File) = File(filesDir, "runs")
        fun of(filesDir: File, conversationId: String, userMessageId: String) = RunJournal(File(dir(filesDir), "${safe(conversationId)}_${safe(userMessageId)}.jsonl"))
        private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9-]"), "")

        /** Reste alter Läufe wegräumen. */
        fun tidy(filesDir: File, olderThan: Long) { dir(filesDir).listFiles()?.filter { it.lastModified() < olderThan }?.forEach { it.delete() } }
    }
}
