package dev.caerbannog.core.access

/**
 * M10-06 part B contract (test developer, COMPILE-ONLY STUB: throws until step 3). The "Connected" cell of a connection row: how long ago the connection was opened, in whole units
 * (cut, not rounded), never negative. Under 60 s `N s ago`, under 60 min `N min ago`, under 24 h `N h ago`, else `N days ago` (`1 day ago` for one). Null when [connectedAtMillis] is null.
 * Same style as `UpdatedAge`.
 */
object ConnectedAge {
    fun text(nowMillis: Long, connectedAtMillis: Long?): String? = TODO("M10-06 part B step 3")
}
