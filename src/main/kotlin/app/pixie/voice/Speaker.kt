package app.pixie.voice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Sprachausgabe: liest Antworten auf Deutsch vor. */
class Speaker(private val ctx: Context) {
    /** ID der Nachricht, die gerade vorgelesen wird. Am PC noch nicht eingebaut. */
    val speaking: StateFlow<String?> = MutableStateFlow(null)

    fun toggle(id: String, text: String) = speak(id, text)
    fun speak(@Suppress("UNUSED_PARAMETER") id: String, @Suppress("UNUSED_PARAMETER") text: String) {}
    fun stop() {}

    companion object {
        /** Entfernt Markdown, damit nichts wie "Sternchen" vorgelesen wird. */
        fun plain(md: String): String = md
            .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " Codeblock. ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("https?://\\S+"), " Link ")
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
            .replace(Regex("[*_>#]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
