package app.pixie.voice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Spracheingabe kommt am PC in einer späteren Version. Bis dahin meldet sie ehrlich, dass sie nicht verfügbar ist. */
class VoiceInput(@Suppress("UNUSED_PARAMETER") ctx: Context) {
    val listening: StateFlow<Boolean> = MutableStateFlow(false)
    val level: StateFlow<Float> = MutableStateFlow(0f)
    fun isAvailable(): Boolean = false
    fun start(@Suppress("UNUSED_PARAMETER") onText: (String, Boolean) -> Unit, onEnd: (error: Int?) -> Unit) = onEnd(UNAVAILABLE)
    fun stop() {}
    companion object { const val UNAVAILABLE = -1 }
}
