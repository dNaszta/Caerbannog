package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.streams.RefreshInterval
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-06 part A step 2 (test developer): the Clients view model (brief docs/tasks/M10-06-clients-connections-channels-consumers.md "Scope", "Acceptance", "Parts"; spec "Access view (M10)",
 * "Redaction rules"; spike M10-00 S-D to S-H, S-N, S-O). Virtual time, fakes only. Contract: [ClientsHarness]. Red until the view model is built (today a stub that reads nothing).
 */
class ClientsViewModelTest {

    // ---------------------------------------------------------------- what a load asks, in which order

    @Test
    fun `a load asks whoami, then the connections page by page, then the consumers once, and nothing else`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1)
        s.open()
        assertEquals(listOf("whoami", "connections:1", "consumers"), s.requests())
    }

    @Test
    fun `the channel list and the virtual hosts are not read, the channel count is the sum of the connections' channels`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 2, channelsEach = 3)
        s.open()
        assertTrue(s.requests().none { it.startsWith("channels") || it == "vhosts" || it == "users" || it.startsWith("permissions") || it == "plugins" }, "asked: ${s.requests()}")
        assertEquals(6, s.group("svc-orders")?.channels)
    }

    @Test
    fun `the tab is not read before it is shown, and a refresh does not overlap a running load`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1)
        s.connect()
        s.pass(60)
        assertEquals(emptyList(), s.requests(), "D3: nothing is read while the tab is not shown")
        val gate = s.access.holdNext("connections")
        s.vm.setShown(true)
        s.settle()
        s.vm.refreshNow()
        s.vm.refreshNow()
        s.settle()
        assertEquals(1, s.count("connections"), "one load at a time: ${s.requests()}")
        gate.release()
        s.settle()
        assertEquals(1, s.count("connections"))
        assertEquals(1, s.count("consumers"))
    }

    // ---------------------------------------------------------------- refresh only while shown (D3), stale (D2), refusal

    @Test
    fun `the lists refresh at the app-wide interval while shown and no request goes out after the tab is left`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.access.addConnections("svc-orders", 1)
        s.open()
        s.forgetRequests()
        s.pass(5)
        assertEquals(listOf("whoami", "connections:1", "consumers"), s.requests(), "one more load after one interval")
        s.vm.setShown(false)
        s.settle()
        s.forgetRequests()
        s.pass(120)
        assertEquals(emptyList(), s.requests(), "no further request after leaving the tab")
        s.vm.setShown(true)
        s.settle()
        assertEquals(listOf("whoami", "connections:1", "consumers"), s.requests(), "shown again: it reads at once")
    }

    @Test
    fun `a lost connection keeps the last data stale with the banner, and Retry connects again`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.access.addConnections("svc-orders", 3)
        s.open()
        s.access.unreachable = true
        s.pass(5)
        assertTrue(s.state.stale)
        assertEquals(ConnectionFailureReason.CONNECTION_LOST, s.state.connectionBanner)
        assertEquals(3, s.group("svc-orders")?.connections, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        s.pass(300)
        assertEquals(emptyList(), s.reconnects, "no automatic reconnect")
        s.access.unreachable = false
        s.vm.retry()
        s.settle()
        assertEquals(listOf("prod-eu"), s.reconnects)
        assertFalse(s.state.stale)
        assertNull(s.state.connectionBanner)
    }

    @Test
    fun `the broker going away between two pages leaves what arrived, marked stale`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1200)
        s.access.unreachableAtConnectionsPage = 2
        s.open()
        assertTrue(s.state.stale)
        assertEquals(ConnectionFailureReason.CONNECTION_LOST, s.state.connectionBanner)
        assertEquals(500, s.group("svc-orders")?.connections, "page 1 stays on screen")
        assertNull(s.state.readingLine, "no reading line for a read that stopped")
    }

    @Test
    fun `the broker going away between two pages of a refresh keeps the old list, marks it stale and leaves no reading line (M10-08b)`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.access.addConnections("svc-orders", 1200)
        s.open()
        assertEquals(1200, s.group("svc-orders")?.connections)
        s.access.unreachableAtConnectionsPage = 2
        s.pass(5)
        assertTrue(s.state.stale)
        assertEquals(ConnectionFailureReason.CONNECTION_LOST, s.state.connectionBanner)
        assertEquals(1200, s.group("svc-orders")?.connections, "the older complete list stays, not the half read")
        assertNull(s.state.readingLine, "no reading line for a read that stopped")
    }

    @Test
    fun `a failing page on a first multi-page read leaves no reading line (M10-08b)`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1200)
        s.access.connectionsFailure = AccessResult.Unexpected("HTTP 500")
        s.open()
        assertNull(s.state.readingLine)
        assertTrue(s.state.screen is ClientsScreen.Failed, "${s.state.screen}")
    }

    @Test
    fun `a refused sign-in on the first read is a failed screen, later it is the refusal banner and the data stays`() = runTest {
        val first = ClientsHarness(this)
        first.access.refusesSignIn = true
        first.open()
        assertEquals(ClientsScreen.Failed(AccessTexts.SIGN_IN_REFUSED), first.state.screen)
        assertEquals(AccessTexts.RETRY, first.state.action)
        val later = ClientsHarness(this, refresh = RefreshInterval.Every5)
        later.access.addConnections("svc-orders", 2)
        later.open()
        later.access.refusesSignIn = true
        later.pass(5)
        assertTrue(later.state.stale)
        assertEquals(AccessTexts.SIGN_IN_REFUSED, later.state.refusalBanner)
        assertEquals(2, later.group("svc-orders")?.connections)
    }

    @Test
    fun `an unexpected answer is a failed screen at first and a read-error banner with the data later, never a secret or a body`() = runTest {
        val first = ClientsHarness(this)
        first.access.connectionsFailure = AccessResult.Unexpected("HTTP 500")
        first.open()
        assertEquals(ClientsScreen.Failed("HTTP 500"), first.state.screen)
        assertEquals(AccessTexts.RETRY, first.state.action)
        val later = ClientsHarness(this, refresh = RefreshInterval.Every5)
        later.access.addConnections("svc-orders", 2)
        later.open()
        later.access.connectionsFailure = AccessResult.Unexpected("HTTP 500")
        later.pass(5)
        assertNotNull(later.state.readErrorBanner)
        assertTrue(later.state.stale)
        assertEquals(2, later.group("svc-orders")?.connections)
    }

    @Test
    fun `a known 3x broker is never asked and is not shown as a failure`() = runTest {
        val s = ClientsHarness(this)
        s.h.gateway.brokerRuns("prod-eu", "3.13.7")
        s.open()
        assertEquals(emptyList(), s.requests(), "no request to a 3.x broker, ever (AQ6)")
        assertFalse(s.state.screen is ClientsScreen.Failed)
        assertNull(s.state.readErrorBanner)
    }

    @Test
    fun `before any connection the tab says Not connected and nothing is called, a plain profile shows Not encrypted`() = runTest {
        val s = ClientsHarness(this)
        s.vm.setShown(true)
        s.settle()
        assertEquals(ClientsScreen.NotConnected, s.state.screen)
        assertEquals(emptyList(), s.requests())
        val plain = ClientsHarness(this, tls = false)
        plain.access.addConnections("svc-orders", 1)
        plain.open()
        assertEquals(ConnectionNotes.NOT_ENCRYPTED, plain.state.notEncrypted)
        val secure = ClientsHarness(this)
        secure.access.addConnections("svc-orders", 1)
        secure.open()
        assertNull(secure.state.notEncrypted)
    }

    @Test
    fun `while the first read runs the tab says it is loading, never a blank page`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1)
        val gate = s.access.holdNext("connections")
        s.open()
        assertEquals(ClientsScreen.Loading, s.state.screen)
        assertEquals(ClientsTexts.LOADING, s.state.message)
        gate.release()
        s.settle()
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }

    // ---------------------------------------------------------------- visibility by tag (S-H)

    @Test
    fun `an administrator or a monitoring user sees every user the broker lists and no own-connections notice`() = runTest {
        for (tags in listOf(arrayOf("monitoring"), arrayOf("administrator"), arrayOf("management", "monitoring"))) {
            val s = ClientsHarness(this)
            s.connectionUser("svc-orders", *tags)
            s.access.addConnections("svc-orders", 1)
            s.access.addConnections("svc-events", 2)
            s.open()
            assertEquals(setOf("svc-orders", "svc-events"), s.state.groups.map { it.user }.toSet(), "tags ${tags.toList()}")
            assertNull(s.state.visibilityNotice, "tags ${tags.toList()}")
        }
    }

    @Test
    fun `a management user sees only the connections of their own user name and is told so, also when the list is empty`() = runTest {
        val s = ClientsHarness(this)
        s.connectionUser("svc-orders", "management")
        s.access.addConnections("svc-orders", 2)
        s.access.addConnections("svc-events", 5)
        s.open()
        assertEquals(listOf("svc-orders"), s.state.groups.map { it.user })
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, s.state.visibilityNotice, "the fixed notice of S3b")
        assertEquals("2 connections in total", s.state.totalLine)
        val empty = ClientsHarness(this)
        empty.connectionUser("svc-quiet", "management")
        empty.access.addConnections("svc-events", 5)
        empty.open()
        assertEquals(ClientsScreen.Empty, empty.state.screen)
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, empty.state.visibilityNotice, "an empty list never reads as nobody is connected")
    }

    @Test
    fun `a management user shares visibility with every user of the same name`() = runTest {
        val s = ClientsHarness(this)
        s.connectionUser("unknown", "management")
        s.access.addConnections("unknown", 4)
        s.access.addConnections("svc-events", 1)
        s.open()
        assertEquals(4, s.group("unknown")?.connections)
        assertNull(s.group("svc-events"))
    }

    @Test
    fun `no management tag is the lock text, decided by whoami, and nothing else is asked`() = runTest {
        val s = ClientsHarness(this)
        s.access.hasManagementTag = false
        s.open()
        assertEquals(ClientsScreen.Locked, s.state.screen)
        assertEquals(ClientsTexts.LOCKED_TITLE, s.state.message)
        assertEquals(ClientsTexts.LOCKED_DETAIL, s.state.detail)
        assertEquals(emptyList(), s.state.groups)
        assertEquals(listOf("whoami"), s.requests())
    }

    @Test
    fun `a whoami with none of the three tags is the lock text too and no list is asked`() = runTest {
        for (tags in listOf(emptyArray(), arrayOf("policymaker"))) {
            val s = ClientsHarness(this)
            s.connectionUser("svc-orders", *tags)
            s.access.addConnections("svc-orders", 1)
            s.open()
            assertEquals(ClientsScreen.Locked, s.state.screen, "tags ${tags.toList()}")
            assertEquals(listOf("whoami"), s.requests(), "tags ${tags.toList()}")
        }
    }

    // ---------------------------------------------------------------- grouping, counts, shared names, token users

    @Test
    fun `connections are grouped by user with the counts of connections, channels and consumers`() = runTest {
        val s = ClientsHarness(this)
        val a = s.access.addConnection("svc-orders", channels = 2)
        s.access.addConnection("svc-orders", channels = 3)
        s.access.addConnection("svc-orders", channels = 1)
        s.access.addConnection("svc-events", channels = 1)
        s.access.addConsumer("orders", tag = "c1", user = "svc-orders", connection = a)
        s.access.addConsumer("orders", tag = "c2", user = "svc-orders", connection = a)
        s.open()
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        assertEquals(UserGroupView("svc-orders", connections = 3, channels = 6, consumers = 2, expanded = false), s.group("svc-orders"))
        assertEquals(UserGroupView("svc-events", connections = 1, channels = 1, consumers = 0, expanded = false), s.group("svc-events"))
        assertEquals("4 connections in total", s.state.totalLine)
    }

    @Test
    fun `the groups are ordered by connections, then by name`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("jdoe", 3)
        s.access.addConnections("Bravo", 3)
        s.access.addConnections("alpha", 3)
        s.access.addConnections("zed", 9)
        s.access.addConnections("ops-admin", 1)
        s.open()
        assertEquals(listOf("zed", "alpha", "Bravo", "jdoe", "ops-admin"), s.state.groups.map { it.user })
    }

    @Test
    fun `a group expands and collapses locally, a connection opens its allow-listed details, none of it asks the broker`() = runTest {
        val s = ClientsHarness(this)
        val name = s.access.addConnection(
            "svc-orders",
            clientProperties = mapOf("product" to "Java client", "version" to "5.20", "platform" to "Linux", "connection_name" to "orders-worker-1", "internal_note" to "for ops only"),
        )
        s.open()
        s.forgetRequests()
        assertEquals(emptyList(), s.group("svc-orders")?.rows)
        s.vm.toggleUser("svc-orders")
        s.settle()
        val row = s.requireGroup("svc-orders").rows.single()
        assertTrue(s.requireGroup("svc-orders").expanded)
        assertEquals("orders-worker-1", row.label)
        assertEquals("Java client 5.20 (Linux)", row.client)
        assertNull(row.details, "details only for the opened connection")
        s.vm.openConnection(name)
        s.settle()
        assertEquals(
            listOf(DetailLine("product", "Java client"), DetailLine("version", "5.20"), DetailLine("platform", "Linux"), DetailLine("connection_name", "orders-worker-1")),
            s.requireGroup("svc-orders").rows.single().details,
        )
        assertFalse(s.shown().contains("internal_note") || s.shown().contains("for ops only"), "a property outside the allow-list never reaches the screen")
        s.vm.toggleUser("svc-orders")
        s.settle()
        assertFalse(s.requireGroup("svc-orders").expanded)
        assertEquals(emptyList(), s.requests(), "expanding and opening are local")
    }

    @Test
    fun `a connection without a name or a client is shown as no name and unknown`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("svc-orders")
        s.open()
        s.vm.toggleUser("svc-orders")
        s.settle()
        val row = s.requireGroup("svc-orders").rows.single()
        assertEquals(ClientsTexts.NO_NAME, row.label)
        assertEquals(ClientsTexts.UNKNOWN_CLIENT, row.client)
    }

    @Test
    fun `users that share a name are warned about, the name is the broker's and nothing is made up`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("unknown", 4)
        s.open()
        assertEquals(4, s.group("unknown")?.connections)
        assertEquals(ClientsTexts.SHARED_NAME_NOTICE, s.state.sharedNameNotice)
        assertTrue(ClientsTexts.SHARED_NAME_NOTICE.contains("may be shared by several people"), "the wording of scenario 24")
        assertEquals(listOf("unknown"), s.state.groups.map { it.user }, "no name is made up from anything else")
    }

    @Test
    fun `a token user is shown by the name the broker reports`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("9f1c2e7a", clientProperties = mapOf("connection_name" to "jdoe-laptop"))
        s.open()
        assertEquals(listOf("9f1c2e7a"), s.state.groups.map { it.user })
        s.vm.toggleUser("9f1c2e7a")
        s.settle()
        assertFalse(s.shown().contains("jdoe-laptop ").and(s.shown().contains("jdoe ")), "the client's own name is not turned into a user")
    }

    @Test
    fun `an empty broker is an empty state, not an error, and there is no shared-name notice`() = runTest {
        val s = ClientsHarness(this)
        s.open()
        assertEquals(ClientsScreen.Empty, s.state.screen)
        assertEquals(ClientsTexts.EMPTY, s.state.message)
        assertEquals(ClientsTexts.EMPTY_DETAIL, s.state.detail)
        assertEquals(AccessTexts.READ_ONLY_NOTE, s.state.readOnlyNote)
        assertNull(s.state.readErrorBanner)
        assertNull(s.state.refusalBanner)
        assertNull(s.state.sharedNameNotice)
        assertNull(s.state.action)
    }

    // ---------------------------------------------------------------- filters are local

    @Test
    fun `the user filter keeps the matching groups, ignores case, and asks the broker nothing`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 3)
        s.access.addConnections("svc-events", 1)
        s.access.addConnections("jdoe", 1)
        s.open()
        s.forgetRequests()
        s.vm.setUserFilter("SVC-ev")
        s.settle()
        assertEquals(listOf("svc-events"), s.state.groups.map { it.user })
        assertEquals("SVC-ev", s.state.userFilter)
        assertEquals(ClientsScreen.Loaded, s.state.screen, "a filter that hides rows is not the empty state")
        s.vm.setUserFilter("nobody")
        s.settle()
        assertEquals(emptyList(), s.state.groups)
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        s.vm.setUserFilter("")
        s.settle()
        assertEquals(3, s.state.groups.size)
        assertEquals(emptyList(), s.requests(), "the filter works on the rows already read")
        assertEquals("5 connections in total", s.state.totalLine, "the broker's count does not change with a filter")
    }

    @Test
    fun `the filter survives a refresh`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.access.addConnections("svc-orders", 3)
        s.access.addConnections("svc-events", 1)
        s.open()
        s.vm.setUserFilter("events")
        s.settle()
        s.pass(5)
        assertEquals(listOf("svc-events"), s.state.groups.map { it.user })
    }

    // ---------------------------------------------------------------- one queue: consumers and publishers

    private fun ClientsHarness.world() {
        val orders = access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to "orders-1"))
        val billing = access.addConnection("svc-billing")
        access.addConsumer("orders", tag = "c1", user = "svc-orders", connection = orders, channel = 1)
        access.addConsumer("orders", tag = "c2", user = "svc-billing", connection = billing, channel = 2, active = false)
        access.addConsumer("orders", vhost = "/other", tag = "c9", user = "svc-billing", connection = billing, channel = 3)
        access.addConsumer("billing", tag = "c3", user = "svc-billing", connection = billing, channel = 4)
    }

    @Test
    fun `the consumers of a queue show connection, channel, user and whether each is active, for that virtual host only`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertEquals(ClientsMode.Queue, s.state.mode)
        val queue = assertNotNull(s.state.queue)
        assertEquals("/", queue.vhost)
        assertEquals("orders", queue.name)
        assertEquals(listOf("c1", "c2"), queue.consumers.map { it.consumerTag }, "the same name in another virtual host is another queue")
        val c1 = queue.consumers.first()
        assertEquals("svc-orders", c1.user)
        assertEquals("1", c1.channel)
        assertTrue(c1.connection.contains("->"), "the connection is the broker's ip:port -> ip:port name: ${c1.connection}")
        assertEquals(listOf(ClientsTexts.ACTIVE, ClientsTexts.NOT_ACTIVE), queue.consumers.map { it.status })
        assertEquals(listOf(true, false), queue.consumers.map { it.active })
    }

    @Test
    fun `choosing a queue reads the publishers once per load and no other queue endpoint`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.world()
        s.open()
        s.forgetRequests()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertEquals(1, s.count("queue-publishers"), "asked: ${s.requests()}")
        assertEquals("queue-publishers://orders", s.requests().single { it.startsWith("queue-publishers") }, "named by virtual host and queue")
        s.forgetRequests()
        s.pass(5)
        assertEquals(1, s.count("queue-publishers"), "each load asks again: ${s.requests()}")
        assertTrue(s.requests().none { it.startsWith("get") || it.contains("/get") }, "no message endpoint of a queue is ever asked")
    }

    @Test
    fun `the publishers of a queue are shown through the exchange they publish to, never as direct publishers`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.detailedRates = true
        s.access.publishesTo("orders-in", "svc-orders")
        s.access.bind("orders-in", "orders")
        s.open()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        val told = assertIs<PublishersView.Told>(s.state.queue?.publishers)
        assertEquals(listOf(PublisherRowView("svc-orders", exchange = "orders-in", routesTo = "orders")), told.rows)
        assertEquals(ClientsTexts.PUBLISHERS_INDIRECT_NOTE, told.note)
        assertTrue(told.rows.none { it.exchange == "orders" }, "the queue is never the thing published to")
    }

    @Test
    fun `when the broker does not tell who publishes the view says so and guesses nothing`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.detailedRates = false
        s.access.publishesTo("orders-in", "svc-orders")
        s.access.bind("orders-in", "orders")
        s.open()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertEquals(PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN), s.state.queue?.publishers)
        assertFalse(s.shown().contains("orders-in"), "no exchange or user is named when the broker did not say")
    }

    @Test
    fun `a refused or failed read of the publishers says could not be told, never a banner or a failed screen`() = runTest {
        for (answer in listOf(AccessResult.NotAuthorised, AccessResult.NoManagementTag, AccessResult.NotFound, AccessResult.Unexpected("HTTP 500"))) {
            val s = ClientsHarness(this)
            s.world()
            s.access.publishersFailure = answer
            s.open()
            s.vm.chooseQueue("/", "orders")
            s.settle()
            assertEquals(PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN), s.state.queue?.publishers, "answer $answer")
            assertNull(s.state.refusalBanner, "answer $answer")
            assertNull(s.state.readErrorBanner, "answer $answer")
            assertFalse(s.state.stale, "answer $answer")
            assertEquals(ClientsScreen.Loaded, s.state.screen, "answer $answer")
        }
    }

    @Test
    fun `while the publishers are read the queue shows them as loading, and the consumers do not wait for them`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        val gate = s.access.holdNext("queue-publishers")
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertEquals(PublishersView.Loading, s.state.queue?.publishers)
        assertEquals(2, s.state.queue?.consumers?.size)
        gate.release()
        s.settle()
        assertIs<PublishersView.Unknown>(s.state.queue?.publishers)
    }

    @Test
    fun `the user filter narrows the consumers and the publishers of the chosen queue, and back to users restores the list`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.detailedRates = true
        s.access.publishesTo("orders-in", "svc-orders")
        s.access.publishesTo("orders-in", "svc-billing")
        s.access.bind("orders-in", "orders")
        s.open()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        s.vm.setUserFilter("billing")
        s.settle()
        assertEquals(listOf("c2"), s.state.queue?.consumers?.map { it.consumerTag })
        assertEquals(listOf("svc-billing"), assertIs<PublishersView.Told>(s.state.queue?.publishers).rows.map { it.user })
        s.vm.showUsers()
        s.settle()
        assertEquals(ClientsMode.ByUser, s.state.mode)
        assertNull(s.state.queue)
        assertEquals(listOf("svc-billing"), s.state.groups.map { it.user }, "the filter stays")
    }

    @Test
    fun `a queue nobody consumes has an empty consumer list, not an error`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.vm.chooseQueue("/", "idle")
        s.settle()
        assertEquals(emptyList(), s.state.queue?.consumers)
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }

    // ---------------------------------------------------------------- big brokers (S-O)

    @Test
    fun `thousands of connections are read in pages of at most 500, the screen is usable after the first page and says how far it is`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 2300)
        val gate = s.access.holdNext("connections") // holds page 1
        s.open()
        gate.release()
        s.settle()
        assertEquals(listOf("whoami") + (1..5).map { "connections:$it" } + "consumers", s.requests(), "2300 connections are 5 pages of at most 500")
        assertEquals(2300, s.group("svc-orders")?.connections)
        assertEquals("2,300 connections in total", s.state.totalLine)
        assertNull(s.state.readingLine, "no reading line once all pages are in")
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }

    @Test
    fun `while pages arrive the screen is usable, the counts grow and the line says how many of the total are read`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 2300)
        val page1 = s.access.holdNext("connections")
        s.open()
        assertEquals(ClientsScreen.Loading, s.state.screen, "nothing is known before the first page")
        val page2 = s.access.holdNext("connections") // taken by page 2 once page 1 is released
        page1.release()
        s.settle()
        assertEquals(ClientsScreen.Loaded, s.state.screen, "usable after the first page")
        assertEquals(500, s.group("svc-orders")?.connections)
        assertEquals("2,300 connections in total", s.state.totalLine)
        assertEquals(ClientsTexts.reading(500, 2300), s.state.readingLine)
        val page3 = s.access.holdNext("connections")
        page2.release()
        s.settle()
        assertEquals(1000, s.group("svc-orders")?.connections)
        assertEquals(ClientsTexts.reading(1000, 2300), s.state.readingLine)
        assertEquals(1, s.count("connections") - 2, "page 3 is the call in flight, no page is asked twice: ${s.requests()}")
        page3.release()
        s.settle()
        assertEquals(2300, s.group("svc-orders")?.connections)
        assertNull(s.state.readingLine)
        assertEquals(listOf("whoami") + (1..5).map { "connections:$it" } + "consumers", s.requests())
    }

    @Test
    fun `leaving the tab while pages arrive stops the read and no later page is asked`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 2300)
        val page1 = s.access.holdNext("connections")
        s.open()
        val page2 = s.access.holdNext("connections")
        page1.release()
        s.settle()
        s.vm.setShown(false)
        s.settle()
        page2.release()
        s.settle()
        assertEquals(listOf("whoami", "connections:1", "connections:2"), s.requests(), "the read was cancelled, the late page is dropped")
    }

    @Test
    fun `600 consumers are read in one call, bounded on arrival, and the screen says when the list was cut`() = runTest {
        val s = ClientsHarness(this)
        val c = s.access.addConnection("svc-orders")
        repeat(600) { n -> s.access.addConsumer("orders", tag = "c$n", user = "svc-orders", connection = c) }
        s.open()
        assertEquals(1, s.count("consumers"), "one call: the broker ignores paging here")
        assertEquals(ClientsTexts.consumersCut(shown = 500, total = 600), s.state.consumersCutNotice)
        assertEquals(500, s.group("svc-orders")?.consumers)
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertEquals(500, s.state.queue?.consumers?.size)
    }

    @Test
    fun `a consumer list that is not cut has no cut notice`() = runTest {
        val s = ClientsHarness(this)
        val c = s.access.addConnection("svc-orders")
        repeat(500) { n -> s.access.addConsumer("orders", tag = "c$n", user = "svc-orders", connection = c) }
        s.open()
        assertNull(s.state.consumersCutNotice, "exactly the bound is not a cut")
    }

    // ---------------------------------------------------------------- redaction at view-model level (S-N)

    @Test
    fun `a hostile connection name is hidden whole, counted, and appears nowhere in the state`() = runTest {
        for (hostile in HostileValues.ALL) {
            val s = ClientsHarness(this)
            s.access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to hostile.value))
            s.open()
            s.vm.toggleUser("svc-orders")
            s.settle()
            assertEquals(SecretGuard.HIDDEN, s.requireGroup("svc-orders").rows.single().label, hostile.value)
            assertNotNull(s.state.hiddenNotice, hostile.value)
            assertEquals(ClientsTexts.hidden(1), s.state.hiddenNotice)
            assertFalse(s.shown().contains(hostile.fragment), "${hostile.fragment} is on the tab")
            assertFalse(s.state.toString().contains(hostile.fragment), "${hostile.fragment} is in toString of the state")
        }
    }

    @Test
    fun `the user-provided connection name is scanned like the connection name`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to HostileValues.JWT.value), userProvidedName = HostileValues.JWT.value)
        s.access.addConnection("svc-events", userProvidedName = HostileValues.URI_WITH_CREDENTIALS.value) // no client name: the user-provided one stands in and is hidden
        s.open()
        s.vm.toggleUser("svc-orders")
        s.vm.toggleUser("svc-events")
        s.settle()
        assertEquals(SecretGuard.HIDDEN, s.requireGroup("svc-orders").rows.single().label)
        assertEquals(SecretGuard.HIDDEN, s.requireGroup("svc-events").rows.single().label)
        assertFalse(s.shown().contains(HostileValues.JWT.fragment))
        assertFalse(s.shown().contains(HostileValues.URI_WITH_CREDENTIALS.fragment))
        assertEquals(ClientsTexts.hidden(3), s.state.hiddenNotice, "two hidden values on the first connection, one on the second")
    }

    @Test
    fun `the held password and its parts never reach the tab, whatever field carries them`() = runTest {
        val s = ClientsHarness(this)
        s.access.heldSecret = HostileValues.HELD_JWT
        s.access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to "worker-${HostileValues.HELD_JWT_PART}", "product" to "x${HostileValues.HELD_JWT_PART}y"))
        s.access.addConnection("held-user-${HostileValues.HELD_JWT_PART}")
        s.open()
        s.vm.toggleUser("svc-orders")
        s.settle()
        s.vm.openConnection(s.requireGroup("svc-orders").rows.single().connection.name)
        s.settle()
        assertFalse(s.shown().contains(HostileValues.HELD_JWT_PART.take(7)), "a window of the held secret is on the tab: ${s.shown()}")
        assertFalse(s.state.toString().contains(HostileValues.HELD_JWT_PART.take(7)))
    }

    @Test
    fun `the log and the standard streams of a run with hostile values hold none of them`() = runTest {
        val (out, logRecords) = LogCapture.run {
            val s = ClientsHarness(this)
            s.access.heldSecret = HostileValues.HELD_JWT
            for (h in HostileValues.ALL) s.access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to h.value), userProvidedName = h.value)
            s.access.addConnection("svc-events", clientProperties = mapOf("product" to HostileValues.HELD_JWT_PART))
            s.access.addConsumer("orders", tag = HostileValues.BEARER.value, user = "svc-orders", connection = "10.0.0.1:1 -> 10.0.0.5:5671")
            s.open()
            s.vm.toggleUser("svc-orders")
            s.vm.chooseQueue("/", "orders")
            s.settle()
            s.vm.retry()
            s.settle()
        }
        val everything = out + logRecords.joinToString("\n")
        for (h in HostileValues.ALL) assertFalse(everything.contains(h.fragment), "${h.fragment} reached a log or a stream")
        assertFalse(everything.contains(HostileValues.HELD_JWT_PART.take(7)), "the held secret reached a log or a stream")
    }

    // ---------------------------------------------------------------- follow-ups of the part A review (F1, F4)

    @Test
    fun `a broker that reports 100000 pages is read for 100 pages at most, and the screen says the read was cut`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-bulk", 500)
        s.access.reportedPageCount = 100_000
        s.access.reportedTotal = 50_000_000
        s.open()
        assertEquals(ClientsLimits.MAX_PAGES, 100)
        assertEquals(100, s.count("connections"), "the page loop is bounded by MAX_PAGES: ${s.requests().size} requests")
        assertEquals(1, s.count("consumers"), "the consumers are still read once after a cut read")
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        assertEquals(ClientsTexts.pagesCut(read = 50_000, total = 50_000_000), s.state.readCutNotice)
        assertNull(s.state.readingLine, "no reading line once the read has ended")
        assertEquals("50,000,000 connections in total", s.state.totalLine, "the total is the broker's, the notice says how many were read")
    }

    @Test
    fun `an empty page ends the read and the screen says it was cut, a complete read has no cut notice`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-bulk", 500)
        s.access.reportedPageCount = 5
        s.access.reportedTotal = 2_500
        s.access.emptyFromPage = 3
        s.open()
        assertEquals(listOf("whoami", "connections:1", "connections:2", "connections:3", "consumers"), s.requests(), "page 3 was empty: no page 4")
        assertEquals(ClientsTexts.pagesCut(read = 1_000, total = 2_500), s.state.readCutNotice)
        val whole = ClientsHarness(this)
        whole.access.addConnections("svc-bulk", 1200)
        whole.open()
        assertNull(whole.state.readCutNotice)
    }

    @Test
    fun `before the tab is first shown the screen stays not connected even on a connected link, and nothing is read`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnections("svc-orders", 1)
        s.connect()
        assertEquals(ClientsScreen.NotConnected, s.state.screen)
        assertEquals(emptyList(), s.requests())
        s.vm.setShown(true)
        s.settle()
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }
}
