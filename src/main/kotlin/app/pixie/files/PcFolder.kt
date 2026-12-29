package app.pixie.files

import app.pixie.pc.PcPaths
import java.awt.Desktop
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * Der eine Ordner, den die Person freigegeben hat. Pixie sieht nichts außerhalb, auch nicht über Verknüpfungen im Ordner.
 * Gelöschtes landet im Papierkorb. Überschrieben wird nie.
 */
class PcFolder(rootFile: File, private val trash: (File) -> Boolean = ::toTrash) : Folder {
    private val root: File = rootFile.toPath().toRealPath().toFile()

    /** Der wirkliche Ort, alle Verknüpfungen aufgelöst. Gibt es die Datei noch nicht, zählt der nächste vorhandene Ordner darüber. */
    private fun real(x: File): java.nio.file.Path {
        var p: File = x.absoluteFile
        while (!Files.exists(p.toPath(), LinkOption.NOFOLLOW_LINKS)) p = p.parentFile ?: break
        return p.toPath().toRealPath()
    }

    private fun f(path: String): File {
        val x = File(root, FolderOps.clean(path))
        require(real(x).startsWith(root.toPath())) { "„$path“ führt aus dem freigegebenen Ordner heraus." }
        return x
    }
    private fun need(path: String) = f(path).also { require(it.exists()) { "„$path“ gibt es nicht." } }
    private fun entry(x: File) = FolderEntry(x.relativeTo(root).path.replace(File.separatorChar, '/'), x.isDirectory, x.length(), x.lastModified())
    private fun inside(x: File) = !Files.isSymbolicLink(x.toPath()) && try { real(x).startsWith(root.toPath()) } catch (_: java.io.IOException) { false }

    override fun list(path: String): List<FolderEntry> {
        val d = need(path); require(d.isDirectory) { "„$path“ ist kein Ordner." }
        return (d.listFiles() ?: throw IllegalStateException("„$path“ lässt sich nicht lesen.")).filter { !it.isHidden && inside(it) }.map(::entry)
    }
    override fun find(path: String) = f(path).takeIf { it.exists() }?.let(::entry)
    override fun open(path: String): InputStream = need(path).inputStream()
    override fun mkdir(path: String) { Files.createDirectory(f(path).toPath()) }
    /** Erst unter anderem Namen schreiben, damit bei einem Abbruch keine halbe Datei liegen bleibt. */
    override fun write(path: String, mime: String, input: InputStream) {
        val target = f(path).toPath(); val tmp = Files.createTempFile(target.parent, ".pixie", ".teil")
        try { Files.copy(input, tmp, StandardCopyOption.REPLACE_EXISTING); Files.move(tmp, target) } finally { Files.deleteIfExists(tmp) }
    }
    override fun rename(path: String, newName: String) { val x = need(path); Files.move(x.toPath(), f(FolderOps.join(FolderOps.parent(path), newName)).toPath(), LinkOption.NOFOLLOW_LINKS) }
    override fun move(from: String, toDir: String) { val x = need(from); Files.move(x.toPath(), f(FolderOps.join(toDir, x.name)).toPath(), LinkOption.NOFOLLOW_LINKS) }
    override fun delete(path: String) {
        require(FolderOps.clean(path).isNotEmpty()) { "Den ganzen Ordner lösche ich nicht." }
        check(trash(need(path))) { "In den Papierkorb legen hat nicht geklappt, es ist noch alles da." }
    }

    companion object {
        private fun toTrash(x: File) = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH) && Desktop.getDesktop().moveToTrash(x)

        /** Warum dieser Ordner zu groß oder zu heikel ist, oder null. */
        fun refuse(dir: File): String? {
            val d = try { dir.toPath().toRealPath().toFile() } catch (_: java.io.IOException) { return "Diesen Ordner gibt es nicht." }
            fun env(n: String) = System.getenv(n)?.let { File(it).canonicalFile }
            val home = File(System.getProperty("user.home")).canonicalFile
            val system = listOfNotNull(env("WINDIR"), env("ProgramFiles"), env("ProgramFiles(x86)"), env("ProgramData"), env("APPDATA")?.parentFile, PcPaths.root.canonicalFile)
            return when {
                !d.isDirectory -> "Diesen Ordner gibt es nicht."
                d.parentFile == null -> "Ein ganzes Laufwerk ist zu viel. Wähle einen einzelnen Ordner, zum Beispiel Downloads."
                home.toPath().startsWith(d.toPath()) -> "Dein ganzer Benutzerordner ist zu viel. Wähle einen Ordner darin, zum Beispiel Downloads."
                system.any { d.toPath().startsWith(it.toPath()) || it.toPath().startsWith(d.toPath()) } -> "Das ist ein Systemordner. Wähle einen eigenen Ordner, zum Beispiel Downloads."
                else -> null
            }
        }
    }
}
