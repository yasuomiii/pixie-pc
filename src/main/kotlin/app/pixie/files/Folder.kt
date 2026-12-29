package app.pixie.files

import app.pixie.util.runCatchingC
import java.io.InputStream

class FolderEntry(val path: String, val isDir: Boolean, val size: Long, val modified: Long) {
    val name get() = path.substringAfterLast('/')
    val ext get() = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
}

/** Ein Ordner, den die Person freigegeben hat. Pfade sind relativ zu ihm, mit / getrennt, "" ist der Ordner selbst. */
interface Folder {
    fun list(path: String): List<FolderEntry>
    fun find(path: String): FolderEntry?
    fun open(path: String): InputStream
    fun mkdir(path: String)
    fun write(path: String, mime: String, input: InputStream)
    fun rename(path: String, newName: String)
    fun move(from: String, toDir: String)
    fun delete(path: String)

    /** Alle Einträge bis zu einer Tiefe und Menge, damit ein riesiger Ordner die App nicht aufhält. */
    fun walk(path: String, depth: Int = 6, max: Int = 3000): List<FolderEntry> {
        val out = ArrayList<FolderEntry>()
        fun go(p: String, d: Int) { for (e in list(p)) { if (out.size >= max) return; out += e; if (e.isDir && d > 0) go(e.path, d - 1) } }
        go(path, depth)
        return out
    }
}

class FolderOp(val op: String, val from: String, val to: String)

/** Änderungen an einem Ordner: erst prüfen und beschreiben, dann nach der Freigabe genau so ausführen. Überschrieben wird nie etwas. */
object FolderOps {
    const val MAX = 200
    const val MAX_DELETE = 30
    val kinds = listOf("mkdir", "copy", "move", "rename", "delete", "save")

    fun clean(path: String): String {
        val parts = path.replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." }
        require(parts.none { it == ".." }) { "Pfade mit .. gehen nicht." }
        require(parts.none { p -> p.any { it in ":*?\"<>|" || it.code < 32 } }) { "Der Name enthält Zeichen, die in Dateinamen nicht erlaubt sind." }
        return parts.joinToString("/")
    }
    fun parent(p: String) = p.substringBeforeLast('/', "")
    fun name(p: String) = p.substringAfterLast('/')
    fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

    private val groups = listOf(
        "Bilder" to setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp", "svg"), "Videos" to setOf("mp4", "mov", "mkv", "webm", "avi"),
        "Musik" to setOf("mp3", "m4a", "wav", "ogg", "flac", "opus"), "PDF" to setOf("pdf"),
        "Dokumente" to setOf("doc", "docx", "odt", "txt", "md", "rtf", "ppt", "pptx", "epub"), "Tabellen" to setOf("xls", "xlsx", "csv", "ods"),
        "Archive" to setOf("zip", "rar", "7z", "tar", "gz"), "Apps" to setOf("apk"),
    )
    fun groupOf(ext: String) = groups.firstOrNull { ext in it.second }?.first ?: "Sonstiges"

    /** Schlägt vor, wie die Dateien eines Ordners in Unterordner sortiert werden: nach Art (type), Jahr (year) oder Monat (month). */
    fun organize(f: Folder, path: String, by: String): List<FolderOp> {
        val zone = java.time.ZoneId.systemDefault()
        val here = f.list(path); val dirs = here.filter { it.isDir }.map { it.name }.toSet()
        val moves = here.filter { !it.isDir }.map { e ->
            val d = java.time.Instant.ofEpochMilli(e.modified).atZone(zone)
            val sub = when (by) { "year" -> "${d.year}"; "month" -> "%04d-%02d".format(d.year, d.monthValue); else -> groupOf(e.ext) }
            FolderOp("move", e.path, join(path, sub))
        }
        return moves.map { it.to }.distinct().filter { name(it) !in dirs }.map { FolderOp("mkdir", "", it) } + moves
    }

    /** Spielt die Liste durch, ohne etwas zu ändern. Fehlertext oder null. [savable]: Datei-IDs, die Pixie speichern darf. */
    fun problem(f: Folder, ops: List<FolderOp>, savable: (String) -> Boolean): String? {
        if (ops.isEmpty()) return "Es gibt nichts zu tun."
        if (ops.size > MAX) return "Das sind ${ops.size} Änderungen auf einmal, höchstens $MAX gehen. Teile es auf."
        if (ops.count { it.op == "delete" } > MAX_DELETE) return "Höchstens $MAX_DELETE Löschungen auf einmal."
        val made = HashSet<String>(); val gone = HashSet<String>()
        fun exists(p: String) = p.isEmpty() || p in made || (p !in gone && gone.none { p.startsWith("$it/") } && f.find(p) != null)
        fun isDir(p: String) = p.isEmpty() || p in made || f.find(p)?.isDir == true
        for (o in ops) {
            if (o.op !in kinds) return "Unbekannte Änderung „${o.op}“. Möglich: ${kinds.joinToString()}."
            if (o.op !in listOf("mkdir", "save") && (o.from.isEmpty() || !exists(o.from))) return "„${o.from}“ gibt es nicht. Sieh mit folder_list nach."
            when (o.op) {
                "mkdir" -> { if (exists(o.to)) return "„${o.to}“ gibt es schon."; if (!exists(parent(o.to))) return "Der Ordner „${parent(o.to)}“ fehlt."; made += o.to }
                "copy", "move" -> {
                    if (!exists(o.to) || !isDir(o.to)) return "Der Zielordner „${o.to}“ fehlt. Lege ihn vorher mit mkdir an."
                    if (o.op == "copy" && isDir(o.from)) return "Ganze Ordner kopiere ich nicht, nur Dateien."
                    if (o.to == o.from || o.to.startsWith("${o.from}/")) return "„${o.from}“ kann nicht in sich selbst."
                    val t = join(o.to, name(o.from)); if (exists(t)) return "„$t“ gibt es schon. Überschreiben mache ich nicht."
                    made += t; if (o.op == "move") gone += o.from
                }
                "rename" -> { if ('/' in o.to || o.to.isEmpty()) return "Beim Umbenennen gehört in to nur der neue Name."; val t = join(parent(o.from), o.to); if (exists(t)) return "„$t“ gibt es schon."; made += t; gone += o.from }
                "delete" -> gone += o.from
                "save" -> { if (!savable(o.from)) return "Die Datei-ID „${o.from}“ kenne ich nicht."; if (exists(o.to)) return "„${o.to}“ gibt es schon. Überschreiben mache ich nicht."; if (!exists(parent(o.to))) return "Der Ordner „${parent(o.to)}“ fehlt."; made += o.to }
            }
        }
        return null
    }

    fun describe(ops: List<FolderOp>, label: (String) -> String): String {
        fun one(o: FolderOp) = when (o.op) {
            "mkdir" -> "Neuer Ordner: ${o.to}"; "copy" -> "Kopieren: ${o.from} → ${o.to.ifEmpty { "Hauptordner" }}"; "move" -> "Verschieben: ${o.from} → ${o.to.ifEmpty { "Hauptordner" }}"
            "rename" -> "Umbenennen: ${o.from} → ${o.to}"; "delete" -> "LÖSCHEN: ${o.from}"; else -> "Speichern: ${label(o.from)} → ${o.to}"
        }
        // Löschungen stehen immer oben und vollständig, damit sie niemand übersieht.
        val (del, rest) = ops.partition { it.op == "delete" }
        val shown = rest.take((14 - del.size).coerceAtLeast(3))
        return (del.map(::one) + shown.map(::one) + (if (rest.size > shown.size) listOf("… und ${rest.size - shown.size} weitere") else emptyList())).joinToString("\n")
    }

    /** Führt die freigegebenen Änderungen aus. Ein Fehler hält den Rest nicht auf, wird aber genannt. */
    fun execute(f: Folder, ops: List<FolderOp>, source: (String) -> Pair<InputStream, String>?): Pair<Int, List<String>> {
        var ok = 0; val bad = ArrayList<String>()
        for (o in ops) try {
            when (o.op) {
                "mkdir" -> if (f.find(o.to) == null) f.mkdir(o.to)
                "copy" -> { val t = join(o.to, name(o.from)); check(f.find(t) == null) { "„$t“ gibt es inzwischen." }; f.open(o.from).use { f.write(t, mime(t), it) } }
                "move" -> { val t = join(o.to, name(o.from)); check(f.find(t) == null) { "„$t“ gibt es inzwischen." }; f.move(o.from, o.to) }
                "rename" -> { check(f.find(join(parent(o.from), o.to)) == null) { "„${o.to}“ gibt es inzwischen." }; f.rename(o.from, o.to) }
                "delete" -> f.delete(o.from)
                "save" -> { check(f.find(o.to) == null) { "„${o.to}“ gibt es inzwischen." }; val (input, m) = source(o.from) ?: throw IllegalStateException("Die Datei fehlt."); input.use { f.write(o.to, m, it) } }
                else -> throw IllegalStateException("Unbekannt: ${o.op}")
            }
            ok++
        } catch (e: Exception) { bad += "${name(o.from.ifEmpty { o.to })}: ${e.message?.take(100) ?: "Fehler"}" }
        return ok to bad
    }

    fun mime(path: String): String = when (val e = name(path).substringAfterLast('.', "").lowercase()) {
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "pdf" -> "application/pdf"; "html" -> "text/html"; "csv" -> "text/csv"; "txt" -> "text/plain"
        "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"
        // Unbekannte Endungen nicht raten, sonst hängt Android eine zweite an.
        else -> if (e.isEmpty()) "text/plain" else "application/octet-stream"
    }

    fun size(b: Long) = when { b >= 1_000_000 -> "%.1f MB".format(java.util.Locale.GERMAN, b / 1e6); b >= 1000 -> "${b / 1000} KB"; else -> "$b B" }
}
