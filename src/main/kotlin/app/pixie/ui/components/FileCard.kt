package app.pixie.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.pixie.ai.Attachments
import app.pixie.pc.PcActions
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import app.pixie.util.runCatchingC
import java.io.File

/** Eine von Pixie erzeugte Datei: ansehen oder an einem Ort deiner Wahl speichern. */
@Composable
fun OutputFileCard(entry: String, accent: AccentPalette) {
    val c = Pixie.colors
    val ctx = LocalContext.current
    val name = Attachments.label(entry)
    val safeName = name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
    fun say(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { u ->
        val target = u?.toFile() ?: return@rememberLauncherForActivityResult
        runCatchingC { Attachments.file(ctx, entry).copyTo(target, overwrite = true) }
            .onSuccess { say("Gespeichert: ${target.name}") }.onFailure { say("Das Speichern hat nicht geklappt.") }
    }
    val shape = RoundedCornerShape(Radii.md)
    Row(
        Modifier.fillMaxWidth().background(c.surface2, shape).hairBorder(c.line, shape).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PIconView(PIcon.File, accent.a, size = 22.dp)
        PText(name, Pixie.type.callout, Modifier.weight(1f), maxLines = 2)
        // Geöffnet werden nur Dokumente. Skripte und Programme startet Pixie nie, die kann man nur speichern.
        if (PcActions.canOpen(safeName)) PixieButton("Öffnen", {
            runCatchingC {
                // Eine Kopie öffnen, damit das Original in Pixie unverändert bleibt.
                val copy = File(File(ctx.cacheDir, "offen").also { it.mkdirs() }, safeName)
                Attachments.file(ctx, entry).copyTo(copy, overwrite = true)
                PcActions.openFile(copy)
            }.onFailure { say("Die Datei lässt sich nicht öffnen. Ist sie vielleicht schon offen?") }
        }, kind = ButtonKind.Secondary, compact = true)
        PixieButton("Speichern", { save.launch(safeName) }, compact = true, accent = accent, icon = PIcon.Download)
    }
}
