package app.pixie.ui.theme

/** Am PC gibt es keine Vibration. Die Aufrufe bleiben, damit die Bildschirme gleich bleiben wie auf dem Handy. */
class PixieHaptics {
    fun tick() {}
    fun light() {}
    fun confirm() {}
    fun reject() {}
    fun toggle(@Suppress("UNUSED_PARAMETER") on: Boolean) {}
    fun snap() {}
}
