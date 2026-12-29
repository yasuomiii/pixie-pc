package app.pixie.voice

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Sprachausgabe: liest Antworten auf Deutsch vor. */
class Speaker(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var process: Process? = null
    private val _speaking = MutableStateFlow<String?>(null)
    /** ID der Nachricht, die gerade vorgelesen wird. */
    val speaking: StateFlow<String?> = _speaking

    /** Liest [text] vor. Ein zweiter Aufruf mit derselben [id] hält an. */
    fun toggle(id: String, text: String) { if (_speaking.value == id) stop() else speak(id, text) }

    @Synchronized fun speak(id: String, text: String) {
        stop()
        _speaking.value = id
        scope.launch {
            val code = try { say(plain(text), "de") { p -> process = p } } catch (_: Exception) { -1 }
            if (_speaking.value == id) {
                _speaking.value = null
                if (code == NO_VOICE) Toast.makeText(ctx, "Windows hat keine deutsche Stimme. Einstellungen → Zeit und Sprache → Sprache: Deutsch mit „Text-in-Sprache“ hinzufügen.", Toast.LENGTH_LONG).show()
                else if (code != 0) Toast.makeText(ctx, "Das Vorlesen hat nicht geklappt.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Synchronized fun stop() { _speaking.value = null; process?.destroy(); process = null }

    companion object {
        const val NO_VOICE = 3

        /** Spricht mit der Windows-Stimme. Der Text geht als Eingabe hinein und nie als Befehl. [silent] rechnet nur, ohne Ton (für die Prüfung). */
        fun say(text: String, language: String, silent: Boolean = false, started: (Process) -> Unit = {}): Int {
            require(language.length == 2 && language.all { it in 'a'..'z' })
            val script = "\$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Speech; " +
                "\$s=New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
                "\$v=\$s.GetInstalledVoices() | Where-Object { \$_.Enabled -and \$_.VoiceInfo.Culture.TwoLetterISOLanguageName -eq '$language' } | Select-Object -First 1; " +
                "if (-not \$v) { exit $NO_VOICE }; \$s.SelectVoice(\$v.VoiceInfo.Name); " + (if (silent) "\$s.SetOutputToNull(); " else "") +
                "\$r=New-Object System.IO.StreamReader([Console]::OpenStandardInput(), [Text.Encoding]::UTF8); \$s.Speak(\$r.ReadToEnd()); exit 0"
            val exe = java.io.File(System.getenv("WINDIR") ?: "C:\\Windows", "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
            val p = ProcessBuilder(exe.path, "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            started(p)
            p.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            return p.waitFor()
        }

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
