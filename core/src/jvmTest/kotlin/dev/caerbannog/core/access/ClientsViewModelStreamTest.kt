package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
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
 * M10-07 part A step 2 (test developer): the stream part and the MQTT part of the Clients view model (brief docs/tasks/M10-07-clients-streams-and-mqtt.md, findings 1 to 7; spec "Access view (M10)").
 * Virtual time, fakes only ([ClientsHarness], `FakeAccessGateway.streamClients`). Red until step 3 builds `ClientsViewModel.chooseStream`, the stream read in the load cycle, `ClientsState.stream`
 * and `ClientsState.mqtt` (today a stub: `chooseStream` does nothing, the state has no stream and no MQTT rows).
 *
 * Contract used (decided here, see the report): `chooseStream(vhost, stream)` puts the tab in [ClientsMode.Queue] with [ClientsState.stream] set and [ClientsState.queue] null; the stream is read ONCE
 * at once on choosing (like `chooseQueue` does for publishers) and once per load of the shared refresh driver while shown; the call is recorded by the fake as "stream-clients:<vhost>/<stream>".
 */
class ClientsViewModelStreamTest {
    private val vhost = "/"
    private val stream = "events"

    private fun ClientsHarness.world() {
        access.addConnection("svc-orders", name = "10.0.4.21:51234 -> 10.0.0.5:5551")
        access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551")
        access.setStreamClients(
            vhost, stream,
            publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 48_100, connectionName = "10.0.4.21:51234 -> 10.0.0.5:5551", user = "svc-orders")),
            consumers = listOf(FakeStreamCatalog.consumer("billing", offset = 48_299, lastOffset = 48_300, connectionName = "10.0.5.14:38812 -> 10.0.0.5:5551", user = "svc-billing")),
        )
    }

    private suspend fun ClientsHarness.chooseStream(v: String = vhost, name: String = stream) {
        vm.chooseStream(v, name)
        settle()
    }

    private fun ClientsHarness.rows(): StreamClientsView.Rows {
        val target = state.stream ?: throw AssertionError("expected a stream target but the tab shows none (mode ${state.mode}, queue ${state.queue}, screen ${state.screen})")
        return target.clients as? StreamClientsView.Rows ?: throw AssertionError("expected stream rows but the stream shows ${target.clients}")
    }

    // ---------------------------------------------------------------- rows, users, connections

    @Test
    fun `choosing a stream shows its publishers and consumers with connection and user, in the queue mode with no queue`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.chooseStream()
        assertEquals(ClientsMode.Queue, s.state.mode)
        assertNull(s.state.queue, "a stream is not a queue")
        assertEquals(vhost to stream, s.state.stream!!.vhost to s.state.stream!!.name)
        val rows = s.rows()
        assertEquals(
            listOf(StreamPublisherView(reference = "checkout-1", connection = "10.0.4.21:51234 -> 10.0.0.5:5551", user = "svc-orders", published = "48,100", settling = false, userMissing = false)),
            rows.publishers,
        )
        assertEquals(
            listOf(StreamConsumerView(name = "billing", connection = "10.0.5.14:38812 -> 10.0.0.5:5551", user = "svc-billing", offset = "48299", settling = false, userMissing = false)),
            rows.consumers,
        )
    }

    @Test
    fun `while the first read of the stream runs the target says loading, then the rows`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        val gate = s.access.holdNext("stream-clients")
        s.chooseStream()
        assertEquals(StreamClientsView.Loading, s.state.stream?.clients)
        gate.release()
        s.settle()
        s.rows()
    }

    @Test
    fun `a publisher whose connection is not yet reported is a settling row, a consumer without a lag too, never zero and never an error`() = runTest {
        val s = ClientsHarness(this)
        // A broker with no connection at all is the Empty screen of M10-06 (not Loaded); the late consumer below has a connection, so the fixture has it.
        s.access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551")
        s.access.setStreamClients(
            vhost, stream,
            publishers = listOf(FakeStreamCatalog.publisher(reference = null, connectionName = "", user = null)),
            consumers = listOf(
                FakeStreamCatalog.consumer(name = "late", offset = 0, lastOffset = 0, offsetLag = null, connectionName = "10.0.5.14:38812 -> 10.0.0.5:5551", user = "svc-billing"),
                FakeStreamCatalog.consumer(name = "fresh", offset = 0, lastOffset = 0, connectionName = "", user = null),
            ),
        )
        s.open()
        s.chooseStream()
        val rows = s.rows()
        assertEquals(
            listOf(StreamPublisherView(reference = StreamClientsTexts.UNNAMED, connection = StreamClientsTexts.UNKNOWN, user = StreamClientsTexts.UPDATING, published = StreamClientsTexts.UPDATING, settling = true, userMissing = false)),
            rows.publishers,
        )
        assertEquals(listOf(true, true), rows.consumers.map { it.settling }, "no lag reported (or no connection yet) is settling: the shared rule of the stream screen")
        assertEquals(listOf(StreamClientsTexts.UPDATING, StreamClientsTexts.UPDATING), rows.consumers.map { it.offset }, "updating, never 0")
        assertEquals(StreamClientsTexts.UNKNOWN, rows.consumers[1].connection)
        assertEquals(StreamClientsTexts.UPDATING, rows.consumers[1].user, "a settling row has no user yet: updating, not the em dash")
        assertNull(s.state.readErrorBanner); assertNull(s.state.refusalBanner); assertNull(s.state.connectionBanner)
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }

    @Test
    fun `a settled row with no user shows an em dash and says so for the accessible label`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551") // a broker with no connection is the Empty screen, which shows no stream (round 2)
        s.access.setStreamClients(
            vhost, stream,
            publishers = listOf(FakeStreamCatalog.publisher("p", published = 5, user = null)),
            consumers = listOf(FakeStreamCatalog.consumer("analytics", offset = 47_950, lastOffset = 48_000, user = null)),
        )
        s.open()
        s.chooseStream()
        val rows = s.rows()
        assertEquals(StreamClientsTexts.NO_USER, rows.publishers.exactlyOne("publisher").user)
        assertTrue(rows.publishers.exactlyOne("publisher").userMissing)
        assertEquals(StreamClientsTexts.NO_USER, rows.consumers.exactlyOne("consumer").user)
        assertTrue(rows.consumers.exactlyOne("consumer").userMissing)
        assertFalse(rows.publishers.exactlyOne("publisher").settling)
    }

    // ---------------------------------------------------------------- the plugin is missing

    @Test
    fun `a missing stream plugin shows the one existing sentence for the stream and leaves the queue lists alone`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.addConsumer("orders", "/", "c1", "svc-orders", "10.0.4.21:51234 -> 10.0.0.5:5551")
        s.access.streamPluginMissing = true
        s.open()
        s.chooseStream()
        assertEquals(StreamClientsView.PluginMissing(StreamClientsTexts.PLUGIN_MISSING), s.state.stream?.clients)
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        assertFalse(s.state.screen is ClientsScreen.Failed, "a missing plugin is not a failure")
        assertNull(s.state.action, "no retry action: there is nothing to retry")
        assertNull(s.state.readErrorBanner); assertNull(s.state.refusalBanner); assertNull(s.state.connectionBanner, "a missing plugin is a fact of the broker, not a failure")
        assertTrue(s.shown().contains(StreamClientsTexts.PLUGIN_MISSING), "the sentence is in the copied text:\n${s.shown()}")
        // the queue mode and By user stay usable
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertNull(s.state.stream, "choosing a queue clears the stream")
        assertEquals(listOf("c1"), s.state.queue?.consumers?.map { it.consumerTag })
        s.vm.showUsers()
        s.settle()
        assertTrue(s.state.groups.isNotEmpty(), "By user still lists the connections")
    }

    // ---------------------------------------------------------------- when it is read (one cycle, one driver)

    @Test
    fun `choosing a stream reads it once, and each load of the shared driver reads it once more, in the same cycle, with no second timer`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.world()
        s.open()
        s.forgetRequests()
        s.chooseStream()
        assertEquals(1, s.count("stream-clients"), "asked: ${s.requests()}")
        assertEquals("stream-clients://events", s.requests().filter { it.startsWith("stream-clients") }.exactlyOne("stream read"), "named by virtual host and stream")
        s.forgetRequests()
        s.pass(5)
        assertEquals(1, s.count("stream-clients"), "one load, one stream read: ${s.requests()}")
        assertEquals(1, s.count("whoami"))
        assertEquals(
            listOf("whoami", "connections:1", "consumers", "stream-clients://events"),
            s.requests(), "inside the load cycle, after the lists",
        )
        s.forgetRequests()
        s.pass(50)
        assertEquals(s.count("whoami"), s.count("stream-clients"), "no second timer: every load reads the stream exactly once: ${s.requests()}")
    }

    @Test
    fun `a manual refresh while a stream is chosen reads the stream once`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Off)
        s.world()
        s.open()
        s.chooseStream()
        s.forgetRequests()
        s.vm.refreshNow()
        s.settle()
        assertEquals(1, s.count("stream-clients"), "asked: ${s.requests()}")
    }

    @Test
    fun `no stream is read in By user mode, after showUsers, or while the tab is not shown`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.world()
        s.open()
        s.pass(20)
        assertEquals(0, s.count("stream-clients"), "By user mode never reads a stream: ${s.requests()}")
        s.chooseStream()
        s.vm.showUsers()
        s.settle()
        assertNull(s.state.stream, "showUsers clears the stream")
        assertEquals(ClientsMode.ByUser, s.state.mode)
        s.forgetRequests()
        s.pass(20)
        assertEquals(0, s.count("stream-clients"), "asked: ${s.requests()}")
        s.chooseStream()
        s.vm.setShown(false)
        s.settle()
        s.forgetRequests()
        s.pass(120)
        assertEquals(emptyList(), s.requests(), "D3: nothing is asked while the tab is hidden")
    }

    @Test
    fun `a known 3x broker is never asked for a stream`() = runTest {
        val s = ClientsHarness(this)
        s.h.gateway.brokerRuns("prod-eu", "3.13.7")
        s.open()
        s.chooseStream()
        s.pass(60)
        assertEquals(emptyList(), s.requests(), "no request to a 3.x broker, ever (AQ6)")
        assertFalse(s.state.screen is ClientsScreen.Failed)
    }

    @Test
    fun `choosing a queue clears the stream and choosing a stream clears the queue`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertNotNull(s.state.queue)
        s.chooseStream()
        assertNull(s.state.queue)
        assertNotNull(s.state.stream)
        s.vm.chooseQueue("/", "orders")
        s.settle()
        assertNull(s.state.stream)
        assertNotNull(s.state.queue)
    }

    @Test
    fun `an answer for a stream that is no longer chosen is dropped`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.setStreamClients(vhost, "other", publishers = listOf(FakeStreamCatalog.publisher("x", user = "svc-other")), consumers = emptyList())
        s.open()
        val gate = s.access.holdNext("stream-clients")
        s.chooseStream(name = "other")
        s.chooseStream(name = stream)
        gate.release()
        s.settle()
        assertEquals(stream, s.state.stream?.name)
        assertTrue(s.rows().publishers.none { it.user == "svc-other" }, "the late answer of the older choice must not show: ${s.state.stream}")
    }

    // ---------------------------------------------------------------- failures use the existing banners

    @Test
    fun `a refused stream read uses the refusal banner and an unexpected one the read-error banner, never a body`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.chooseStream()
        s.access.streamClientsFailure = AccessResult.NotAuthorised
        s.vm.refreshNow()
        s.settle()
        assertNotNull(s.state.refusalBanner, "the sign-in refusal banner of the tab")
        s.access.streamClientsFailure = AccessResult.Unexpected("HTTP 500")
        s.vm.refreshNow()
        s.settle()
        assertNotNull(s.state.readErrorBanner, "the read-error banner of the tab")
        assertFalse(s.shown().contains("500 Internal"), "no body of the broker")
    }

    // ---------------------------------------------------------------- the user filter

    @Test
    fun `the user filter narrows publishers and consumers, ignores case, drops settled rows without a user, keeps settling rows, and asks the broker nothing`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551") // a broker with no connection is the Empty screen, which shows no stream (round 2)
        s.access.setStreamClients(
            vhost, stream,
            publishers = listOf(
                FakeStreamCatalog.publisher("a", user = "svc-events"),
                FakeStreamCatalog.publisher("b", user = "svc-other", publisherId = 1),
                FakeStreamCatalog.publisher("c", connectionName = "", user = null, publisherId = 2),
                FakeStreamCatalog.publisher("d", user = null, publisherId = 3),
            ),
            consumers = listOf(
                FakeStreamCatalog.consumer("x", offset = 1, lastOffset = 2, user = "SVC-EVENTS"),
                FakeStreamCatalog.consumer("y", offset = 1, lastOffset = 2, user = "svc-other", subscriptionId = 1),
                FakeStreamCatalog.consumer("z", offset = 1, lastOffset = 2, offsetLag = null, user = null, subscriptionId = 2),
                FakeStreamCatalog.consumer("w", offset = 1, lastOffset = 2, user = null, subscriptionId = 3),
            ),
        )
        s.open()
        s.chooseStream()
        s.forgetRequests()
        s.vm.setUserFilter("  Events ")
        s.settle()
        assertEquals(listOf("a", "c"), s.rows().publishers.map { it.reference }, "the settling publisher stays (its user is not known yet), the settled no-user one goes")
        assertEquals(StreamClientsTexts.UPDATING, s.rows().publishers.last().user, "the settling row is still shown as updating, with no extra text")
        assertEquals(listOf("x", "z"), s.rows().consumers.map { it.name }, "same rule for consumers: settling stays, settled no-user goes")
        assertEquals(emptyList(), s.requests(), "the filter is local")
        s.vm.setUserFilter("")
        s.settle()
        assertEquals(4, s.rows().publishers.size, "a blank filter keeps every row")
        assertEquals(4, s.rows().consumers.size)
    }

    // ---------------------------------------------------------------- the guard (gateway fake = same SecretGuard as the real gateway)

    @Test
    fun `a stream row with a secret-shaped connection name, user, reference or consumer name is hidden, counted, and appears nowhere`() = runTest {
        for (hostile in HostileValues.ALL) {
            val s = ClientsHarness(this)
        s.access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551") // a broker with no connection is the Empty screen, which shows no stream (round 2)
            s.access.setStreamClients(
                vhost, stream,
                publishers = listOf(FakeStreamCatalog.publisher(reference = hostile.value, connectionName = hostile.value, user = hostile.value)),
                consumers = listOf(FakeStreamCatalog.consumer(name = hostile.value, offset = 1, lastOffset = 2, connectionName = hostile.value, user = hostile.value)),
            )
            s.open()
            s.chooseStream()
            val rows = s.rows()
            val p = rows.publishers.exactlyOne("publisher")
            assertEquals(listOf(SecretGuard.HIDDEN, SecretGuard.HIDDEN, SecretGuard.HIDDEN), listOf(p.connection, p.user, p.reference), "publisher of ${hostile.value}")
            val c = rows.consumers.exactlyOne("consumer")
            assertEquals(listOf(SecretGuard.HIDDEN, SecretGuard.HIDDEN, SecretGuard.HIDDEN), listOf(c.connection, c.user, c.name), "consumer of ${hostile.value}")
            assertEquals(ClientsTexts.hidden(6), s.state.hiddenNotice, "the hidden values of the stream join the notice")
            for (text in listOf(s.shown(), s.state.toString())) {
                assertFalse(text.contains(hostile.fragment), "\"${hostile.fragment}\" reached the tab")
                assertFalse(text.contains(hostile.value), "\"${hostile.value}\" reached the tab")
            }
            assertTrue(s.shown().contains(SecretGuard.HIDDEN), "the hidden marker is in the copied text, so the stream rows are in it:\n${s.shown()}")
        }
    }

    @Test
    fun `a part of the held password in a stream row is hidden too`() = runTest {
        val s = ClientsHarness(this)
        s.access.addConnection("svc-billing", name = "10.0.5.14:38812 -> 10.0.0.5:5551") // a broker with no connection is the Empty screen, which shows no stream (round 2)
        s.access.heldSecret = HostileValues.HELD_JWT
        s.access.setStreamClients(vhost, stream, publishers = listOf(FakeStreamCatalog.publisher("pub-${HostileValues.HELD_JWT_PART}", user = "svc-orders")), consumers = emptyList())
        s.open()
        s.chooseStream()
        assertEquals(SecretGuard.HIDDEN, s.rows().publishers.exactlyOne("publisher").reference)
        assertFalse(s.shown().contains(HostileValues.HELD_JWT_PART))
        assertNotNull(s.state.hiddenNotice)
    }

    // ---------------------------------------------------------------- MQTT clients by user

    private fun ClientsHarness.mqtt(user: String, clientId: String?, protocol: String = "MQTT 5-0", name: String? = null, tls: Boolean = true): String =
        access.addConnection(user, name = name, clientProperties = if (clientId == null) emptyMap() else mapOf("client_id" to clientId), protocol = protocol, tls = tls)

    @Test
    fun `MQTT clients are the connections whose protocol starts with MQTT, listed with user, client id, peer, protocol and TLS, from the connections already read`() = runTest {
        val s = ClientsHarness(this)
        s.mqtt("svc-iot", "sensor-7", name = "10.0.12.4:49822 -> 10.0.0.5:8883")
        s.access.addConnection("svc-orders", clientProperties = mapOf("connection_name" to "orders-1", "client_id" to "not-mqtt"))
        s.open()
        val client = s.state.mqtt.exactlyOne("MQTT client")
        assertEquals("svc-iot", client.user)
        assertEquals("sensor-7", client.label)
        assertEquals("MQTT 5-0", client.protocol)
        assertEquals(true, client.tls)
        assertNotNull(client.peer)
        assertEquals(listOf("whoami", "connections:1", "consumers"), s.requests(), "no second read of the connections, no bindings, no MQTT call")
        assertEquals(1, s.requireGroup("svc-iot").connections, "the MQTT connection also counts in its user group: one connection is one connection")
        assertFalse(s.shown().contains("not-mqtt"), "the client_id of an AMQP connection is not kept")
    }

    @Test
    fun `an MQTT client without a client id is labelled by the socket pair of the broker`() = runTest {
        val s = ClientsHarness(this)
        s.mqtt("svc-iot", null, name = "10.0.12.4:49822 -> 10.0.0.5:8883")
        s.open()
        assertEquals("10.0.12.4:49822 -> 10.0.0.5:8883", s.state.mqtt.exactlyOne("MQTT client").label)
    }

    @Test
    fun `MQTT clients are sorted by user then client id and the user filter applies, in By user mode only`() = runTest {
        val s = ClientsHarness(this)
        s.mqtt("svc-b", "zeta"); s.mqtt("svc-a", "beta"); s.mqtt("svc-a", "Alpha"); s.mqtt("svc-a", "alpha-2", protocol = "mqtt 3-1-1")
        s.open()
        assertEquals(listOf("svc-a" to "Alpha", "svc-a" to "alpha-2", "svc-a" to "beta", "svc-b" to "zeta"), s.state.mqtt.map { it.user to it.label })
        s.vm.setUserFilter("SVC-B")
        s.settle()
        assertEquals(listOf("zeta"), s.state.mqtt.map { it.label })
        s.vm.setUserFilter("")
        s.world()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertEquals(emptyList(), s.state.mqtt, "the MQTT section belongs to By user mode")
    }

    @Test
    fun `a client id that looks like a secret is hidden, counted and nowhere`() = runTest {
        for (hostile in HostileValues.ALL) {
            val s = ClientsHarness(this)
            s.mqtt("svc-iot", hostile.value)
            s.open()
            assertEquals(SecretGuard.HIDDEN, s.state.mqtt.exactlyOne("MQTT client").label, hostile.value)
            assertNotNull(s.state.hiddenNotice)
            assertFalse(s.shown().contains(hostile.fragment), "\"${hostile.fragment}\" reached the tab")
        }
    }
}
