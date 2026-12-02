package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.StreamSource
import dev.caerbannog.core.connections.isMigrationSourceOnly
import dev.caerbannog.core.streams.AppSettings
import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.streams.RefreshLoop
import dev.caerbannog.core.streams.RefreshTarget
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * State holder of the Clients tab (M10-06; spec "Access view (M10)", spike M10-00 S-D to S-H, S-N, S-O). Same shape and rules as [SignInViewModel] (every public method hops
 * onto [scope]; own shown flag; shared `RefreshLoop`; shared [AccessBanners]; D2 stale; D3 nothing asked while not shown; AQ6 nothing asked of a known 3.x broker).
 * One load = `whoAmI()` (tags decide the visibility and the lock), then `connections(1..pageCount)` page by page (state updated after each page on the first read,
 * `readingLine` while more pages are due, never more than one call at a time, cancelled with the load), then `consumers()` once; nothing else (the broker channel list is
 * never read; the Channels column is the sum of the connections' `channels`). In [ClientsMode.Queue] each load also asks `queuePublishers()` for the chosen queue, or
 * `streamClients()` for the chosen stream (M10-07; one driver, no second timer).
 * Filters and expand/collapse are local: no request. Redaction happens at the gateway boundary (`SecretGuard`), so every text here is already guarded.
 */
class ClientsViewModel(
    private val active: ActiveConnection,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val clock: RefreshClock,
    private val reconnect: suspend (String) -> Unit,
    private val context: StateFlow<AccessContext?>,
) : AutoCloseable, RefreshTarget {
    private var link: LinkState = active.state.value
    private var source: StreamSource? = active.source
    private var shown = false

    // Until the tab is shown for the first time nothing is read, so the state stays the initial one (not connected) instead of promising a load that has not started.
    private var everShown = false
    private var closed = false

    private var read: Read? = null
    private var locked = false
    private var failure: Failure? = null
    private var gatewayRefused = false
    private val banners = AccessBanners()

    // Local view choices: no request depends on them.
    private var mode: ClientsMode = ClientsMode.ByUser
    private var userFilter: String = ""
    private val expanded: MutableSet<String> = linkedSetOf()
    private var opened: String? = null
    private var chosen: Pair<String, String>? = null
    private var publishers: QueuePublishers? = null
    private var publishersJob: Job? = null

    // M10-07: a STREAM as the target (then `chosen` is null). `streamRead` is null until the first answer of the chosen stream arrived.
    private var chosenStream: Pair<String, String>? = null
    private var streamRead: StreamClientsRead? = null

    // The broker answered 404 for the chosen stream (deleted): the tables give way to one sentence, no banner. Reset by the next Loaded answer.
    private var streamGone = false
    private var streamJob: Job? = null

    /** Progress of the pages still due on a read that is running; null when no page is due. */
    private var progress: Pair<Int, Int>? = null

    /** What one read holds. [consumers] is null until the consumer list arrived. */
    private class Read(val tags: List<String>, val connections: List<ClientConnection>, val total: Int, val consumers: ConsumerList?, val hidden: Int, val cut: Boolean = false)

    private class Failure(val reason: String, val message: String)

    private val loop = RefreshLoop(
        scope = scope,
        active = active,
        isCurrent = { !closed && source === it },
        interval = { settings.streamListRefresh },
        loadOnce = ::loadOnce,
    )

    private val _state = MutableStateFlow(ClientsState())
    val state: StateFlow<ClientsState> = _state.asStateFlow()
    private val _updatedAt = MutableStateFlow<Long?>(null)
    override val updatedAtMillis: StateFlow<Long?> = _updatedAt.asStateFlow()

    private val following: Job
    private val followingContext: Job

    init {
        render()
        following = scope.launch {
            combine(active.state, active.sources) { l, s -> l to s }.collect { (l, s) -> onLink(l, s) }
        }
        followingContext = scope.launch { context.collect { render() } }
    }

    /** The Clients tab is shown or not; nothing is called while it is not. */
    fun setShown(shown: Boolean) = onScope {
        if (closed || this.shown == shown) return@onScope
        this.shown = shown
        if (shown) {
            everShown = true
            render()
            if (canRun()) source?.let(loop::loadNow)
        } else {
            stopReading()
        }
    }

    override fun refreshNow() = onScope { refresh() }

    /** Failed link: connect again. Failed read: read again. */
    fun retry() = onScope {
        val current = link
        when {
            closed -> Unit
            current is LinkState.Failed -> scope.launch { reconnect(current.name) }
            else -> refresh()
        }
    }

    /** The user filter (local, case-insensitive substring); applies to the groups and to the consumer and publisher rows of a chosen queue. */
    fun setUserFilter(text: String) = onScope {
        userFilter = text
        render()
    }

    /** Expands or collapses the group of [user] (local). */
    fun toggleUser(user: String) = onScope {
        if (!expanded.remove(user)) expanded += user
        render()
    }

    /** Opens the details of the connection with the broker name [name] (one at a time); null closes. Local. */
    fun openConnection(name: String?) = onScope {
        opened = name
        render()
    }

    /** [ClientsMode.Queue]: the consumers of [queue] in [vhost] from the consumer list, and its publishers (one `queuePublishers` call per load). */
    fun chooseQueue(vhost: String, queue: String) = onScope {
        if (closed) return@onScope
        mode = ClientsMode.Queue
        chosen = vhost to queue
        publishers = null
        clearStream()
        render()
        readPublishersNow()
    }

    /**
     * [ClientsMode.Queue] with a STREAM as the target: [ClientsState.stream] (Loading, then Rows or PluginMissing), [ClientsState.queue] null. One `streamClients` call per load while
     * shown (inside the existing load cycle, no second timer); none in By user mode, none while the tab is hidden. Choosing a queue clears the stream and the other way round.
     */
    fun chooseStream(vhost: String, stream: String) = onScope {
        if (closed) return@onScope
        mode = ClientsMode.Queue
        chosen = null
        publishers = null
        publishersJob?.cancel()
        publishersJob = null
        clearStream()
        chosenStream = vhost to stream
        render()
        readStreamNow()
    }

    /** Back to [ClientsMode.ByUser]. */
    fun showUsers() = onScope {
        mode = ClientsMode.ByUser
        chosen = null
        publishers = null
        publishersJob?.cancel()
        publishersJob = null
        clearStream()
        render()
    }

    override fun close() {
        onScope {
            closed = true
            stopReading()
            following.cancel()
            followingContext.cancel()
        }
    }

    private fun onScope(block: () -> Unit) {
        scope.launch { block() }
    }

    private fun stopReading() {
        loop.cancel()
        publishersJob?.cancel()
        publishersJob = null
        streamJob?.cancel()
        streamJob = null
        progress = null
    }

    private fun refresh() {
        if (canRun() && !loop.loading) source?.let(loop::loadNow)
    }

    private fun canRun(): Boolean = !closed && shown && link is LinkState.Connected && source != null && offered()

    private fun offered(): Boolean = !gatewayRefused && !isMigrationSourceOnly(source?.brokerVersion)

    private fun onLink(newLink: LinkState, newSource: StreamSource?) {
        if (closed || (newSource === source && newLink == link)) return
        link = newLink
        source = newSource
        stopReading()
        if (newLink is LinkState.Failed && newLink.reason == ConnectionFailureReason.CONNECTION_LOST) {
            // D2: what arrived stays, marked stale, with the banner.
            banners.connectionLost(newLink.reason, hasData = read != null)
        } else {
            clearData()
        }
        render()
        if (canRun()) source?.let(loop::loadNow)
    }

    private fun clearData() {
        read = null
        locked = false
        failure = null
        gatewayRefused = false
        publishers = null
        streamRead = null
        streamGone = false
        expanded.clear()
        opened = null
        banners.clear()
    }

    // --- loading -------------------------------------------------------------------------------------

    private suspend fun loadOnce(src: StreamSource) {
        try {
            load(src)
        } finally {
            if (progress != null) {
                progress = null
                if (!closed) render()
            }
        }
    }

    private suspend fun load(src: StreamSource) {
        if (read == null && !locked && failure != null) {
            failure = null
            render()
        }
        val tags = when (val answer = ask(src) { src.access.whoAmI() } ?: return) {
            is AccessResult.Loaded -> answer.value.tags
            AccessResult.NoManagementTag -> return lock()
            AccessResult.NotAuthorised -> return refused()
            AccessResult.NotFound -> return unreadable("HTTP 404")
            is AccessResult.Unexpected -> return unreadable(answer.reason)
            else -> return
        }
        if (tags.none { it in SEEING_TAGS }) return lock()

        val firstRead = read == null
        val connections = ArrayList<ClientConnection>()
        var hidden = 0
        var total = 0
        var page = 1
        var pageCount = 1
        var cut = false
        while (page <= pageCount) {
            val answer = ask(src) { src.access.connections(page) } ?: return
            val got = when (answer) {
                is AccessResult.Loaded -> answer.value
                AccessResult.NoManagementTag -> return unreadable("HTTP 401")
                AccessResult.NotAuthorised -> return refused()
                AccessResult.NotFound -> return unreadable("HTTP 404")
                is AccessResult.Unexpected -> return unreadable(answer.reason)
                else -> return
            }
            connections += got.items
            hidden += got.hidden
            total = got.totalCount
            if (page == 1) pageCount = got.pageCount
            // An empty page ends the read even if the broker's page_count says more: no endless loop on a wrong count.
            progress = if (page < pageCount && got.items.isNotEmpty()) connections.size to total else null
            // The first read shows what arrived; a refresh keeps the older list on screen until every page is in.
            if (firstRead) {
                read = Read(tags, connections.toList(), total, consumers = null, hidden = hidden, cut = false)
                locked = false
                failure = null
                render()
            } else if (progress != null) {
                render()
            }
            if (got.items.isEmpty()) {
                cut = page < pageCount
                break
            }
            if (page >= ClientsLimits.MAX_PAGES) {
                // A wrong or huge page_count must not keep the loop reading for ever: the screen says the list is cut.
                cut = page < pageCount
                break
            }
            page++
        }
        progress = null

        val consumers = when (val answer = ask(src) { src.access.consumers() } ?: return) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NoManagementTag -> return commitWithoutConsumers(tags, connections, total, hidden, cut) { unreadable("HTTP 401") }
            AccessResult.NotAuthorised -> return commitWithoutConsumers(tags, connections, total, hidden, cut) { refused() }
            AccessResult.NotFound -> return commitWithoutConsumers(tags, connections, total, hidden, cut) { unreadable("HTTP 404") }
            is AccessResult.Unexpected -> return commitWithoutConsumers(tags, connections, total, hidden, cut) { unreadable(answer.reason) }
            else -> return
        }
        read = Read(tags, connections.toList(), total, consumers, hidden + consumers.hidden, cut)
        locked = false
        failure = null
        banners.succeeded(clock.nowMillis())
        render()

        chosen?.let { (vhost, queue) -> if (publishersJob?.isActive != true) askPublishers(src, vhost, queue) }
        chosenStream?.let { (vhost, stream) -> if (streamJob?.isActive != true && !listEmpty()) askStream(src, vhost, stream) }
    }

    /** The connections are in, the consumers are not: keep the older consumers, show what arrived, then say what went wrong. */
    private fun commitWithoutConsumers(tags: List<String>, connections: List<ClientConnection>, total: Int, hidden: Int, cut: Boolean, problem: () -> Unit) {
        read = Read(tags, connections.toList(), total, read?.consumers, hidden, cut)
        problem()
    }

    private fun readPublishersNow() {
        val src = source ?: return
        val (vhost, queue) = chosen ?: return
        publishersJob?.cancel()
        if (!canRun() || read == null) return
        publishersJob = scope.launch { askPublishers(src, vhost, queue) }
    }

    private suspend fun askPublishers(src: StreamSource, vhost: String, queue: String) {
        val answer = ask(src) { src.access.queuePublishers(vhost, queue) } ?: return
        if (chosen != vhost to queue) return
        // A refused or failed read of the publishers is "could not be told": never a banner, never a guess.
        publishers = (answer as? AccessResult.Loaded)?.value ?: QueuePublishers.PublishersUnknown
        render()
    }

    private fun clearStream() {
        chosenStream = null
        streamRead = null
        streamGone = false
        streamJob?.cancel()
        streamJob = null
    }

    private fun readStreamNow() {
        val src = source ?: return
        val (vhost, stream) = chosenStream ?: return
        streamJob?.cancel()
        if (!canRun() || read == null || listEmpty()) return
        streamJob = scope.launch { askStream(src, vhost, stream) }
    }

    private suspend fun askStream(src: StreamSource, vhost: String, stream: String) {
        val answer = ask(src) { src.access.streamClients(vhost, stream) } ?: return
        // A late answer of a stream that is no longer the chosen one is dropped.
        if (chosenStream != vhost to stream) return
        when (answer) {
            is AccessResult.Loaded -> {
                streamRead = answer.value
                streamGone = false
                render()
            }
            AccessResult.NoManagementTag -> unreadable("HTTP 401")
            AccessResult.NotAuthorised -> refused()
            AccessResult.NotFound -> {
                streamRead = null
                streamGone = true
                render()
            }
            is AccessResult.Unexpected -> unreadable(answer.reason)
            else -> Unit
        }
    }

    // The Empty screen of M10-06: no connection at all, so there is nothing to ask a stream about and nothing to show for it.
    private fun listEmpty(): Boolean = read?.let { it.total == 0 && it.connections.isEmpty() } ?: false

    private suspend fun <T> ask(src: StreamSource, call: suspend () -> AccessResult<T>): AccessResult<T>? =
        askAccess(loop, active, src, onNotOffered = {
            stopReading()
            clearData()
            gatewayRefused = true
            render()
        }, call)

    // Only whoami decides the lock; what was shown may be stale, so it goes.
    private fun lock() {
        clearData()
        locked = true
        render()
    }

    private fun refused() {
        if (!banners.refused(hasData = read != null)) failure = Failure(AccessTexts.SIGN_IN_REFUSED, AccessTexts.SIGN_IN_REFUSED)
        render()
    }

    private fun unreadable(reason: String) {
        if (!banners.unreadable(hasData = read != null, banner = "${ClientsTexts.READ_ERROR} ${AccessTexts.brokerText(reason)}.")) {
            failure = Failure(reason, ClientsTexts.READ_ERROR)
        }
        render()
    }

    // --- rendering -----------------------------------------------------------------------------------

    private fun screen(): ClientsScreen {
        val current = link
        val data = read
        return when {
            !everShown -> ClientsScreen.NotConnected
            current is LinkState.Failed -> if (data != null) loadedOrEmpty(data) else ClientsScreen.Failed(current.reason)
            current is LinkState.Disconnected || !offered() -> ClientsScreen.NotConnected
            current is LinkState.Connecting || source == null -> ClientsScreen.Connecting
            locked -> ClientsScreen.Locked
            data != null -> loadedOrEmpty(data)
            failure != null -> ClientsScreen.Failed(failure?.reason.orEmpty())
            else -> ClientsScreen.Loading
        }
    }

    private fun loadedOrEmpty(data: Read): ClientsScreen = if (data.total == 0 && data.connections.isEmpty()) ClientsScreen.Empty else ClientsScreen.Loaded

    private fun render() {
        val screen = screen()
        val data = read
        _updatedAt.value = banners.lastSuccessMillis
        val withData = data != null && (screen is ClientsScreen.Loaded || screen is ClientsScreen.Empty)
        _state.value = if (withData && data != null) present(screen, data) else bare(screen)
    }

    private fun present(screen: ClientsScreen, data: Read): ClientsState {
        val consumers = data.consumers
        val byUser = mode == ClientsMode.ByUser
        val groups = if (byUser) ClientsPresenter.groups(data.connections, consumers?.items.orEmpty(), userFilter, expanded, opened) else emptyList()
        val own = "management" in data.tags && data.tags.none { it in BROKER_WIDE_TAGS }
        val empty = screen is ClientsScreen.Empty
        val target = chosenStream?.takeIf { !byUser && !empty }
        val streamHidden = if (target != null) (streamRead as? StreamClientsRead.Rows)?.hidden ?: 0 else 0
        val hidden = data.hidden + streamHidden
        return ClientsState(
            screen = screen,
            message = if (empty) ClientsTexts.EMPTY else null,
            detail = if (empty) ClientsTexts.EMPTY_DETAIL else null,
            readOnlyNote = AccessTexts.READ_ONLY_NOTE,
            mode = mode,
            userFilter = userFilter,
            groups = groups,
            totalLine = if (empty) null else ClientsTexts.total(data.total),
            readingLine = progress?.let { (done, of) -> ClientsTexts.reading(done, of) },
            sharedNameNotice = if (groups.isNotEmpty()) ClientsTexts.SHARED_NAME_NOTICE else null,
            visibilityNotice = if (own) StreamClientsTexts.OWN_CONNECTIONS_NOTICE else null,
            hiddenNotice = if (hidden > 0) ClientsTexts.hidden(hidden) else null,
            readCutNotice = if (data.cut) ClientsTexts.pagesCut(data.connections.size, data.total) else null,
            consumersCutNotice = consumers?.takeIf { it.cut }?.let { ClientsTexts.consumersCut(it.items.size, it.total) },
            queue = chosen?.takeIf { !byUser }?.let { (vhost, name) ->
                QueueView(
                    vhost = vhost,
                    name = name,
                    consumers = ClientsPresenter.consumerRows(consumers?.items.orEmpty(), vhost, name, userFilter),
                    publishers = publishers?.let { ClientsPresenter.publishers(it, userFilter) } ?: PublishersView.Loading,
                )
            },
            stream = target?.let { (vhost, name) -> StreamTargetView(vhost, name, streamView()) },
            mqtt = if (byUser && !empty) ClientsPresenter.mqttClients(data.connections, userFilter) else emptyList(),
            action = if (needsRetry()) AccessTexts.RETRY else null,
            stale = banners.stale,
            connectionBanner = banners.connection,
            refusalBanner = banners.refusal,
            readErrorBanner = banners.readError,
            notEncrypted = notEncrypted(),
        )
    }

    private fun streamView(): StreamClientsView = if (streamGone) StreamClientsView.Gone(StreamClientsTexts.STREAM_GONE) else when (val answer = streamRead) {
        null -> StreamClientsView.Loading
        StreamClientsRead.PluginMissing -> StreamClientsView.PluginMissing(StreamClientsTexts.PLUGIN_MISSING)
        is StreamClientsRead.Rows -> ClientsPresenter.streamRows(answer, userFilter)
    }

    private fun bare(screen: ClientsScreen): ClientsState = ClientsState(
        screen = screen,
        message = when (screen) {
            ClientsScreen.NotConnected -> AccessTexts.NOT_CONNECTED
            ClientsScreen.Connecting -> AccessTexts.CONNECTING
            ClientsScreen.Loading -> ClientsTexts.LOADING
            ClientsScreen.Locked -> ClientsTexts.LOCKED_TITLE
            is ClientsScreen.Failed -> failure?.message ?: screen.reason
            else -> null
        },
        detail = when {
            screen is ClientsScreen.Locked -> ClientsTexts.LOCKED_DETAIL
            screen is ClientsScreen.Failed && failure != null -> AccessTexts.brokerText(screen.reason).takeIf { screen.reason != failure?.message }
            else -> null
        },
        readOnlyNote = if (screen is ClientsScreen.Loading) AccessTexts.READ_ONLY_NOTE else null,
        mode = mode,
        userFilter = userFilter,
        action = if (link is LinkState.Failed || screen is ClientsScreen.Failed) AccessTexts.RETRY else null,
        notEncrypted = if (link is LinkState.Disconnected) null else notEncrypted(),
    )

    private fun needsRetry(): Boolean = link is LinkState.Failed || banners.stale || banners.any

    private fun notEncrypted(): String? = notEncryptedNote(context.value)

    private companion object {
        /** Tags that let a user read connections at all (spec "Access view", S-H). */
        val SEEING_TAGS: Set<String> = setOf("administrator", "monitoring", "management")

        /** Tags that show the whole broker; `management` alone sees its own user name only. */
        val BROKER_WIDE_TAGS: Set<String> = setOf("administrator", "monitoring")
    }
}
