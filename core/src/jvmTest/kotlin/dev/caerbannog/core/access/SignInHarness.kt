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
 * M10-05 step 2: shared set-up of the Sign-in view model tests. Fakes only, VIRTUAL time, no sleeps.
 *
 * CONTRACT USED (test developer; brief docs/tasks/M10-05-sign-in-method-oauth2.md): `SignInViewModel(active, settings, scope, clock, reconnect, context, heldSecret)` with
 * `state: StateFlow<SignInState>`, `setShown`, `refreshNow`, `retry`, `close`; `AccessGateway.plugins()`; `FakeAccessGateway.plugins/pluginsFailure/requestedHosts`.
 *
 * Default world: the held connection "prod-eu" (virtual host "/orders", TLS on). The connection user is "ops-admin", an internal user with the tags `administrator`
 * and `monitoring`; the broker lists the virtual hosts `/`, `/orders`, `/billing`; the OAuth 2 plugin is not loaded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SignInHarness(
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

    val vm = SignInViewModel(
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

    val state: SignInState get() = vm.state.value

    init {
        access.user = "ops-admin"
        access.tags = listOf("administrator", "monitoring")
        access.internalUser = true
        access.listedVhosts = listOf("/", "/orders", "/billing")
        access.plugins = OAuthPlugin.NotLoaded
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

    /** The connection user becomes a token user (not an internal user) with [tags]. */
    fun tokenUser(name: String = "jdoe", vararg tags: String) {
        access.user = name
        access.tags = tags.toList()
        access.internalUser = false
    }

    fun requests(): List<String> = synchronized(access.requests) { access.requests.toList() }

    fun forgetRequests() = synchronized(access.requests) { access.requests.clear() }
}
