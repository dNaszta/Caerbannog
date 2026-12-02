package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsQueueChoice
import dev.caerbannog.core.access.ClientsTargetKind
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.ui.access.ClientsQueueOption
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-07 part B step 2 (test developer): the stream choice of the Clients tab in the composition root (brief "Part B contract"). `ClientsEvents.chooseStream` reaches `ClientsViewModel.chooseStream`
 * through `ClientsEventsAdapter` (Queue kind keeps calling `chooseQueue`, `showUsers`, `queueModeChosen` and the refresh unchanged); `clientsQueueOptions(choices)` (the host's mapping of the loader's
 * entries to the picker's) carries `ClientsQueueChoice.kind` into `ClientsQueueOption.kind` and keeps the loader's order; nothing is read before the tab is shown. RED until step 3 (the adapter's
 * `chooseStream` and the options mapping are compile-only stubs). Same safety as the other wiring tests (temp folder, fake gateway, no broker).
 */
class CompositionRootClientsStreamWiringTest {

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

    private fun compose(queue: QueueDispatcher) = createAppComposition(
        File(dir, "connections.json"), MapSecrets(), permissionChecker = Permissive, reachabilityChecker = Reachable, gateway = gateway,
        appSettings = JsonFileAppSettings(File(dir, "settings.json")), uiDispatcher = queue,
        navigation = AppNavigation(AppDestination.Access),
    ).also {
        it.viewModel.addConnection(input)
        gateway.accessOf("uat-eu").apply {
            user = "jdoe"; tags = listOf("administrator"); internalUser = false; listedVhosts = listOf("/"); plugins = OAuthPlugin.Loaded
            addConnection("svc-orders", name = "10.0.4.21:51234 -> 10.0.0.5:5551")
            setStreamClients("/", "events", publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 10, connectionName = "10.0.4.21:51234 -> 10.0.0.5:5551", user = "svc-orders")), consumers = emptyList())
        }
        gateway.topologyOf("uat-eu").addQueue(mkRow("orders"))
        gateway.catalogOf("uat-eu").addStream(FakeStreamCatalog.stream("events"))
    }

    private fun AppComposition.connect(queue: QueueDispatcher) {
        control.connect("uat-eu")
        queue.runAll()
        assertEquals(LinkState.Connected("uat-eu"), active.state.value, "precondition: connected")
    }

    private fun mkRow(name: String) = dev.caerbannog.core.topology.QueueRow(name, "/", "quorum", 0, 0, 0, null, emptyList(), emptyList(), null, "running")

    private fun calls(call: String) = gateway.accessOf("uat-eu").requests.let { synchronized(it) { it.count { c -> c == call || c.startsWith("$call:") } } }

    @Test
    fun `chooseStream through the adapter shows the stream in the queue mode with no queue, and reads it once`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            queue.runAll()
            c.clientsEvents.chooseStream("/", "events")
            queue.runAll()
            val state = c.clients.state.value
            assertEquals(ClientsMode.Queue, state.mode, "state: $state")
            assertEquals("events", state.stream?.name, "the stream is the target: $state")
            assertNull(state.queue, "a stream is not a queue")
            assertEquals(1, calls("stream-clients"))
        } finally {
            c.close()
        }
    }

    @Test
    fun `chooseQueue through the adapter still chooses a queue and clears a chosen stream`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            queue.runAll()
            c.clientsEvents.chooseStream("/", "events")
            queue.runAll()
            c.clientsEvents.chooseQueue("/", "orders")
            queue.runAll()
            val state = c.clients.state.value
            assertEquals("orders", state.queue?.name, "state: $state")
            assertNull(state.stream)
            c.clientsEvents.showUsers()
            queue.runAll()
            assertEquals(ClientsMode.ByUser, c.clients.state.value.mode)
            assertNull(c.clients.state.value.stream)
        } finally {
            c.close()
        }
    }

    @Test
    fun `nothing is read for a stream before the tab is shown, and a hidden tab reads none`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.chooseStream("/", "events")
            queue.runAll()
            assertEquals(0, calls("stream-clients"), "no stream read before the tab was shown")
            c.clientsEvents.setShown(true)
            queue.runAll()
            c.clientsEvents.setShown(false)
            queue.runAll()
            val before = calls("stream-clients")
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(before, calls("stream-clients"), "a hidden tab reads no stream")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the loader reads queues and streams when the mode is chosen, each option carries its kind, and showUsers or hiding stops it`() {
        val queue = QueueDispatcher()
        val c = compose(queue)
        try {
            c.connect(queue)
            c.clientsEvents.setShown(true)
            queue.runAll()
            assertEquals(emptyList(), c.clientsQueueLoader.options.value, "nothing is read before the mode is chosen")
            c.clientsEvents.queueModeChosen()
            queue.runAll()
            assertEquals(listOf(ClientsQueueChoice("/", "events", ClientsTargetKind.Stream), ClientsQueueChoice("/", "orders", ClientsTargetKind.Queue)), c.clientsQueueLoader.options.value)
            c.clientsEvents.showUsers()
            queue.runAll()
            gateway.topologyOf("uat-eu").addQueue(mkRow("zeta"))
            c.clientsEvents.refreshNow()
            queue.runAll()
            assertEquals(2, c.clientsQueueLoader.options.value.size, "after showUsers a refresh does not re-read the picker")
        } finally {
            c.close()
        }
    }

    @Test
    fun `the host maps the loader's entries to picker options with their kind, in the loader's order`() {
        val choices = listOf(
            ClientsQueueChoice("/", "events", ClientsTargetKind.Stream), ClientsQueueChoice("/", "invoices-0", ClientsTargetKind.Stream), ClientsQueueChoice("/", "orders", ClientsTargetKind.Queue),
        )
        assertEquals(
            listOf(
                ClientsQueueOption("/", "events", ClientsTargetKind.Stream), ClientsQueueOption("/", "invoices-0", ClientsTargetKind.Stream), ClientsQueueOption("/", "orders", ClientsTargetKind.Queue),
            ),
            clientsQueueOptions(choices),
        )
        assertEquals(emptyList(), clientsQueueOptions(emptyList()))
    }
}
