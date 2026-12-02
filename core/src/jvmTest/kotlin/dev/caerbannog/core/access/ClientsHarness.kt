package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.Harness
import dev.caerbannog.core.connections.fakes.FakeAppSettings
import dev.caerbannog.core.streams.DEFAULT_REFRESH
import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.streams.RefreshInterval
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/**
 * M10-06 part A step 2: shared set-up of the Clients view model tests. Fakes only, VIRTUAL time, no sleeps.
 *
 * CONTRACT USED (test developer; brief docs/tasks/M10-06-clients-connections-channels-consumers.md): `ClientsViewModel(active, settings, scope, clock, reconnect, context, heldSecret)` with
 * `state: StateFlow<ClientsState>`, `setShown`, `refreshNow`, `retry`, `setUserFilter`, `toggleUser`, `openConnection`, `chooseQueue`, `showUsers`, `close`;
 * `AccessGateway.connections(page)/consumers()/queuePublishers()`; `FakeAccessGateway.addConnection/addConnections/addConsumer/bind/publishesTo/detailedRates`.
 *
 * Default world: the held connection "prod-eu" (virtual host "/orders", TLS on). The connection user is "ops-admin" with the tags `administrator` and `monitoring`; the broker has no connection.
 * One load of the tab asks, in this order: "whoami", "connections:1" .. "connections:N", "consumers" (and "queue-publishers:<vhost>/<queue>" in the queue mode).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ClientsHarness(
    val test: TestScope,
    refresh: RefreshInterval = DEFAULT_REFRESH,
    tls: Boolean = true,
) {
    val h = Harness()
    val access: FakeAccessGateway = h.gateway.accessOf("prod-eu")
    val settings = FakeAppSettings(refresh)
    val reconnects = mutableListOf<String>()
    val profile: ConnectionProfile = h.prod.copy(virtualHost = "/orders", tls = tls)
    val context = MutableStateFlow<AccessContext?>(AccessContext(profile))

    val vm = ClientsViewModel(
        active = h.active,
        settings = settings,
        scope = test.backgroundScope,
        clock = RefreshClock { test.testScheduler.currentTime },
        reconnect = { name ->
            reconnects += name
            h.active.connect(profile)
        },
        context = context,
        heldSecret = { access.heldSecret },
    )

    val state: ClientsState get() = vm.state.value

    init {
        access.user = "ops-admin"
        access.tags = listOf("administrator", "monitoring")
        access.internalUser = true
    }

    fun settle() = test.runCurrent()

    fun pass(seconds: Int) {
        test.advanceTimeBy(seconds * 1000L)
        test.runCurrent()
    }

    suspend fun connect() {
        h.active.connect(profile)
        context.value = AccessContext(profile)
        settle()
    }

    /** Connected and the tab shown: the first load is done unless a call is held. */
    suspend fun open() {
        connect()
        vm.setShown(true)
        settle()
    }

    /** The connection user, as whoami reports it, with [tags]. */
    fun connectionUser(name: String, vararg tags: String) {
        access.user = name
        access.tags = tags.toList()
    }

    fun requests(): List<String> = synchronized(access.requests) { access.requests.toList() }

    fun forgetRequests() = synchronized(access.requests) { access.requests.clear() }

    fun count(call: String): Int = requests().count { it == call || it.startsWith("$call:") }

    /** Every text the state of the tab holds. */
    fun shown(): String = state.toDisplayText()

    fun group(user: String): UserGroupView? = state.groups.firstOrNull { it.user == user }

    /** The group of [user], or an assertion failure that says what the screen was (never a NullPointerException). */
    fun requireGroup(user: String): UserGroupView =
        group(user) ?: throw AssertionError("expected a group for \"$user\" but the tab shows ${state.groups.map { it.user }} (screen ${state.screen})")
}
