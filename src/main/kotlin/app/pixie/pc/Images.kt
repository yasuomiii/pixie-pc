package app.pixie.pc

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Images {
    private fun scaled(img: Image, scale: Float): Image {
        val w = (img.width * scale).roundToInt().coerceAtLeast(1); val h = (img.height * scale).roundToInt().coerceAtLeast(1)
        return Surface.makeRasterN32Premul(w, h).use { s ->
            s.canvas.clear(0xFFFFFFFF.toInt())
            s.canvas.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
            s.makeImageSnapshot()
        }
    }

    /** Höchstens [longest] Pixel lang, als JPEG mit weißem Hintergrund. */
    fun shrinkToJpeg(bytes: ByteArray, longest: Int, quality: Int = 85): ByteArray? {
        val img = Image.makeFromEncoded(bytes)
        return scaled(img, min(1f, longest.toFloat() / max(img.width, img.height))).encodeToData(EncodedImageFormat.JPEG, quality)?.bytes
    }

    /** Kleine Vorschau, deren kürzere Seite etwa [px] Pixel hat. */
    fun thumb(path: String, px: Int): ImageBitmap {
        val img = Image.makeFromEncoded(File(path).readBytes())
        return scaled(img, min(1f, px.toFloat() / min(img.width, img.height))).toComposeImageBitmap()
    }
}
