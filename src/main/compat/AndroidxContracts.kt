@file:Suppress("PackageDirectoryMismatch")

package androidx.activity.result.contract

import android.net.Uri
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

abstract class ActivityResultContract<I, O> { abstract fun run(input: I): O }

/** Dateiauswahl über die normalen Windows-Fenster. */
object ActivityResultContracts {
    private fun dialog(title: String, mode: Int, file: String?, multiple: Boolean = false): List<File> {
        val d = FileDialog(Frame.getFrames().firstOrNull { it.isActive } ?: Frame.getFrames().firstOrNull { it.isVisible }, title, mode)
        d.isMultipleMode = multiple
        if (file != null) d.file = file
        d.isVisible = true
        return d.files.orEmpty().toList()
    }

    class PickImages : ActivityResultContract<Unit, List<Uri>>() {
        override fun run(input: Unit) = dialog("Bilder auswählen", FileDialog.LOAD, "*.jpg;*.jpeg;*.png;*.webp;*.gif;*.bmp", true).map(Uri::fromFile)
    }
    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun run(input: Array<String>) = dialog("Dateien auswählen", FileDialog.LOAD, null, true).map(Uri::fromFile)
    }
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun run(input: Array<String>) = dialog("Datei auswählen", FileDialog.LOAD, if (input.firstOrNull() == "application/json") "*.json" else null).firstOrNull()?.let(Uri::fromFile)
    }
    class CreateDocument(@Suppress("UNUSED_PARAMETER") mime: String) : ActivityResultContract<String, Uri?>() {
        override fun run(input: String): Uri? {
            val f = dialog("Speichern unter", FileDialog.SAVE, input).firstOrNull() ?: return null
            val ext = input.substringAfterLast('.', "")
            return Uri.fromFile(if (ext.isNotEmpty() && !f.name.contains('.')) File(f.path + ".$ext") else f)
        }
    }
}
