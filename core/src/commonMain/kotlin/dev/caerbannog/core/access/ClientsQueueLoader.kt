package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.connections.StreamSource
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One queue or stream the picker of the Clients tab offers. The UI maps it to its own option type. M10-07: [kind] says which; the default [ClientsTargetKind.Queue] keeps every
 * existing call site compiling. A super stream partition is a plain stream and is offered as its own entry.
 */
data class ClientsQueueChoice(val vhost: String, val name: String, val kind: ClientsTargetKind = ClientsTargetKind.Queue)

/**
 * The queues the "One queue or stream" picker offers, read by the Clients tab itself through the
 * held connection's `src.topology.queues(vhost, page)` (a read-only GET on `/api/queues`, names and types only; the Topology screen is not involved).
 *
 * Contract (pinned by `ClientsQueueLoaderTest`):
 * - Lazy: nothing is read until [open]. [open] means "the mode One queue or stream was chosen": it reads now (a read that is still running is replaced). [refreshNow] is the manual refresh
 *   of the Clients tab: it re-reads ONLY when [open] was called and [stop] has not been since; otherwise it does nothing. Never polled: no timer, no read without one of these calls.
 * - [stop] (the mode "By user" was chosen, or the tab was hidden) cancels a running read and makes [refreshNow] a no-op until the next [open]; the options already read stay.
 * - What it reads: the held connection's own virtual host (`StreamSource.vhost`), page 1 up to the broker's `pageCount` but at most [MAX_PAGES] pages (5,000 queues). The topology catalog never returns
 *   streams, so they are read with `catalog.listStreams` (M10-07); the result is one list sorted by name (case-sensitive, as the broker sorts). A page that fails (any non-success answer) makes the options EMPTY: no banner, no text.
 * - A different connection (the held source changes) or no connection clears the options and the wish: the picker never offers the queues of another broker.
 * Triggering is the host's job: `ClientsEventsAdapter` calls [open] on the new UI event `queueModeChosen`, [stop] on `showUsers` and on `setShown(false)`, and [refreshNow] with the tab's refresh.
 */
class ClientsQueueLoader(private val active: ActiveConnection, private val scope: CoroutineScope) : AutoCloseable {
    private val _options = MutableStateFlow<List<ClientsQueueChoice>>(emptyList())
    val options: StateFlow<List<ClientsQueueChoice>> = _options.asStateFlow()

    // Every public method hops onto [scope], as the view models do, so the fields below are touched from one coroutine context only.
    private var wanted = false
    private var closed = false
    private var current: StreamSource? = active.source
    private var job: Job? = null

    init {
        scope.launch { active.sources.collect(::onSource) }
    }

    /** The mode One queue or stream was chosen: read now. */
    fun open() {
        scope.launch {
            if (closed) return@launch
            wanted = true
            read()
        }
    }

    /** The manual refresh of the tab: re-read only while the picker is wanted. */
    fun refreshNow() {
        scope.launch { if (!closed && wanted) read() }
    }

    /** By user was chosen or the tab was hidden: cancel a running read, keep the options. */
    fun stop() {
        scope.launch { halt() }
    }

    override fun close() {
        scope.launch {
            closed = true
            halt()
        }
    }

    private fun halt() {
        wanted = false
        job?.cancel()
        job = null
    }

    private fun onSource(source: StreamSource?) {
        if (source === current) return
        current = source
        halt()
        _options.value = emptyList()
    }

    private fun read() {
        job?.cancel()
        val src = active.source ?: return
        job = scope.launch {
            val read = readAll(src)
            // A source that changed while the read ran must not fill the picker with another broker's queues.
            if (active.source === src) _options.value = read
        }
    }

    /**
     * The queues (`topology.queues`) and the streams (`catalog.listStreams`, page size [STREAM_PAGE_SIZE]) of the connection's own virtual host as one list sorted by name; any failed page of either
     * read makes the whole list empty (no partial list, no text). A super stream partition is a plain stream and so its own entry.
     */
    private suspend fun readAll(src: StreamSource): List<ClientsQueueChoice> {
        val queues = ArrayList<ClientsQueueChoice>()
        var page = 1
        var pages = 1
        while (page <= pages && page <= MAX_PAGES) {
            when (val answer = src.topology.queues(src.vhost, page)) {
                is CatalogResult.Success -> {
                    queues += answer.value.rows.map { ClientsQueueChoice(src.vhost, it.name, ClientsTargetKind.Queue) }
                    pages = answer.value.pageCount
                }
                else -> return emptyList()
            }
            page++
        }
        val streams = ArrayList<ClientsQueueChoice>()
        page = 1
        pages = 1
        while (page <= pages && page <= MAX_PAGES) {
            when (val answer = src.catalog.listStreams(StreamListRequest(vhost = src.vhost, page = page, pageSize = STREAM_PAGE_SIZE))) {
                is CatalogResult.Success -> {
                    streams += answer.value.rows.map { ClientsQueueChoice(src.vhost, it.name, ClientsTargetKind.Stream) }
                    pages = answer.value.pageCount
                }
                else -> return emptyList()
            }
            page++
        }
        return (queues + streams).sortedBy { it.name }
    }

    companion object {
        const val MAX_PAGES: Int = 10

        /** The broker's maximum page size for the stream list. */
        const val STREAM_PAGE_SIZE: Int = 500
    }
}
