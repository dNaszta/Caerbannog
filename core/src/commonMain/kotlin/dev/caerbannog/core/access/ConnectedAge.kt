package dev.caerbannog.core.access

/**
 * The "Connected" cell of a connection row: how long ago the connection was opened, in whole units (cut, not rounded), never negative. Under 60 s `N s ago`, under 60 min
 * `N min ago`, under 24 h `N h ago`, else `N days ago` (`1 day ago` for one). Same style as `UpdatedAge`.
 */
object ConnectedAge {
    private const val SECOND = 1000L
    private const val MINUTE = 60 * SECOND
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    /** Null when [connectedAtMillis] is null (the broker did not say). */
    fun text(nowMillis: Long, connectedAtMillis: Long?): String? {
        if (connectedAtMillis == null) return null
        val age = (nowMillis - connectedAtMillis).coerceAtLeast(0L)
        return when {
            age < MINUTE -> "${age / SECOND} s ago"
            age < HOUR -> "${age / MINUTE} min ago"
            age < DAY -> "${age / HOUR} h ago"
            else -> (age / DAY).let { if (it == 1L) "1 day ago" else "$it days ago" }
        }
    }
}
