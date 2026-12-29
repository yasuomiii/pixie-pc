package app.pixie.ui.components

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * Verbindet Chat und Browser-Ansicht: Der Chat meldet hier, wo Figur und Vorschau gerade stehen,
 * damit beide beim Öffnen des Browsers fließend von genau dort losgleiten.
 */
object BrowserStage {
    /** Platz der kleinen Live-Vorschau im Chat. Null: keine Karte sichtbar. */
    var preview by mutableStateOf<Rect?>(null)
    /** Wo die Figur des offenen Chats gerade steht (oben oder unten bei der Arbeit) und wie weit sie am Laptop sitzt. */
    var figureAt by mutableStateOf<() -> Offset?>({ null })
    var figureMove by mutableStateOf<() -> Float>({ 0f })
    /** 0: Browser zu, 1: Browser groß. Solange er über 0 ist, zeichnet die Browser-Ansicht die Figur. */
    val progress: Float get() = progressState.value
    /** Beide Seiten lesen dieselbe laufende Bewegung statt einer Kopie, sonst ist die Figur kurz doppelt oder gar nicht da. */
    var progressState by mutableStateOf<State<Float>>(mutableFloatStateOf(0f))
}
