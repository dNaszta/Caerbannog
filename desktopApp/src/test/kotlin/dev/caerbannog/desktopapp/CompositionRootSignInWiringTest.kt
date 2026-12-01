package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.SignInScreen
import dev.caerbannog.core.connections.BrokerReachabilityChecker
import dev.caerbannog.core.connections.ConnectionCheckResult
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionProfileInput
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.PermissionCheckResult
import dev.caerbannog.core.connections.PermissionChecker
import dev.caerbannog.core.connections.SecretStore
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.datarabbit.JsonFileAppSettings
import dev.caerbannog.ui.appframe.AppDestination
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * M10-05 part 2 step 2 (test developer): the Sign-in tab in the composition root (brief item 10). Same safety and style as `CompositionRootClientsWiringTest` (temp folder,
 * in-memory secrets, fake gateway of core-testing, queue dispatcher with `runAll()`; never `~/.caerbannog`, never the keychain, no broker). The password below is a FAKE
 * JWT-shaped test value, not a credential; the fake gateway holds it through `setHeldSecret` (what the real holder gives through `heldSecret()`).
 *
 * Contract: `AppComposition.signIn: SignInViewModel` built with `heldSecret = active::heldSecret` (the seam of `matchPreview`; the UI never sees the secret), on the same
 * scope and `accessContext` flow as `access` and `permissions`; `AppComposition.signInEvents: SignInEventsAdapter` maps `setShown`, `refreshNow` and `retry` onto it;
 * `AccessRefreshTarget` takes the third view model (`refreshNow` calls all three, the age is the newest `updatedAtMillis` of the three); `close()` closes it.
 * The close test is a guard that nothing reaches a broker after `close()`; it also holds with the stub, because the scope cancel alone stops the view model (the view model's own
 * `close()` is queued on the cancelled scope, so it is not observable: as in `CompositionRootClientsWiringTest`; the call `signIn.close()` in `AppComposition.close()` is checked by reading).
 * Not tested here (needs a window): that `AccessWindowContent` collects `signIn.state` and passes `signIn` and `signInEvents` (by reading in the review).
 */
class CompositionRootSignInWiringTest {

    @TempDir
    lateinit var dir: File

    private class MapSecrets : SecretStore {
        private val map = mutableMapOf<String, String>()
        override fun store(profileName: String, password: String) { map[profileName] = password }
        override fun retrieve(profileName: String): String? = map[profileName]
        override fun delete(profileName: String) { map.remove(profileName) }
    }

    private object Reachable : BrokerReachabilityChecker {
        override suspend fun check(profile: ConnectionProfile) = ConnectionCheckResult.BothReachable
    }

    private object Permissive : PermissionChecker {
        override suspend fun check(profile: ConnectionProfile, password: String) = PermissionCheckResult.Checked(topologyUnlocked = true, publishingEnabled = true)
    }

    private class QueueDispatcher : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
        fun runAll() {
            while (true) (queue.poll() ?: return).run()
        }
    }

    private companion object {
        // Fake, JWT-shaped; never a real token.
        const val JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJqZG9lLWZha2UtdGVzdC10b2tlbiJ9.c2lnbmF0dXJlLW9mLXRoZS1mYWtlLXRva2Vu"
        const val OTHER_JWT = "eyJhbGciOiJFUzI1NiJ9.eyJzdWIiOiJvdGhlci1mYWtlLXRlc3QtdG9rZW4ifQ.b3RoZXItZmFrZS1zaWduYXR1cmUtdmFsdWU"
    }

    private fun windows(secret: String): List<String> = (0..secret.length - 7).map { secret.substring(it, it + 7) }

    private val gateway = FakeConnectionGateway()
    private val input = ConnectionProfileInput(name = "uat-eu", host = "localhost", virtualHost = "/", username = "svc", password = "not-a-real-secret")
    private val second = ConnectionProfileInput(name = "prod-eu", host = "localhost", virtualHost = "/", username = "svc", password = "not-a-real-secret")

    private fun compose(queue: QueueDispatcher) = createAppComposition(
        File(dir, "connections.json"), MapSecrets(), permissionChecker = Permissive, reachabilityChecker = Reachable, gateway = gateway,
        appSettings = JsonFileAppSettings(File(dir, "settings.json")), uiDispatcher = queue,
        navigation = AppNavigation(AppDestination.Access),
    ).also {
        it.viewModel.addConnection(input)
        it.viewModel.addConnection(second)
        gateway.accessOf("uat-eu").apply { user = "jdoe"; tags = listOf("administrator"); internalUser = false; listedVhosts = listOf("/orders"); plugins = OAuthPlugin.Loaded }
        gateway.accessOf("prod-eu").apply { user = "ops"; tags = listOf("monitoring"); internalUser = true; listedVhosts = listOf("/"); plugins = OAuthPlugin.NotLoaded }
    }

    private fun AppComposition.connect(queue: QueueDispatcher, name: String = "uat-eu") {
        control.connect(name)
        queue.runAll()
        assertEquals(LinkState.Connected(name), active.state.value, "precondition: connected")
    }

    private fun calls(profile: String, call: String) = gateway.accessOf(profile).requests.let { synchronized(it) { it.count { c -> c == call } } }

    @Test
    fun `the held password of the connection reaches the Sign-in view model, so a name or a host that embeds a window of it is hidden`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            gateway.setHeldSecret("uat-eu", JWT)
            gateway.accessOf("uat-eu").apply { user = "u-" + JWT.substring(12, 40); listedVhosts = listOf("/orders", "/v-" + JWT.substring(30, 60)) }
            c.connect(queue)
            c.signIn.setShown(true)
            queue.runAll()

            val state = c.signIn.state.value
            assertEquals(SignInScreen.Loaded, state.screen, "state: $state")
            assertEquals("hidden", state.user, "the user embeds a window of the held password: it must read hidden")
            assertEquals(listOf("administrator"), state.tags, "what holds no window of the secret is shown as is")
            val shown = state.toDisplayText()
            windows(JWT).forEach { w -> assertFalse(w in shown, "a window of the held password is on the Sign-in tab: $w") }
            assertFalse(JWT in state.toString(), "the state must not hold the password")
        } finally {
            c.close()
        }
    }

    @Test
    fun `without a held password nothing is hidden, so the guard test above is not vacuous`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            gateway.accessOf("uat-eu").user = "u-" + JWT.substring(12, 40)
            c.connect(queue)
            c.signIn.setShown(true)
            queue.runAll()
            assertEquals("u-" + JWT.substring(12, 40), c.signIn.state.value.user)
        } finally {
            c.close()
        }
    }

    @Test
    fun `after a connection switch the secret of the new connection is the one that counts, read per call`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            gateway.setHeldSecret("uat-eu", JWT)
            gateway.setHeldSecret("prod-eu", OTHER_JWT)
            gateway.accessOf("prod-eu").user = "p-" + OTHER_JWT.substring(14, 40)
            c.connect(queue)
            c.signIn.setShown(true)
            queue.runAll()
            c.control.connect("prod-eu")
            queue.runAll()

            val state = c.signIn.state.value
            assertEquals(SignInScreen.Loaded, state.screen, "state: $state")
            assertEquals("hidden", state.user, "the new connection's own password must be the one the guard gets")
            windows(OTHER_JWT).forEach { w -> assertFalse(w in state.toDisplayText(), "a window of the new connection's password is on the tab: $w") }
        } finally {
            c.close()
        }
    }

    @Test
    fun `the tab asks nothing until it is shown`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            queue.runAll()
            assertEquals(0, calls("uat-eu", "whoami"))
            assertEquals(0, calls("uat-eu", "plugins"))
        } finally {
            c.close()
        }
    }

    @Test
    fun `Refresh now in the control reaches the Sign-in view model while the Access screen shows it`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.signIn.setShown(true)
            queue.runAll()
            val whoami = calls("uat-eu", "whoami")
            val plugins = calls("uat-eu", "plugins")
            assertEquals(1, whoami, "precondition: the first read")

            c.control.refreshNow()
            queue.runAll()

            assertEquals(whoami + 1, calls("uat-eu", "whoami"), "Refresh now must reach the Sign-in tab through the Access target")
            assertEquals(plugins + 1, calls("uat-eu", "plugins"))
        } finally {
            c.close()
        }
    }

    @Test
    fun `Refresh now reaches only the tab that is shown, the Sign-in view model ignores it while its tab is not selected`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.accessEvents.setShown(true)
            queue.runAll()
            val whoami = calls("uat-eu", "whoami")

            c.control.refreshNow()
            queue.runAll()

            assertEquals(whoami + 1, calls("uat-eu", "whoami"), "only the Who am I tab is shown: one more whoami")
            assertEquals(0, calls("uat-eu", "plugins"), "the Sign-in tab is not shown and must not ask for the node list")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the age of the Access target is the newest read of the three, so the Sign-in tab alone gives it`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.signIn.setShown(true)
            queue.runAll()

            val signInAge = c.signIn.updatedAtMillis.value
            assertNotNull(signInAge, "the Sign-in tab has read")
            assertEquals(signInAge, c.accessTarget.updatedAtMillis.value, "the target's age must include the Sign-in view model")
            c.control.tick()
            queue.runAll()
            val note = c.control.state.value.refresh.note
            assertNotNull(note)
            assertTrue(note.startsWith("Updated "), "Updated N s ago must come from the Sign-in tab's last read: $note")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the events adapter maps shown, refresh and retry onto the view model`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            gateway.accessOf("uat-eu").whoamiFailure = AccessResult.Unexpected("HTTP 500")
            c.signInEvents.setShown(true)
            queue.runAll()
            assertTrue(c.signIn.state.value.screen is SignInScreen.Failed, "setShown(true) must start the read: ${c.signIn.state.value}")

            gateway.accessOf("uat-eu").whoamiFailure = null
            c.signInEvents.retry()
            queue.runAll()
            assertEquals(SignInScreen.Loaded, c.signIn.state.value.screen, "retry must read again: ${c.signIn.state.value}")

            val whoami = calls("uat-eu", "whoami")
            c.signInEvents.refreshNow()
            queue.runAll()
            assertEquals(whoami + 1, calls("uat-eu", "whoami"), "refreshNow must read again")

            c.signInEvents.setShown(false)
            c.signInEvents.refreshNow()
            queue.runAll()
            assertEquals(whoami + 1, calls("uat-eu", "whoami"), "a tab that is not shown reads nothing (D3)")
        } finally {
            c.close()
        }
    }

    @Test
    fun `closing the composition closes the Sign-in view model, a late show or refresh reaches no broker`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        c.connect(queue)
        c.signIn.setShown(true)
        queue.runAll()
        val whoami = calls("uat-eu", "whoami")
        val plugins = calls("uat-eu", "plugins")

        c.close()
        c.signIn.setShown(true)
        c.signIn.refreshNow()
        queue.runAll()

        assertEquals(whoami, calls("uat-eu", "whoami"), "the broker was asked after the window closed")
        assertEquals(plugins, calls("uat-eu", "plugins"), "the node list was asked after the window closed")
    }
}
