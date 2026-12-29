package app.pixie.pc

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Pixie beim Anmelden an Windows leise im Infobereich starten. Nur, wenn die Person es in den Einstellungen einschaltet. */
object Autostart {
    const val FLAG = "--hintergrund"
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "Pixie"
    private val exe: String? get() = System.getProperty("jpackage.app-path")

    val possible: Boolean get() = PcPaths.isWindows && exe != null
    fun isOn(): Boolean = possible && Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME)
    fun set(on: Boolean) {
        if (!possible) return
        if (on) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, "\"$exe\" $FLAG")
        else if (isOn()) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
    }
}
