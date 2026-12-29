package app.pixie.util

import kotlin.coroutines.cancellation.CancellationException

/**
 * Wie runCatching, gibt aber den Abbruch einer Coroutine (zum Beispiel "Stop" im Chat) immer weiter.
 * Normales runCatching verschluckt die CancellationException und lässt abgebrochene Arbeit weiterlaufen.
 */
inline fun <T> runCatchingC(block: () -> T): Result<T> =
    try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

/** Sammelstelle für Fehler, die sonst still verschwinden würden: sie landen im Aktivitätsprotokoll. */
object AppLog {
    @Volatile var sink: ((String) -> Unit)? = null

    fun e(what: String, t: Throwable) {
        val msg = "$what: ${t::class.java.simpleName}${t.message?.let { " – ${it.take(120)}" } ?: ""}"
        runCatching { sink?.invoke(msg) }
    }
}

/** Schreibt einen Fehler ins Aktivitätsprotokoll und gibt das Ergebnis unverändert zurück. */
inline fun <T> Result<T>.logged(what: String): Result<T> = onFailure { AppLog.e(what, it) }
