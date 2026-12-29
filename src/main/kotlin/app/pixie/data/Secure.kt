package app.pixie.data

import android.content.Context
import app.pixie.pc.UserCrypt
import app.pixie.util.runCatchingC
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Base64

/**
 * Speichert API-Schlüssel verschlüsselt mit dem Windows-Benutzerkonto (DPAPI). Kopiert jemand die Datei auf einen anderen PC
 * oder in ein anderes Benutzerkonto, lässt sie sich dort nicht lesen. Im Code und im Installationsprogramm steht kein Schlüssel.
 */
class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("pixie_secrets", Context.MODE_PRIVATE)

    private val _present = MutableStateFlow(readPresence())
    /** Welche Anbieter einen gespeicherten Schlüssel haben (ohne den Schlüssel selbst preiszugeben). */
    val present: StateFlow<Set<String>> = _present

    private fun readPresence(): Set<String> =
        prefs.all.keys.filter { it.startsWith("k_") }.map { it.removePrefix("k_") }.toSet()

    fun get(provider: String): String {
        val raw = prefs.getString("k_$provider", null) ?: return ""
        return runCatchingC { String(UserCrypt.unprotect(Base64.getDecoder().decode(raw)), Charsets.UTF_8) }.getOrDefault("")
    }

    fun set(provider: String, value: String) {
        val clean = value.trim()
        if (clean.isEmpty()) prefs.edit().remove("k_$provider").apply()
        else prefs.edit().putString("k_$provider", Base64.getEncoder().encodeToString(UserCrypt.protect(clean.toByteArray(Charsets.UTF_8)))).apply()
        _present.value = readPresence()
    }
}
