package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-08 part B step 2 (test developer): `AccessToolReads.clients` (brief "Tool contracts" 3; scenarios of `25_access_mcp.feature`). Red until built (NotImplementedError).
 * The rows of the tab are not copied: the stream rows are `ClientsPresenter.streamRows`, the MQTT list `ClientsPresenter.mqttClients`, the page loop `readConnections`.
 */
class AccessToolReadsClientsTest {
    private fun req(user: String? = null, queue: String? = null, stream: String? = null, vhost: String = "/orders", limit: Int? = null) = ClientsRequest(user, queue, stream, vhost, limit)

    // ================================================================ by user

    @Test
    fun `2300 connections are 5 page reads, counted exactly per user, and the rows are bounded by the default limit`() = runTest {
        val rig = ToolRig { addConnections("svc-a", 1200, channelsEach = 2); addConnections("svc-b", 800); addConnections("svc-c", 300) }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertEquals(listOf("connections:1", "connections:2", "connections:3", "connections:4", "connections:5"), rig.pageReads())
        assertEquals(2300, r.totalConnections)
        assertEquals(2300, r.readConnections)
        assertFalse(r.readCut)
        assertNull(r.readNote)
        assertEquals(AccessToolLimits.DEFAULT_LIMIT, r.limit)
        assertEquals(listOf("svc-a", "svc-b", "svc-c"), r.groups.map { it.user }, "more connections first")
        assertEquals(listOf(1200, 800, 300), r.groups.map { it.connections })
        assertEquals(2400, r.groups[0].channels)
        assertEquals(0, r.omittedGroups)
        assertEquals(AccessToolLimits.DEFAULT_LIMIT, r.rows.size)
        assertEquals(2300 - AccessToolLimits.DEFAULT_LIMIT, r.omittedRows)
    }

    @Test
    fun `groups carry the protocol counts`() = runTest {
        val rig = ToolRig {
            repeat(3) { addConnection("svc-orders") }
            repeat(2) { addConnection("svc-orders", protocol = "MQTT 5-0") }
        }
        val g = assertIs<ClientsByUser>(rig.reads.clients(req()).ok()).groups.single()
        assertEquals(mapOf("AMQP 0-9-1" to 3, "MQTT 5-0" to 2), g.protocols)
    }

    @Test
    fun `equal counts are ordered by user name, case-insensitively`() = runTest {
        val rig = ToolRig { addConnections("bravo", 2); addConnections("Alpha", 2); addConnections("charlie", 3) }
        assertEquals(listOf("charlie", "Alpha", "bravo"), assertIs<ClientsByUser>(rig.reads.clients(req()).ok()).groups.map { it.user })
    }

    @Test
    fun `rows and groups are bounded by the limit and the rest is counted`() = runTest {
        val rig = ToolRig { repeat(7) { addConnections("svc-$it", 10) } }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req(limit = 5)).ok())
        assertEquals(5, r.limit)
        assertEquals(5, r.groups.size)
        assertEquals(2, r.omittedGroups)
        assertEquals(5, r.rows.size)
        assertEquals(65, r.omittedRows)
        assertEquals(70, r.readConnections, "the counts are over everything read, not over the rows returned")
    }

    @Test
    fun `the limit is clamped and the response says the limit used`() = runTest {
        val rig = ToolRig { addConnections("svc", 700) }
        val low = assertIs<ClientsByUser>(rig.reads.clients(req(limit = 0)).ok())
        assertEquals(1, low.limit); assertEquals(1, low.rows.size); assertEquals(699, low.omittedRows)
        val high = assertIs<ClientsByUser>(ToolRig { addConnections("svc", 700) }.reads.clients(req(limit = 9999)).ok())
        assertEquals(500, high.limit); assertEquals(500, high.rows.size); assertEquals(200, high.omittedRows)
    }

    @Test
    fun `rows are sorted by user then name and the user filter is a case-insensitive substring`() = runTest {
        val rig = ToolRig {
            addConnection("svc-b", name = "10.0.0.2:2 -> x"); addConnection("svc-a", name = "10.0.0.9:9 -> x"); addConnection("svc-a", name = "10.0.0.1:1 -> x"); addConnection("other", name = "10.0.0.3:3 -> x")
        }
        val all = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertEquals(listOf("other", "svc-a", "svc-a", "svc-b"), all.rows.map { it.user })
        assertEquals(listOf("10.0.0.1:1 -> x", "10.0.0.9:9 -> x"), all.rows.filter { it.user == "svc-a" }.map { it.name })
        val filtered = assertIs<ClientsByUser>(ToolRig { addConnection("svc-b"); addConnection("SVC-a"); addConnection("other") }.reads.clients(req(user = "svc")).ok())
        assertEquals(setOf("svc-b", "SVC-a"), filtered.rows.map { it.user }.toSet())
        assertEquals(0, filtered.omittedRows)
    }

    @Test
    fun `omittedRows counts matching rows only`() = runTest {
        val rig = ToolRig { addConnections("svc-a", 30); addConnections("other", 50) }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req(user = "svc-a", limit = 10)).ok())
        assertEquals(10, r.rows.size)
        assertEquals(20, r.omittedRows)
        assertTrue(r.rows.all { it.user == "svc-a" })
    }

    @Test
    fun `a read that was cut says so, with the number of connections the counts cover`() = runTest {
        val rig = ToolRig { addConnections("svc-bulk", 500); reportedPageCount = 100_000; reportedTotal = 50_000_000 }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertTrue(r.readCut)
        assertEquals(ClientsLimits.MAX_PAGES * ClientsLimits.PAGE_SIZE, r.readConnections)
        assertEquals(50_000_000, r.totalConnections)
        assertEquals(AccessToolTexts.readNote(r.readConnections), r.readNote)
        assertEquals(ClientsLimits.MAX_PAGES, rig.pageReads().size)
    }

    @Test
    fun `a row holds the allow-listed fields only and the client id only on an MQTT connection`() = runTest {
        val rig = ToolRig {
            addConnection("svc-orders", name = "10.0.0.1:1 -> x", clientProperties = mapOf("product" to "Java client", "version" to "5.20", "platform" to "Linux", "connection_name" to "orders-1", "client_id" to "not-mqtt", "password" to "p"))
            addConnection("svc-orders", name = "10.0.0.2:2 -> x", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to "sensor-7", "password" to "p"))
        }
        val rows = assertIs<ClientsByUser>(rig.reads.clients(req()).ok()).rows.associateBy { it.name }
        val amqp = rows.getValue("10.0.0.1:1 -> x")
        assertEquals("Java client", amqp.product); assertEquals("orders-1", amqp.connectionName); assertNull(amqp.clientId, "client_id is kept for MQTT connections only")
        assertEquals("sensor-7", rows.getValue("10.0.0.2:2 -> x").clientId)
        assertFalse(rows.toString().contains("password"))
    }

    @Test
    fun `MQTT clients are listed with the client id from the guarded connection record, not from any catalog`() = runTest {
        val rig = ToolRig { addConnection("svc-orders", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to "sensor-7")); addConnection("svc-orders") }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        val mqtt = r.mqtt.single()
        assertEquals("svc-orders", mqtt.user)
        assertEquals("sensor-7", mqtt.label)
        assertEquals("MQTT 5-0", mqtt.protocol)
        assertEquals(0, r.omittedMqtt)
        assertEquals(2, r.rows.size, "an MQTT client is a connection like every other")
        assertEquals(listOf("svc-orders"), r.groups.map { it.user })
    }

    @Test
    fun `the MQTT list follows the user filter and the limit`() = runTest {
        val rig = ToolRig { repeat(6) { addConnection("svc-mqtt", protocol = "MQTT 3-1-1", clientProperties = mapOf("client_id" to "c-$it")) }; addConnection("other", protocol = "MQTT 5-0") }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req(user = "svc-mqtt", limit = 4)).ok())
        assertEquals(4, r.mqtt.size)
        assertEquals(2, r.omittedMqtt)
        assertTrue(r.mqtt.all { it.user == "svc-mqtt" })
    }

    @Test
    fun `a client id that looks like a secret is hidden`() = runTest {
        val rig = ToolRig { addConnection("svc-orders", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to HostileValues.JWT.value)) }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertEquals(SecretGuard.HIDDEN, r.mqtt.single().label)
        assertEquals(1, r.hidden)
        assertFalse(r.toString().contains(HostileValues.JWT.fragment))
    }

    @Test
    fun `the shared name warning appears whenever at least one group is listed, and not for an empty list`() = runTest {
        for (user in listOf("unknown", "svc-orders")) {
            val r = assertIs<ClientsByUser>(ToolRig { addConnection(user) }.reads.clients(req()).ok())
            assertEquals(ClientsTexts.SHARED_NAME_NOTICE, r.sharedNameWarning, "for $user")
        }
        assertNull(assertIs<ClientsByUser>(ToolRig().reads.clients(req()).ok()).sharedNameWarning)
        val filteredAway = assertIs<ClientsByUser>(ToolRig { addConnection("svc-orders") }.reads.clients(req(user = "nobody")).ok())
        assertEquals(emptyList(), filteredAway.groups)
        assertNull(filteredAway.sharedNameWarning, "no group listed")
    }

    @Test
    fun `the user filter applies to groups, rows and MQTT, and the totals stay unfiltered`() = runTest {
        val rig = ToolRig {
            addConnections("svc-a", 3); addConnections("other", 5)
            addConnection("svc-a", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to "a-1")); addConnection("other", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to "o-1"))
        }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req(user = "SVC")).ok())
        assertEquals(listOf("svc-a"), r.groups.map { it.user })
        assertEquals(4, r.groups.single().connections)
        assertTrue(r.rows.all { it.user == "svc-a" } && r.rows.size == 4)
        assertEquals(listOf("a-1"), r.mqtt.map { it.label })
        assertEquals(10, r.totalConnections); assertEquals(10, r.readConnections)
    }

    @Test
    fun `a group carries the number of consumers of its user among the first 500, and null when the consumer call fails`() = runTest {
        val rig = ToolRig {
            val a = addConnection("svc-a"); val b = addConnection("svc-b")
            repeat(3) { addConsumer("q", "/", tag = "a-$it", user = "svc-a", connection = a) }
            addConsumer("q", "/", tag = "b-0", user = "svc-b", connection = b)
        }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertEquals(mapOf("svc-a" to 3, "svc-b" to 1), r.groups.associate { it.user to it.consumers })
        assertFalse(r.consumersCut)
        for (failure in listOf(AccessResult.NotAuthorised, AccessResult.Unexpected("HTTP 500"), AccessResult.Unreachable)) {
            val failed = ToolRig { addConnection("svc-a"); consumersFailure = failure }
            val f = assertIs<ClientsByUser>(failed.reads.clients(req()).ok(), "for $failure")
            assertEquals(listOf<Int?>(null), f.groups.map { it.consumers }, "counts are null, the tool still answers")
            assertEquals(1, f.rows.size)
        }
        val big = ToolRig { val c = addConnection("svc"); repeat(ClientsLimits.MAX_CONSUMERS + 1) { addConsumer("q", "/", tag = "t-$it", user = "svc", connection = c) } }
        val cut = assertIs<ClientsByUser>(big.reads.clients(req()).ok())
        assertTrue(cut.consumersCut)
        assertEquals(ClientsLimits.MAX_CONSUMERS, cut.groups.single().consumers)
    }

    @Test
    fun `hostile values in the connection records are hidden and counted, and no fragment survives`() = runTest {
        for (h in HostileValues.ALL) {
            val rig = ToolRig { heldSecret = HostileValues.HELD_JWT; addConnection("svc-orders", clientProperties = mapOf("connection_name" to h.value, "product" to HostileValues.HELD_JWT_PART)) }
            val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
            assertEquals(1, r.rows.size)
            assertEquals(SecretGuard.HIDDEN, r.rows.single().connectionName)
            assertEquals(SecretGuard.HIDDEN, r.rows.single().product, "a window of the held password")
            assertTrue(r.hidden >= 1)
            assertFalse(r.toString().contains(h.fragment)); assertFalse(r.toString().contains(HostileValues.HELD_JWT_PART))
        }
    }

    @Test
    fun `a management-only user sees its own connections and is told so`() = runTest {
        val rig = ToolRig { tags = listOf("management"); addConnections("svc-orders", 2); addConnections("someone-else", 5) }
        val r = assertIs<ClientsByUser>(rig.reads.clients(req()).ok())
        assertTrue(r.ownConnectionsOnly)
        assertEquals(listOf("svc-orders"), r.groups.map { it.user })
        assertEquals(2, r.totalConnections)
        val wide = assertIs<ClientsByUser>(ToolRig { tags = listOf("monitoring"); addConnections("svc-orders", 2); addConnections("someone-else", 5) }.reads.clients(req()).ok())
        assertFalse(wide.ownConnectionsOnly)
        assertEquals(2, wide.groups.size)
    }

    @Test
    fun `an empty broker is an empty result, not an error`() = runTest {
        val r = assertIs<ClientsByUser>(ToolRig().reads.clients(req()).ok())
        assertEquals(0, r.totalConnections); assertEquals(emptyList(), r.groups); assertEquals(emptyList(), r.rows); assertEquals(0, r.omittedRows)
    }

    // ================================================================ one queue

    @Test
    fun `a queue shows its consumers with connection, channel and user, and reads nothing else`() = runTest {
        val rig = ToolRig {
            val c = addConnection("svc-orders")
            addConsumer("orders", "/orders", tag = "ctag-1", user = "svc-orders", connection = c, channel = 3, prefetch = 20)
            addConsumer("orders", "/orders", tag = "ctag-2", user = "svc-other", connection = c, channel = 4, active = false)
            addConsumer("other-queue", "/orders", tag = "ctag-3", user = "svc-orders", connection = c)
            addConsumer("orders", "/other-vhost", tag = "ctag-4", user = "svc-orders", connection = c)
        }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok())
        assertTrue(r.found)
        assertEquals(listOf("ctag-1", "ctag-2"), r.consumers.map { it.consumerTag })
        val first = r.consumers.first()
        assertEquals("3", first.channel); assertEquals("svc-orders", first.user); assertEquals(20, first.prefetch); assertTrue(first.active)
        assertFalse(r.consumers[1].active)
        assertTrue(r.consumers.all { it.connection.isNotEmpty() })
        assertEquals(listOf("whoami", "consumers", "queue-publishers:/orders/orders"), rig.requests(), "no connection page, no stream call, nothing else")
    }

    @Test
    fun `consumers are bounded by the limit and a cut broker list is marked`() = runTest {
        val rig = ToolRig { val c = addConnection("svc"); repeat(6) { addConsumer("orders", "/orders", tag = "t-$it", user = "svc", connection = c) } }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders", limit = 4)).ok())
        assertEquals(4, r.consumers.size); assertEquals(2, r.omittedConsumers); assertFalse(r.consumersCut)
        val big = ToolRig { val c = addConnection("svc"); repeat(ClientsLimits.MAX_CONSUMERS + 1) { addConsumer("orders", "/orders", tag = "t-$it", user = "svc", connection = c) } }
        val cut = assertIs<ClientsQueue>(big.reads.clients(req(queue = "orders", limit = 500)).ok())
        assertTrue(cut.consumersCut, "the broker list was cut at 500: the list may be incomplete")
    }

    @Test
    fun `queue publishers are the exchange and the user, only on a broker with detailed rates`() = runTest {
        val rig = ToolRig { detailedRates = true; bind("ex.orders", "orders", "/orders"); publishesTo("ex.orders", "svc-producer", "/orders") }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok())
        assertTrue(r.publishersAvailable)
        assertNull(r.publishersNote)
        assertEquals("svc-producer", r.publishers.single().user)
        assertEquals("ex.orders", r.publishers.single().exchange)
    }

    @Test
    fun `without detailed rates the publishers are unknown, say so, and are not guessed`() = runTest {
        val rig = ToolRig { detailedRates = false; bind("ex.orders", "orders", "/orders"); publishesTo("ex.orders", "svc-producer", "/orders") }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok())
        assertFalse(r.publishersAvailable)
        assertEquals(emptyList(), r.publishers)
        assertEquals(ClientsTexts.PUBLISHERS_UNKNOWN, r.publishersNote)
    }

    @Test
    fun `the user filter applies to the consumers and the publishers of a queue`() = runTest {
        val rig = ToolRig {
            detailedRates = true; val c = addConnection("svc-a")
            addConsumer("orders", "/orders", tag = "mine", user = "svc-a", connection = c); addConsumer("orders", "/orders", tag = "theirs", user = "other", connection = c)
            bind("ex.orders", "orders", "/orders"); publishesTo("ex.orders", "svc-a", "/orders"); publishesTo("ex.orders", "other", "/orders")
        }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders", user = "svc")).ok())
        assertEquals(listOf("mine"), r.consumers.map { it.consumerTag })
        assertEquals(listOf("svc-a"), r.publishers.map { it.user })
    }

    @Test
    fun `a failed, refused or unreachable publisher read does not fail the tool, the consumers are still returned`() = runTest {
        for (failure in listOf(AccessResult.NotAuthorised, AccessResult.Unexpected("HTTP 500"), AccessResult.Unreachable)) {
            val rig = ToolRig { val c = addConnection("svc"); addConsumer("orders", "/orders", tag = "t", user = "svc", connection = c); publishersFailure = failure }
            val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok(), "for $failure")
            assertTrue(r.found)
            assertEquals(1, r.consumers.size)
            assertEquals(emptyList(), r.publishers)
            assertFalse(r.publishersAvailable)
            assertEquals(ClientsTexts.PUBLISHERS_UNKNOWN, r.publishersNote)
        }
    }

    @Test
    fun `a queue that does not exist is found false`() = runTest {
        val rig = ToolRig { publishersFailure = AccessResult.NotFound }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "gone")).ok())
        assertFalse(r.found)
    }

    @Test
    fun `a management-only user sees only its own consumers and is told so`() = runTest {
        val rig = ToolRig {
            tags = listOf("management"); val c = addConnection("svc-orders")
            addConsumer("orders", "/orders", tag = "mine", user = "svc-orders", connection = c); addConsumer("orders", "/orders", tag = "theirs", user = "other", connection = c)
        }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok())
        assertTrue(r.ownConnectionsOnly)
        assertEquals(listOf("mine"), r.consumers.map { it.consumerTag })
    }

    @Test
    fun `hostile consumer values are hidden and counted`() = runTest {
        val rig = ToolRig { val c = addConnection("svc"); addConsumer("orders", "/orders", tag = HostileValues.BEARER.value, user = "svc", connection = c) }
        val r = assertIs<ClientsQueue>(rig.reads.clients(req(queue = "orders")).ok())
        assertEquals(SecretGuard.HIDDEN, r.consumers.single().consumerTag)
        assertTrue(r.hidden >= 1)
        assertFalse(r.toString().contains(HostileValues.BEARER.fragment))
    }

    // ================================================================ one stream

    private fun streamRig(configure: FakeAccessGateway.() -> Unit) = ToolRig { addConnection("svc-orders"); configure() }

    @Test
    fun `a stream shows its publishers with connection and user and its consumers with connection, user and offset`() = runTest {
        val rig = streamRig {
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", published = 1234, user = "svc-orders"))
            addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("audit", offset = 40, lastOffset = 50, user = "svc-orders"))
        }
        val r = assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok())
        val view = assertIs<StreamClientsView.Rows>(r.view)
        val pub = view.publishers.single()
        assertEquals("ingest", pub.reference); assertEquals("svc-orders", pub.user); assertFalse(pub.settling); assertTrue(pub.connection.isNotEmpty() && pub.connection != StreamClientsTexts.UNKNOWN)
        val con = view.consumers.single()
        assertEquals("audit", con.name); assertEquals("svc-orders", con.user); assertEquals("40", con.offset)
        assertEquals(listOf("whoami", "stream-clients:/orders/events"), rig.requests(), "no connection page, no consumer list, nothing else")
    }

    @Test
    fun `a settling row says updating and never zero`() = runTest {
        val rig = streamRig {
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", connectionName = "", user = null))
            addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("audit", offset = 0, lastOffset = 9, offsetLag = null, connectionName = "", user = null))
        }
        val view = assertIs<StreamClientsView.Rows>(assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok()).view)
        val pub = view.publishers.single()
        assertTrue(pub.settling)
        assertEquals(StreamClientsTexts.UPDATING, pub.published)
        assertEquals(StreamClientsTexts.UPDATING, pub.user)
        assertEquals(StreamClientsTexts.UNKNOWN, pub.connection)
        val con = view.consumers.single()
        assertTrue(con.settling)
        assertEquals(StreamClientsTexts.UPDATING, con.offset)
        for (value in listOf(pub.published, pub.user, pub.connection, pub.reference, con.offset, con.user, con.connection, con.name)) {
            assertTrue(value.isNotEmpty() && value != "0", "no settling field reads 0 or empty: '$value'")
        }
    }

    @Test
    fun `a settled row without a user is marked user missing`() = runTest {
        val rig = streamRig { addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", published = 5, user = null)) }
        val pub = assertIs<StreamClientsView.Rows>(assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok()).view).publishers.single()
        assertTrue(pub.userMissing)
        assertFalse(pub.settling)
    }

    @Test
    fun `the user filter applies to the stream rows`() = runTest {
        val rig = streamRig {
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("a", published = 1, user = "svc-a"))
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("b", published = 1, user = "other", publisherId = 1))
        }
        val view = assertIs<StreamClientsView.Rows>(assertIs<ClientsStream>(rig.reads.clients(req(stream = "events", user = "svc")).ok()).view)
        assertEquals(listOf("a"), view.publishers.map { it.reference })
    }

    @Test
    fun `stream publishers and consumers are each bounded by the limit in the broker's order, the rest is counted`() = runTest {
        val rig = streamRig {
            repeat(6) { addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("p-$it", published = 1, user = "svc", publisherId = it)) }
            repeat(3) { addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("c-$it", offset = 1, lastOffset = 2, user = "svc", subscriptionId = it)) }
        }
        val r = assertIs<ClientsStream>(rig.reads.clients(req(stream = "events", limit = 4)).ok())
        val view = assertIs<StreamClientsView.Rows>(r.view)
        assertEquals(listOf("p-0", "p-1", "p-2", "p-3"), view.publishers.map { it.reference })
        assertEquals(2, r.omittedPublishers)
        assertEquals(3, view.consumers.size)
        assertEquals(0, r.omittedConsumers)
        val one = assertIs<ClientsStream>(streamRig { addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("c", offset = 1, lastOffset = 2, user = "svc")); addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("d", offset = 1, lastOffset = 2, user = "svc", subscriptionId = 1)) }
            .reads.clients(req(stream = "events", limit = 1)).ok())
        assertEquals(1, one.omittedConsumers)
    }

    @Test
    fun `no stream management plugin is a normal answer that names the plugin`() = runTest {
        val rig = streamRig { streamPluginMissing = true }
        val view = assertIs<StreamClientsView.PluginMissing>(assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok()).view)
        assertEquals(StreamClientsTexts.PLUGIN_MISSING, view.text)
        assertTrue(view.text.contains("rabbitmq_stream_management"))
    }

    @Test
    fun `a stream that is gone is a normal answer with its note`() = runTest {
        val rig = streamRig { streamClientsFailure = AccessResult.NotFound }
        val view = assertIs<StreamClientsView.Gone>(assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok()).view)
        assertEquals(StreamClientsTexts.STREAM_GONE, view.text)
    }

    @Test
    fun `a management-only user sees only its own stream rows and is told so`() = runTest {
        val rig = streamRig {
            tags = listOf("management")
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("mine", published = 1, user = "svc-orders"))
            addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("theirs", published = 1, user = "other", publisherId = 1))
        }
        val r = assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok())
        assertTrue(r.ownConnectionsOnly)
        assertEquals(listOf("mine"), assertIs<StreamClientsView.Rows>(r.view).publishers.map { it.reference })
    }

    @Test
    fun `hostile stream values are hidden and counted`() = runTest {
        val rig = streamRig { addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher(HostileValues.JWT.value, published = 1, user = "svc")) }
        val r = assertIs<ClientsStream>(rig.reads.clients(req(stream = "events")).ok())
        assertEquals(1, r.hidden)
        assertEquals(SecretGuard.HIDDEN, assertIs<StreamClientsView.Rows>(r.view).publishers.single().reference)
        assertFalse(r.toString().contains(HostileValues.JWT.fragment))
    }

    @Test
    fun `a super stream partition is a stream like any other`() = runTest {
        val rig = streamRig { addStreamPublisher("/orders", "invoices-0", FakeStreamCatalog.publisher("p0", published = 1)) }
        val r = assertIs<ClientsStream>(rig.reads.clients(req(stream = "invoices-0")).ok())
        assertEquals(1, assertIs<StreamClientsView.Rows>(r.view).publishers.size)
        assertEquals(listOf("whoami", "stream-clients:/orders/invoices-0"), rig.requests())
    }

    // ================================================================ input and shared states

    @Test
    fun `a queue and a stream together are bad input and nothing was sent`() = runTest {
        val rig = ToolRig()
        val bad = assertIs<AccessToolResult.BadInput>(rig.reads.clients(req(queue = "orders", stream = "events")))
        assertEquals(AccessToolTexts.QUEUE_AND_STREAM, bad.text)
        assertEquals(emptyList(), rig.requests())
    }

    @Test
    fun `a user, queue, stream or vhost over 255 characters is bad input and nothing was sent`() = runTest {
        val long = "n".repeat(AccessLimits.MAX_NAME + 1)
        for (bad in listOf(req(user = long), req(queue = long), req(stream = long), req(queue = "q", vhost = long))) {
            val rig = ToolRig()
            assertIs<AccessToolResult.BadInput>(rig.reads.clients(bad))
            assertEquals(emptyList(), rig.requests())
        }
    }

    @Test
    fun `the shared states of every mode are decided once`() = runTest {
        for (request in listOf(req(), req(queue = "orders"), req(stream = "events"))) {
            val threeX = ToolRig { notOffered = true }
            assertIs<AccessToolResult.NotOffered>(threeX.reads.clients(request), "for $request")
            assertTrue(threeX.requests().size <= 1, "3.x: asked ${threeX.requests()}")
            val noTag = ToolRig { hasManagementTag = false }
            assertIs<AccessToolResult.NoManagementTag>(noTag.reads.clients(request))
            val wrongTags = ToolRig { tags = listOf("policymaker") }
            assertIs<AccessToolResult.NoManagementTag>(wrongTags.reads.clients(request))
            assertEquals(listOf("whoami"), wrongTags.requests(), "the tags decided: nothing else is asked")
            assertIs<AccessToolResult.Refused>(ToolRig { refusesSignIn = true }.reads.clients(request))
            assertIs<AccessToolResult.Unreadable>(ToolRig { unreachable = true }.reads.clients(request))
            assertIs<AccessToolResult.Unreadable>(ToolRig { whoamiFailure = AccessResult.Unexpected("HTTP 500 hunter2") }.reads.clients(request))
        }
    }

    @Test
    fun `a failing read in a mode is the shared state of that failure, never a half list`() = runTest {
        assertIs<AccessToolResult.Unreadable>(ToolRig { addConnections("svc", 3); connectionsFailure = AccessResult.Unexpected("HTTP 500") }.reads.clients(req()))
        assertIs<AccessToolResult.Unreadable>(ToolRig { addConnections("svc", 1200); unreachableAtConnectionsPage = 2 }.reads.clients(req()))
        assertIs<AccessToolResult.Refused>(ToolRig { consumersFailure = AccessResult.NotAuthorised }.reads.clients(req(queue = "orders")))
        assertIs<AccessToolResult.Unreadable>(ToolRig { consumersFailure = AccessResult.Unexpected("HTTP 500") }.reads.clients(req(queue = "orders")))
        assertIs<AccessToolResult.Refused>(ToolRig { streamClientsFailure = AccessResult.NotAuthorised }.reads.clients(req(stream = "events")))
        assertIs<AccessToolResult.Unreadable>(ToolRig { streamClientsFailure = AccessResult.Unexpected("HTTP 500") }.reads.clients(req(stream = "events")))
    }
}
