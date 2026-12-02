package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.streams.AppSettings
import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.streams.RefreshTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * M10-06 contract (test developer, COMPILE-ONLY STUB: nothing is read, the state never changes; built in step 3). The state holder of the Clients tab; same shape and rules as
 * [SignInViewModel] (every public method hops onto [scope]; own shown flag; shared `RefreshLoop`; shared [AccessBanners]; D2 stale; D3 nothing asked while not shown; AQ6 nothing
 * asked of a known 3.x broker). One load = `whoAmI()` (tags decide the visibility and the lock), then `connections(1..pageCount)` page by page (state updated after each page,
 * `readingLine` while more pages are due, never more than one call at a time), then `consumers()` once; nothing else (the broker channel list is never read; the Channels column is the sum
 * of the connections' `channels`). In [ClientsMode.Queue] each load also asks `queuePublishers()` for the chosen queue. Filters and expand/collapse are local: no request.
 *
 * @param heldSecret the held password as the connection holder has it, only given to the guard; never stored, never in a state.
 */
class ClientsViewModel(
    private val active: ActiveConnection,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val clock: RefreshClock,
    private val reconnect: suspend (String) -> Unit,
    private val context: StateFlow<AccessContext?>,
    private val heldSecret: () -> String? = { null },
) : AutoCloseable, RefreshTarget {
    private val _state = MutableStateFlow(ClientsState())
    val state: StateFlow<ClientsState> = _state.asStateFlow()
    private val _updatedAt = MutableStateFlow<Long?>(null)
    override val updatedAtMillis: StateFlow<Long?> = _updatedAt.asStateFlow()

    /** The Clients tab is shown or not; nothing is called while it is not. */
    fun setShown(shown: Boolean) = Unit

    override fun refreshNow() = Unit

    /** Failed link: connect again. Failed read: read again. */
    fun retry() = Unit

    /** The user filter (local, case-insensitive substring); applies to the groups and to the consumer and publisher rows of a chosen queue. */
    fun setUserFilter(text: String) = Unit

    /** Expands or collapses the group of [user] (local). */
    fun toggleUser(user: String) = Unit

    /** Opens the details of the connection with the broker name [name] (one at a time); null closes. Local. */
    fun openConnection(name: String?) = Unit

    /** [ClientsMode.Queue]: the consumers of [queue] in [vhost] from the consumer list, and its publishers (one `queuePublishers` call per load). */
    fun chooseQueue(vhost: String, queue: String) = Unit

    /** Back to [ClientsMode.ByUser]. */
    fun showUsers() = Unit

    override fun close() = Unit
}
