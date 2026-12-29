package app.pixie.ai

import app.pixie.PixieApp
import app.pixie.browser.BrowserRules
import app.pixie.pc.PcActions

/** Dinge außerhalb von Pixie. Am PC geht bisher nur das Öffnen von Links im Standardbrowser. */
@Suppress("UNUSED_PARAMETER")
object DeviceTools {
    private val notHere = ToolOutcome("Das geht in der PC-Version noch nicht. Sag das der Person ehrlich.", null)

    fun photos(app: PixieApp, args: (String) -> String?, onFile: (String) -> Unit): ToolOutcome = notHere
    fun playMusic(app: PixieApp, query: String): ToolOutcome = notHere
    fun openApp(app: PixieApp, name: String): ToolOutcome = notHere

    private val known = mapOf("youtube" to "https://www.youtube.com", "google" to "https://www.google.com", "amazon" to "https://www.amazon.de", "wikipedia" to "https://de.wikipedia.org", "netflix" to "https://www.netflix.com", "maps" to "https://maps.google.com", "instagram" to "https://www.instagram.com", "reddit" to "https://www.reddit.com", "ebay" to "https://www.ebay.de")

    /** Erkennt Adresse oder bekannten Namen in einem Satz ("öffne youtube.com", "geh auf YouTube"). */
    fun extractUrl(text: String): String? {
        Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(text)?.let { return it.value.trimEnd('.', ',', ')') }
        Regex("\\b([a-z0-9-]+\\.(?:com|de|org|net|io|tv|at|ch|eu|info|app))(/[^\\s]*)?", RegexOption.IGNORE_CASE).find(text)?.let { return "https://" + it.value.trimEnd('.', ',') }
        val l = text.lowercase()
        return known.entries.firstOrNull { Regex("\\b${it.key}\\b").containsMatchIn(l) }?.value
    }

    /** Öffnet einen Link im Standardbrowser. Nur bei sichtbarem Fenster, damit nicht unbemerkt Seiten aufgehen. */
    fun openLink(app: PixieApp, url: String): ToolOutcome {
        val u = if (url.startsWith("http")) url.trim() else "https://${url.trim()}"
        if (!BrowserRules.isAllowedUrl(u)) return ToolOutcome("Diese Adresse öffne ich nicht.", null)
        if (!app.inForeground) return ToolOutcome("Pixie ist gerade nicht offen, deshalb habe ich die Seite nicht geöffnet. Sag der Person, sie soll Pixie öffnen und nochmal fragen.", null)
        return try {
            PcActions.openWeb(u)
            ToolOutcome("Ich habe $u im Browser der Person geöffnet. Lesen oder bedienen kann ich die Seite dort nicht.", "Link geöffnet: ${u.removePrefix("https://").take(40)}")
        } catch (e: Exception) { ToolOutcome("Der Link ließ sich nicht öffnen (${e::class.java.simpleName}).", null) }
    }
}
