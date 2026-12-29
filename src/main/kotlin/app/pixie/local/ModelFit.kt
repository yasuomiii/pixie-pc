package app.pixie.local


/** Passt ein Modell in den Arbeitsspeicher dieses PCs? Reine Rechnung, damit sie sich testen lässt. */
object ModelFit {
    enum class Fit { GOOD, TIGHT, TOO_BIG }

    private const val GB = 1_000_000_000.0
    /** Modell plus Platz für das Gespräch und die Rechnung selbst. */
    fun needed(bytes: Long): Long = (bytes * 1.12).toLong() + 600_000_000L

    /** [total] = eingebauter Speicher. Android und andere Apps brauchen selbst etwa 3 GB. */
    fun check(bytes: Long, total: Long): Fit {
        val need = needed(bytes)
        return when {
            total <= 0 -> Fit.GOOD
            need > total - 2_000_000_000L -> Fit.TOO_BIG
            need > total - 4_500_000_000L -> Fit.TIGHT
            else -> Fit.GOOD
        }
    }

    /** Länge des Gesprächs, die sich das Modell merken kann (in Tokens). Bei wenig freiem Speicher kürzer, statt abzustürzen. */
    fun context(bytes: Long, available: Long): Int = when {
        available <= 0 -> 4096
        available > needed(bytes) + 1_500_000_000L -> 8192
        available > needed(bytes) / 2 -> 4096
        else -> 2048
    }

    fun label(bytes: Long, total: Long): String {
        val need = String.format(java.util.Locale.GERMANY, "%.1f GB", needed(bytes) / GB)
        return when (check(bytes, total)) {
            Fit.GOOD -> "Passt gut, braucht etwa $need Arbeitsspeicher"
            Fit.TIGHT -> "Knapp, braucht etwa $need Arbeitsspeicher. Andere Apps können dabei zugehen"
            Fit.TOO_BIG -> "Zu groß für diesen PC, braucht etwa $need Arbeitsspeicher"
        }
    }

    class Memory(val totalMem: Long, val availMem: Long)
    fun memory(): Memory = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).let { Memory(it.totalMemorySize, it.freeMemorySize) }
}
}
