@file:Suppress("PackageDirectoryMismatch")

package androidx.room

/** Mehrere Schreibschritte als Ganzes: Entweder alle gelingen oder keiner. */
suspend fun <R> RoomDatabase.withTransaction(block: suspend () -> R): R =
    useWriterConnection { it.immediateTransaction { block() } }
