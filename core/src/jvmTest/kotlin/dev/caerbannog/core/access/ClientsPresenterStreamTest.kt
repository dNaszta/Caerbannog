package dev.caerbannog.core.access

import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.streams.ConsumerRow
import dev.caerbannog.core.streams.PublisherRow
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * M10-07 part A step 2 (test developer): the pure mapping of stream rows and MQTT connections ([ClientsPresenter.streamRows], [ClientsPresenter.mqttClients]). No coroutines, no gateway.
 * Red until step 3 (today stubs that return empty lists).
 */
/** An assertion failure (never a NoSuchElementException or an IllegalArgumentException from `single()`) when the list does not hold exactly one element. */
internal fun <T> List<T>.exactlyOne(what: String): T = singleOrNull() ?: throw AssertionError("expected exactly one $what but got $size: $this")

class ClientsPresenterStreamTest {
    private fun conn(user: String, protocol: String?, clientId: String? = null, name: String = "10.0.0.1:1 -> 10.0.0.5:8883", peer: String? = "10.0.0.1:1", tls: Boolean = true) =
        ClientConnection(user = user, name = name, vhost = "/", peer = peer, protocol = protocol, tls = tls, clientId = clientId)

    // ---------------------------------------------------------------- MQTT

    @Test
    fun `a connection is an MQTT client when its protocol starts with MQTT, whatever the case`() {
        val all = listOf(
            conn("a", "MQTT 5-0", "c1"), conn("b", "mqtt 3-1-1", "c2"), conn("c", "MQTT", "c3"), conn("d", "AMQP 0-9-1", "x"), conn("e", "AMQP 1-0", "x"), conn("f", "stream", "x"), conn("g", null, "x"),
            conn("h", "XMQTT", "x"), conn("i", " MQTT 5-0", "x"),
        )
        assertEquals(listOf("a", "b", "c"), ClientsPresenter.mqttClients(all, "").map { it.user })
    }

    @Test
    fun `a client is shown by user, client id, peer, the protocol text as reported and the ssl flag as reported`() {
        val view = ClientsPresenter.mqttClients(listOf(conn("svc-iot", "MQTT 5-0", "sensor-7", peer = "10.0.12.4:49822", tls = false)), "").exactlyOne("MQTT client")
        assertEquals(MqttClientView(user = "svc-iot", label = "sensor-7", peer = "10.0.12.4:49822", protocol = "MQTT 5-0", tls = false), view)
    }

    @Test
    fun `without a client id the label is the socket name of the broker, and a missing peer stays missing`() {
        val view = ClientsPresenter.mqttClients(listOf(conn("svc-iot", "MQTT 3-1-1", null, name = "10.0.12.4:49822 -> 10.0.0.5:1883", peer = null)), "").exactlyOne("MQTT client")
        assertEquals("10.0.12.4:49822 -> 10.0.0.5:1883", view.label)
        assertNull(view.peer)
    }

    @Test
    fun `sorted by user then label, case-insensitive first and then as written, the filter is a trimmed case-insensitive substring of the user`() {
        val all = listOf(conn("svc-b", "MQTT 5-0", "z"), conn("svc-a", "MQTT 5-0", "b"), conn("svc-a", "MQTT 5-0", "B"), conn("Svc-A", "MQTT 5-0", "a"))
        assertEquals(listOf("Svc-A" to "a", "svc-a" to "B", "svc-a" to "b", "svc-b" to "z"), ClientsPresenter.mqttClients(all, "").map { it.user to it.label })
        assertEquals(listOf("svc-b"), ClientsPresenter.mqttClients(all, " B").map { it.user }.distinct(), "the filter \" B\" keeps the one user that has a b in its name")
        assertEquals(4, ClientsPresenter.mqttClients(all, "  ").size, "blank keeps all")
    }

    // ---------------------------------------------------------------- stream rows

    private fun read(publishers: List<PublisherRow> = emptyList(), consumers: List<ConsumerRow> = emptyList()) = StreamClientsRead.Rows(publishers, consumers)

    @Test
    fun `a settled publisher shows its counter grouped, the reference or unnamed, and the user as reported`() {
        val rows = ClientsPresenter.streamRows(
            read(publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 1_234_567, user = "svc-a"), FakeStreamCatalog.publisher(null, published = 0, user = "svc-b", publisherId = 1))),
            "",
        )
        assertEquals(listOf("checkout-1" to "1,234,567", StreamClientsTexts.UNNAMED to "0"), rows.publishers.map { it.reference to it.published }, "a settled 0 is 0")
        assertEquals(listOf("svc-a", "svc-b"), rows.publishers.map { it.user })
    }

    @Test
    fun `the settling rule is the one of the stream screen, empty connection for a publisher, empty connection or no lag for a consumer`() {
        val rows = ClientsPresenter.streamRows(
            read(
                publishers = listOf(FakeStreamCatalog.publisher("p", connectionName = "", user = null)),
                consumers = listOf(
                    FakeStreamCatalog.consumer("a", offset = 5, lastOffset = 9, connectionName = ""),
                    FakeStreamCatalog.consumer("b", offset = 5, lastOffset = 9, offsetLag = null, subscriptionId = 1),
                    FakeStreamCatalog.consumer("c", offset = 5, lastOffset = 9, subscriptionId = 2),
                ),
            ),
            "",
        )
        assertEquals(true, rows.publishers.exactlyOne("publisher").settling)
        assertEquals(listOf(true, true, false), rows.consumers.map { it.settling })
        assertEquals(listOf(StreamClientsTexts.UPDATING, StreamClientsTexts.UPDATING, "5"), rows.consumers.map { it.offset })
    }

    @Test
    fun `broker order is kept, the filter drops settled rows without a user and keeps settling rows`() {
        val input = read(
            publishers = listOf(FakeStreamCatalog.publisher("z", user = "svc-x"), FakeStreamCatalog.publisher("a", user = "svc-y", publisherId = 1), FakeStreamCatalog.publisher("m", connectionName = "", user = null, publisherId = 2), FakeStreamCatalog.publisher("n", user = null, publisherId = 3)),
        )
        assertEquals(listOf("z", "a", "m", "n"), ClientsPresenter.streamRows(input, "").publishers.map { it.reference }, "not sorted")
        assertEquals(listOf("a", "m"), ClientsPresenter.streamRows(input, "Y").publishers.map { it.reference }, "settling \"m\" stays, settled no-user \"n\" goes")
    }
}
