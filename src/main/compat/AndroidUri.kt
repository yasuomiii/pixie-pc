@file:Suppress("PackageDirectoryMismatch")

package android.net

import java.io.File
import java.net.URI

data class Uri private constructor(private val raw: String) {
    private val parsed: URI? = try { URI(raw) } catch (_: Exception) { null }
    val scheme: String? get() = parsed?.scheme
    val host: String? get() = parsed?.host
    val lastPathSegment: String? get() = toFile()?.name ?: parsed?.path?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { null }
    fun toFile(): File? = if (scheme == "file") try { File(parsed!!) } catch (_: Exception) { null } else null
    override fun toString() = raw

    companion object {
        fun parse(s: String) = Uri(s)
        fun fromFile(f: File) = Uri(f.absoluteFile.toURI().toString())
    }
}
