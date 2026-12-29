package app.pixie.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** Pause und Fortsetzen für einen laufenden Agenten-Lauf. Der Agent wartet zwischen zwei Schritten, nicht mitten in einem Modellaufruf. */
class RunControl {
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused
    fun pause() { _paused.value = true }
    fun resume() { _paused.value = false }
    fun toggle() { _paused.value = !_paused.value }

    /** Kehrt sofort zurück, solange nicht pausiert ist, sonst erst nach dem Fortsetzen (oder dem Abbruch des Laufs). */
    suspend fun gate() { if (_paused.value) _paused.first { !it } }
}

/** Meldet Schritte eines Laufs weiter, zum Beispiel an den [TaskManager]. */
fun interface StepRecorder { fun record(text: String) }
