package app.pixie.autopilot

import app.pixie.PixieApp
import app.pixie.ai.AppJson
import app.pixie.data.Defaults
import app.pixie.data.LogKind
import app.pixie.data.MessageEntity
import app.pixie.util.runCatchingC
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Muster erkennen: Bittet die Person mehrfach um dasselbe (zum Beispiel jeden Montag eine Zusammenfassung),
 * fragt Pixie EINMAL, ob es das automatisch machen soll. Bei "Nein" fragt es dazu nie wieder.
 */
object Patterns {
    class Suggestion(val key: String, val text: String, val instruction: String, val message: String)
    class Msg(val at: Long, val text: String)

    private val stop = setOf("bitte", "kannst", "könntest", "mach", "mir", "dir", "dass", "einen", "eine", "einer", "einem", "der", "die", "das", "den", "dem", "des", "und", "oder", "mal", "doch", "noch", "wieder", "heute", "jetzt", "wie", "was", "ist", "sind", "hast", "hab", "habe", "kann", "mein", "meine", "meinen", "für", "von", "mit", "auf", "aus", "nach", "mich", "dich", "bitte", "danke", "hallo", "pixie")

    fun tokens(text: String): Set<String> = text.lowercase().replace(Regex("[^a-zäöüß ]"), " ").split(' ').filter { it.length >= 4 && it !in stop }.toSet()

    fun similar(a: Set<String>, b: Set<String>): Boolean {
        if (a.size < 2 || b.size < 2) return false
        val inter = a.intersect(b).size
        return inter >= 2 && inter.toDouble() / a.union(b).size >= 0.5
    }

    fun key(t: Set<String>): String = t.sorted().take(5).joinToString("-")

    /** Findet ein Muster zur aktuellen Nachricht [current] in den früheren Nachrichten [history] (ohne [current]). */
    fun detect(history: List<Msg>, current: Msg, existingJobTexts: List<String> = emptyList(), zone: ZoneId = ZoneId.systemDefault()): Suggestion? {
        val cur = tokens(current.text)
        if (cur.size < 2 || current.text.length < 12) return null
        if (existingJobTexts.any { similar(cur, tokens(it)) }) return null
        val same = (history.filter { current.at - it.at in 1..(70 * 86_400_000L) && similar(cur, tokens(it.text)) } + current).sortedBy { it.at }
        // Zählen nur Wiederholungen im Abstand von mindestens 12 Stunden (nicht dreimal am selben Abend)
        val spaced = ArrayList<Msg>()
        same.forEach { m -> if (spaced.isEmpty() || m.at - spaced.last().at >= 12 * 3_600_000L) spaced += m }
        if (spaced.size < 3) return null
        val gaps = spaced.zipWithNext { a, b -> (b.at - a.at) / 3_600_000L }.sorted()
        val median = gaps[gaps.size / 2]
        val weekly = median in 120..216
        val daily = median in 12..40
        if (!weekly && !daily) return null
        val times = spaced.map { Instant.ofEpochMilli(it.at).atZone(zone) }
        val hour = times.map { it.hour * 60 + it.minute }.sorted()[times.size / 2]
        val hhmm = "%02d:%02d".format(hour / 60, hour % 60)
        val dow = times.groupingBy { it.dayOfWeek }.eachCount().maxByOrNull { it.value }?.key ?: DayOfWeek.MONDAY
        val whenText = if (weekly) "jeden ${dow.getDisplayName(TextStyle.FULL, Locale.GERMAN)} gegen $hhmm Uhr" else "jeden Tag gegen $hhmm Uhr"
        val quote = current.text.trim().replace('\n', ' ').take(80)
        return Suggestion(
            key(cur), whenText, current.text.trim().take(300),
            "Mir fällt auf: Du fragst mich öfter nach „$quote“. Soll ich das $whenText automatisch für dich machen? Sag einfach Ja oder Nein, bei Nein frage ich dazu nicht mehr.",
        )
    }

    // ---------- Zustand ----------
    private fun load(app: PixieApp): MutableMap<String, String> =
        runCatchingC { AppJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), app.prefs.autopilotState("patterns")) }.getOrDefault(emptyMap()).toMutableMap()

    private fun save(app: PixieApp, m: Map<String, String>) = app.prefs.setAutopilotState("patterns", AppJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), m))

    private val yes = Regex("^\\s*(ja|jo|klar|gern|gerne|mach|bitte|ok|okay|einrichten|passt|sehr gern|genau)\\b", RegexOption.IGNORE_CASE)
    private val no = Regex("^\\s*(nein|nee|nö|nicht|lass|später nicht|bloß nicht|kein)\\b", RegexOption.IGNORE_CASE)

    /** Ruft die App bei jeder neuen Nachricht der Person: Hat sie auf den offenen Vorschlag geantwortet? */
    fun onUserMessage(app: PixieApp, text: String) {
        val m = load(app)
        val open = m.entries.firstOrNull { it.value.startsWith("asked|") } ?: return
        when {
            no.containsMatchIn(text) -> m[open.key] = "declined"
            yes.containsMatchIn(text) -> m[open.key] = "accepted|" + open.value.removePrefix("asked|")
            else -> m[open.key] = "ignored"
        }
        save(app, m)
    }

    /** Der Auftrag, den die Person gerade bestätigt hat und den Pixie jetzt mit schedule_job einrichten soll. */
    fun acceptedInstruction(app: PixieApp): String? = load(app).values.firstOrNull { it.startsWith("accepted|") }?.removePrefix("accepted|")

    fun clearAccepted(app: PixieApp) {
        val m = load(app)
        m.entries.filter { it.value.startsWith("accepted|") }.forEach { m[it.key] = "done" }
        save(app, m)
    }

    /** Nach der Antwort aufrufen: schlägt bei einem Muster einmal das Automatisieren vor. */
    suspend fun maybeSuggest(app: PixieApp, convId: String, userText: String, now: Long = System.currentTimeMillis()) {
        if (convId != Defaults.MAIN_ID) return
        val conv = app.repo.conversations.get(convId)
        if (conv?.isPrivate == true) return
        val m = load(app)
        if (m.values.any { it.startsWith("asked|") }) return   // es wartet schon eine Frage
        val hist = app.repo.messages.getForConversation(convId).filter { it.role == "user" && !it.text.startsWith("⏰") }.map { Msg(it.createdAt, it.text) }
        val current = hist.lastOrNull() ?: return
        val jobs = app.repo.tasks.getAll().filter { it.job }.map { it.notes }
        val s = detect(hist.dropLast(1), current, jobs) ?: return
        if (m.containsKey(s.key)) return   // schon gefragt, abgelehnt oder eingerichtet
        m[s.key] = "asked|" + s.instruction
        save(app, m)
        app.repo.addMessage(MessageEntity(app.repo.newId(), convId, "assistant", s.message, provider = "Vorschlag", createdAt = now + 1))
        app.repo.addLog(LogKind.TOOL, "Muster erkannt, Vorschlag gemacht: ${s.text}")
    }
}
