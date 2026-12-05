package dev.caerbannog.core.connections

import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.streams.RefreshInterval
import dev.caerbannog.core.streams.RefreshTarget
import dev.caerbannog.core.streams.StreamListViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which icon the chip or a popup row shows (M10-10: KeyOff for Token expired, Block for Sign-in refused, as drawn in Main.dc.html). Icon and text are always both there; colour is never the only signal. */
enum class ChipIcon { LinkOff, Sync, Link, Error, KeyOff, Block }

/** The five chip states of the table in "Connection control" (a sealed type, not boolean flags). */
sealed interface ChipState {
    data object NoConnection : ChipState
    data object Connecting : ChipState
    data object Connected : ChipState
    data object Failed : ChipState
    data object Disconnected : ChipState
}

/** The one action of a popup row. */
sealed interface RowAction {
    data object Connect : RowAction
    data object Disconnect : RowAction
    data object Retry : RowAction
    data object None : RowAction
}

/**
 * The closed chip. [text] is the connection name, or "No connection". [stateText] is the visible state word next to the
 * name, only for [ChipState.Disconnected] ("Disconnected"), otherwise null. [pill] is null when hidden. [tooltip] is the
 * failure reason or the settings-changed note, otherwise null.
 */
data class ConnectionChipState(
    val kind: ChipState,
    val icon: ChipIcon,
    val text: String,
    val stateText: String?,
    val pill: PermissionPill?,
    val tooltip: String?,
    val accessibleLabel: String,
    val errorBorder: Boolean,
    /**
     * M2-14 the current profile has TLS off. The chip then shows [ConnectionNotes.NOT_ENCRYPTED]
     * in EVERY state of that profile (decision O1) and the accessible label ends its state part with ", Not encrypted"
     * (`Connection dev-local, Connected, can change topology, Not encrypted. Open connection menu`). "No connection" has no profile,
     * so it never shows the warning.
     */
    val notEncrypted: Boolean = false,
    /**
     * M10-10 (M10-10): the red reason pill of the chip (mockup `Main.dc.html` frames 1 to 4), only for a Failed link
     * whose reason is [ConnectionFailureReason.TOKEN_EXPIRED], [ConnectionFailureReason.SIGN_IN_REFUSED] or [ConnectionFailureReason.CREDENTIALS_REFUSED]
     * (the reason text itself); null otherwise (other failures keep the tooltip only, as today). The accessible label then reads
     * `Connection prod-eu, Token expired. Open connection menu` (with `, Not encrypted` before the full stop on a plain profile).
     */
    val reasonPill: String? = null,
)

/** One saved profile in the popup. [stateText] is "Connected", "Disconnected", "Connecting" or "Failed: <reason>". */
data class ConnectionRowState(
    val name: String,
    val icon: ChipIcon,
    val stateText: String,
    val action: RowAction,
    val current: Boolean,
    /** The settings-changed note of a Disconnected row, otherwise null. */
    val note: String? = null,
    /** M2-14 the profile of this row has TLS off; the row shows [ConnectionNotes.NOT_ENCRYPTED] in every state. */
    val notEncrypted: Boolean = false,
    /** M8-06c: true only for the current row while its link is Connected and its session status is `Done(MigrationSource)`. */
    val offersMigration: Boolean = false,
    /**
     * M10-10: the sentence under the state text of a Failed row: [ConnectionNotes.TOKEN_EXPIRED_DETAIL] for Token expired,
     * [ConnectionNotes.SIGN_IN_REFUSED_DETAIL] for Sign-in refused, null for every other state (Credentials were refused has no detail).
     */
    val detail: String? = null,
)

/**
 * M10-10: the one line of the connection panel (profile card) for [link]: "Token expired" for that reason (no "Failed:" prefix),
 * "Failed: <reason>" for every other Failed link (Sign-in refused, Credentials were refused, ...), null for Connecting, Connected and Disconnected.
 * Pure, so the screen and the tests cannot drift. Never contains a password or a token.
 */
fun connectionPanelLine(link: LinkState): String? = when {
    link !is LinkState.Failed -> null
    link.reason == ConnectionFailureReason.TOKEN_EXPIRED -> link.reason
    else -> "${ConnectionControlTexts.FAILED}: ${link.reason}"
}

// The reasons the chip names in a pill (frames 1 to 4 of the mockup); every other failure keeps the tooltip only, as before.
private val namedRefusals: Set<String> = setOf(
    ConnectionFailureReason.TOKEN_EXPIRED,
    ConnectionFailureReason.SIGN_IN_REFUSED,
    ConnectionFailureReason.CREDENTIALS_REFUSED,
)

private fun LinkState.namedRefusal(): String? = (this as? LinkState.Failed)?.reason?.takeIf { it in namedRefusals }

/** "Stream list refresh" section. [note] is "Connect to refresh", "Not loaded yet" or "Updated N s ago". */
data class RefreshSectionState(
    val selected: RefreshInterval,
    val enabled: Boolean,
    val note: String,
)

data class ConnectionControlState(
    val chip: ConnectionChipState,
    val rows: List<ConnectionRowState>,
    /** Set (to "No saved connections") when there is no saved profile; the popup then offers "New connection". */
    val emptyText: String?,
    val refresh: RefreshSectionState,
)

/** Events out of the chip and its popup. Every one is asynchronous: the effect shows in the state after the scope ran it. */
interface ConnectionControlEvents {
    fun connect(name: String)
    fun disconnect(name: String)
    fun retry(name: String)
    fun setRefreshInterval(interval: RefreshInterval)
    fun refreshNow()
    /** "Manage connections" and "New connection": opens the Connections screen. */
    fun openConnections()

    /** M8-06c: "Migrate from 3.x" of a connected 3.x row. Default no-op, so other implementations need no change. */
    fun openMigrateFromThree() {}
}

/** Texts of the chip and its popup, one place (tests assert the literals). */
object ConnectionControlTexts {
    const val NO_CONNECTION: String = "No connection"
    const val NO_SAVED_CONNECTIONS: String = "No saved connections"
    const val NEW_CONNECTION: String = "New connection"
    const val SECTION_CONNECTIONS: String = "Connections"
    const val SECTION_REFRESH: String = "Stream list refresh"
    const val REFRESH_EVERY: String = "Refresh every"
    const val REFRESH_NOW: String = "Refresh now"
    const val CONNECT_TO_REFRESH: String = "Connect to refresh"
    const val NOT_LOADED_YET: String = "Not loaded yet"
    const val MANAGE_CONNECTIONS: String = "Manage connections"
    const val CONNECTED: String = "Connected"
    const val CONNECTING: String = "Connecting"
    const val DISCONNECTED: String = "Disconnected"
    const val FAILED: String = "Failed"
    const val CONNECT: String = "Connect"
    const val DISCONNECT: String = "Disconnect"
    const val RETRY: String = "Retry"
    const val OPEN_MENU: String = "Open connection menu"
    const val MIGRATE_FROM_3X: String = "Migrate from 3.x"
}

/**
 * The pure rule of the chip and the popup (no clock of its own, no scope): [current] is the session's current connection
 * (name and permission status), [link] the state of [ActiveConnection], [updatedAtMillis] and [nowMillis] give "Updated N s ago".
 * A link state about another profile than the row's counts as Disconnected for that row (only the held connection has a
 * state; a profile that failed keeps its failure only while it is the current one).
 */
fun connectionControlState(
    profiles: List<ConnectionProfile>,
    current: CurrentConnection?,
    link: LinkState,
    refreshInterval: RefreshInterval,
    updatedAtMillis: Long?,
    nowMillis: Long,
): ConnectionControlState {
    // Only the current connection can have a state other than Disconnected.
    val currentLink: LinkState? = current?.let { link.takeIf { l -> l.name == it.name } ?: LinkState.Disconnected(it.name) }
    return ConnectionControlState(
        chip = chipOf(current, currentLink, notEncrypted = profiles.firstOrNull { it.name == current?.name }?.tls == false),
        rows = profiles.map {
            val isCurrent = it.name == current?.name
            rowOf(it.name, isCurrent, if (isCurrent) currentLink else null).copy(
                notEncrypted = !it.tls,
                offersMigration = isCurrent && currentLink is LinkState.Connected && current.status.isMigrationSource(),
            )
        },
        emptyText = ConnectionControlTexts.NO_SAVED_CONNECTIONS.takeIf { profiles.isEmpty() },
        refresh = refreshOf(currentLink, refreshInterval, updatedAtMillis, nowMillis),
    )
}

private fun chipOf(current: CurrentConnection?, link: LinkState?, notEncrypted: Boolean): ConnectionChipState {
    if (current == null || link == null) {
        return ConnectionChipState(
            kind = ChipState.NoConnection,
            icon = ChipIcon.LinkOff,
            text = ConnectionControlTexts.NO_CONNECTION,
            stateText = null,
            pill = null,
            tooltip = null,
            accessibleLabel = "${ConnectionControlTexts.NO_CONNECTION}. ${ConnectionControlTexts.OPEN_MENU}",
            errorBorder = false,
        )
    }
    val kind = when (link) {
        is LinkState.Connecting -> ChipState.Connecting
        is LinkState.Connected -> ChipState.Connected
        is LinkState.Failed -> ChipState.Failed
        is LinkState.Disconnected -> ChipState.Disconnected
    }
    // The pill is the permission of a connection that is up or coming up, once its check answered.
    val pill = (current.status as? PermissionCheckStatus.Done)
        ?.takeIf { kind == ChipState.Connecting || kind == ChipState.Connected }
        ?.let { permissionPill(it) }
    val reasonPill = link.namedRefusal()
    val word = reasonPill ?: stateWord(kind)
    val permission = pill?.let { ", " + it.text.replaceFirstChar { c -> c.lowercase() } }.orEmpty()
    val warning = if (notEncrypted) ", ${ConnectionNotes.NOT_ENCRYPTED}" else ""
    return ConnectionChipState(
        kind = kind,
        icon = reasonIcon(reasonPill) ?: iconOf(kind),
        text = current.name,
        stateText = ConnectionControlTexts.DISCONNECTED.takeIf { kind == ChipState.Disconnected },
        pill = pill,
        tooltip = when (link) {
            is LinkState.Failed -> link.reason
            is LinkState.Disconnected -> link.note
            else -> null
        },
        accessibleLabel = "Connection ${current.name}, $word$permission$warning. ${ConnectionControlTexts.OPEN_MENU}",
        errorBorder = kind == ChipState.Failed,
        notEncrypted = notEncrypted,
        reasonPill = reasonPill,
    )
}

// Frame 1: key_off, frame 3: block, frame 4 keeps the existing error icon (null here, so iconOf answers).
private fun reasonIcon(reason: String?): ChipIcon? = when (reason) {
    ConnectionFailureReason.TOKEN_EXPIRED -> ChipIcon.KeyOff
    ConnectionFailureReason.SIGN_IN_REFUSED -> ChipIcon.Block
    else -> null
}

private fun rowOf(name: String, current: Boolean, link: LinkState?): ConnectionRowState = when (link) {
    is LinkState.Connected -> ConnectionRowState(name, ChipIcon.Link, ConnectionControlTexts.CONNECTED, RowAction.Disconnect, current)
    is LinkState.Connecting -> ConnectionRowState(name, ChipIcon.Sync, ConnectionControlTexts.CONNECTING, RowAction.None, current)
    is LinkState.Failed -> failedRow(name, link.reason, current)
    is LinkState.Disconnected ->
        ConnectionRowState(name, ChipIcon.LinkOff, ConnectionControlTexts.DISCONNECTED, RowAction.Connect, current, link.note)
    null -> ConnectionRowState(name, ChipIcon.LinkOff, ConnectionControlTexts.DISCONNECTED, RowAction.Connect, current)
}

// Token expired and Sign-in refused are named states (bare text, an icon of their own, a sentence); every other reason keeps "Failed: <reason>".
private fun failedRow(name: String, reason: String, current: Boolean): ConnectionRowState = when (reason) {
    ConnectionFailureReason.TOKEN_EXPIRED ->
        ConnectionRowState(name, ChipIcon.KeyOff, reason, RowAction.Retry, current, detail = ConnectionNotes.TOKEN_EXPIRED_DETAIL)
    ConnectionFailureReason.SIGN_IN_REFUSED ->
        ConnectionRowState(name, ChipIcon.Block, reason, RowAction.Retry, current, detail = ConnectionNotes.SIGN_IN_REFUSED_DETAIL)
    else -> ConnectionRowState(name, ChipIcon.Error, "${ConnectionControlTexts.FAILED}: $reason", RowAction.Retry, current)
}

private fun refreshOf(link: LinkState?, interval: RefreshInterval, updatedAtMillis: Long?, nowMillis: Long): RefreshSectionState =
    if (link is LinkState.Connected) {
        val note = updatedAtMillis?.let { "Updated ${(nowMillis - it).coerceAtLeast(0) / MILLIS_PER_SECOND} s ago" }
            ?: ConnectionControlTexts.NOT_LOADED_YET
        RefreshSectionState(interval, enabled = true, note = note)
    } else {
        RefreshSectionState(interval, enabled = false, note = ConnectionControlTexts.CONNECT_TO_REFRESH)
    }

private fun stateWord(kind: ChipState): String = when (kind) {
    ChipState.Connecting -> ConnectionControlTexts.CONNECTING
    ChipState.Connected -> ConnectionControlTexts.CONNECTED
    ChipState.Failed -> ConnectionControlTexts.FAILED
    ChipState.Disconnected, ChipState.NoConnection -> ConnectionControlTexts.DISCONNECTED
}

private fun iconOf(kind: ChipState): ChipIcon = when (kind) {
    ChipState.Connecting -> ChipIcon.Sync
    ChipState.Connected -> ChipIcon.Link
    ChipState.Failed -> ChipIcon.Error
    ChipState.Disconnected, ChipState.NoConnection -> ChipIcon.LinkOff
}

private const val MILLIS_PER_SECOND: Long = 1000

/**
 * Follows the connections, the held connection and the stream list, and turns them into [state]; the events call the existing
 * view models (Connect on another profile disconnects the held one by the `ActiveConnection` rule, no new logic).
 * [tick] recomputes the state with the clock (the UI calls it once a second while the app bar is shown), so "Updated N s ago" ages.
 * Every event hops onto [scope]; read results from [state].
 */
class ConnectionControlModel(
    private val connections: ConnectionsViewModel,
    private val active: ActiveConnection,
    private val streamList: StreamListViewModel,
    private val scope: CoroutineScope,
    private val clock: RefreshClock,
    private val onOpenConnections: () -> Unit,
    /** The screen on show (list or tab): its age and its Refresh now drive the control. Null: the stream list (M2-05 behaviour). */
    shownTarget: StateFlow<RefreshTarget>? = null,
    /** M8-06c: where "Migrate from 3.x" of the popup leads (desktopApp: the screen with the live source selected). */
    private val onOpenMigrateFromThree: () -> Unit = {},
) : ConnectionControlEvents, AutoCloseable {
    // Problem solved: the control must age and refresh whichever screen is shown, without a flag per screen (M2-06 brief item 6).
    private val target: StateFlow<RefreshTarget> = shownTarget ?: MutableStateFlow(streamList)
    private val ticks = MutableStateFlow(0L)
    private val _state = MutableStateFlow(compute())

    /** What the chip and the popup show. */
    val state: StateFlow<ConnectionControlState> = _state.asStateFlow()

    // Problem solved: three independent sources (profiles and session, link, stream list) and the clock feed one derived value.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val following: Job = scope.launch {
        combine(connections.state, active.state, streamList.state, target.flatMapLatest { it.updatedAtMillis }, ticks) { _, _, _, _, _ -> Unit }
            .collect { _state.value = compute() }
    }

    private fun compute(): ConnectionControlState {
        val shown = connections.state.value
        return connectionControlState(
            profiles = shown.profiles,
            current = shown.currentConnection,
            link = active.state.value,
            refreshInterval = streamList.state.value.refreshInterval,
            updatedAtMillis = target.value.updatedAtMillis.value,
            nowMillis = clock.nowMillis(),
        )
    }

    /** Recomputes the state with the clock; the UI ticker calls it once a second. Makes no broker call. */
    fun tick() {
        ticks.update { it + 1 }
    }

    override fun connect(name: String) {
        scope.launch { connections.connect(name) }
    }

    override fun disconnect(name: String) {
        scope.launch { if (active.state.value.name == name) active.disconnect() }
    }

    override fun retry(name: String) {
        scope.launch { connections.connect(name) }
    }

    override fun setRefreshInterval(interval: RefreshInterval) = streamList.setRefreshInterval(interval)

    override fun refreshNow() = target.value.refreshNow()

    override fun openConnections() {
        scope.launch { onOpenConnections() }
    }

    override fun openMigrateFromThree() {
        scope.launch { onOpenMigrateFromThree() }
    }

    override fun close() {
        following.cancel()
    }
}
