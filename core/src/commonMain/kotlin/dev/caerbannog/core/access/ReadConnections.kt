package dev.caerbannog.core.access

/** What [readConnections] read: [items] in the broker's order, [total] the broker's count, [hidden] the sum of the pages' hidden counts, [cut] true when the read stopped before the last page. */
data class ConnectionsRead(val items: List<ClientConnection>, val total: Int, val hidden: Int, val cut: Boolean)

/**
 * `connections(1..pageCount)` page by page, the same rule as `ClientsViewModel` (a copy pinned to it by `ReadConnectionsTest`, brief "Scope"): `page_count` from page 1, an empty page
 * ends the read (cut when more were announced), never more than [ClientsLimits.MAX_PAGES] pages. A failing page makes the whole read that [AccessResult] (never a half list).
 */
suspend fun readConnections(access: AccessGateway): AccessResult<ConnectionsRead> {
    val items = ArrayList<ClientConnection>()
    var hidden = 0
    var total = 0
    var page = 1
    var pageCount = 1
    var cut = false
    while (page <= pageCount) {
        val got = when (val answer = access.connections(page)) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NoManagementTag -> return AccessResult.NoManagementTag
            AccessResult.NotAuthorised -> return AccessResult.NotAuthorised
            AccessResult.Unreachable -> return AccessResult.Unreachable
            AccessResult.NotFound -> return AccessResult.NotFound
            AccessResult.NotOffered -> return AccessResult.NotOffered
            is AccessResult.Unexpected -> return answer
        }
        items += got.items
        hidden += got.hidden
        total = got.totalCount
        if (page == 1) pageCount = got.pageCount
        // An empty page ends the read even if the broker's page_count says more: no endless loop on a wrong count.
        if (got.items.isEmpty() || page >= ClientsLimits.MAX_PAGES) {
            cut = page < pageCount
            break
        }
        page++
    }
    return AccessResult.Loaded(ConnectionsRead(items, total, hidden, cut))
}

/**
 * M10-08b contract (test developer, COMPILE-ONLY STUB: the types are final, the behaviour behind them is not built).
 * What [readConnectionPages] ended with: [Read] (every page that was to be read, or the cut list), [Stopped] (`fetch` returned null: the caller already handled that, no half read),
 * [Failed] (the first answer that was not Loaded, no half list).
 */
sealed interface ConnectionPages {
    data class Read(val read: ConnectionsRead) : ConnectionPages
    data object Stopped : ConnectionPages
    data class Failed(val answer: AccessResult<Nothing>) : ConnectionPages
}

/** What the caller sees after each page, before the stop decision. [items] may be the live accumulating list: copy it, do not keep it. */
class PageStep(val items: List<ClientConnection>, val total: Int, val hidden: Int, val page: Int, val pageCount: Int, val pageWasEmpty: Boolean)

/** The one page loop (M10-08b), see the brief: `page_count` from page 1, an empty page stops, never more than [ClientsLimits.MAX_PAGES], `onPage` runs BEFORE the stop decision. */
suspend fun readConnectionPages(
    fetch: suspend (page: Int) -> AccessResult<ConnectionPage>?,
    onPage: suspend (PageStep) -> Unit = {},
): ConnectionPages = TODO("M10-08b: the shared page reader")
