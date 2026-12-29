package app.pixie.share

import app.pixie.util.runCatchingC

import android.content.Context
import android.net.Uri
import app.pixie.ai.ChatPipeline
import java.io.File
import java.util.UUID

/** Was eine andere App an Pixie geschickt hat. Bilder liegen schon als verkleinerte Kopie im App-Ordner. */
class SharedContent(val text: String?, val attachments: List<String>) {
    val images get() = attachments.filter { it.startsWith("img-") }
    val isEmpty get() = text.isNullOrBlank() && attachments.isEmpty()
    val isLink get() = text?.trim()?.let { it.startsWith("http://") || it.startsWith("https://") } == true && !text.trim().contains(' ')
}

object ShareParser {
    /** Kopiert ein Bild in den App-Ordner, höchstens 1600 Pixel lang, als JPEG. Gibt den Dateinamen zurück. */
    fun copyImage(ctx: Context, uri: Uri): String? = runCatchingC {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatchingC null
        val jpeg = app.pixie.pc.Images.shrinkToJpeg(bytes, 1600) ?: return@runCatchingC null
        val name = "img-${UUID.randomUUID()}.jpg"
        File(ChatPipeline.attachmentDir(ctx), name).writeBytes(jpeg)
        name
    }.getOrNull()
}
