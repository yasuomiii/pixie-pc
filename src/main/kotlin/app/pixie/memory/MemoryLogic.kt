package app.pixie.memory

import app.pixie.data.MemoryEntity
import app.pixie.data.MemoryKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Wörter eines Textes in vergleichbarer Form: klein, ohne Füllwörter, grob auf den Wortstamm gekürzt. */
object Words {
    private val stop = ("der die das den dem des ein eine einen einem einer eines und oder aber ist sind war hat habe haben ich du er sie es wir ihr mich mir mein meine meinen dein deine sein seine person nutzer user " +
        "im in am an auf aus bei mit nach von vom zu zum zur für über um als auch so noch schon sehr nur wie was wer wo wann welche welcher welches denn mal doch kann kannst wird werden dass da dann bitte gerne").split(' ').toSet()
    private val same = mapOf("liebt" to "mag", "liebe" to "mag", "moechte" to "will", "wohne" to "wohnt", "arbeite" to "arbeitet", "heisse" to "heisst", "trinke" to "trinkt", "esse" to "isst")

    fun of(text: String): List<String> = text.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in stopFolded }.map { same[it] ?: it }.map(::stem)

    private val stopFolded = stop.map { it.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss") }.toSet()
    private fun stem(w: String): String {
        if (w.length < 5 || w.any { it.isDigit() }) return w
        for (e in listOf("ern", "en", "er", "es", "em", "e", "n", "s")) if (w.endsWith(e) && w.length - e.length >= 4) return w.dropLast(e.length)
        return w
    }
}

/** Hält das Gedächtnis sauber: erkennt Doppeltes, Widersprüche und Überholtes ohne KI und damit ohne Verbrauch. */
object MemoryLogic {
    sealed interface Change
    data object New : Change
    /** Sagt dasselbe wie [old]. [text] ist die ausführlichere Fassung. */
    class Same(val old: MemoryEntity, val text: String) : Change
    /** Widerspricht [old], das Neue gilt. */
    class Replaces(val old: MemoryEntity) : Change

    private val negation = Regex("\\b(nicht|kein|keine|keinen|keinem|keiner|nie|niemals|hasst|hasse)\\b", RegexOption.IGNORE_CASE)
    private val subject = Regex("^(ich|die person|der nutzer|die nutzerin|sie|er)\\s+", RegexOption.IGNORE_CASE)
    private const val V = "([A-ZÄÖÜ0-9][^,.;]*?)"

    /** Angaben, von denen es immer nur eine gibt. Nur wenn der ganze Eintrag daraus besteht, damit nie Zusatzwissen verloren geht. */
    private val single = listOf(
        "wohnort" to Regex("^(?i:wohnt|wohne|lebt|lebe) (?:jetzt |aktuell |inzwischen |nun )?in $V\\.?$"),
        "name" to Regex("^(?:heißt|heiße|(?:mein |der )?name ist) $V\\.?$", RegexOption.IGNORE_CASE),
        "arbeitgeber" to Regex("^(?i:arbeitet|arbeite) (?:jetzt |aktuell |inzwischen |nun )?bei (?:der |dem )?$V\\.?$"),
        "beruf" to Regex("^(?i:arbeitet|arbeite) (?:jetzt |aktuell |inzwischen |nun )?als $V\\.?$"),
        "alter" to Regex("^(?i:ist|bin) (?:jetzt )?(\\d{1,3}) Jahre? alt\\.?$"),
        "geburtstag" to Regex("^(?:hat |habe )?(?:geburtstag|geboren|(?:der |mein )?geburtstag ist)? ?am (\\d[^,;]*?)(?: geburtstag| geboren)?\\.?$", RegexOption.IGNORE_CASE),
    )
    private val favourite = Regex("^(?:die |das |der |mein |meine )?(Lieblings\\p{L}+) ist (.+?)\\.?$", RegexOption.IGNORE_CASE)

    private fun slot(text: String): Pair<String, String>? {
        val t = text.trim().replace(subject, "")
        favourite.find(t)?.let { return it.groupValues[1].lowercase() to it.groupValues[2].trim().lowercase() }
        for ((k, r) in single) r.find(t)?.let { m -> val v = m.groupValues[1].trim(); if (v.split(' ').size <= 4 && " und " !in v) return k to v.lowercase() }
        return null
    }

    fun compare(text: String, projectId: String?, all: List<MemoryEntity>): Change {
        val mine = all.filter { it.projectId == projectId }
        mine.firstOrNull { it.text.trim().equals(text.trim(), true) }?.let { return Same(it, text) }
        slot(text)?.let { (k, v) -> for (m in mine) { val s = slot(m.text) ?: continue; if (s.first == k) return if (s.second == v) Same(m, m.text) else Replaces(m) } }
        val a = Words.of(negation.replace(text, " ")).toSet(); val neg = negation.containsMatchIn(text)
        if (a.isEmpty()) return New
        for (m in mine) {
            val b = Words.of(negation.replace(m.text, " ")).toSet(); if (b.isEmpty()) continue
            val otherSide = negation.containsMatchIn(m.text) != neg
            if (otherSide) {
                // "Hasst Tomaten" und "Mag Tomaten": Das Verb fehlt auf einer Seite, sonst müssen die Wörter gleich sein.
                if (a - "mag" == b - "mag" && (a - "mag").isNotEmpty()) return Replaces(m)
                continue
            }
            val small = minOf(a.size, b.size); val big = maxOf(a.size, b.size)
            if (small < 2 && a != b) continue
            // Nur wenn eine Fassung ganz in der anderen steckt. Ein einziges anderes Wort (Montag statt Dienstag) ist etwas Neues.
            if ((a.containsAll(b) || b.containsAll(a)) && small >= big * 0.75) return Same(m, if (a.size >= b.size) text else m.text)
        }
        return New
    }

    private val date = Regex("\\b(\\d{1,2})\\.\\s?(\\d{1,2}|Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\\.?\\s?(\\d{4})\\b", RegexOption.IGNORE_CASE)
    private val iso = Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")
    private val months = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    private val soon = Regex("\\b(heute|morgen(?!s)|übermorgen|gerade|momentan|zurzeit|(diese|nächste|kommende)[nrs]? (woche|monat|wochenende|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag))\\b", RegexOption.IGNORE_CASE)
    private val lasting = Regex("geburt|geboren|hochzeit|jahrestag|seit|gestorben|verheiratet", RegexOption.IGNORE_CASE)

    /** Ist der Eintrag wahrscheinlich überholt? Gelöscht wird nichts, er wird nur so gekennzeichnet. */
    fun outdated(m: MemoryEntity, now: Long): Boolean {
        val zone = ZoneId.systemDefault(); val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (lasting.containsMatchIn(m.text)) return false
        val dates = date.findAll(m.text).mapNotNull { r -> val (d, mo, y) = r.destructured; day(y.toInt(), mo.toIntOrNull() ?: (months.indexOf(mo.lowercase()) + 1), d.toInt()) } +
            iso.findAll(m.text).mapNotNull { r -> val (y, mo, d) = r.destructured; day(y.toInt(), mo.toInt(), d.toInt()) }
        dates.maxOrNull()?.let { return it.isBefore(today) }
        return soon.containsMatchIn(m.text) && ChronoUnit.DAYS.between(Instant.ofEpochMilli(m.updatedAt).atZone(zone).toLocalDate(), today) > 14
    }
    private fun day(y: Int, m: Int, d: Int): LocalDate? = try { LocalDate.of(y, m, d) } catch (_: java.time.DateTimeException) { null }

    const val PROMPT_MAX = 50

    /** Wählt aus, was zur Frage passt. Vorlieben und Regeln gehen vor, danach zählen gemeinsame Wörter und wie frisch ein Eintrag ist. */
    fun pick(all: List<MemoryEntity>, query: String, max: Int = PROMPT_MAX): List<MemoryEntity> {
        if (all.size <= max) return all
        val q = Words.of(query).toSet()
        val byAge = all.sortedByDescending { it.updatedAt }.mapIndexed { i, m -> m.id to i }.toMap()
        val best = all.sortedByDescending { m ->
            TextSearch.overlap(q, Words.of(m.text)) * 3 + (if (m.kind == MemoryKind.PREFERENCE) 0.6 else 0.0) + (1.0 - byAge.getValue(m.id).toDouble() / all.size)
        }.take(max).map { it.id }.toSet()
        return all.filter { it.id in best }
    }
}
