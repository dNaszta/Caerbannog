package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ActiveConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One queue the picker of the Clients tab offers. The UI maps it to its own option type. */
data class ClientsQueueChoice(val vhost: String, val name: String)

/**
 * M10-06 part B contract (test developer, COMPILE-ONLY STUB: nothing is read until step 3). The queues the "One queue or stream" picker offers, read by the Clients tab itself through the
 * held connection's `src.topology.queues(vhost, page)` (a read-only GET on `/api/queues`, names and types only; the Topology screen is not involved).
 *
 * Contract (pinned by `ClientsQueueLoaderTest`):
 * - Lazy: nothing is read until [open]. [open] means "the mode One queue or stream was chosen": it reads now (a read that is still running is replaced). [refreshNow] is the manual refresh
 *   of the Clients tab: it re-reads ONLY when [open] was called and [stop] has not been since; otherwise it does nothing. Never polled: no timer, no read without one of these calls.
 * - [stop] (the mode "By user" was chosen, or the tab was hidden) cancels a running read and makes [refreshNow] a no-op until the next [open]; the options already read stay.
 * - What it reads: the held connection's own virtual host (`StreamSource.vhost`), page 1 up to the broker's `pageCount` but at most [MAX_PAGES] pages (5,000 queues). The catalog never returns
 *   streams (they are left out); the result is sorted by name (case-sensitive, as the broker sorts). A page that fails (any non-success answer) makes the options EMPTY: no banner, no text.
 * - A different connection (the held source changes) or no connection clears the options and the wish: the picker never offers the queues of another broker.
 * Triggering is the host's job: `ClientsEventsAdapter` calls [open] on the new UI event `queueModeChosen`, [stop] on `showUsers` and on `setShown(false)`, and [refreshNow] with the tab's refresh.
 */
class ClientsQueueLoader(private val active: ActiveConnection, private val scope: CoroutineScope) : AutoCloseable {
    private val _options = MutableStateFlow<List<ClientsQueueChoice>>(emptyList())
    val options: StateFlow<List<ClientsQueueChoice>> = _options.asStateFlow()

    fun open() = Unit

    fun refreshNow() = Unit

    fun stop() = Unit

    override fun close() = Unit

    companion object {
        const val MAX_PAGES: Int = 10
    }
}
