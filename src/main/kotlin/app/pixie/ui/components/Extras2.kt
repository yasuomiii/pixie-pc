package app.pixie.ui.components

import app.pixie.util.runCatchingC

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lädt ein Bild in passender Größe (nicht größer als nötig) und zeigt es. */
@Composable
fun Thumbnail(path: String, size: Dp, modifier: Modifier = Modifier) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<ImageBitmap?>(null, path, px) {
        value = withContext(Dispatchers.IO) {
            runCatchingC {
                app.pixie.pc.Images.thumb(path, px)
            }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) Image(b, null, modifier.size(size).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
    else androidx.compose.foundation.layout.Box(modifier.size(size).shimmer(RoundedCornerShape(12.dp)))
}

@Composable
fun ThumbRow(paths: List<String>, size: Dp = 96.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { paths.forEach { Thumbnail(it, size) } }
}

/** Kleine Karte für eine angehängte Datei. [entry] ist der Anhangs-Eintrag (doc-… oder pdf-…). */
@Composable
fun AttachmentChip(entry: String, onRemove: (() -> Unit)? = null) {
    val c = app.pixie.ui.theme.Pixie.colors
    androidx.compose.foundation.layout.Row(
        Modifier.background(c.surface2, RoundedCornerShape(12.dp)).hairBorder(c.line, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PIconView(PIcon.File, c.textSecondary, size = 18.dp)
        PText(app.pixie.ai.Attachments.label(entry), app.pixie.ui.theme.Pixie.type.footnote, Modifier.widthIn(max = 220.dp), maxLines = 1)
        if (onRemove != null) Box(Modifier.size(24.dp).pressable(onClick = onRemove), contentAlignment = androidx.compose.ui.Alignment.Center) { PIconView(PIcon.Close, c.textTertiary, size = 14.dp) }
    }
}
