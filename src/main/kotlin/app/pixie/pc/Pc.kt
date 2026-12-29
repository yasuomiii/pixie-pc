package app.pixie.pc

import android.content.Intent
import com.sun.jna.platform.win32.Crypt32Util
import java.awt.Desktop
import java.io.File
import java.net.NetworkInterface
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Was die PC-Version schon kann. Was hier auf false steht, wird weder angezeigt noch dem Modell angeboten. */
object PcFeatures {
    const val BROWSER = false
    const val CALENDAR = false
    const val VOICE = false
    const val LOCAL_MODELS = false
    const val FOLDER = false

    /** Werkzeuge, die am PC (noch) nicht gehen. */
    private val off = buildSet {
        addAll(listOf("find_photos", "play_music", "open_app"))
        if (!CALENDAR) addAll(listOf("calendar_events", "create_event", "update_event", "delete_event"))
        if (!FOLDER) addAll(listOf("folder_list", "folder_read", "folder_change"))
    }
    fun offers(tool: String) = tool !in off && (BROWSER || !tool.startsWith("browser_"))
}

object PcPaths {
    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** Alle Daten liegen im Benutzerordner (Windows: %APPDATA%\Pixie) und überstehen ein Update oder eine Neuinstallation. */
    val root: File = (System.getenv("PIXIE_DATEN")?.let(::File)
        ?: if (isWindows) File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Pixie")
        else File(System.getProperty("user.home"), ".pixie")).also { it.mkdirs() }
    val files: File get() = File(root, "daten").also { it.mkdirs() }
    val cache: File get() = File(root, "cache").also { it.mkdirs() }
    val version: String = System.getProperty("pixie.version") ?: "Entwicklung"
}

/** Schreibt erst eine neue Datei und tauscht sie dann aus. Bricht etwas mittendrin ab, bleibt die alte Datei heil. */
fun File.writeAtomic(text: String) {
    parentFile?.mkdirs()
    val tmp = File("$path.neu")
    tmp.writeText(text)
    try { Files.move(tmp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
    catch (_: java.io.IOException) { Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING) }
}

/** Verschlüsselt mit dem Windows-Benutzerkonto (DPAPI). Nur dieses Konto auf diesem PC kann es wieder lesen. */
object UserCrypt {
    private val purpose = "Pixie API-Schluessel".toByteArray()

    fun protect(data: ByteArray): ByteArray {
        check(PcPaths.isWindows) { "Verschlüsselung gibt es nur unter Windows" }
        return Crypt32Util.cryptProtectData(data, purpose, 0, null, null)
    }

    fun unprotect(data: ByteArray): ByteArray {
        check(PcPaths.isWindows) { "Verschlüsselung gibt es nur unter Windows" }
        return Crypt32Util.cryptUnprotectData(data, purpose, 0, null)
    }
}

object Net {
    /** Ist irgendeine Netzwerkverbindung aktiv? Ob das Internet wirklich antwortet, zeigt erst die Anfrage. */
    fun online(): Boolean = try {
        NetworkInterface.getNetworkInterfaces().asSequence().any { n -> n.isUp && !n.isLoopback && n.inetAddresses.asSequence().any { !it.isLinkLocalAddress && !it.isLoopbackAddress } }
    } catch (_: Exception) { true }
}

object PcActions {
    /** Nur Dokumente dürfen mit ihrem Programm geöffnet werden. Skripte und Programme startet Pixie nie. */
    private val documents = setOf("pdf", "docx", "xlsx", "pptx", "txt", "md", "csv", "html", "png", "jpg", "jpeg", "svg")
    fun canOpen(name: String) = name.substringAfterLast('.', "").lowercase() in documents

    fun openFile(f: File) { require(canOpen(f.name)); Desktop.getDesktop().open(f) }
    fun openWeb(url: String) {
        require(url.startsWith("https://") || url.startsWith("http://"))
        Desktop.getDesktop().browse(URI(url))
    }

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    fun mailto(to: List<String>, subject: String, body: String) =
        "mailto:" + to.joinToString(",") { enc(it.trim()).replace("%40", "@") } + "?subject=" + enc(subject) + "&body=" + enc(body.replace("\r\n", "\n").replace("\n", "\r\n"))

    fun launch(i: Intent) {
        when (i.action) {
            Intent.ACTION_SENDTO -> {
                @Suppress("UNCHECKED_CAST") val to = (i.extras[Intent.EXTRA_EMAIL] as? Array<String>)?.toList().orEmpty()
                Desktop.getDesktop().mail(URI(mailto(to, i.extras[Intent.EXTRA_SUBJECT] as? String ?: "", i.extras[Intent.EXTRA_TEXT] as? String ?: "")))
            }
            Intent.ACTION_VIEW -> i.data?.let { u -> u.toFile()?.let(::openFile) ?: openWeb(u.toString()) }
            else -> throw IllegalArgumentException("Das geht am PC nicht.")
        }
    }
}

/** Wer gerade auf „Zurück“ (Esc) hört. */
object BackStack {
    private val stack = ArrayList<() -> Unit>()
    @Synchronized fun push(f: () -> Unit) { stack += f }
    @Synchronized fun remove(f: () -> Unit) { stack -= f }
    /** true, wenn jemand reagiert hat. */
    fun back(): Boolean { val f = synchronized(this) { stack.lastOrNull() } ?: return false; f(); return true }
}
