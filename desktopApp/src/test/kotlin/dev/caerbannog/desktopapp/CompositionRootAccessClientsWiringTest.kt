package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsScreen
import dev.caerbannog.core.access.OAuthPlugin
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
 * M10-06 part B step 2 (test developer): the Clients tab in the composition root. Same safety and style as `CompositionRootSignInWiringTest` (temp folder, in-memory secrets, fake gateway of
 * core-testing, queue dispatcher with `runAll()`; never `~/.caerbannog`, never the keychain, no broker).
 *
 * Contract: `AppComposition.clients: ClientsViewModel` on the same scope and `accessContext` flow as `access`, `permissions` and `signIn` (no held secret is passed: the gateway guards);
 * `AppComposition.clientsEvents: ClientsEventsAdapter` maps all eight events of `ClientsEvents` onto it; `AccessRefreshTarget` takes the FOURTH view model (`refreshNow` calls all four, the age is the
 * newest `updatedAtMillis` of the four); `close()` closes it. RED until step 3 (today the adapter is a stub that does nothing and the target ignores `clients`). The close test is a guard that nothing
 * reaches a broker after `close()` (the view model's own `close()` is queued on the cancelled scope, so only the effect is observable; that `AppComposition.close()` calls `clients.close()` is checked by
 * reading). Not tested here (needs a window): that `AccessWindowContent` in `Main.kt` collects `clients.state` and passes `clients`, `clientsEvents` and the queue options (by reading in the review).
 */
class CompositionRootAccessClientsWiringTest {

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
        gateway.accessOf("uat-eu").apply { user = "jdoe"; tags = listOf("administrator"); internalUser = false; listedVhosts = listOf("/orders"); plugins = OAuthPlugin.Loaded; addConnections("svc-orders", 3) }
        gateway.accessOf("prod-eu").apply { user = "ops"; tags = listOf("monitoring"); internalUser = true; listedVhosts = listOf("/"); plugins = OAuthPlugin.NotLoaded }
    }

    private fun AppComposition.connect(queue: QueueDispatcher, name: String = "uat-eu") {
        control.connect(name)
        queue.runAll()
        assertEquals(LinkState.Connected(name), active.state.value, "precondition: connected")
    }

    private fun calls(profile: String, call: String) = gateway.accessOf(profile).requests.let { synchronized(it) { it.count { c -> c == call || c.startsWith("$call:") } } }

    @Test
    fun `the tab asks nothing until it is shown`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            queue.runAll()
            assertEquals(0, calls("uat-eu", "connections"))
            assertEquals(0, calls("uat-eu", "consumers"))
            assertEquals(0, calls("uat-eu", "whoami"))
        } finally {
            c.close()
        }
    }

    @Test
    fun `showing the tab reads the connections and the consumers of the connected broker, by user`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clients.setShown(true)
            queue.runAll()
            val state = c.clients.state.value
            assertEquals(ClientsScreen.Loaded, state.screen, "state: $state")
            assertEquals(listOf("svc-orders"), state.groups.map { it.user })
            assertEquals(1, calls("uat-eu", "connections"))
            assertEquals(1, calls("uat-eu", "consumers"))
        } finally {
            c.close()
        }
    }

    @Test
    fun `Refresh now in the control reaches the Clients view model while its tab is shown`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clients.setShown(true)
            queue.runAll()
            assertEquals(1, calls("uat-eu", "connections"), "precondition: the first read")

            c.control.refreshNow()
            queue.runAll()

            assertEquals(2, calls("uat-eu", "connections"), "Refresh now must reach the Clients tab through the Access target")
        } finally {
            c.close()
        }
    }

    @Test
    fun `Refresh now reaches only the tab that is shown, the Clients view model ignores it while its tab is not selected`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.accessEvents.setShown(true)
            queue.runAll()

            c.control.refreshNow()
            queue.runAll()

            assertEquals(0, calls("uat-eu", "connections"), "the Clients tab is not shown and must not read the connections")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the age of the Access target includes the Clients tab, so the Clients tab alone gives it`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clients.setShown(true)
            queue.runAll()

            val clientsAge = c.clients.updatedAtMillis.value
            assertNotNull(clientsAge, "the Clients tab has read")
            assertEquals(clientsAge, c.accessTarget.updatedAtMillis.value, "the target's age must include the Clients view model")
            c.control.tick()
            queue.runAll()
            val note = c.control.state.value.refresh.note
            assertNotNull(note)
            assertTrue(note.startsWith("Updated "), "Updated N s ago must come from the Clients tab's last read: $note")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the events adapter maps all eight events onto the view model`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            val access = gateway.accessOf("uat-eu")
            access.addConnections("svc-events", 1)
            c.clientsEvents.setShown(true)
            queue.runAll()
            assertEquals(ClientsScreen.Loaded, c.clients.state.value.screen, "setShown(true) must start the read: ${c.clients.state.value}")

            c.clientsEvents.setUserFilter("events")
            queue.runAll()
            assertEquals(listOf("svc-events"), c.clients.state.value.groups.map { it.user }, "setUserFilter")
            assertEquals("events", c.clients.state.value.userFilter)
            c.clientsEvents.setUserFilter("")

            c.clientsEvents.toggleUser("svc-events")
            queue.runAll()
            val opened = c.clients.state.value.groups.single { it.user == "svc-events" }
            assertTrue(opened.expanded && opened.rows.size == 1, "toggleUser must expand the group: $opened")
            c.clientsEvents.openConnection(opened.rows.single().connection.name)
            queue.runAll()
            assertNotNull(c.clients.state.value.groups.single { it.user == "svc-events" }.rows.single().details, "openConnection must open the details")

            c.clientsEvents.chooseQueue("/", "orders")
            queue.runAll()
            assertEquals(ClientsMode.Queue, c.clients.state.value.mode, "chooseQueue")
            assertEquals(1, calls("uat-eu", "queue-publishers"), "chooseQueue reads the publishers once")
            c.clientsEvents.showUsers()
            queue.runAll()
            assertEquals(ClientsMode.ByUser, c.clients.state.value.mode, "showUsers")

            val reads = calls("uat-eu", "connections")
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(reads + 1, calls("uat-eu", "connections"), "refreshNow must read again")

            access.connectionsFailure = AccessResult.Unexpected("HTTP 500")
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertNotNull(c.clients.state.value.readErrorBanner, "precondition for retry: ${c.clients.state.value}")
            access.connectionsFailure = null
            c.clientsEvents.retry()
            queue.runAll()
            assertEquals(null, c.clients.state.value.readErrorBanner, "retry must read again")

            c.clientsEvents.setShown(false)
            val after = calls("uat-eu", "connections")
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(after, calls("uat-eu", "connections"), "a tab that is not shown reads nothing (D3)")
        } finally {
            c.close()
        }
    }

    @Test
    fun `closing the composition closes the Clients view model, a late show or refresh reaches no broker`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        c.connect(queue)
        c.clients.setShown(true)
        queue.runAll()
        val connections = calls("uat-eu", "connections")
        val consumers = calls("uat-eu", "consumers")

        c.close()
        c.clients.setShown(true)
        c.clients.refreshNow()
        queue.runAll()

        assertEquals(connections, calls("uat-eu", "connections"), "the broker was asked after the window closed")
        assertEquals(consumers, calls("uat-eu", "consumers"), "the consumers were asked after the window closed")
    }
}
