/*
 * Dünne Ersatzschicht für die wenigen Android-Klassen, die Pixies Code an vielen Stellen benutzt.
 * So bleibt der übernommene Code nah an der Handy-App, und Neuerungen lassen sich leicht übertragen.
 */
@file:Suppress("PackageDirectoryMismatch")

package android.content

import android.net.Uri
import app.pixie.pc.PcActions
import java.io.File
import java.io.InputStream
import java.io.OutputStream

open class Context(val filesDir: File, val cacheDir: File) {
    val applicationContext: Context get() = this
    val contentResolver = ContentResolver()
    private val prefs = HashMap<String, SharedPreferences>()

    @Synchronized
    fun getSharedPreferences(name: String, @Suppress("UNUSED_PARAMETER") mode: Int): SharedPreferences =
        prefs.getOrPut(name) { SharedPreferences(File(filesDir, "$name.json")) }

    /** Öffnet Links im Standardbrowser und E-Mail-Entwürfe im Mailprogramm. */
    fun startActivity(i: Intent) = PcActions.launch(i)

    companion object { const val MODE_PRIVATE = 0 }
}

class ContentResolver {
    fun openInputStream(uri: Uri): InputStream? = uri.toFile()?.takeIf { it.isFile }?.inputStream()
    fun openOutputStream(uri: Uri, @Suppress("UNUSED_PARAMETER") mode: String = "w"): OutputStream? = uri.toFile()?.outputStream()
    fun getType(uri: Uri): String? = when (uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; "bmp" -> "image/bmp"
        "pdf" -> "application/pdf"; "json" -> "application/json"; "xml" -> "application/xml"; "txt", "md", "csv", "html", "htm" -> "text/plain"
        else -> null
    }
}

class Intent(var action: String? = null, var data: Uri? = null) {
    val extras = HashMap<String, Any?>()
    fun putExtra(key: String, value: Any?): Intent = apply { extras[key] = value }
    fun addFlags(@Suppress("UNUSED_PARAMETER") flags: Int): Intent = this

    companion object {
        const val ACTION_VIEW = "view"; const val ACTION_SENDTO = "sendto"
        const val EXTRA_EMAIL = "email"; const val EXTRA_SUBJECT = "subject"; const val EXTRA_TEXT = "text"
        const val FLAG_ACTIVITY_NEW_TASK = 1
    }
}

object ClipData {
    fun newPlainText(@Suppress("UNUSED_PARAMETER") label: String, text: String) = java.awt.datatransfer.StringSelection(text)
}
