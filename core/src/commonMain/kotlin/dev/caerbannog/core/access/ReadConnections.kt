package dev.caerbannog.core.access

/** What [readConnections] read: [items] in the broker's order, [total] the broker's count, [hidden] the sum of the pages' hidden counts, [cut] true when the read stopped before the last page. */
data class ConnectionsRead(val items: List<ClientConnection>, val total: Int, val hidden: Int, val cut: Boolean)

/**
 * `connections(1..pageCount)` page by page through [readConnectionPages], the one reader `ClientsViewModel` uses too (pinned by `ReadConnectionsTest`): `page_count` from page 1, an empty page
 * ends the read (cut when more were announced), never more than [ClientsLimits.MAX_PAGES] pages. A failing page makes the whole read that [AccessResult] (never a half list).
 */
suspend fun readConnections(access: AccessGateway): AccessResult<ConnectionsRead> =
    when (val pages = readConnectionPages({ page -> access.connections(page) })) {
        is ConnectionPages.Read -> AccessResult.Loaded(pages.read)
        is ConnectionPages.Failed -> pages.answer
        // The fetch above never returns null, so this cannot happen; no silent default.
        ConnectionPages.Stopped -> AccessResult.Unexpected("The connection read stopped without an answer")
    }

/**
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

/**
 * The one page loop (M10-08b), shared by the Clients tab and the MCP tools so the broker-protecting bounds exist once: `page_count` from page 1, an empty page stops (no endless loop on a wrong
 * count), never more than [ClientsLimits.MAX_PAGES] pages. [fetch] says how a page is read (null: the caller already handled the answer); [onPage] runs after each page BEFORE the stop decision.
 * No try/catch: a cancelled scope ends the read between pages.
 */
suspend fun readConnectionPages(
    fetch: suspend (page: Int) -> AccessResult<ConnectionPage>?,
    onPage: suspend (PageStep) -> Unit = {},
): ConnectionPages {
    val items = ArrayList<ClientConnection>()
    var hidden = 0
    var total = 0
    var page = 1
    var pageCount = 1
    var cut = false
    while (page <= pageCount) {
        val got = when (val answer = fetch(page) ?: return ConnectionPages.Stopped) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NoManagementTag -> return ConnectionPages.Failed(AccessResult.NoManagementTag)
            AccessResult.NotAuthorised -> return ConnectionPages.Failed(AccessResult.NotAuthorised)
            AccessResult.Unreachable -> return ConnectionPages.Failed(AccessResult.Unreachable)
            AccessResult.TokenExpired -> return ConnectionPages.Failed(AccessResult.TokenExpired)
            AccessResult.SignInRefused -> return ConnectionPages.Failed(AccessResult.SignInRefused)
            AccessResult.NotFound -> return ConnectionPages.Failed(AccessResult.NotFound)
            AccessResult.NotOffered -> return ConnectionPages.Failed(AccessResult.NotOffered)
            is AccessResult.Unexpected -> return ConnectionPages.Failed(answer)
        }
        items += got.items
        hidden += got.hidden
        total = got.totalCount
        if (page == 1) pageCount = got.pageCount
        onPage(PageStep(items, total, hidden, page, pageCount, got.items.isEmpty()))
        if (got.items.isEmpty() || page >= ClientsLimits.MAX_PAGES) {
            cut = page < pageCount
            break
        }
        page++
    }
    return ConnectionPages.Read(ConnectionsRead(items, total, hidden, cut))
}
