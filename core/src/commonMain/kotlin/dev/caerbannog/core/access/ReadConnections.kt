package dev.caerbannog.core.access

/** What [readConnections] read: [items] in the broker's order, [total] the broker's count, [hidden] the sum of the pages' hidden counts, [cut] true when the read stopped before the last page. */
data class ConnectionsRead(val items: List<ClientConnection>, val total: Int, val hidden: Int, val cut: Boolean)

/**
 * M10-08 contract (COMPILE-ONLY STUB). `connections(1..pageCount)` page by page, the same rule as `ClientsViewModel`: page_count from page 1, an empty page ends the read
 * (cut when more were announced), never more than [ClientsLimits.MAX_PAGES] pages. A failing page makes the whole read that [AccessResult] (never a half list).
 */
suspend fun readConnections(access: AccessGateway): AccessResult<ConnectionsRead> = TODO("M10-08 part B")
