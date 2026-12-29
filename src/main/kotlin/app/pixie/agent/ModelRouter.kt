package app.pixie.agent

import app.pixie.ai.ErrorKind

/**
 * Entscheidet, welche Modelle in welcher Reihenfolge angefragt werden. Reine Logik ohne Android, damit sie sich testen lässt.
 * Berücksichtigt: Modus der Person (lokal oder Cloud), Netz, geladene lokale Modelle, Wechsel bei Fehlern
 * und den Datenschutz für Hintergrundläufe (Cloud nur mit Zustimmung).
 */
object ModelRouter {
    class Input(
        val mode: String,                 // "cloud" oder "local"
        val online: Boolean,
        val cloud: List<String>,          // Anbieter mit Schlüssel, in Wunsch-Reihenfolge
        val localReady: Boolean,
        val localFallback: Boolean,       // lokal als Reserve erlaubt
        val autoFallback: Boolean,        // bei Ausfall zum nächsten Anbieter wechseln
        val background: Boolean = false,  // Lauf ohne Person davor (Morgenübersicht, Wach-Runde, Gedächtnis, automatische Aufgaben)
        val cloudForBackground: Boolean = false,
    )

    class Route(val order: List<String>, val error: ErrorKind?, val note: String)

    const val LOCAL = "local"

    fun route(i: Input): Route {
        if (i.mode == "local") {
            return if (i.localReady) Route(listOf(LOCAL), null, "Lokal-Modus") else Route(emptyList(), ErrorKind.LocalMissing, "Lokal-Modus, aber kein Modell geladen")
        }
        // Hintergrundläufe schicken private Daten (Termine, Aufgaben, Gedächtnis) nur mit Zustimmung an die Cloud.
        val cloudAllowed = !(i.background && !i.cloudForBackground)
        val candidates = if (cloudAllowed && i.online) i.cloud else emptyList()
        val cloudOrder = if (i.autoFallback) candidates else candidates.take(1)
        val localOk = i.localReady && (i.localFallback || !cloudAllowed || cloudOrder.isEmpty() && i.localFallback)
        val order = cloudOrder + if (localOk) listOf(LOCAL) else emptyList()
        if (order.isNotEmpty()) return Route(order, null, if (cloudOrder.isEmpty()) "nur lokal" else "Cloud, dann ${if (localOk) "lokal" else "kein Ersatz"}")
        val err = when {
            !cloudAllowed && i.cloud.isNotEmpty() -> ErrorKind.Privacy
            !i.online && i.cloud.isNotEmpty() -> ErrorKind.Offline
            !i.online -> ErrorKind.Offline
            i.cloud.isEmpty() -> ErrorKind.NoKey
            else -> ErrorKind.Other
        }
        return Route(emptyList(), err, "kein Modell verfügbar")
    }
}
