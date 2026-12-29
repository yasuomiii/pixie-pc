package app.pixie.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.pixie.PixieApp
import app.pixie.pc.PcFeatures
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Space

/** Begrüßung beim allerersten Start: Name wählen und gleich den passenden Weg zum Loslegen anbieten. */
@Composable
fun WelcomeSheet(app: PixieApp, onSettings: () -> Unit, onLocal: () -> Unit) {
    val c = Pixie.colors
    var name by remember { mutableStateOf(app.prefs.agentName.value) }
    fun finish() { if (name.isNotBlank()) app.prefs.setAgentName(name); app.prefs.setWelcomed() }
    PixieSheet(onDismiss = { finish() }) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixieAvatar(56.dp, accent = Accents.all[0])
                Column {
                    PText("Hallo, schön dich zu sehen!", Pixie.type.title2)
                    PText("Ich bin dein eigener KI-Agent.", Pixie.type.callout, color = c.textSecondary)
                }
            }
            PText("Wie soll ich heißen?", Pixie.type.subhead, color = c.textSecondary)
            PixieTextField(name, { name = it.take(24) }, placeholder = "Pixie")
            PText("Zum Loslegen brauche ich einen kostenlosen Gemini-Schlüssel von Google AI Studio oder ein Modell direkt auf deinem PC (läuft auch ohne Internet). Deine Daten vom Handy holst du später in den Einstellungen unter „Sicherung“ herüber.", Pixie.type.footnote, color = c.textSecondary, maxLines = 5)
            PixieButton("Gemini-Schlüssel eintragen", { finish(); dismiss(); onSettings() }, Modifier.fillMaxWidth(), icon = PIcon.Lock)
            if (PcFeatures.LOCAL_MODELS) PixieButton("Auch ohne Internet: lokal einrichten", { finish(); dismiss(); onLocal() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = PIcon.Phone)
            PixieButton("Erstmal umsehen", { finish(); dismiss() }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Zeigt den Bericht vom letzten Absturz. Nichts wird automatisch gesendet, du kannst ihn kopieren und weitergeben. */
@Composable
fun CrashSheet(report: String, onClose: () -> Unit) {
    val c = Pixie.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    PixieSheet(onDismiss = onClose) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PText("Das ging schief.", Pixie.type.title2)
            PText("Pixie ist beim letzten Mal abgestürzt, das tut mir leid. Kopiere den Bericht und schick ihn weiter, dann kann der Fehler gezielt behoben werden. Es wurde nichts automatisch gesendet.", Pixie.type.callout, color = c.textSecondary, maxLines = 6)
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).androidxScroll()) {
                PText(report.take(700), Pixie.type.mono, color = c.textTertiary, maxLines = 10)
            }
            PixieButton(if (copied) "Kopiert" else "Bericht kopieren", {
                scope.launch { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Absturzbericht", report))) }
                copied = true
            }, Modifier.fillMaxWidth(), icon = if (copied) PIcon.Check else PIcon.Copy)
            PixieButton("Schließen", { dismiss() }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun Modifier.androidxScroll(): Modifier = this
