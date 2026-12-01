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
 * M10-05 contract (test developer, COMPILE-ONLY STUB: nothing is read, [state] never changes). State holder of the Sign-in tab, same shape and rules as
 * [PermissionsViewModel] (every public method hops onto [scope]; own shown flag; shared `RefreshLoop`; the shared banner rules; D2 stale; D3 nothing asked while not shown;
 * AQ6 nothing asked of a known 3.x broker). Reads, in this order: `whoAmI()`, `virtualHosts()`, and `plugins()` only after whoami and only when the tags contain `administrator`
 * or `monitoring` (otherwise no request at all; the plugin line is [PluginUnknown.NoTag]). It never reads permissions or users. A 401 or 403 on `plugins()` is
 * [PluginUnknown.NotReadable] and never a refusal banner or a failure; the user was read fine. Request names in `FakeAccessGateway.requests`: "whoami", "vhosts", "plugins".
 * Mapping to the state is [SignInPresenter].
 *
 * @param heldSecret the held password as the connection holder has it, per call, only for the guard (the same seam as `MatchPreviewViewModel`).
 */
class SignInViewModel(
    private val active: ActiveConnection,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val clock: RefreshClock,
    private val reconnect: suspend (String) -> Unit,
    private val context: StateFlow<AccessContext?>,
    private val heldSecret: () -> String? = { null },
) : AutoCloseable, RefreshTarget {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()
    private val _updatedAt = MutableStateFlow<Long?>(null)
    override val updatedAtMillis: StateFlow<Long?> = _updatedAt.asStateFlow()

    /** The Sign-in tab is shown or not; nothing is called while it is not. */
    fun setShown(shown: Boolean) = Unit

    override fun refreshNow() = Unit

    /** Failed link: connect again. Failed read: read again. */
    fun retry() = Unit

    override fun close() = Unit
}
