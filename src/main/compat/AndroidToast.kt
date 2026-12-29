@file:Suppress("PackageDirectoryMismatch")

package android.widget

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Kurze Meldung am unteren Rand. Gezeichnet wird sie im Hauptfenster. */
class Toast private constructor(private val text: String) {
    class Shown(val text: String)
    fun show() { current.value = Shown(text) }

    companion object {
        const val LENGTH_SHORT = 0; const val LENGTH_LONG = 1
        val current = MutableStateFlow<Shown?>(null)
        fun makeText(@Suppress("UNUSED_PARAMETER") ctx: Context, text: String, @Suppress("UNUSED_PARAMETER") length: Int) = Toast(text)
    }
}
