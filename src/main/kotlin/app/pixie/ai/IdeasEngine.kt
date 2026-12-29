package app.pixie.ai

import app.pixie.PixieApp
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
class Idea(val title: String, val prompt: String)

/** Persönliche Vorschläge aus Gedächtnis, Projekten, offenen Aufgaben und Zielen. Gespeichert werden sie über [app.pixie.data.Prefs.setIdeas]. */
object IdeasEngine {
    fun parse(json: String): List<Idea> =
        if (json.isBlank()) emptyList() else app.pixie.util.runCatchingC { AppJson.decodeFromString(ListSerializer(Idea.serializer()), json) }.getOrDefault(emptyList())

    fun parseModelAnswer(raw: String): List<Idea> {
        val s = raw.indexOf('['); val e = raw.lastIndexOf(']')
        if (s < 0 || e <= s) return emptyList()
        return app.pixie.util.runCatchingC { AppJson.decodeFromString(ListSerializer(Idea.serializer()), raw.substring(s, e + 1)) }
            .getOrDefault(emptyList()).filter { it.title.isNotBlank() && it.prompt.isNotBlank() }.map { Idea(it.title.take(48), it.prompt.take(400)) }.take(8)
    }

    suspend fun suggest(app: PixieApp, force: Boolean): List<Idea> {
        val old = parse(app.prefs.ideasJson.value)
        if (!force && old.isNotEmpty() && app.prefs.ideasAge < 20 * 3_600_000L) return old
        val repo = app.repo
        val memories = repo.memories.getAll().take(25).joinToString("\n") { "- ${it.text}" }
        val projects = repo.projects.getAll().joinToString { it.name }
        val tasks = repo.tasks.getAll().filter { !it.done }.take(8).joinToString("; ") { it.title }
        val goals = repo.goals.getAll().filter { !it.done }.take(5).joinToString("; ") { it.title }
        val context = buildString {
            if (memories.isNotBlank()) appendLine("Das weiß ich über die Person:\n$memories")
            if (projects.isNotBlank()) appendLine("Projekte: $projects")
            if (tasks.isNotBlank()) appendLine("Offene Aufgaben: $tasks")
            if (goals.isNotBlank()) appendLine("Ziele: $goals")
        }.ifBlank { "Ich weiß noch fast nichts über die Person. Schlag vielseitige, alltagstaugliche Dinge vor." }
        val raw = app.engine.complete(
            "Du bist Pixie, ein lockerer persönlicher KI-Agent. Du schlägst der Person sechs konkrete Dinge vor, bei denen du ihr heute helfen kannst, passend zu ihren Interessen. " +
                "Antworte AUSSCHLIESSLICH mit einem JSON-Array: [{\"title\":\"kurzer, neugierig machender Titel (max. 40 Zeichen)\",\"prompt\":\"die Nachricht, die die Person an dich schicken würde, in Ich-Form, 1 bis 2 Sätze\"}]. Auf Deutsch.",
            context,
        )
        val list = parseModelAnswer(raw)
        if (list.isNotEmpty()) app.prefs.setIdeas(AppJson.encodeToString(ListSerializer(Idea.serializer()), list))
        return list.ifEmpty { old }
    }
}
