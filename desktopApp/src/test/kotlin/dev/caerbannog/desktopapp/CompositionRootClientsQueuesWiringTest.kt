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
 * M10-06 part B step 2 (test developer): the queue picker of the Clients tab in the composition root (ruling: the tab reads the queue names itself, `ClientsQueueLoader`; the old
 * `clientsQueueOptions(topology)` and its test are gone). Contract: `AppComposition.clientsQueueLoader` (on the stream scope, the held connection) and `ClientsEventsAdapter(clients, loader)`:
 * `queueModeChosen()` calls `loader.open()`; `showUsers()` and `setShown(false)` call `loader.stop()`; `refreshNow()` calls the view model's refresh AND `loader.refreshNow()`;
 * `AppComposition.close()` closes the loader. RED until step 3 (the adapter's `queueModeChosen` is a stub). Same safety as the other wiring tests (temp folder, fake gateway, no broker).
 */
class CompositionRootClientsQueuesWiringTest {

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
        gateway.topologyOf("uat-eu").apply { addQueue(mkRow("orders")); addQueue(mkRow("billing")); addStream("events") }
        gateway.accessOf("prod-eu").apply { user = "ops"; tags = listOf("monitoring"); internalUser = true; listedVhosts = listOf("/"); plugins = OAuthPlugin.NotLoaded }
    }

    private fun AppComposition.connect(queue: QueueDispatcher, name: String = "uat-eu") {
        control.connect(name)
        queue.runAll()
        assertEquals(LinkState.Connected(name), active.state.value, "precondition: connected")
    }

    private fun mkRow(name: String) = dev.caerbannog.core.topology.QueueRow(name, "/", "quorum", 0, 0, 0, null, emptyList(), emptyList(), null, "running")

    private fun queueCalls() = gateway.topologyOf("uat-eu").requests.let { synchronized(it) { it.filter { r -> r.startsWith("queues") } } }

    private fun calls(profile: String, call: String) = gateway.accessOf(profile).requests.let { synchronized(it) { it.count { c -> c == call || c.startsWith("$call:") } } }

    @Test
    fun `no queue name is read before the mode is chosen, not even with the tab shown`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            queue.runAll()
            assertEquals(emptyList(), queueCalls())
            assertEquals(emptyList(), c.clientsQueueLoader.options.value)
        } finally {
            c.close()
        }
    }

    @Test
    fun `choosing the queue mode reads the queues of the connection's virtual host, sorted, without streams`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            c.clientsEvents.queueModeChosen()
            queue.runAll()
            assertEquals(listOf("billing", "orders"), c.clientsQueueLoader.options.value.map { it.name })
            assertEquals(listOf("/"), c.clientsQueueLoader.options.value.map { it.vhost }.distinct())
            assertEquals(1, queueCalls().size)
        } finally {
            c.close()
        }
    }

    @Test
    fun `the refresh of the tab re-reads the queue names while the picker is wanted, and showUsers or hiding the tab stops it`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(0, queueCalls().size, "a refresh before the mode was chosen reads no queue")
            c.clientsEvents.queueModeChosen()
            queue.runAll()
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(2, queueCalls().size, "refresh re-reads the queues once the picker was wanted")
            c.clientsEvents.showUsers()
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(2, queueCalls().size, "after showUsers a refresh reads no queue")
            c.clientsEvents.queueModeChosen()
            queue.runAll()
            assertEquals(3, queueCalls().size)
            c.clientsEvents.setShown(false)
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(3, queueCalls().size, "a hidden tab reads no queue")
        } finally {
            c.close()
        }
    }

    @Test
    fun `closing the composition stops the loader, a late choice reaches no broker`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        c.connect(queue)
        c.clientsEvents.setShown(true)
        queue.runAll()
        c.close()
        c.clientsEvents.queueModeChosen()
        c.clientsQueueLoader.open()
        queue.runAll()
        assertEquals(0, queueCalls().size, "the broker was asked for queues after the window closed")
    }
}
